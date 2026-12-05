package com.example.ui.viewmodel

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.lyrics.LyricsParser
import com.example.data.lyrics.LyricsRepository
import com.example.data.lyrics.LyricsSourceType
import com.example.data.model.AudioTrack
import com.example.data.model.EqualizerState
import com.example.data.model.LyricLine
import com.example.data.model.PlaybackSnapshot
import com.example.data.model.QueueSource
import com.example.data.model.TrackSortOrder
import com.example.data.model.VideoItem
import com.example.data.model.VisualizerFrame
import com.example.data.preferences.UserPreferencesRepository
import com.example.playback.MediaEngineHolder
import com.example.playback.QueueReorderResolver
import com.example.playback.VideoPlaybackEngine
import com.example.playback.VideoPlaybackSnapshot
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

data class LyricsUiState(
  val trackId: String? = null,
  val lines: List<LyricLine> = emptyList(),
  val sourceType: LyricsSourceType = LyricsSourceType.NONE,
  val isLoading: Boolean = false,
)

class SonvaPlayerViewModel(application: Application) : AndroidViewModel(application) {

  private val ctx = application.applicationContext
  private val prefs = UserPreferencesRepository.getInstance(ctx)

  val playbackState: StateFlow<PlaybackSnapshot> = MediaEngineHolder.playbackState
  val visualizerFrame: StateFlow<VisualizerFrame> = MediaEngineHolder.visualizerEngine.frame
  val visualizerNeedsMic: StateFlow<Boolean> = MediaEngineHolder.visualizerEngine.permissionRequired
  val videoState: StateFlow<VideoPlaybackSnapshot> = VideoPlaybackEngine.state

  val equalizerState: StateFlow<EqualizerState> = prefs.equalizerStateFlow
    .stateIn(viewModelScope, SharingStarted.Eagerly, EqualizerState())

  private val _lyricsState = MutableStateFlow(LyricsUiState())
  val lyricsState: StateFlow<LyricsUiState> = _lyricsState.asStateFlow()

  private var lastLoadedLyricsTrackId: String? = null

  init {
    viewModelScope.launch {
      playbackState.collect { snap ->
        val current = snap.currentTrack
        if (current != null && current.id != lastLoadedLyricsTrackId) {
          loadLyricsForTrack(current, allowOnline = false)
        }
      }
    }
  }

  val currentQueueSource: QueueSource
    get() = MediaEngineHolder.currentQueueSource

  fun playQueue(tracks: List<AudioTrack>, startIndex: Int) {
    playQueue(tracks, startIndex, QueueSource.UNKNOWN)
  }

  fun playQueue(tracks: List<AudioTrack>, startIndex: Int, source: QueueSource) {
    if (tracks.isEmpty()) return
    MediaEngineHolder.ensureServiceStarted(ctx)
    MediaEngineHolder.loadQueue(tracks, source, startIndex, 0L, autoPlay = true)
  }

  fun playAllFromLibrary(tracks: List<AudioTrack>, source: QueueSource) {
    if (tracks.isEmpty()) return
    MediaEngineHolder.ensureServiceStarted(ctx)
    MediaEngineHolder.playAllFromLibrary(tracks, source)
  }

  fun playAllFromLibrary(
    tracks: List<AudioTrack>,
    sortOrder: TrackSortOrder,
    query: String,
  ) {
    val source = QueueReorderResolver.resolveLibraryQueueSource(sortOrder = sortOrder, query = query)
    playAllFromLibrary(tracks = tracks, source = source)
  }

  fun playShuffled(tracks: List<AudioTrack>) {
    playShuffled(tracks, QueueSource.UNKNOWN)
  }

  fun playShuffled(tracks: List<AudioTrack>, source: QueueSource) {
    if (tracks.isEmpty()) return
    MediaEngineHolder.ensureServiceStarted(ctx)
    MediaEngineHolder.setShuffleMode(true)
    val startIdx = (tracks.indices).random()
    MediaEngineHolder.loadQueue(tracks, source, startIdx, 0L, autoPlay = true)
  }

  fun playNext(track: AudioTrack) {
    MediaEngineHolder.ensureServiceStarted(ctx)
    MediaEngineHolder.playNext(track)
  }

  fun syncLibraryTrackMove(
    movedTrackId: String,
    newLibraryOrderIds: List<String>,
    onResult: ((Boolean) -> Unit)? = null,
  ) {
    MediaEngineHolder.syncLibraryTrackMove(movedTrackId, newLibraryOrderIds, onResult)
  }

