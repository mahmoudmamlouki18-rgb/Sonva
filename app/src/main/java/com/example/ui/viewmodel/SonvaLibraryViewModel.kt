package com.example.ui.viewmodel

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.media.MediaStoreRepository
import com.example.data.model.AmbiguousVideoMatch
import com.example.data.model.AppLanguage
import com.example.data.model.AudioTrack
import com.example.data.model.BackgroundSettings
import com.example.data.model.HiddenVaultLockState
import com.example.data.model.LibraryPreparationState
import com.example.data.model.NotificationSettings
import com.example.data.model.PlaylistSummary
import com.example.data.model.SonvaThemeMode
import com.example.data.model.TrackSortOrder
import com.example.data.model.VideoAccessState
import com.example.data.model.VideoItem
import com.example.data.model.VideoSortField
import com.example.data.model.VideoSortSpec
import com.example.data.model.VideoViewMode
import com.example.data.preferences.StartupDecision
import com.example.data.preferences.UserPreferencesRepository
import com.example.playback.MediaEngineHolder
import com.example.playback.NewAudioMonitorScheduler
import com.example.playback.NewAudioNotificationHelper
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

@OptIn(FlowPreview::class)
class SonvaLibraryViewModel(application: Application) : AndroidViewModel(application) {

  private val ctx = application.applicationContext
  val prefs = UserPreferencesRepository.getInstance(ctx)

  val videoController = VideoLibraryController(
    context = ctx,
    prefs = prefs,
    scope = viewModelScope,
  )

  private val _audioTracks = MutableStateFlow<List<AudioTrack>>(emptyList())
  val audioTracks: StateFlow<List<AudioTrack>> = _audioTracks.asStateFlow()

  private val _prepState = MutableStateFlow(LibraryPreparationState(isPreparing = true))
  val prepState: StateFlow<LibraryPreparationState> = _prepState.asStateFlow()

  private val _hasMediaPermissions = MutableStateFlow(
    MediaStoreRepository.hasAudioPermission(ctx)
  )
  val hasMediaPermissions: StateFlow<Boolean> = _hasMediaPermissions.asStateFlow()

  val videoAccessState: StateFlow<VideoAccessState> = videoController.videoAccessState

  private val _audioQuery = MutableStateFlow("")
  val audioQuery: StateFlow<String> = _audioQuery.asStateFlow()

  val videoQuery: StateFlow<String> = videoController.videoQuery

  private val _sortOrder = MutableStateFlow(TrackSortOrder.DEFAULT)
  val sortOrder: StateFlow<TrackSortOrder> = _sortOrder.asStateFlow()

  private val _startupDecision = MutableStateFlow<StartupDecision?>(null)
  val startupDecision: StateFlow<StartupDecision?> = _startupDecision.asStateFlow()

  val welcomeShown = prefs.welcomeShownFlow
    .stateIn(viewModelScope, SharingStarted.Eagerly, false)

  val userName = prefs.userNameFlow
    .stateIn(viewModelScope, SharingStarted.Eagerly, "")

  val language = prefs.languageFlow
    .stateIn(viewModelScope, SharingStarted.Eagerly, AppLanguage.AR)

  val themeMode = prefs.themeModeFlow
    .stateIn(viewModelScope, SharingStarted.Eagerly, SonvaThemeMode.COLORFUL)

  val backgroundSettings = prefs.backgroundSettingsFlow
    .stateIn(viewModelScope, SharingStarted.Eagerly, BackgroundSettings())

  val notificationSettings = prefs.notificationSettingsFlow
    .stateIn(viewModelScope, SharingStarted.Eagerly, NotificationSettings())

  val favoriteIds = prefs.favoriteIdsFlow
    .stateIn(viewModelScope, SharingStarted.Eagerly, emptySet())

  val playCounts = prefs.playCountsFlow
    .stateIn(viewModelScope, SharingStarted.Eagerly, emptyMap())

