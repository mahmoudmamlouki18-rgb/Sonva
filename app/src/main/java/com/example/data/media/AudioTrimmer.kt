package com.example.data.media

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import android.media.MediaPlayer
import android.media.RingtoneManager
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.provider.Settings
import com.example.data.model.AudioTrack
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.nio.ByteBuffer
import kotlin.math.max

enum class AudioTrimActionMode {
  SAVE,
  RINGTONE,
  NOTIFICATION,
  ALARM,
}

sealed interface AudioTrimResult {
  data class Success(
    val savedUri: String,
    val displayPath: String,
    val assignedAsSystemTone: Boolean,
    val requiresWriteSettingsPermission: Boolean = false,
  ) : AudioTrimResult

  data class Error(val message: String) : AudioTrimResult
}

object AudioTrimmer {

  private var previewPlayer: MediaPlayer? = null
  private var previewJob: Job? = null

  fun startPreview(
    context: Context,
    track: AudioTrack,
    startMs: Long,
    endMs: Long,
    scope: CoroutineScope,
    onProgressMs: (Long) -> Unit,
    onCompleted: () -> Unit,
  ) {
    stopPreview()
    val safeStart = startMs.coerceAtLeast(0L)
    val safeEnd = max(safeStart + 400L, endMs)
    val player = MediaPlayer()
    runCatching {
      val path = track.path
      if (!path.isNullOrBlank() && File(path).exists()) {
        player.setDataSource(path)
      } else {
        player.setDataSource(context, Uri.parse(track.uri))
      }
      player.prepare()
      player.seekTo(safeStart.toInt())
      player.start()
      previewPlayer = player
      previewJob = scope.launch(Dispatchers.Main) {
        while (isActive && previewPlayer === player) {
          val pos = runCatching {
            if (player.isPlaying) player.currentPosition.toLong() else -1L
          }.getOrDefault(-1L)
          if (pos < 0L || pos >= safeEnd) {
            stopPreview()
            onCompleted()
            break
          }
          onProgressMs(pos)
          delay(50L)
        }
      }
    }.onFailure {
      runCatching { player.release() }
      previewPlayer = null
      onCompleted()
    }
  }

  fun stopPreview() {
    previewJob?.cancel()
    previewJob = null
    runCatching {
      previewPlayer?.let {
        if (it.isPlaying) it.stop()
        it.release()
      }
    }
    previewPlayer = null
  }

  suspend fun trimAndSave(
    context: Context,
    track: AudioTrack,
    startMs: Long,
    endMs: Long,
    clipTitle: String,
    mode: AudioTrimActionMode,
  ): AudioTrimResult = withContext(Dispatchers.IO) {
    val safeStart = startMs.coerceAtLeast(0L)
    val safeEnd = endMs.coerceAtLeast(safeStart + 500L)
    val sanitizedTitle = clipTitle
      .trim()
      .replace(Regex("[\\\\/:*?\"<>|]"), "_")
      .ifEmpty { "${track.displayTitle}_clip" }
      .take(64)

    val tempDir = File(context.cacheDir, "sonva_trim_tmp").apply { mkdirs() }
    val tempOut = File(tempDir, "${sanitizedTitle}_${System.currentTimeMillis()}.m4a")

    val trimmedOk = trimToM4a(context, track, safeStart, safeEnd, tempOut)
    if (!trimmedOk || !tempOut.exists() || tempOut.length() == 0L) {
      tempOut.delete()
      return@withContext AudioTrimResult.Error("Failed to encode trimmed audio clip.")
    }

    return@withContext try {
      val insertedUri = publishClipToMediaStore(context, tempOut, sanitizedTitle, safeEnd - safeStart, mode)
      tempOut.delete()

      if (insertedUri == null) {
        AudioTrimResult.Error("Could not save trimmed clip to MediaStore.")
      } else if (mode == AudioTrimActionMode.SAVE) {
        AudioTrimResult.Success(
          savedUri = insertedUri.toString(),
          displayPath = "Music/Sonva/Clips/$sanitizedTitle.m4a",
          assignedAsSystemTone = false,
        )
      } else {
        val canWrite = Settings.System.canWrite(context)
        if (!canWrite) {
          AudioTrimResult.Success(
            savedUri = insertedUri.toString(),
            displayPath = "Music/Sonva/Clips/$sanitizedTitle.m4a",
            assignedAsSystemTone = false,
            requiresWriteSettingsPermission = true,
          )
        } else {
          val ringtoneType = when (mode) {
            AudioTrimActionMode.RINGTONE -> RingtoneManager.TYPE_RINGTONE
            AudioTrimActionMode.NOTIFICATION -> RingtoneManager.TYPE_NOTIFICATION
            AudioTrimActionMode.ALARM -> RingtoneManager.TYPE_ALARM
            AudioTrimActionMode.SAVE -> RingtoneManager.TYPE_RINGTONE
          }
          RingtoneManager.setActualDefaultRingtoneUri(context, ringtoneType, insertedUri)
          AudioTrimResult.Success(
            savedUri = insertedUri.toString(),
            displayPath = "Music/Sonva/Clips/$sanitizedTitle.m4a",
            assignedAsSystemTone = true,
          )
        }
      }
    } catch (t: Throwable) {
      tempOut.delete()
      AudioTrimResult.Error(t.message ?: "Unexpected error trimming audio.")
    }
  }

