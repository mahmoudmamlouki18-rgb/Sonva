package com.example.data.media

import android.Manifest
import android.content.ContentResolver
import android.content.ContentUris
import android.content.Context
import android.content.pm.PackageManager
import android.database.ContentObserver
import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.util.Size
import androidx.core.content.ContextCompat
import com.example.data.model.AudioTrack
import com.example.data.model.VideoAccessState
import com.example.data.model.VideoItem
import com.example.data.model.VolumeSyncState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream

data class VideoSyncScanResult(
  val videos: List<VideoItem>,
  val connectedVolumes: Set<String>,
  val fullReconciledVolumes: Set<String>,
  val updatedVolumeStates: Map<String, VolumeSyncState>,
  val versionChanged: Boolean,
  val accessState: VideoAccessState,
)

object MediaStoreRepository {

  private const val CACHE_DIR = "sonva_media_cache"
  private const val AUDIO_CACHE_FILE = "audio_tracks_v1.json"
  private const val VIDEO_CACHE_FILE = "video_items_v1.json"

  fun hasAudioPermission(context: Context): Boolean {
    return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
      ContextCompat.checkSelfPermission(context, Manifest.permission.READ_MEDIA_AUDIO) ==
        PackageManager.PERMISSION_GRANTED
    } else {
      ContextCompat.checkSelfPermission(context, Manifest.permission.READ_EXTERNAL_STORAGE) ==
        PackageManager.PERMISSION_GRANTED
    }
  }

  fun getVideoAccessState(context: Context): VideoAccessState {
    return when {
      Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE -> {
        val full = ContextCompat.checkSelfPermission(
          context,
          Manifest.permission.READ_MEDIA_VIDEO,
        ) == PackageManager.PERMISSION_GRANTED
        if (full) {
          VideoAccessState.FULL
        } else {
          val partial = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED,
          ) == PackageManager.PERMISSION_GRANTED
          if (partial) VideoAccessState.PARTIAL else VideoAccessState.DENIED
        }
      }
      Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU -> {
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.READ_MEDIA_VIDEO) ==
          PackageManager.PERMISSION_GRANTED
        ) {
          VideoAccessState.FULL
        } else {
          VideoAccessState.DENIED
        }
      }
      else -> {
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.READ_EXTERNAL_STORAGE) ==
          PackageManager.PERMISSION_GRANTED
        ) {
          VideoAccessState.FULL
        } else {
          VideoAccessState.DENIED
        }
      }
    }
  }

  fun hasVideoPermission(context: Context): Boolean =
    getVideoAccessState(context) != VideoAccessState.DENIED

  fun canReadVideoUri(context: Context, uriString: String): Boolean {
    val access = getVideoAccessState(context)
    if (access == VideoAccessState.DENIED) return false
    val uri = runCatching { Uri.parse(uriString) }.getOrNull() ?: return false
    if (access == VideoAccessState.FULL) {
      return runCatching {
        context.contentResolver.query(
          uri,
          arrayOf(MediaStore.Video.Media._ID),
          null,
          null,
          null,
        )?.use { it.moveToFirst() } ?: false
      }.getOrDefault(false)
    }
    return runCatching {
      context.contentResolver.openAssetFileDescriptor(uri, "r")?.use { true } ?: false
    }.getOrDefault(false)
  }

  fun observeMediaChanges(context: Context): Flow<Unit> = callbackFlow {
    val resolver = context.applicationContext.contentResolver
    val handler = Handler(Looper.getMainLooper())
    val observer = object : ContentObserver(handler) {
      override fun onChange(selfChange: Boolean) {
        trySend(Unit)
      }
    }
    runCatching {
      resolver.registerContentObserver(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, true, observer)
      resolver.registerContentObserver(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, true, observer)
    }
    awaitClose {
      runCatching { resolver.unregisterContentObserver(observer) }
    }
  }

  fun observeVideoMediaChanges(context: Context): Flow<Unit> = callbackFlow {
    val resolver = context.applicationContext.contentResolver
    val handler = Handler(Looper.getMainLooper())
    val observer = object : ContentObserver(handler) {
      override fun onChange(selfChange: Boolean) {
        trySend(Unit)
      }
    }
    runCatching {
      resolver.registerContentObserver(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, true, observer)
    }
    awaitClose {
      runCatching { resolver.unregisterContentObserver(observer) }
    }
  }

  suspend fun loadCachedAudio(context: Context): List<AudioTrack> = withContext(Dispatchers.IO) {
    val file = File(File(context.filesDir, CACHE_DIR), AUDIO_CACHE_FILE)
    if (!file.exists()) return@withContext emptyList()
    runCatching {
      val arr = JSONArray(file.readText())
      List(arr.length()) { i ->
        val obj = arr.getJSONObject(i)
        AudioTrack(
          id = obj.optString("id", ""),
          uri = obj.optString("uri", ""),
          title = obj.optString("title", ""),
          artist = obj.optString("artist", ""),
          album = obj.optString("album", ""),
          albumId = obj.optString("albumId", ""),
          albumArtUri = obj.optString("albumArtUri", ""),
          durationMs = obj.optLong("durationMs", 0L),
          displayName = obj.optString("displayName", ""),
          path = obj.optString("path", "").ifBlank { null },
          dateAddedSec = obj.optLong("dateAddedSec", 0L),
          sizeBytes = obj.optLong("sizeBytes", 0L),
        )
      }.filter { it.id.isNotBlank() && it.uri.isNotBlank() }
    }.getOrDefault(emptyList())
  }

  suspend fun scanAudio(context: Context): List<AudioTrack> = withContext(Dispatchers.IO) {
    if (!hasAudioPermission(context)) return@withContext emptyList()
    val result = mutableListOf<AudioTrack>()
    val artDir = File(context.cacheDir, "album_art").apply { mkdirs() }
    val resolver = context.contentResolver

    val projection = arrayOf(
      MediaStore.Audio.Media._ID,
      MediaStore.Audio.Media.TITLE,
      MediaStore.Audio.Media.ARTIST,
      MediaStore.Audio.Media.ALBUM,
      MediaStore.Audio.Media.ALBUM_ID,
      MediaStore.Audio.Media.DURATION,
      MediaStore.Audio.Media.DISPLAY_NAME,
      MediaStore.Audio.Media.DATA,
      MediaStore.Audio.Media.DATE_ADDED,
      MediaStore.Audio.Media.SIZE,
      MediaStore.Audio.Media.IS_MUSIC,
    )
    val selection = "${MediaStore.Audio.Media.IS_MUSIC} != 0 OR ${MediaStore.Audio.Media.DURATION} >= 5000"
    val sortOrder = "${MediaStore.Audio.Media.DATE_ADDED} DESC"

    runCatching {
      resolver.query(
        MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,
        projection,
        selection,
        null,
        sortOrder
      )?.use { cursor ->
        val idCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media._ID)
        val titleCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.TITLE)
        val artistCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.ARTIST)
        val albumCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.ALBUM)
        val albumIdCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.ALBUM_ID)
        val durCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.DURATION)
        val dispCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.DISPLAY_NAME)
        val dataCol = cursor.getColumnIndex(MediaStore.Audio.Media.DATA)
        val dateCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.DATE_ADDED)
        val sizeCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.SIZE)

        while (cursor.moveToNext()) {
          val id = cursor.getLong(idCol)
          val duration = cursor.getLong(durCol).coerceAtLeast(0L)
          if (duration < 1000L) continue
          val contentUri = ContentUris.withAppendedId(
            MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,
            id
          )
          val albumId = cursor.getLong(albumIdCol)
          val path = if (dataCol >= 0) cursor.getString(dataCol) else null
          val cachedArtFile = File(artDir, "audio_art_$id.jpg")
          val artUriString = when {
            cachedArtFile.exists() && cachedArtFile.length() > 0L -> Uri.fromFile(cachedArtFile).toString()
            albumId > 0L -> ContentUris.withAppendedId(
              Uri.parse("content://media/external/audio/albumart"),
              albumId
            ).toString()
            else -> ""
          }

          result.add(
            AudioTrack(
              id = id.toString(),
              uri = contentUri.toString(),
              title = cursor.getString(titleCol).orEmpty(),
              artist = cursor.getString(artistCol).orEmpty(),
              album = cursor.getString(albumCol).orEmpty(),
              albumId = if (albumId > 0L) albumId.toString() else "",
              albumArtUri = artUriString,
              durationMs = duration,
              displayName = cursor.getString(dispCol).orEmpty(),
              path = path?.takeIf { it.isNotBlank() },
              dateAddedSec = cursor.getLong(dateCol).coerceAtLeast(0L),
              sizeBytes = cursor.getLong(sizeCol).coerceAtLeast(0L),
            )
          )
        }
      }
    }

    saveAudioCache(context, result)
    result
  }

  /**
   * Lazily extracts embedded album artwork for a track to `cacheDir/album_art/` so notifications
   * and player views always display crisp cover art even when MediaStore albumart URI is empty.
   */
  suspend fun resolveTrackArtworkFile(context: Context, track: AudioTrack): File? =
    withContext(Dispatchers.IO) {
      val artDir = File(context.cacheDir, "album_art").apply { mkdirs() }
      val cached = File(artDir, "audio_art_${track.id}.jpg")
      if (cached.exists() && cached.length() > 0L) return@withContext cached

      val uri = Uri.parse(track.uri)
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
        val thumbOk = runCatching {
          val bmp = context.contentResolver.loadThumbnail(uri, Size(512, 512), null)
          saveBitmapToFile(bmp, cached)
        }.getOrDefault(false)
        if (thumbOk) return@withContext cached
      }

      val mmr = MediaMetadataRetriever()
      val extracted = runCatching {
        if (!track.path.isNullOrBlank() && File(track.path).exists()) {
          mmr.setDataSource(track.path)
        } else {
          mmr.setDataSource(context, uri)
        }
        val pic = mmr.embeddedPicture
        if (pic != null && pic.isNotEmpty()) {
          cached.writeBytes(pic)
          true
        } else {
          false
        }
      }.getOrDefault(false)
      runCatching { mmr.release() }
      if (extracted && cached.exists()) cached else null
    }

  suspend fun loadCachedVideos(context: Context): List<VideoItem> = withContext(Dispatchers.IO) {
    val file = File(File(context.filesDir, CACHE_DIR), VIDEO_CACHE_FILE)
    if (!file.exists()) return@withContext emptyList()
    runCatching {
      val arr = JSONArray(file.readText())
      List(arr.length()) { i ->
        val obj = arr.getJSONObject(i)
        VideoItem(
          id = obj.optString("id", ""),
          uri = obj.optString("uri", ""),
          title = obj.optString("title", ""),
          displayName = obj.optString("displayName", ""),
          path = obj.optString("path", "").ifBlank { null },
          durationMs = obj.optLong("durationMs", 0L),
          sizeBytes = obj.optLong("sizeBytes", 0L),
          dateAddedSec = obj.optLong("dateAddedSec", 0L),
          width = obj.optInt("width", 0),
          height = obj.optInt("height", 0),
          mimeType = obj.optString("mimeType", ""),
          bucketName = obj.optString("bucketName", ""),
          thumbnailUri = obj.optString("thumbnailUri", ""),
          relativePath = obj.optString("relativePath", ""),
          volumeName = obj.optString("volumeName", ""),
          dateModifiedSec = obj.optLong("dateModifiedSec", 0L),
          generationAdded = obj.optLong("generationAdded", 0L),
          generationModified = obj.optLong("generationModified", 0L),
          contentSha256 = obj.optString("contentSha256", "").ifBlank { null },
          isAccessible = obj.optBoolean("isAccessible", true),
        )
      }.filter { it.id.isNotBlank() && it.uri.isNotBlank() }
    }.getOrDefault(emptyList())
  }

  suspend fun scanVideos(context: Context): List<VideoItem> {
    return scanVideosWithSync(
      context = context,
      savedVolumeStates = emptyMap(),
      existingVideos = emptyList(),
      forceFullReconcile = true,
    ).videos
  }

  suspend fun scanVideosWithSync(
    context: Context,
    savedVolumeStates: Map<String, VolumeSyncState>,
    existingVideos: List<VideoItem>,
    forceFullReconcile: Boolean = false,
  ): VideoSyncScanResult = withContext(Dispatchers.IO) {
    val accessState = getVideoAccessState(context)
    if (accessState == VideoAccessState.DENIED) {
      return@withContext VideoSyncScanResult(
        videos = emptyList(),
        connectedVolumes = emptySet(),
        fullReconciledVolumes = emptySet(),
        updatedVolumeStates = savedVolumeStates,
        versionChanged = false,
        accessState = accessState,
      )
    }

    val resolver = context.contentResolver
    val thumbDir = File(context.cacheDir, "video_thumbnails").apply { mkdirs() }
    val updatedVolumeStates = savedVolumeStates.toMutableMap()
    val existingByUri = existingVideos.associateBy { it.uri }
    val allResults = LinkedHashMap<String, VideoItem>()
    val connectedVolumes = LinkedHashSet<String>()
    val fullReconciledVolumes = LinkedHashSet<String>()
    var anyVersionChanged = false

    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
      val volumes = runCatching { MediaStore.getExternalVolumeNames(context) }
        .getOrDefault(setOf(MediaStore.VOLUME_EXTERNAL))
      connectedVolumes.addAll(volumes)

      for (vol in volumes) {
        val collectionUri = MediaStore.Video.Media.getContentUri(vol)
        val currentVersion = runCatching { MediaStore.getVersion(context, vol) }.getOrDefault("")
        val currentGen = runCatching { MediaStore.getGeneration(context, vol) }.getOrDefault(0L)
        val prevState = savedVolumeStates[vol]
        val versionStable = prevState != null &&
          prevState.version.isNotBlank() &&
          prevState.version == currentVersion

        if (prevState != null && prevState.version.isNotBlank() && prevState.version != currentVersion) {
          anyVersionChanged = true
        }

        val canUseIncremental = versionStable && prevState!!.lastGeneration > 0L && !forceFullReconcile
        if (canUseIncremental) {
          val deltaSelection =
            "${MediaStore.MediaColumns.GENERATION_ADDED} > ? OR ${MediaStore.MediaColumns.GENERATION_MODIFIED} > ?"
          val deltaArgs = arrayOf(
            prevState!!.lastGeneration.toString(),
            prevState.lastGeneration.toString(),
          )
          val deltaVideos = queryVideoCollection(
            context = context,
            resolver = resolver,
            collectionUri = collectionUri,
            volumeName = vol,
            thumbDir = thumbDir,
            selection = deltaSelection,
            selectionArgs = deltaArgs,
          ).orEmpty()
          val deltaByUri = deltaVideos.associateBy { it.uri }

          if (accessState == VideoAccessState.FULL) {
            val presentUris = queryPresentUris(resolver, collectionUri)
            if (presentUris != null) {
              fullReconciledVolumes.add(vol)
              for (uriStr in presentUris) {
                val item = deltaByUri[uriStr]
                  ?: existingByUri[uriStr]
                  ?: querySingleVideoByUri(context, resolver, Uri.parse(uriStr), vol, thumbDir)
                if (item != null) {
                  allResults[item.uri] = item
                }
              }
            }
          } else {
            // PARTIAL access: merge existing accessible items with incremental delta without reconciling deletion
            existingVideos.filter { it.volumeName.ifBlank { vol } == vol }.forEach {
              allResults[it.uri] = it
            }
            deltaVideos.forEach { allResults[it.uri] = it }
          }
        } else {
          val queried = queryVideoCollection(
            context = context,
            resolver = resolver,
            collectionUri = collectionUri,
            volumeName = vol,
            thumbDir = thumbDir,
            selection = null,
            selectionArgs = null,
          )
          if (queried != null) {
            queried.forEach { allResults[it.uri] = it }
            if (accessState == VideoAccessState.FULL) {
              fullReconciledVolumes.add(vol)
            }
          }
        }

        updatedVolumeStates[vol] = VolumeSyncState(
          version = currentVersion,
          lastGeneration = maxOf(currentGen, prevState?.lastGeneration ?: 0L),
        )
      }
    } else if (Build.VERSION.SDK_INT == Build.VERSION_CODES.Q) {
      val volumes = runCatching { MediaStore.getExternalVolumeNames(context) }
        .getOrDefault(setOf(MediaStore.VOLUME_EXTERNAL))
      connectedVolumes.addAll(volumes)

      for (vol in volumes) {
        val collectionUri = MediaStore.Video.Media.getContentUri(vol)
        val currentVersion = runCatching { MediaStore.getVersion(context, vol) }.getOrDefault("")
        val prevState = savedVolumeStates[vol]
        if (prevState != null && prevState.version.isNotBlank() && prevState.version != currentVersion) {
          anyVersionChanged = true
        }
        val queried = queryVideoCollection(
          context = context,
          resolver = resolver,
          collectionUri = collectionUri,
          volumeName = vol,
          thumbDir = thumbDir,
          selection = null,
          selectionArgs = null,
        )
        if (queried != null) {
          queried.forEach { allResults[it.uri] = it }
          if (accessState == VideoAccessState.FULL) {
            fullReconciledVolumes.add(vol)
          }
        }
        updatedVolumeStates[vol] = VolumeSyncState(version = currentVersion, lastGeneration = 0L)
      }
    } else {
      val vol = VideoIdentityEngine.DEFAULT_VOLUME
      connectedVolumes.add(vol)
      val currentVersion = runCatching { MediaStore.getVersion(context) }.getOrDefault("")
      val prevState = savedVolumeStates[vol]
      if (prevState != null && prevState.version.isNotBlank() && prevState.version != currentVersion) {
        anyVersionChanged = true
      }
      val queried = queryVideoCollection(
        context = context,
        resolver = resolver,
        collectionUri = MediaStore.Video.Media.EXTERNAL_CONTENT_URI,
        volumeName = vol,
        thumbDir = thumbDir,
        selection = null,
        selectionArgs = null,
      )
      if (queried != null) {
        queried.forEach { allResults[it.uri] = it }
        if (accessState == VideoAccessState.FULL) {
          fullReconciledVolumes.add(vol)
        }
      }
      updatedVolumeStates[vol] = VolumeSyncState(version = currentVersion, lastGeneration = 0L)
    }

    val list = allResults.values.toList()
    saveVideoCache(context, list)
    VideoSyncScanResult(
      videos = list,
      connectedVolumes = connectedVolumes,
      fullReconciledVolumes = fullReconciledVolumes,
      updatedVolumeStates = updatedVolumeStates,
      versionChanged = anyVersionChanged,
      accessState = accessState,
    )
  }

  private fun queryPresentUris(
    resolver: ContentResolver,
    collectionUri: Uri,
  ): List<String>? {
    return runCatching {
      val uris = ArrayList<String>()
      resolver.query(
        collectionUri,
        arrayOf(MediaStore.Video.Media._ID),
        null,
        null,
        null,
      )?.use { cursor ->
        val idCol = cursor.getColumnIndexOrThrow(MediaStore.Video.Media._ID)
        while (cursor.moveToNext()) {
          val id = cursor.getLong(idCol)
          uris.add(ContentUris.withAppendedId(collectionUri, id).toString())
        }
      } ?: return null
      uris
    }.getOrNull()
  }

  private fun querySingleVideoByUri(
    context: Context,
    resolver: ContentResolver,
    itemUri: Uri,
    volumeName: String,
    thumbDir: File,
  ): VideoItem? {
    return queryVideoCollection(
      context = context,
      resolver = resolver,
      collectionUri = itemUri,
      volumeName = volumeName,
      thumbDir = thumbDir,
      selection = null,
      selectionArgs = null,
    )?.firstOrNull()
  }

  private fun queryVideoCollection(
    context: Context,
    resolver: ContentResolver,
    collectionUri: Uri,
    volumeName: String,
    thumbDir: File,
    selection: String?,
    selectionArgs: Array<String>?,
  ): List<VideoItem>? {
    val projection = mutableListOf(
      MediaStore.Video.Media._ID,
      MediaStore.Video.Media.TITLE,
      MediaStore.Video.Media.DISPLAY_NAME,
      MediaStore.Video.Media.DATA,
      MediaStore.Video.Media.DURATION,
      MediaStore.Video.Media.SIZE,
      MediaStore.Video.Media.DATE_ADDED,
      MediaStore.Video.Media.DATE_MODIFIED,
      MediaStore.Video.Media.WIDTH,
      MediaStore.Video.Media.HEIGHT,
      MediaStore.Video.Media.MIME_TYPE,
    ).apply {
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
        add(MediaStore.Video.Media.BUCKET_DISPLAY_NAME)
        add(MediaStore.Video.Media.RELATIVE_PATH)
      }
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
        add(MediaStore.MediaColumns.GENERATION_ADDED)
        add(MediaStore.MediaColumns.GENERATION_MODIFIED)
      }
    }.toTypedArray()

    return runCatching {
      val result = mutableListOf<VideoItem>()
      resolver.query(
        collectionUri,
        projection,
        selection,
        selectionArgs,
        "${MediaStore.Video.Media.DATE_ADDED} DESC"
      )?.use { cursor ->
        val idCol = cursor.getColumnIndexOrThrow(MediaStore.Video.Media._ID)
        val titleCol = cursor.getColumnIndexOrThrow(MediaStore.Video.Media.TITLE)
        val dispCol = cursor.getColumnIndexOrThrow(MediaStore.Video.Media.DISPLAY_NAME)
        val dataCol = cursor.getColumnIndex(MediaStore.Video.Media.DATA)
        val durCol = cursor.getColumnIndexOrThrow(MediaStore.Video.Media.DURATION)
        val sizeCol = cursor.getColumnIndexOrThrow(MediaStore.Video.Media.SIZE)
        val dateCol = cursor.getColumnIndexOrThrow(MediaStore.Video.Media.DATE_ADDED)
        val dateModCol = cursor.getColumnIndex(MediaStore.Video.Media.DATE_MODIFIED)
        val widthCol = cursor.getColumnIndexOrThrow(MediaStore.Video.Media.WIDTH)
        val heightCol = cursor.getColumnIndexOrThrow(MediaStore.Video.Media.HEIGHT)
        val mimeCol = cursor.getColumnIndexOrThrow(MediaStore.Video.Media.MIME_TYPE)
        val bucketCol = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
          cursor.getColumnIndex(MediaStore.Video.Media.BUCKET_DISPLAY_NAME)
        } else -1
        val relPathCol = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
          cursor.getColumnIndex(MediaStore.Video.Media.RELATIVE_PATH)
        } else -1
        val genAddedCol = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
          cursor.getColumnIndex(MediaStore.MediaColumns.GENERATION_ADDED)
        } else -1
        val genModCol = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
          cursor.getColumnIndex(MediaStore.MediaColumns.GENERATION_MODIFIED)
        } else -1

        val baseCollectionUri = MediaStore.Video.Media.getContentUri(volumeName)
        while (cursor.moveToNext()) {
          val id = cursor.getLong(idCol)
          val duration = cursor.getLong(durCol).coerceAtLeast(0L)
          val contentUri = ContentUris.withAppendedId(baseCollectionUri, id)
          val thumbFile = File(thumbDir, "video_thumb_${volumeName}_$id.jpg")
          val thumbUri = if (thumbFile.exists() && thumbFile.length() > 0L) {
            Uri.fromFile(thumbFile).toString()
          } else {
            ensureVideoThumbnail(context, contentUri, thumbFile)
          }

          result.add(
            VideoItem(
              id = "${volumeName}:$id",
              uri = contentUri.toString(),
              title = cursor.getString(titleCol).orEmpty(),
              displayName = cursor.getString(dispCol).orEmpty(),
              path = if (dataCol >= 0) cursor.getString(dataCol)?.takeIf { it.isNotBlank() } else null,
              durationMs = duration,
              sizeBytes = cursor.getLong(sizeCol).coerceAtLeast(0L),
              dateAddedSec = cursor.getLong(dateCol).coerceAtLeast(0L),
              width = cursor.getInt(widthCol).coerceAtLeast(0),
              height = cursor.getInt(heightCol).coerceAtLeast(0),
              mimeType = cursor.getString(mimeCol).orEmpty(),
              bucketName = if (bucketCol >= 0) cursor.getString(bucketCol).orEmpty() else "",
              thumbnailUri = thumbUri,
              relativePath = if (relPathCol >= 0) cursor.getString(relPathCol).orEmpty() else "",
              volumeName = volumeName,
              dateModifiedSec = if (dateModCol >= 0) cursor.getLong(dateModCol).coerceAtLeast(0L) else 0L,
              generationAdded = if (genAddedCol >= 0) cursor.getLong(genAddedCol).coerceAtLeast(0L) else 0L,
              generationModified = if (genModCol >= 0) cursor.getLong(genModCol).coerceAtLeast(0L) else 0L,
            )
          )
        }
      } ?: return null
      result
    }.getOrNull()
  }

  private fun ensureVideoThumbnail(context: Context, videoUri: Uri, targetFile: File): String {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
      val ok = runCatching {
        val bmp = context.contentResolver.loadThumbnail(videoUri, Size(480, 270), null)
        saveBitmapToFile(bmp, targetFile)
      }.getOrDefault(false)
      if (ok) return Uri.fromFile(targetFile).toString()
    }
    val mmr = MediaMetadataRetriever()
    val ok = runCatching {
      mmr.setDataSource(context, videoUri)
      val frame = mmr.getFrameAtTime(1_000_000L, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
        ?: mmr.frameAtTime
      if (frame != null) saveBitmapToFile(frame, targetFile) else false
    }.getOrDefault(false)
    runCatching { mmr.release() }
    return if (ok) Uri.fromFile(targetFile).toString() else ""
  }

  private fun saveBitmapToFile(bmp: Bitmap, dest: File): Boolean {
    return runCatching {
      FileOutputStream(dest).use { out ->
        bmp.compress(Bitmap.CompressFormat.JPEG, 85, out)
      }
      dest.exists() && dest.length() > 0L
    }.getOrDefault(false)
  }

  private fun saveAudioCache(context: Context, tracks: List<AudioTrack>) {
    runCatching {
      val dir = File(context.filesDir, CACHE_DIR).apply { mkdirs() }
      val arr = JSONArray()
      tracks.forEach { t ->
        arr.put(JSONObject().apply {
          put("id", t.id)
          put("uri", t.uri)
          put("title", t.title)
          put("artist", t.artist)
          put("album", t.album)
          put("albumId", t.albumId)
          put("albumArtUri", t.albumArtUri)
          put("durationMs", t.durationMs)
          put("displayName", t.displayName)
          put("path", t.path ?: "")
          put("dateAddedSec", t.dateAddedSec)
          put("sizeBytes", t.sizeBytes)
        })
      }
      File(dir, AUDIO_CACHE_FILE).writeText(arr.toString())
    }
  }

  private fun saveVideoCache(context: Context, videos: List<VideoItem>) {
    runCatching {
      val dir = File(context.filesDir, CACHE_DIR).apply { mkdirs() }
      val arr = JSONArray()
      videos.forEach { v ->
        arr.put(JSONObject().apply {
          put("id", v.id)
          put("uri", v.uri)
          put("title", v.title)
          put("displayName", v.displayName)
          put("path", v.path ?: "")
          put("durationMs", v.durationMs)
          put("sizeBytes", v.sizeBytes)
          put("dateAddedSec", v.dateAddedSec)
          put("width", v.width)
          put("height", v.height)
          put("mimeType", v.mimeType)
          put("bucketName", v.bucketName)
          put("thumbnailUri", v.thumbnailUri)
          put("relativePath", v.relativePath)
          put("volumeName", v.volumeName)
          put("dateModifiedSec", v.dateModifiedSec)
          put("generationAdded", v.generationAdded)
          put("generationModified", v.generationModified)
          put("contentSha256", v.contentSha256 ?: "")
          put("isAccessible", v.isAccessible)
        })
      }
      File(dir, VIDEO_CACHE_FILE).writeText(arr.toString())
    }
  }
}
