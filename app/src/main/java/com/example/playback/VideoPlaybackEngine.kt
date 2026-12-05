package com.example.playback

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.session.MediaSession
import com.example.data.model.VideoItem
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File

data class VideoPlaybackSnapshot(
  val currentVideo: VideoItem? = null,
  val playing: Boolean = false,
  val positionMs: Long = 0L,
  val durationMs: Long = 0L,
  val bufferedPositionMs: Long = 0L,
  val speed: Float = 1.0f,
  val repeatOne: Boolean = false,
  val isEnded: Boolean = false,
  val isBuffering: Boolean = false,
  val errorMessage: String? = null,
)

/**
 * Dedicated Media3 ExoPlayer holder for video playback, coordinated with VideoPlaybackService
 * so video sessions integrate properly with MediaSession and background audio pausing without
 * asynchronous service-startup race conditions.
 */
object VideoPlaybackEngine {

  private val mainHandler = Handler(Looper.getMainLooper())

  @Volatile var player: ExoPlayer? = null
    private set
  @Volatile var mediaSession: MediaSession? = null
    private set

  private val _playerFlow = MutableStateFlow<ExoPlayer?>(null)
  val playerFlow: StateFlow<ExoPlayer?> = _playerFlow.asStateFlow()

  private var appContext: Context? = null
  private var currentVideoItem: VideoItem? = null
  private var currentSpeed = 1.0f
  private var repeatOne = false
  private var lastErrorMessage: String? = null
  private var triedFileFallback = false

  private val _state = MutableStateFlow(VideoPlaybackSnapshot())
  val state: StateFlow<VideoPlaybackSnapshot> = _state.asStateFlow()

  private val ticker = object : Runnable {
    override fun run() {
      emitState()
      if (player?.isPlaying == true) {
        mainHandler.postDelayed(this, 250L)
      }
    }
  }

  fun getOrCreatePlayer(context: Context): ExoPlayer {
    val ctx = context.applicationContext
    appContext = ctx
    player?.let { return it }

    val audioAttrs = AudioAttributes.Builder()
      .setUsage(C.USAGE_MEDIA)
      .setContentType(C.AUDIO_CONTENT_TYPE_MOVIE)
      .build()

    val created = ExoPlayer.Builder(ctx)
      .setAudioAttributes(audioAttrs, true)
      .setHandleAudioBecomingNoisy(true)
      .build()

    created.repeatMode = if (repeatOne) Player.REPEAT_MODE_ONE else Player.REPEAT_MODE_OFF
    created.setPlaybackSpeed(currentSpeed)

    created.addListener(object : Player.Listener {
      override fun onIsPlayingChanged(isPlaying: Boolean) {
        if (isPlaying) {
          MediaEngineHolder.pause()
          mainHandler.removeCallbacks(ticker)
          mainHandler.post(ticker)
        }
        emitState()
      }

      override fun onPlaybackStateChanged(playbackState: Int) {
        if (playbackState == Player.STATE_READY) {
          lastErrorMessage = null
        }
        emitState()
      }

      override fun onPlayerError(error: PlaybackException) {
        val video = currentVideoItem
        val fallbackPath = video?.path?.takeIf { it.isNotBlank() && File(it).exists() }
        if (!triedFileFallback && fallbackPath != null && video.uri.startsWith("content://")) {
          triedFileFallback = true
          lastErrorMessage = null
          val fileUri = Uri.fromFile(File(fallbackPath))
          val retryItem = MediaItem.Builder()
            .setMediaId(video.id)
            .setUri(fileUri)
            .setMediaMetadata(MediaMetadata.Builder().setTitle(video.displayTitle).build())
            .build()
          created.setMediaItem(retryItem)
          created.prepare()
          created.playWhenReady = true
          emitState()
          return
        }
        lastErrorMessage = error.localizedMessage ?: error.errorCodeName
        emitState()
      }
    })

    player = created
    _playerFlow.value = created
    emitState()
    return created
  }

