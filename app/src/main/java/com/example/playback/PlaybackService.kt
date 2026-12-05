package com.example.playback

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Build
import android.os.Handler
import android.os.Looper
import androidx.core.app.NotificationCompat
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.DefaultAudioSink
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import androidx.media3.session.MediaStyleNotificationHelper
import com.example.MainActivity
import com.example.R
import com.example.data.media.MediaStoreRepository
import com.example.data.model.AudioTrack
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

class PlaybackService : MediaSessionService() {

  companion object {
    const val CHANNEL_ID = "media_playback_channel_v2"
    const val NOTIFICATION_ID = 1001
  }

  private lateinit var player: ExoPlayer
  private var mediaSession: MediaSession? = null
  private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
  private val handler = Handler(Looper.getMainLooper())

  private var cachedArtworkTrackId: String? = null
  private var cachedArtworkBitmap: Bitmap? = null

  private var tickCount = 0
  private val ticker = object : Runnable {
    override fun run() {
      MediaEngineHolder.emitPlaybackState()
      tickCount++
      if (tickCount % 4 == 0 && player.isPlaying) {
        MediaEngineHolder.persistPlaybackProgress()
      }
      handler.postDelayed(this, 500L)
    }
  }

  override fun onCreate() {
    super.onCreate()
    createNotificationChannel()

    val audioAttrs = AudioAttributes.Builder()
      .setUsage(C.USAGE_MEDIA)
      .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
      .build()

    player = createExoPlayerWithPcmTap(audioAttrs)

    val openAppIntent = PendingIntent.getActivity(
      this,
      10,
      Intent(this, MainActivity::class.java).apply {
        flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
      },
      PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )

    val session = MediaSession.Builder(this, player)
      .setId("sonva_audio_session")
      .setSessionActivity(openAppIntent)
      .build()
    mediaSession = session

    MediaEngineHolder.attach(
      context = this,
      exoPlayer = player,
      session = session,
      notificationUpdater = ::updateForegroundNotification,
      hasPcmTap = true,
      hasDirectDsp = false,
      usePegelOnly = true,
    )

    startForeground(NOTIFICATION_ID, buildNotification(MediaEngineHolder.currentTrackOrNull()))
    handler.post(ticker)
  }

  @androidx.annotation.OptIn(UnstableApi::class)
  private fun createExoPlayerWithPcmTap(audioAttrs: AudioAttributes): ExoPlayer {
    val renderersFactory = object : DefaultRenderersFactory(this) {
      override fun buildAudioSink(
        context: Context,
        enableFloatOutput: Boolean,
        enableAudioTrackPlaybackParams: Boolean,
      ): AudioSink {
        return DefaultAudioSink.Builder(context)
          .setEnableFloatOutput(enableFloatOutput)
          .setEnableAudioTrackPlaybackParams(enableAudioTrackPlaybackParams)
          .setAudioTrackProvider(MediaEngineHolder.diagnosticAudioTrackProvider)
          .setAudioProcessors(
            arrayOf(
              MediaEngineHolder.pcmTapProcessor,
              MediaEngineHolder.masterVolumeProcessor,
            )
          )
          .build()
      }
    }
    return ExoPlayer.Builder(this, renderersFactory)
      .setAudioAttributes(audioAttrs, true)
      .setHandleAudioBecomingNoisy(true)
      .build()
  }