  val lastPlayedAt = prefs.lastPlayedAtFlow
    .stateIn(viewModelScope, SharingStarted.Eagerly, emptyMap())

  val customPlaylistsMap = prefs.customPlaylistsMapFlow
    .stateIn(viewModelScope, SharingStarted.Eagerly, emptyMap())

  val reorderHintShown: StateFlow<Boolean> = prefs.reorderHintShownFlow
    .stateIn(viewModelScope, SharingStarted.Eagerly, false)

  private val savedTracksOrder: StateFlow<List<String>> = prefs.allTracksCustomOrderFlow
    .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

  private val orderCoordinator = LibraryOrderCoordinator { orderedIds ->
    prefs.saveAllTracksOrder(orderedIds)
  }

  val filteredSortedTracks: StateFlow<List<AudioTrack>> = combine(
    _audioTracks,
    _audioQuery,
    _sortOrder,
    savedTracksOrder,
    orderCoordinator.optimisticOrderIds,
  ) { tracks, query, sort, savedOrder, optimisticOrder ->
    orderCoordinator.onSavedOrderObserved(savedOrder)
    orderCoordinator.computeDisplayedTracks(
      tracks = tracks,
      query = query,
      sortOrder = sort,
      savedOrder = savedOrder,
      optimisticOrder = optimisticOrder,
      filterAndSort = ::filterAndSortTracks,
    )
  }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

  val filteredVideos: StateFlow<List<VideoItem>> = videoController.displayedVideos
  val hiddenVideos: StateFlow<List<VideoItem>> = videoController.hiddenVideos
  val hiddenVideoQuery: StateFlow<String> = videoController.hiddenQuery
  val hiddenVideoViewMode: StateFlow<VideoViewMode> = videoController.hiddenViewMode
  val hiddenVideoSortSpec: StateFlow<VideoSortSpec> = videoController.hiddenSortSpec
  val hiddenVideoReorderHintShown: StateFlow<Boolean> = videoController.hiddenReorderHintShown
  val ambiguousVideoMatches: StateFlow<List<AmbiguousVideoMatch>> = videoController.ambiguousMatches
  val videoViewMode: StateFlow<VideoViewMode> = videoController.videoViewMode
  val videoSortSpec: StateFlow<VideoSortSpec> = videoController.videoSortSpec
  val videoReorderHintShown: StateFlow<Boolean> = videoController.videoReorderHintShown
  val videoSelectionMode: StateFlow<Boolean> = videoController.selectionMode
  val selectedVideoUris: StateFlow<Set<String>> = videoController.selectedVideoUris
  val hiddenSelectionMode: StateFlow<Boolean> = videoController.hiddenSelectionMode
  val selectedHiddenUris: StateFlow<Set<String>> = videoController.selectedHiddenUris
  val vaultLockState: StateFlow<HiddenVaultLockState> = videoController.vaultLockState

  val artistsGrouped: StateFlow<List<Pair<String, List<AudioTrack>>>> = combine(_audioTracks) { arr ->
    val list = arr[0]
    list.groupBy { it.displayArtist }
      .toList()
      .sortedByDescending { it.second.size }
  }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

  val customPlaylists: StateFlow<List<PlaylistSummary>> = combine(
    _audioTracks,
    customPlaylistsMap,
  ) { tracks, map ->
    val byId = tracks.associateBy { it.id }
    map.entries.map { (name, ids) ->
      PlaylistSummary(
        name = name,
        tracks = ids.mapNotNull { byId[it] },
        isSmart = false,
      )
    }
  }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