  fun buildWriteSettingsIntent(context: Context): Intent {
    return Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS).apply {
      data = Uri.parse("package:${context.packageName}")
      addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
  }

  private fun trimToM4a(
    context: Context,
    track: AudioTrack,
    startMs: Long,
    endMs: Long,
    destFile: File,
  ): Boolean {
    // First attempt fast lossless muxing if source stream is AAC/MP4-compatible.
    if (tryDirectMuxTrim(context, track, startMs, endMs, destFile)) {
      return true
    }
    destFile.delete()
    // Fallback for MP3/WAV/OGG/FLAC: decode PCM -> encode AAC -> write M4A container.
    return transcodeTrimToAacM4a(context, track, startMs, endMs, destFile)
  }

  private fun tryDirectMuxTrim(
    context: Context,
    track: AudioTrack,
    startMs: Long,
    endMs: Long,
    destFile: File,
  ): Boolean {
    val extractor = MediaExtractor()
    var muxer: MediaMuxer? = null
    return try {
      setExtractorSource(context, extractor, track)
      var audioIdx = -1
      var format: MediaFormat? = null
      for (i in 0 until extractor.trackCount) {
        val f = extractor.getTrackFormat(i)
        val mime = f.getString(MediaFormat.KEY_MIME).orEmpty()
        if (mime == MediaFormat.MIMETYPE_AUDIO_AAC) {
          audioIdx = i
          format = f
          break
        }
      }
      if (audioIdx < 0 || format == null) return false

      extractor.selectTrack(audioIdx)
      val startUs = startMs * 1000L
      val endUs = endMs * 1000L
      extractor.seekTo(startUs, MediaExtractor.SEEK_TO_CLOSEST_SYNC)

      muxer = MediaMuxer(destFile.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
      val outTrack = muxer.addTrack(format)
      muxer.start()

      val buffer = ByteBuffer.allocate(256 * 1024)
      val info = MediaCodec.BufferInfo()
      var firstPtsUs = -1L

      while (true) {
        val sampleSize = extractor.readSampleData(buffer, 0)
        if (sampleSize < 0) break
        val sampleTimeUs = extractor.sampleTime
        if (sampleTimeUs > endUs) break
        if (sampleTimeUs >= startUs - 50_000L) {
          if (firstPtsUs < 0L) firstPtsUs = sampleTimeUs
          info.offset = 0
          info.size = sampleSize
          info.presentationTimeUs = (sampleTimeUs - firstPtsUs).coerceAtLeast(0L)
          info.flags = extractor.sampleFlags
          muxer.writeSampleData(outTrack, buffer, info)
        }
        extractor.advance()
      }
      muxer.stop()
      destFile.exists() && destFile.length() > 0L
    } catch (_: Throwable) {
      false
    } finally {
      runCatching { muxer?.release() }
      runCatching { extractor.release() }
    }
  }

  private fun transcodeTrimToAacM4a(
    context: Context,
    track: AudioTrack,
    startMs: Long,
    endMs: Long,
    destFile: File,
  ): Boolean {
    val extractor = MediaExtractor()
    var decoder: MediaCodec? = null
    var encoder: MediaCodec? = null
    var muxer: MediaMuxer? = null

    return try {
      setExtractorSource(context, extractor, track)
      var audioIdx = -1
      var inFormat: MediaFormat? = null
      for (i in 0 until extractor.trackCount) {
        val f = extractor.getTrackFormat(i)
        val mime = f.getString(MediaFormat.KEY_MIME).orEmpty()
        if (mime.startsWith("audio/")) {
          audioIdx = i
          inFormat = f
          break
        }
      }
      if (audioIdx < 0 || inFormat == null) return false

      val inMime = inFormat.getString(MediaFormat.KEY_MIME).orEmpty()
      val sampleRate = if (inFormat.containsKey(MediaFormat.KEY_SAMPLE_RATE)) {
        inFormat.getInteger(MediaFormat.KEY_SAMPLE_RATE)
      } else 44100
      val channels = if (inFormat.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) {
        inFormat.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
      } else 2

      extractor.selectTrack(audioIdx)
      val startUs = startMs * 1000L
      val endUs = endMs * 1000L
      extractor.seekTo(startUs, MediaExtractor.SEEK_TO_CLOSEST_SYNC)

      decoder = MediaCodec.createDecoderByType(inMime).apply {
        configure(inFormat, null, null, 0)
        start()
      }

      val outFormat = MediaFormat.createAudioFormat(
        MediaFormat.MIMETYPE_AUDIO_AAC,
        sampleRate,
        channels
      ).apply {
        setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
        setInteger(MediaFormat.KEY_BIT_RATE, 192_000)
        setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 64 * 1024)
      }

      encoder = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC).apply {
        configure(outFormat, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
        start()
      }

      muxer = MediaMuxer(destFile.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
      var muxerTrackIndex = -1
      var muxerStarted = false

      val decInfo = MediaCodec.BufferInfo()
      val encInfo = MediaCodec.BufferInfo()
      var extractorDone = false
      var decoderDone = false
      var encoderDone = false
      var totalPcmSamplesEncoded = 0L

      while (!encoderDone) {
        if (!extractorDone) {
          val inIdx = decoder.dequeueInputBuffer(5_000L)
          if (inIdx >= 0) {
            val buf = decoder.getInputBuffer(inIdx)!!
            val sampleSize = extractor.readSampleData(buf, 0)
            val sampleTime = extractor.sampleTime
            if (sampleSize < 0 || sampleTime > endUs) {
              decoder.queueInputBuffer(inIdx, 0, 0, 0L, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
              extractorDone = true
            } else {
              decoder.queueInputBuffer(inIdx, 0, sampleSize, sampleTime, 0)
              extractor.advance()
            }
          }
        }

        if (!decoderDone) {
          val outIdx = decoder.dequeueOutputBuffer(decInfo, 5_000L)
          if (outIdx >= 0) {
            val decodedBuf = decoder.getOutputBuffer(outIdx)
            val isEos = (decInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0
            if (decodedBuf != null && decInfo.size > 0 && decInfo.presentationTimeUs >= startUs) {
              decodedBuf.position(decInfo.offset)
              decodedBuf.limit(decInfo.offset + decInfo.size)
              var remaining = decodedBuf.remaining()
              while (remaining > 0) {
                val encInIdx = encoder.dequeueInputBuffer(10_000L)
                if (encInIdx >= 0) {
                  val encInBuf = encoder.getInputBuffer(encInIdx)!!
                  encInBuf.clear()
                  val toCopy = minOf(remaining, encInBuf.capacity())
                  val slice = decodedBuf.slice()
                  slice.limit(toCopy)
                  encInBuf.put(slice)
                  decodedBuf.position(decodedBuf.position() + toCopy)
                  remaining -= toCopy

                  val ptsUs = (totalPcmSamplesEncoded * 1_000_000L) / (sampleRate * channels * 2L)
                  totalPcmSamplesEncoded += toCopy
                  encoder.queueInputBuffer(encInIdx, 0, toCopy, ptsUs, 0)
                }
              }
            }
            decoder.releaseOutputBuffer(outIdx, false)
            if (isEos) {
              decoderDone = true
              val encInIdx = encoder.dequeueInputBuffer(10_000L)
              if (encInIdx >= 0) {
                val ptsUs = (totalPcmSamplesEncoded * 1_000_000L) / (sampleRate * channels * 2L)
                encoder.queueInputBuffer(encInIdx, 0, 0, ptsUs, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
              }
            }
          }
        }

        val encOutIdx = encoder.dequeueOutputBuffer(encInfo, 5_000L)
        when {
          encOutIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
            if (!muxerStarted) {
              muxerTrackIndex = muxer.addTrack(encoder.outputFormat)
              muxer.start()
              muxerStarted = true
            }
          }
          encOutIdx >= 0 -> {
            val encodedBuf = encoder.getOutputBuffer(encOutIdx)
            if (encodedBuf != null && (encInfo.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0 && encInfo.size > 0 && muxerStarted) {
              encodedBuf.position(encInfo.offset)
              encodedBuf.limit(encInfo.offset + encInfo.size)
              muxer.writeSampleData(muxerTrackIndex, encodedBuf, encInfo)
            }
            encoder.releaseOutputBuffer(encOutIdx, false)
            if ((encInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
              encoderDone = true
            }
          }
        }
      }

      if (muxerStarted) muxer.stop()
      destFile.exists() && destFile.length() > 0L
    } catch (_: Throwable) {
      false
    } finally {
      runCatching { encoder?.stop() }
      runCatching { encoder?.release() }
      runCatching { decoder?.stop() }
      runCatching { decoder?.release() }
      runCatching { muxer?.release() }
      runCatching { extractor.release() }
    }
  }

  private fun setExtractorSource(context: Context, extractor: MediaExtractor, track: AudioTrack) {
    val path = track.path
    if (!path.isNullOrBlank() && File(path).exists()) {
      extractor.setDataSource(path)
    } else {
      extractor.setDataSource(context, Uri.parse(track.uri), null)
    }
  }

  private fun publishClipToMediaStore(
    context: Context,
    sourceFile: File,
    title: String,
    durationMs: Long,
    mode: AudioTrimActionMode,
  ): Uri? {
    val resolver = context.contentResolver
    val fileName = "${title}_${System.currentTimeMillis()}.m4a"
    val values = ContentValues().apply {
      put(MediaStore.Audio.Media.DISPLAY_NAME, fileName)
      put(MediaStore.Audio.Media.TITLE, title)
      put(MediaStore.Audio.Media.MIME_TYPE, "audio/mp4")
      put(MediaStore.Audio.Media.DURATION, durationMs.coerceAtLeast(500L))
      put(MediaStore.Audio.Media.IS_MUSIC, mode == AudioTrimActionMode.SAVE)
      put(MediaStore.Audio.Media.IS_RINGTONE, mode == AudioTrimActionMode.RINGTONE)
      put(MediaStore.Audio.Media.IS_NOTIFICATION, mode == AudioTrimActionMode.NOTIFICATION)
      put(MediaStore.Audio.Media.IS_ALARM, mode == AudioTrimActionMode.ALARM)
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
        val subDir = when (mode) {
          AudioTrimActionMode.SAVE -> "${Environment.DIRECTORY_MUSIC}/Sonva/Clips"
          AudioTrimActionMode.RINGTONE -> "${Environment.DIRECTORY_RINGTONES}/Sonva"
          AudioTrimActionMode.NOTIFICATION -> "${Environment.DIRECTORY_NOTIFICATIONS}/Sonva"
          AudioTrimActionMode.ALARM -> "${Environment.DIRECTORY_ALARMS}/Sonva"
        }
        put(MediaStore.Audio.Media.RELATIVE_PATH, subDir)
        put(MediaStore.Audio.Media.IS_PENDING, 1)
      } else {
        val baseDir = when (mode) {
          AudioTrimActionMode.SAVE -> Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MUSIC)
          AudioTrimActionMode.RINGTONE -> Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_RINGTONES)
          AudioTrimActionMode.NOTIFICATION -> Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_NOTIFICATIONS)
          AudioTrimActionMode.ALARM -> Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_ALARMS)
        }
        val dir = File(baseDir, "Sonva/Clips").apply { mkdirs() }
        val legacyDest = File(dir, fileName)
        sourceFile.copyTo(legacyDest, overwrite = true)
        put(MediaStore.Audio.Media.DATA, legacyDest.absolutePath)
      }
    }

    val collection = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
      MediaStore.Audio.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
    } else {
      MediaStore.Audio.Media.EXTERNAL_CONTENT_URI
    }

    val uri = resolver.insert(collection, values) ?: return null
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
      resolver.openOutputStream(uri)?.use { out ->
        sourceFile.inputStream().use { input -> input.copyTo(out) }
      }
      val done = ContentValues().apply { put(MediaStore.Audio.Media.IS_PENDING, 0) }
      resolver.update(uri, done, null, null)
    }
    return uri
  }
}