  fun togglePlayPause() = MediaEngineHolder.togglePlayPause()
  fun next() = MediaEngineHolder.next()
  fun previous() = MediaEngineHolder.previous()
  fun seekTo(posMs: Long) = MediaEngineHolder.seekTo(posMs)
  fun cycleRepeat() = MediaEngineHolder.cycleRepeatMode()
  fun toggleShuffle() = MediaEngineHolder.toggleShuffleMode()
  fun toggleFavoriteCurrent() = MediaEngineHolder.toggleFavoriteForCurrent()
  fun toggleFavoriteById(id: String) = MediaEngineHolder.toggleFavoriteById(id)

  fun jumpToQueueIndex(index: Int) {
    MediaEngineHolder.jumpToQueueIndex(index)
  }

  fun setVisualizerActive(active: Boolean) {
    MediaEngineHolder.setVisualizerActive(active)
  }

  fun updateEqualizer(transform: (EqualizerState) -> EqualizerState) {
    val updated = transform(equalizerState.value)
    MediaEngineHolder.applyEqualizerState(updated, persist = true)
  }

  fun selectEqPreset(presetName: String) {
    val current = equalizerState.value
    val bands = if (presetName == "Custom") {
      current.customBandsDb
    } else {
      EqualizerState.Presets[presetName] ?: EqualizerState.Presets["Flat"]!!
    }
    MediaEngineHolder.applyEqualizerState(
      current.copy(
        selectedPreset = presetName,
        bandsDb = bands,
      ),
      persist = true,
    )
  }

  fun updateEqBand(bandIndex: Int, db: Float) {
    if (bandIndex !in 0..9) return
    val current = equalizerState.value
    val updatedBands = current.bandsDb.toMutableList().also {
      it[bandIndex] = db.coerceIn(-12f, 12f)
    }
    MediaEngineHolder.applyEqualizerState(
      current.copy(
        selectedPreset = "Custom",
        hasCustomPreset = true,
        bandsDb = updatedBands,
        customBandsDb = updatedBands,
      ),
      persist = true,
    )
  }

  fun saveCurrentAsCustomPreset() {
    val current = equalizerState.value
    MediaEngineHolder.applyEqualizerState(
      current.copy(
        selectedPreset = "Custom",
        hasCustomPreset = true,
        customBandsDb = current.bandsDb,
      ),
      persist = true,
    )
  }

  fun resetEqualizer() {
    val reset = EqualizerState()
    MediaEngineHolder.applyEqualizerState(reset, persist = true)
  }

  fun loadLyricsForTrack(track: AudioTrack, allowOnline: Boolean) {
    lastLoadedLyricsTrackId = track.id
    viewModelScope.launch {
      _lyricsState.value = _lyricsState.value.copy(
        trackId = track.id,
        isLoading = true,
      )
      val res = LyricsRepository.loadLyrics(ctx, track, prefs, allowOnlineFallback = allowOnline)
      _lyricsState.value = LyricsUiState(
        trackId = track.id,
        lines = res.lines,
        sourceType = res.source,
        isLoading = false,
      )
    }
  }

  fun saveCustomLyrics(track: AudioTrack, rawText: String) {
    val parsed = LyricsParser.parseSmart(rawText)
    viewModelScope.launch {
      prefs.saveCustomLyrics(track.id, parsed)
      _lyricsState.value = LyricsUiState(
        trackId = track.id,
        lines = parsed,
        sourceType = LyricsSourceType.CUSTOM,
        isLoading = false,
      )
    }
  }

  fun clearCustomLyrics(track: AudioTrack) {
    viewModelScope.launch {
      prefs.clearCustomLyrics(track.id)
      loadLyricsForTrack(track, allowOnline = false)
    }
  }

  fun openVideo(video: VideoItem) = VideoPlaybackEngine.openAndPlay(ctx, video)
  fun toggleVideoPlayPause() = VideoPlaybackEngine.togglePlayPause()
  fun seekVideoTo(posMs: Long) = VideoPlaybackEngine.seekTo(posMs)
  fun seekVideoBy(deltaMs: Long) = VideoPlaybackEngine.seekBy(deltaMs)
  fun setVideoSpeed(speed: Float) = VideoPlaybackEngine.setSpeed(speed)
  fun toggleVideoRepeat() = VideoPlaybackEngine.toggleRepeatOne()
  fun stopVideoSession() = VideoPlaybackEngine.stopAndReleaseSession(ctx)
}