  init {
    viewModelScope.launch {
      _startupDecision.value = prefs.resolveAndMarkStartupState()
      MediaEngineHolder.ensureServiceStarted(ctx)
      val cachedAudio = MediaStoreRepository.loadCachedAudio(ctx)
      if (cachedAudio.isNotEmpty()) _audioTracks.value = cachedAudio
      videoController.loadCachedAndReconcile()
      refreshMediaPermissionStatus()
      if (_hasMediaPermissions.value || MediaStoreRepository.hasVideoPermission(ctx)) {
        scanAllMedia()
      } else {
        _prepState.value = LibraryPreparationState(
          isPreparing = false,
          audioCount = cachedAudio.size,
          videoCount = videoController.displayedVideos.value.size,
        )
      }
    }

    viewModelScope.launch {
      MediaStoreRepository.observeMediaChanges(ctx)
        .debounce(700L)
        .collect {
          if (MediaStoreRepository.hasAudioPermission(ctx)) {
            scanAudioOnly()
          }
        }
    }

    viewModelScope.launch {
      MediaStoreRepository.observeVideoMediaChanges(ctx)
        .debounce(700L)
        .collect {
          if (MediaStoreRepository.hasVideoPermission(ctx)) {
            videoController.syncVideos(markExistingNeedsVerification = true)
          }
        }
    }

    viewModelScope.launch {
      prefs.notificationSettingsFlow.collect { settings ->
        NewAudioMonitorScheduler.syncSchedule(ctx, settings.enabled)
      }
    }

    viewModelScope.launch {
      savedTracksOrder.collect { saved ->
        orderCoordinator.onSavedOrderObserved(saved)
      }
    }
  }

  fun refreshMediaPermissionStatus() {
    val granted = MediaStoreRepository.hasAudioPermission(ctx)
    _hasMediaPermissions.value = granted
    videoController.refreshVideoPermissionStatus()
  }

  private suspend fun scanAudioOnly() {
    if (!MediaStoreRepository.hasAudioPermission(ctx)) return
    val scannedAudio = MediaStoreRepository.scanAudio(ctx)
    _audioTracks.value = scannedAudio
    _prepState.value = _prepState.value.copy(
      isPreparing = false,
      audioCount = scannedAudio.size,
    )
    NewAudioNotificationHelper.syncAndNotifyIfNeeded(ctx, scannedAudio)
  }

  fun scanAllMedia() {
    viewModelScope.launch {
      val hasAudio = MediaStoreRepository.hasAudioPermission(ctx)
      val hasVideo = MediaStoreRepository.hasVideoPermission(ctx)
      _hasMediaPermissions.value = hasAudio
      videoController.refreshVideoPermissionStatus()
      if (!hasAudio && !hasVideo) {
        _prepState.value = _prepState.value.copy(isPreparing = false)
        return@launch
      }
      _prepState.value = _prepState.value.copy(isPreparing = true)
      val scannedAudio = if (hasAudio) MediaStoreRepository.scanAudio(ctx) else _audioTracks.value
      if (hasAudio) {
        _audioTracks.value = scannedAudio
        NewAudioNotificationHelper.syncAndNotifyIfNeeded(ctx, scannedAudio)
      }
      if (hasVideo) {
        videoController.syncVideos()
      }
      _prepState.value = LibraryPreparationState(
        isPreparing = false,
        audioCount = scannedAudio.size,
        videoCount = videoController.displayedVideos.value.size + videoController.rawHiddenVideos.value.size,
      )
    }
  }

  fun syncVideos(forceFullReconcile: Boolean = false) {
    viewModelScope.launch {
      videoController.syncVideos(forceFullReconcile = forceFullReconcile)
    }
  }

  fun setAudioQuery(query: String) {
    _audioQuery.value = query
    if (query.isNotBlank()) {
      orderCoordinator.cancelOptimisticOrder()
    }
  }

  fun setVideoQuery(query: String) {
    videoController.setVideoQuery(query)
  }

  fun cycleVideoViewMode() = videoController.cycleViewMode()

  fun setVideoViewMode(mode: VideoViewMode) = videoController.setViewMode(mode)

  fun selectVideoSortField(field: VideoSortField) = videoController.selectSortField(field)