  override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
    updateForegroundNotification()
    return super.onStartCommand(intent, flags, startId)
  }

  override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? = mediaSession

  override fun onTaskRemoved(rootIntent: Intent?) {
    MediaEngineHolder.persistPlaybackProgress()
    if (!player.isPlaying) {
      stopSelf()
    }
    super.onTaskRemoved(rootIntent)
  }

  override fun onDestroy() {
    handler.removeCallbacks(ticker)
    MediaEngineHolder.persistPlaybackProgress()
    MediaEngineHolder.releaseAudioEffects()
    mediaSession?.release()
    mediaSession = null
    player.release()
    serviceScope.cancel()
    super.onDestroy()
  }

  private fun updateForegroundNotification() {
    val track = MediaEngineHolder.currentTrackOrNull()
    if (track != null && track.id != cachedArtworkTrackId) {
      cachedArtworkTrackId = track.id
      cachedArtworkBitmap = null
      serviceScope.launch {
        val file = MediaStoreRepository.resolveTrackArtworkFile(this@PlaybackService, track)
        val bmp = file?.let { runCatching { BitmapFactory.decodeFile(it.absolutePath) }.getOrNull() }
        if (bmp != null && cachedArtworkTrackId == track.id) {
          cachedArtworkBitmap = bmp
          handler.post {
            val mgr = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            mgr.notify(NOTIFICATION_ID, buildNotification(MediaEngineHolder.currentTrackOrNull()))
          }
        }
      }
    }
    val notification = buildNotification(track)
    val mgr = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
    mgr.notify(NOTIFICATION_ID, notification)
  }

  private fun buildNotification(track: AudioTrack?): android.app.Notification {
    val snapshot = MediaEngineHolder.playbackState.value
    val isPlaying = snapshot.playing
    val isFav = snapshot.isFavorite

    val openAppIntent = PendingIntent.getActivity(
      this,
      0,
      Intent(this, MainActivity::class.java).apply {
        flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
      },
      PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )

    val prevPi = actionPendingIntent(MediaActionReceiver.ACTION_PREV, 1)
    val playPausePi = actionPendingIntent(MediaActionReceiver.ACTION_PLAY_PAUSE, 2)
    val nextPi = actionPendingIntent(MediaActionReceiver.ACTION_NEXT, 3)
    val favPi = actionPendingIntent(MediaActionReceiver.ACTION_FAVORITE, 4)
    val closePi = actionPendingIntent(MediaActionReceiver.ACTION_CLOSE, 5)

    val favIcon = if (isFav) android.R.drawable.btn_star_big_on else android.R.drawable.btn_star_big_off
    val playPauseIcon = if (isPlaying) {
      android.R.drawable.ic_media_pause
    } else {
      android.R.drawable.ic_media_play
    }

    val builder = NotificationCompat.Builder(this, CHANNEL_ID)
      .setSmallIcon(R.drawable.ic_notification)
      .setContentTitle(track?.displayTitle ?: getString(R.string.app_name))
      .setContentText(track?.displayArtist ?: "")
      .setSubText(track?.album?.takeIf { it.isNotBlank() })
      .setLargeIcon(cachedArtworkBitmap)
      .setContentIntent(openAppIntent)
      .setOngoing(isPlaying)
      .setOnlyAlertOnce(true)
      .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
      .addAction(android.R.drawable.ic_media_previous, "Previous", prevPi)
      .addAction(playPauseIcon, if (isPlaying) "Pause" else "Play", playPausePi)
      .addAction(android.R.drawable.ic_media_next, "Next", nextPi)
      .addAction(favIcon, "Favorite", favPi)
      .addAction(android.R.drawable.ic_menu_close_clear_cancel, "Close", closePi)

    applyMediaStyle(builder)
    return builder.build()
  }

  @androidx.annotation.OptIn(UnstableApi::class)
  private fun applyMediaStyle(builder: NotificationCompat.Builder) {
    val session = mediaSession ?: return
    val mediaStyle = MediaStyleNotificationHelper.MediaStyle(session)
      .setShowActionsInCompactView(0, 1, 2)
    builder.setStyle(mediaStyle)
  }

  private fun actionPendingIntent(action: String, requestCode: Int): PendingIntent {
    val intent = Intent(this, MediaActionReceiver::class.java).apply {
      this.action = action
    }
    return PendingIntent.getBroadcast(
      this,
      requestCode,
      intent,
      PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )
  }

  private fun createNotificationChannel() {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
      val channel = NotificationChannel(
        CHANNEL_ID,
        "Sonva Media Playback",
        NotificationManager.IMPORTANCE_LOW,
      ).apply {
        description = "Controls for Sonva background audio playback"
        setShowBadge(false)
      }
      val mgr = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
      mgr.createNotificationChannel(channel)
    }
  }
}