  fun ensureServiceStarted(context: Context) {
    val ctx = context.applicationContext
    appContext = ctx
    if (mediaSession != null) return
    val intent = Intent(ctx, VideoPlaybackService::class.java)
    runCatching {
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
        ctx.startForegroundService(intent)
      } else {
        ctx.startService(intent)
      }
    }
  }

  fun attachSession(session: MediaSession) {
    mediaSession = session
  }

  fun detachSession() {
    mediaSession = null
  }

  fun openAndPlay(context: Context, video: VideoItem) {
    val ctx = context.applicationContext
    currentVideoItem = video
    lastErrorMessage = null
    triedFileFallback = false
    MediaEngineHolder.pause()

    val p = getOrCreatePlayer(ctx)
    val uri = when {
      video.uri.isNotBlank() -> Uri.parse(video.uri)
      !video.path.isNullOrBlank() && File(video.path).exists() -> {
        triedFileFallback = true
        Uri.fromFile(File(video.path))
      }
      else -> {
        lastErrorMessage = "Missing video URI"
        emitState()
        return
      }
    }

    val mediaItem = MediaItem.Builder()
      .setMediaId(video.id)
      .setUri(uri)
      .setMediaMetadata(MediaMetadata.Builder().setTitle(video.displayTitle).build())
      .build()

    p.setMediaItem(mediaItem)
    p.setPlaybackSpeed(currentSpeed)
    p.repeatMode = if (repeatOne) Player.REPEAT_MODE_ONE else Player.REPEAT_MODE_OFF
    p.prepare()
    p.playWhenReady = true
    emitState()
  }

  fun togglePlayPause() {
    val p = player ?: return
    if (p.isPlaying) {
      p.pause()
    } else {
      if (p.playbackState == Player.STATE_ENDED) p.seekTo(0L)
      if (p.playbackState == Player.STATE_IDLE) p.prepare()
      MediaEngineHolder.pause()
      p.play()
    }
    emitState()
  }

  fun pauseIfPlaying() {
    if (player?.isPlaying == true) {
      player?.pause()
      emitState()
    }
  }

  fun seekTo(positionMs: Long) {
    player?.seekTo(positionMs.coerceAtLeast(0L))
    emitState()
  }

  fun seekBy(deltaMs: Long) {
    val p = player ?: return
    val dur = p.duration.coerceAtLeast(0L)
    val target = (p.currentPosition + deltaMs).coerceIn(0L, if (dur > 0L) dur else Long.MAX_VALUE)
    p.seekTo(target)
    emitState()
  }

  fun setSpeed(speed: Float) {
    currentSpeed = speed.coerceIn(0.5f, 2.0f)
    player?.setPlaybackSpeed(currentSpeed)
    emitState()
  }

  fun toggleRepeatOne() {
    repeatOne = !repeatOne
    player?.repeatMode = if (repeatOne) Player.REPEAT_MODE_ONE else Player.REPEAT_MODE_OFF
    emitState()
  }

  fun stopAndReleaseSession(context: Context) {
    val ctx = context.applicationContext
    mainHandler.removeCallbacks(ticker)
    runCatching { ctx.stopService(Intent(ctx, VideoPlaybackService::class.java)) }
    runCatching { mediaSession?.release() }
    mediaSession = null
    runCatching {
      player?.stop()
      player?.clearMediaItems()
      player?.release()
    }
    player = null
    _playerFlow.value = null
    currentVideoItem = null
    lastErrorMessage = null
    triedFileFallback = false
    emitState()
  }

  fun emitState() {
    val p = player
    val rawDur = p?.duration ?: C.TIME_UNSET
    val duration = if (rawDur == C.TIME_UNSET || rawDur < 0L) {
      currentVideoItem?.durationMs ?: 0L
    } else {
      rawDur
    }
    _state.value = VideoPlaybackSnapshot(
      currentVideo = currentVideoItem,
      playing = p?.isPlaying ?: false,
      positionMs = (p?.currentPosition ?: 0L).coerceAtLeast(0L),
      durationMs = duration.coerceAtLeast(0L),
      bufferedPositionMs = (p?.bufferedPosition ?: 0L).coerceAtLeast(0L),
      speed = currentSpeed,
      repeatOne = repeatOne,
      isEnded = p?.playbackState == Player.STATE_ENDED,
      isBuffering = p?.playbackState == Player.STATE_BUFFERING,
      errorMessage = lastErrorMessage,
    )
  }
}