  fun toggleVideoSortDirection() = videoController.toggleSortDirection()

  fun markVideoReorderHintShown() = videoController.markVideoReorderHintShown()

  fun moveVideoOptimistically(fromIndex: Int, toIndex: Int): List<String>? =
    videoController.moveVideoOptimistically(fromIndex, toIndex)

  fun cancelVideoReorder() = videoController.cancelVideoReorder()

  suspend fun commitVideoManualOrder(finalOrderedKeys: List<String>): VideoOrderCommitResult =
    videoController.commitVideoManualOrder(finalOrderedKeys)

  fun enterVideoSelectionMode() = videoController.enterSelectionMode()

  fun exitVideoSelectionMode() = videoController.exitSelectionMode()

  fun toggleVideoSelection(uri: String) = videoController.toggleVideoSelection(uri)

  fun selectAllVisibleVideos() = videoController.selectAllVisibleVideos()

  fun hideSelectedVideos() {
    val selected = videoController.selectedVideoUris.value
    if (selected.isEmpty()) return
    viewModelScope.launch { videoController.hideVideos(selected) }
  }

  fun excludeSelectedVideosFromApp() {
    val selected = videoController.selectedVideoUris.value
    if (selected.isEmpty()) return
    viewModelScope.launch { videoController.excludeVideosFromApp(selected) }
  }

  fun setHiddenVideoQuery(query: String) = videoController.setHiddenQuery(query)

  fun cycleHiddenVideoViewMode() = videoController.cycleHiddenViewMode()

  fun setHiddenVideoViewMode(mode: VideoViewMode) = videoController.setHiddenViewMode(mode)

  fun selectHiddenVideoSortField(field: VideoSortField) = videoController.selectHiddenSortField(field)

  fun markHiddenVideoReorderHintShown() = videoController.markHiddenReorderHintShown()

  fun moveHiddenVideoOptimistically(fromIndex: Int, toIndex: Int): List<String>? =
    videoController.moveHiddenVideoOptimistically(fromIndex, toIndex)

  fun cancelHiddenVideoReorder() = videoController.cancelHiddenVideoReorder()

  suspend fun commitHiddenVideoManualOrder(finalOrderedKeys: List<String>): VideoOrderCommitResult =
    videoController.commitHiddenVideoManualOrder(finalOrderedKeys)

  fun selectAllHiddenVideos() = videoController.selectAllHiddenVideos()

  fun resolveAmbiguousVideoMatch(recordId: String, chosenCandidateUri: String) {
    viewModelScope.launch {
      videoController.resolveAmbiguousMatch(recordId, chosenCandidateUri)
    }
  }

  fun setSortOrder(order: TrackSortOrder) {
    _sortOrder.value = order
    if (order != TrackSortOrder.DEFAULT) {
      orderCoordinator.cancelOptimisticOrder()
    }
  }

  fun updateOptimisticOrder(orderedIds: List<String>): Boolean =
    orderCoordinator.updateOptimisticOrder(
      orderedIds = orderedIds,
      tracks = _audioTracks.value,
      sortOrder = _sortOrder.value,
      query = _audioQuery.value,
    )

  fun moveTrackOptimistically(fromIndex: Int, toIndex: Int): List<String>? =
    orderCoordinator.moveOptimistically(
      fromIndex = fromIndex,
      toIndex = toIndex,
      currentDisplayedTracks = filteredSortedTracks.value,
      allTracks = _audioTracks.value,
      sortOrder = _sortOrder.value,
      query = _audioQuery.value,
    )

  fun cancelOptimisticReorder() {
    orderCoordinator.cancelOptimisticOrder()
  }

  suspend fun commitCustomOrder(finalOrderedIds: List<String>): CustomOrderCommitResult =
    orderCoordinator.commitCustomOrder(
      finalOrderedIds = finalOrderedIds,
      tracksProvider = { _audioTracks.value },
      sortOrderProvider = { _sortOrder.value },
      queryProvider = { _audioQuery.value },
      savedOrderProvider = { savedTracksOrder.value },
    )

