package com.example.playback

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.net.Uri
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.example.MainActivity
import com.example.R
import com.example.data.media.MediaStoreRepository
import com.example.data.model.AudioTrack
import com.example.data.model.NotificationToneOption
import com.example.data.preferences.UserPreferencesRepository
import kotlinx.coroutines.flow.first
import java.util.concurrent.TimeUnit

object NewAudioNotificationHelper {

  private const val PREFS_NAME = "sonva_audio_baseline_v1"
  private const val KEY_KNOWN_TRACKS = "known_audio_tracks_v1"
  private const val KEY_BASELINE_READY = "audio_library_baseline_ready_v1"
  private const val SUMMARY_NOTIFICATION_ID = 4100

  private fun rawResForTone(toneKey: String): Int = when (NotificationToneOption.fromKey(toneKey)) {
    NotificationToneOption.TONE_ONE -> R.raw.sonva_energy_aura_0
    NotificationToneOption.TONE_TWO -> R.raw.sonva_energy_aura_1
    NotificationToneOption.TONE_THREE -> R.raw.sonva_energy_aura_2
  }

  private fun channelIdForTone(toneKey: String): String = when (NotificationToneOption.fromKey(toneKey)) {
    NotificationToneOption.TONE_ONE -> "sonva_new_audio_aura_0"
    NotificationToneOption.TONE_TWO -> "sonva_new_audio_aura_1"
    NotificationToneOption.TONE_THREE -> "sonva_new_audio_aura_2"
  }

  suspend fun syncAndNotifyIfNeeded(context: Context, tracks: List<AudioTrack>) {
    val prefsRepo = UserPreferencesRepository.getInstance(context)
    val settings = prefsRepo.notificationSettingsFlow.first()
    val sp = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    val currentKeys = tracks.map { trackKey(it) }.toSet()
    val baselineReady = sp.getBoolean(KEY_BASELINE_READY, false)
    val knownKeys = sp.getStringSet(KEY_KNOWN_TRACKS, emptySet()) ?: emptySet()

    if (!baselineReady) {
      sp.edit()
        .putBoolean(KEY_BASELINE_READY, true)
        .putStringSet(KEY_KNOWN_TRACKS, currentKeys)
        .apply()
      return
    }

    val newTracks = tracks.filter { !knownKeys.contains(trackKey(it)) }
    sp.edit().putStringSet(KEY_KNOWN_TRACKS, currentKeys).apply()

    if (newTracks.isEmpty() || !settings.enabled || !hasPostNotificationPermission(context)) {
      return
    }

    showNotification(context, newTracks, settings.soundEnabled, settings.toneKey)
  }

  fun previewTone(context: Context, toneKey: String): MediaPlayer? {
    return runCatching {
      MediaPlayer.create(context, rawResForTone(toneKey))?.apply {
        setOnCompletionListener { runCatching { release() } }
        start()
      }
    }.getOrNull()
  }

  private fun showNotification(
    context: Context,
    newTracks: List<AudioTrack>,
    soundEnabled: Boolean,
    toneKey: String,
  ) {
    val mgr = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
    val channelId = if (soundEnabled) channelIdForTone(toneKey) else "sonva_new_audio_silent"

    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
      val ch = NotificationChannel(
        channelId,
        "Sonva New Music Alerts",
        NotificationManager.IMPORTANCE_DEFAULT,
      ).apply {
        if (soundEnabled) {
          val uri = Uri.parse("android.resource://${context.packageName}/${rawResForTone(toneKey)}")
          setSound(
            uri,
            AudioAttributes.Builder()
              .setUsage(AudioAttributes.USAGE_NOTIFICATION)
              .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
              .build(),
          )
        } else {
          setSound(null, null)
        }
      }
      mgr.createNotificationChannel(ch)
    }

    val openIntent = PendingIntent.getActivity(
      context,
      4100,
      Intent(context, MainActivity::class.java).apply {
        flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
      },
      PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )

    val first = newTracks.first()
    val title = if (newTracks.size == 1) first.displayTitle else "${newTracks.size} New Tracks Added"
    val body = if (newTracks.size == 1) first.displayArtist else "${first.displayTitle} & more"

    val notification = NotificationCompat.Builder(context, channelId)
      .setSmallIcon(R.drawable.ic_notification)
      .setContentTitle(title)
      .setContentText(body)
      .setAutoCancel(true)
      .setContentIntent(openIntent)
      .build()

    mgr.notify(SUMMARY_NOTIFICATION_ID, notification)
  }

  private fun trackKey(track: AudioTrack): String = "${track.id}:${track.sizeBytes}"

  private fun hasPostNotificationPermission(context: Context): Boolean {
    return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
      ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) ==
        PackageManager.PERMISSION_GRANTED
    } else true
  }
}

class NewAudioMonitorWorker(
  appContext: Context,
  params: WorkerParameters,
) : CoroutineWorker(appContext, params) {

  override suspend fun doWork(): Result {
    val repo = UserPreferencesRepository.getInstance(applicationContext)
    val settings = repo.notificationSettingsFlow.first()
    if (!settings.enabled || !MediaStoreRepository.hasAudioPermission(applicationContext)) {
      return Result.success()
    }
    val tracks = MediaStoreRepository.scanAudio(applicationContext)
    NewAudioNotificationHelper.syncAndNotifyIfNeeded(applicationContext, tracks)
    return Result.success()
  }
}

object NewAudioMonitorScheduler {

  private const val WORK_NAME = "sonva_new_audio_monitor_work"

  fun syncSchedule(context: Context, enabled: Boolean) {
    val wm = WorkManager.getInstance(context.applicationContext)
    if (!enabled) {
      wm.cancelUniqueWork(WORK_NAME)
      return
    }
    val request = PeriodicWorkRequestBuilder<NewAudioMonitorWorker>(15, TimeUnit.MINUTES)
      .build()
    wm.enqueueUniquePeriodicWork(
      WORK_NAME,
      ExistingPeriodicWorkPolicy.UPDATE,
      request,
    )
  }
}
