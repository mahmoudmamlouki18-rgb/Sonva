package com.example.ui.viewmodel

import com.example.data.model.SortDirection
import com.example.data.model.VideoItem
import com.example.data.model.VideoSortField
import com.example.data.model.VideoSortSpec
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

enum class VideoOrderRejectReason {
  NOT_MANUAL_SORT,
  SEARCH_ACTIVE,
  SELECTION_ACTIVE,
  INVALID_VIDEO_SET,
  NO_OP,
}

sealed interface VideoOrderCommitResult {
  val finalOrderedKeys: List<String>

  data class Saved(
    override val finalOrderedKeys: List<String>,
  ) : VideoOrderCommitResult

  data class Rejected(
    val reason: VideoOrderRejectReason,
    override val finalOrderedKeys: List<String>,
  ) : VideoOrderCommitResult

  data class Failed(
    override val finalOrderedKeys: List<String>,
    val error: Throwable?,
  ) : VideoOrderCommitResult
}

/**
 * Independent state holder and Mutex-serialized commit coordinator for Videos tab ordering.
 * Strictly isolated from Music tab's `LibraryOrderCoordinator`.
 * Preserves manual custom order untouched across sort field/direction switches and never blocks
 * drag-and-drop on background SHA-256 computation.
 */
class VideoOrderCoordinator(
  private val persistOrder: suspend (List<String>) -> Unit,
) {
  private val saveMutex = Mutex()
  private val _optimisticOrderKeys = MutableStateFlow<List<String>?>(null)
  val optimisticOrderKeys: StateFlow<List<String>?> = _optimisticOrderKeys.asStateFlow()

  @Volatile
  private var latestObservedSavedOrder: List<String> = emptyList()

  @Volatile
  private var lastConfirmedSavedOrder: List<String> = emptyList()

  @Volatile
  private var activeSavesCount: Int = 0

  @Volatile
  private var interactionSeq: Long = 0L

  private fun nextSeq(): Long {
    val next = interactionSeq + 1L
    interactionSeq = next
    return next
  }

  private fun restoreOptimisticToConfirmedSaved() {
    _optimisticOrderKeys.value =
      if (lastConfirmedSavedOrder.isNotEmpty() && lastConfirmedSavedOrder != latestObservedSavedOrder) {
        lastConfirmedSavedOrder
      } else {
        null
      }
  }

  fun onSavedOrderObserved(savedOrder: List<String>) {
    latestObservedSavedOrder = savedOrder
    if (activeSavesCount == 0) {
      val currentOptimistic = _optimisticOrderKeys.value
      if (currentOptimistic == null) {
        lastConfirmedSavedOrder = savedOrder
      } else if (currentOptimistic == savedOrder) {
        lastConfirmedSavedOrder = savedOrder
        _optimisticOrderKeys.value = null
      }
    }
  }

  fun computeDisplayedVideos(
    videos: List<VideoItem>,
    query: String,
    sortSpec: VideoSortSpec,
    savedOrder: List<String>,
    optimisticOrder: List<String>?,
  ): List<VideoItem> {
    val cleanQuery = query.trim()
    val effectiveManualOrder = if (sortSpec.field == VideoSortField.MANUAL_DEFAULT && cleanQuery.isEmpty()) {
      val base = optimisticOrder ?: savedOrder
      resolveOrderedVideoKeys(videos = videos, preferredOrderKeys = base)
    } else {
      savedOrder
    }
    return filterAndSortVideos(
      videos = videos,
      query = query,
      sortSpec = sortSpec,
      savedManualOrder = effectiveManualOrder,
    )
  }

  fun moveOptimistically(
    fromIndex: Int,
    toIndex: Int,
    currentDisplayedVideos: List<VideoItem>,
    allVisibleVideos: List<VideoItem>,
    sortSpec: VideoSortSpec,
    query: String,
    selectionMode: Boolean,
  ): List<String>? {
    if (sortSpec.field != VideoSortField.MANUAL_DEFAULT || query.isNotBlank() || selectionMode) {
      nextSeq()
      restoreOptimisticToConfirmedSaved()
      return null
    }
    if (fromIndex !in currentDisplayedVideos.indices ||
      toIndex !in currentDisplayedVideos.indices ||
      fromIndex == toIndex
    ) {
      return null
    }
    val mutableKeys = currentDisplayedVideos.map { it.identityKey }.toMutableList()
    val moved = mutableKeys.removeAt(fromIndex)
    mutableKeys.add(toIndex, moved)
    if (!isExactVideoKeySet(mutableKeys, allVisibleVideos)) {
      return null
    }
    nextSeq()
    _optimisticOrderKeys.value = mutableKeys
    return mutableKeys
  }

  fun cancelOptimisticOrder() {
    nextSeq()
    if (activeSavesCount == 0) {
      restoreOptimisticToConfirmedSaved()
    }
  }

  suspend fun commitManualOrder(
    finalOrderedKeys: List<String>,
    videosProvider: () -> List<VideoItem>,
    sortSpecProvider: () -> VideoSortSpec,
    queryProvider: () -> String,
    selectionModeProvider: () -> Boolean,
    savedOrderProvider: () -> List<String>,
  ): VideoOrderCommitResult {
    val mySeq = nextSeq()
    return saveMutex.withLock {
      val videos = videosProvider()
      val sortSpec = sortSpecProvider()
      val query = queryProvider()
      val selectionMode = selectionModeProvider()
      val observedSaved = savedOrderProvider()
      val currentSaved = if (lastConfirmedSavedOrder.isNotEmpty() && latestObservedSavedOrder != lastConfirmedSavedOrder) {
        lastConfirmedSavedOrder
      } else {
        observedSaved.ifEmpty { lastConfirmedSavedOrder }
      }
      val fallbackEffective = resolveOrderedVideoKeys(videos, currentSaved)

      if (sortSpec.field != VideoSortField.MANUAL_DEFAULT) {
        if (mySeq == interactionSeq) restoreOptimisticToConfirmedSaved()
        return@withLock VideoOrderCommitResult.Rejected(
          reason = VideoOrderRejectReason.NOT_MANUAL_SORT,
          finalOrderedKeys = fallbackEffective,
        )
      }
      if (query.isNotBlank()) {
        if (mySeq == interactionSeq) restoreOptimisticToConfirmedSaved()
        return@withLock VideoOrderCommitResult.Rejected(
          reason = VideoOrderRejectReason.SEARCH_ACTIVE,
          finalOrderedKeys = fallbackEffective,
        )
      }
      if (selectionMode) {
        if (mySeq == interactionSeq) restoreOptimisticToConfirmedSaved()
        return@withLock VideoOrderCommitResult.Rejected(
          reason = VideoOrderRejectReason.SELECTION_ACTIVE,
          finalOrderedKeys = fallbackEffective,
        )
      }
      if (!isExactVideoKeySet(finalOrderedKeys, videos)) {
        if (mySeq == interactionSeq) restoreOptimisticToConfirmedSaved()
        return@withLock VideoOrderCommitResult.Rejected(
          reason = VideoOrderRejectReason.INVALID_VIDEO_SET,
          finalOrderedKeys = fallbackEffective,
        )
      }

      val committedTarget = finalOrderedKeys.toList()
      if (committedTarget == fallbackEffective && lastConfirmedSavedOrder == committedTarget) {
        if (mySeq == interactionSeq) restoreOptimisticToConfirmedSaved()
        return@withLock VideoOrderCommitResult.Rejected(
          reason = VideoOrderRejectReason.NO_OP,
          finalOrderedKeys = committedTarget,
        )
      }

      activeSavesCount++
      if (mySeq == interactionSeq) {
        _optimisticOrderKeys.value = committedTarget
      }
      try {
        persistOrder(committedTarget)
        lastConfirmedSavedOrder = committedTarget
        VideoOrderCommitResult.Saved(finalOrderedKeys = committedTarget)
      } catch (t: Throwable) {
        if (mySeq == interactionSeq) {
          restoreOptimisticToConfirmedSaved()
        }
        val reverted = resolveOrderedVideoKeys(videosProvider(), lastConfirmedSavedOrder)
        VideoOrderCommitResult.Failed(
          finalOrderedKeys = reverted,
          error = t,
        )
      } finally {
        activeSavesCount = (activeSavesCount - 1).coerceAtLeast(0)
      }
    }
  }

  companion object {
    fun filterAndSortVideos(
      videos: List<VideoItem>,
      query: String,
      sortSpec: VideoSortSpec,
      savedManualOrder: List<String>,
    ): List<VideoItem> {
      val clean = query.trim().lowercase()
      val filtered = if (clean.isEmpty()) {
        videos
      } else {
        videos.filter {
          it.displayTitle.lowercase().contains(clean) ||
            it.bucketName.lowercase().contains(clean) ||
            it.displayName.lowercase().contains(clean)
        }
      }

      return when (sortSpec.field) {
        VideoSortField.MANUAL_DEFAULT -> {
          if (savedManualOrder.isEmpty()) {
            filtered
          } else {
            val rank = savedManualOrder.withIndex().associate { it.value to it.index }
            filtered.sortedWith(
              compareBy<VideoItem> { rank[it.identityKey] ?: Int.MAX_VALUE }
                .thenByDescending { it.dateAddedSec }
                .thenBy { it.displayTitle.lowercase() }
                .thenBy { it.identityKey }
            )
          }
        }
        VideoSortField.DATE_ADDED -> {
          val cmp = if (sortSpec.direction == SortDirection.DESCENDING) {
            compareByDescending<VideoItem> { it.dateAddedSec }
          } else {
            compareBy<VideoItem> { it.dateAddedSec }
          }
          filtered.sortedWith(
            cmp.thenBy { it.displayTitle.lowercase() }
              .thenBy { it.identityKey }
          )
        }
        VideoSortField.TITLE -> {
          val cmp = if (sortSpec.direction == SortDirection.DESCENDING) {
            compareByDescending<VideoItem> { it.displayTitle.lowercase() }
          } else {
            compareBy<VideoItem> { it.displayTitle.lowercase() }
          }
          filtered.sortedWith(
            cmp.thenByDescending { it.dateAddedSec }
              .thenBy { it.identityKey }
          )
        }
        VideoSortField.DURATION -> {
          val cmp = if (sortSpec.direction == SortDirection.DESCENDING) {
            compareByDescending<VideoItem> { it.durationMs }
          } else {
            compareBy<VideoItem> { it.durationMs }
          }
          filtered.sortedWith(
            cmp.thenBy { it.displayTitle.lowercase() }
              .thenBy { it.identityKey }
          )
        }
        VideoSortField.SIZE -> {
          val cmp = if (sortSpec.direction == SortDirection.DESCENDING) {
            compareByDescending<VideoItem> { it.sizeBytes }
          } else {
            compareBy<VideoItem> { it.sizeBytes }
          }
          filtered.sortedWith(
            cmp.thenBy { it.displayTitle.lowercase() }
              .thenBy { it.identityKey }
          )
        }
      }
    }

    fun resolveOrderedVideoKeys(
      videos: List<VideoItem>,
      preferredOrderKeys: List<String>,
    ): List<String> {
      if (videos.isEmpty()) return emptyList()
      val uniqueKeys = LinkedHashSet<String>(videos.size)
      videos.forEach { keyItem ->
        val key = keyItem.identityKey
        if (key.isNotBlank()) uniqueKeys.add(key)
      }
      if (preferredOrderKeys.isEmpty()) return uniqueKeys.toList()

      val ordered = ArrayList<String>(uniqueKeys.size)
      val seen = HashSet<String>(uniqueKeys.size)
      preferredOrderKeys.forEach { key ->
        if (key in uniqueKeys && seen.add(key)) {
          ordered.add(key)
        }
      }
      uniqueKeys.forEach { key ->
        if (seen.add(key)) {
          ordered.add(key)
        }
      }
      return ordered
    }

    fun isExactVideoKeySet(
      candidateKeys: List<String>,
      videos: List<VideoItem>,
    ): Boolean {
      if (videos.isEmpty()) return candidateKeys.isEmpty()
      val expectedKeys = LinkedHashSet<String>(videos.size).apply {
        videos.forEach {
          val key = it.identityKey
          if (key.isNotBlank()) add(key)
        }
      }
      if (candidateKeys.size != expectedKeys.size) return false
      val seen = HashSet<String>(candidateKeys.size)
      for (key in candidateKeys) {
        if (key !in expectedKeys || !seen.add(key)) return false
      }
      return seen.size == expectedKeys.size
    }
  }
}