  fun moveTrackInDefaultOrder(fromIndex: Int, toIndex: Int) {
    val updatedIds = moveTrackOptimistically(fromIndex, toIndex) ?: return
    viewModelScope.launch {
      commitCustomOrder(updatedIds)
    }
  }

  fun markReorderHintShown() {
    viewModelScope.launch {
      prefs.markReorderHintShown()
    }
  }

  fun findTrackById(trackId: String): AudioTrack? {
    return _audioTracks.value.firstOrNull { it.id == trackId }
      ?: MediaEngineHolder.playbackState.value.queue.firstOrNull { it.id == trackId }
  }

  fun findVideoById(videoId: String): VideoItem? = videoController.findVideoByIdOrUri(videoId)

  override fun onCleared() {
    super.onCleared()
    videoController.clearAllTasks()
  }

  fun favoriteTracks(): List<AudioTrack> {
    val favs = favoriteIds.value
    return _audioTracks.value.filter { favs.contains(it.id) }
  }

  fun mostPlayedTracks(): List<AudioTrack> {
    val counts = playCounts.value
    return _audioTracks.value
      .filter { (counts[it.id] ?: 0) > 0 }
      .sortedByDescending { counts[it.id] ?: 0 }
  }

  fun recentlyPlayedTracks(): List<AudioTrack> {
    val recent = lastPlayedAt.value
    return _audioTracks.value
      .filter { (recent[it.id] ?: 0L) > 0L }
      .sortedByDescending { recent[it.id] ?: 0L }
  }

  fun createPlaylist(name: String) {
    viewModelScope.launch { prefs.createPlaylist(name) }
  }

  fun createPlaylistWithTrack(name: String, trackId: String) {
    viewModelScope.launch {
      if (trackId.isNotBlank()) {
        prefs.addTracksToPlaylist(name, listOf(trackId))
      } else {
        prefs.createPlaylist(name)
      }
    }
  }

  fun renamePlaylist(oldName: String, newName: String) {
    viewModelScope.launch { prefs.renamePlaylist(oldName, newName) }
  }

  fun deletePlaylist(name: String) {
    viewModelScope.launch { prefs.deletePlaylist(name) }
  }

  fun addTrackToPlaylist(playlistName: String, trackId: String) {
    viewModelScope.launch { prefs.addTracksToPlaylist(playlistName, listOf(trackId)) }
  }

  fun removeTrackFromPlaylist(playlistName: String, trackId: String) {
    val current = customPlaylistsMap.value[playlistName].orEmpty().filterNot { it == trackId }
    viewModelScope.launch { prefs.updatePlaylistTracks(playlistName, current) }
  }

  companion object {
    fun filterAndSortTracks(
      tracks: List<AudioTrack>,
      query: String,
      sort: TrackSortOrder,
      savedOrder: List<String>,
    ): List<AudioTrack> {
      val cleanQuery = query.trim().lowercase()
      val filtered = if (cleanQuery.isEmpty()) {
        tracks
      } else {
        tracks.filter {
          it.displayTitle.lowercase().contains(cleanQuery) ||
            it.displayArtist.lowercase().contains(cleanQuery) ||
            it.album.lowercase().contains(cleanQuery)
        }
      }
      return when (sort) {
        TrackSortOrder.TITLE -> filtered.sortedBy { it.displayTitle.lowercase() }
        TrackSortOrder.ARTIST -> filtered.sortedBy { it.displayArtist.lowercase() }
        TrackSortOrder.DEFAULT -> {
          if (savedOrder.isEmpty()) filtered
          else {
            val rank = savedOrder.withIndex().associate { it.value to it.index }
            filtered.sortedBy { rank[it.id] ?: Int.MAX_VALUE }
          }
        }
      }
    }
  }
}
