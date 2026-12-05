package com.example.playback

import android.media.audiofx.PresetReverb
import android.os.Handler
import android.os.Looper
import android.util.Log
import androidx.annotation.OptIn
import androidx.media3.common.AuxEffectInfo
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import com.example.playback.pegel.GLOBAL_SESSION
import com.example.playback.pegel.ReverbRoom
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

private const val AUX_REVERB_TAG = "SonvaAuxReverb"

/**
 * Default percentage (`40%`) and corresponding Float send level (`0.40f`) applied to ExoPlayer's
 * auxiliary reverb send unless customized by the user.
 */
const val DEFAULT_AUX_REVERB_SEND_PERCENT = 40
const val DEFAULT_AUX_REVERB_SEND_LEVEL = 0.40f

/**
 * Explicit runtime state for SONVA's auxiliary [PresetReverb] attached to [ExoPlayer].
 * Never assumes success from `SoundState` or `ChainStatus` alone.
 */
sealed interface AuxReverbStatus {
  data object Off : AuxReverbStatus

  data class ZeroSendMuted(
    val room: ReverbRoom,
  ) : AuxReverbStatus

  data class WaitingForAudioTrack(
    val room: ReverbRoom,
  ) : AuxReverbStatus

  data class ActiveAttached(
    val room: ReverbRoom,
    val effectId: Int,
    val sendLevel: Float,
  ) : AuxReverbStatus

  data class UnavailableOnDevice(
    val room: ReverbRoom,
    val reason: String,
  ) : AuxReverbStatus

  data class CreationFailed(
    val room: ReverbRoom,
    val reason: String,
  ) : AuxReverbStatus

  data class AttachFailed(
    val room: ReverbRoom,
    val reason: String,
  ) : AuxReverbStatus
}

/**
 * Abstraction over Android's [PresetReverb] created on Audio Session `0` (`GLOBAL_SESSION`),
 * enabling deterministic unit tests without mocking final platform constructors.
 */
interface AuxReverbEffectHandle {
  val id: Int
  var preset: Short
  var enabled: Boolean
  fun hasControl(): Boolean
  fun setControlLostListener(listener: () -> Unit)
  fun release()
}

interface AuxReverbEffectFactory {
  fun createOnSessionZero(): AuxReverbEffectHandle
}

/**
 * Abstraction over ExoPlayer's auxiliary effect send (`setAuxEffectInfo` / `clearAuxEffectInfo`),
 * ensuring all player mutations run on the player's application looper.
 */
interface AuxReverbPlayerSink {
  fun applyAuxEffectInfo(effectId: Int, sendLevel: Float)
  fun clearAuxEffectInfo()
}

class AndroidPresetReverbFactory(
  private val priority: Int = 0,
) : AuxReverbEffectFactory {
  override fun createOnSessionZero(): AuxReverbEffectHandle {
    val nativeReverb = PresetReverb(priority, GLOBAL_SESSION)
    return object : AuxReverbEffectHandle {
      override val id: Int
        get() = nativeReverb.id

      override var preset: Short
        get() = nativeReverb.preset
        set(value) {
          nativeReverb.preset = value
        }

      override var enabled: Boolean
        get() = nativeReverb.enabled
        set(value) {
          nativeReverb.enabled = value
        }

      override fun hasControl(): Boolean = nativeReverb.hasControl()

      override fun setControlLostListener(listener: () -> Unit) {
        nativeReverb.setControlStatusListener { _, controlGranted ->
          if (!controlGranted) listener()
        }
      }

      override fun release() {
        nativeReverb.release()
      }
    }
  }
}

@OptIn(UnstableApi::class)
class ExoPlayerAuxReverbSink(
  private val exoPlayer: ExoPlayer,
  private val isStillValid: () -> Boolean = { true },
  private val diagLogger: (String) -> Unit = ::safeDiagLog,
) : AuxReverbPlayerSink {
  private val playerHandler = Handler(exoPlayer.applicationLooper)

  override fun applyAuxEffectInfo(effectId: Int, sendLevel: Float) {
    val coercedSend = sendLevel.coerceIn(0f, 1f)
    runOnPlayerLooper {
      diagLogger(
        "EXO_SET_AUX_EFFECT_INFO effectId=$effectId sendLevel=$coercedSend " +
          "playerSessionId=${exoPlayer.audioSessionId} isPlaying=${exoPlayer.isPlaying} " +
          "playbackState=${exoPlayer.playbackState} thread=${Thread.currentThread().name}"
      )
      exoPlayer.setAuxEffectInfo(AuxEffectInfo(effectId, coercedSend))
    }
  }

  override fun clearAuxEffectInfo() {
    runOnPlayerLooper {
      diagLogger(
        "EXO_CLEAR_AUX_EFFECT_INFO playerSessionId=${exoPlayer.audioSessionId} " +
          "isPlaying=${exoPlayer.isPlaying} playbackState=${exoPlayer.playbackState} " +
          "thread=${Thread.currentThread().name}"
      )
      exoPlayer.clearAuxEffectInfo()
    }
  }

  private fun runOnPlayerLooper(block: () -> Unit) {
    val looper = exoPlayer.applicationLooper
    if (Looper.myLooper() == looper) {
      if (isStillValid()) block()
    } else {
      playerHandler.post {
        if (isStillValid()) block()
      }
    }
  }
}

/**
 * Dedicated SONVA auxiliary [PresetReverb] controller.
 *
 * Android treats [PresetReverb] as an Auxiliary AudioEffect:
 * 1. Create a single [PresetReverb] instance on Audio Session `0` (`GLOBAL_SESSION`).
 * 2. Read its platform effect ID via `getId()`.
 * 3. Route ONLY SONVA's [ExoPlayer] audio into that effect via `setAuxEffectInfo(AuxEffectInfo(effectId, sendLevel))`.
 *
 * This isolates reverb exclusively to SONVA's `AudioTrack` without affecting other apps, and
 * keeps Pegel's `PRIVATE_FIRST` `DynamicsProcessing`/`Virtualizer` session strategy untouched.
 */
class SonvaAuxReverbController(
  private val effectFactory: AuxReverbEffectFactory = AndroidPresetReverbFactory(),
  initialSendLevelPercent: Int = DEFAULT_AUX_REVERB_SEND_PERCENT,
  private val logger: (String) -> Unit = { msg -> Log.i(AUX_REVERB_TAG, msg) },
  private val diagLogger: (String) -> Unit = ::safeDiagLog,
) {
  private val lock = Any()
  private val _status = MutableStateFlow<AuxReverbStatus>(AuxReverbStatus.Off)
  val status: StateFlow<AuxReverbStatus> = _status.asStateFlow()

  private var playerSink: AuxReverbPlayerSink? = null
  private var activeHandle: AuxReverbEffectHandle? = null
  private var activeEffectId: Int = 0
  private var lastAppliedRoom: ReverbRoom? = null

  private var desiredRoom: ReverbRoom = ReverbRoom.NONE
  private var masterEnabled: Boolean = false
  private var isPlaying: Boolean = false
  private var audioSessionId: Int = 0
  private var sendLevelPercent: Int = initialSendLevelPercent.coerceIn(0, 100)

  fun currentSendLevelPercent(): Int = synchronized(lock) { sendLevelPercent }

  fun attachPlayer(sink: AuxReverbPlayerSink, audioSessionId: Int, isPlaying: Boolean) {
    synchronized(lock) {
      this.playerSink = sink
      this.audioSessionId = audioSessionId.coerceAtLeast(0)
      this.isPlaying = isPlaying
      reconcileLocked(forceReattachAux = true)
    }
  }

  @OptIn(UnstableApi::class)
  fun attachExoPlayer(exoPlayer: ExoPlayer) {
    attachPlayer(
      sink = ExoPlayerAuxReverbSink(
        exoPlayer = exoPlayer,
        isStillValid = { synchronized(lock) { playerSink != null } },
        diagLogger = diagLogger,
      ),
      audioSessionId = exoPlayer.audioSessionId,
      isPlaying = exoPlayer.isPlaying,
    )
  }

  fun setSendLevelPercent(percent: Int) {
    val clean = percent.coerceIn(0, 100)
    synchronized(lock) {
      if (this.sendLevelPercent == clean) return
      this.sendLevelPercent = clean
      reconcileLocked(forceReattachAux = true)
    }
  }

  fun updateConfig(
    room: ReverbRoom,
    masterEnabled: Boolean,
    isPlaying: Boolean = this.isPlaying,
    audioSessionId: Int = this.audioSessionId,
    sendLevelPercent: Int = this.sendLevelPercent,
  ) {
    val cleanPercent = sendLevelPercent.coerceIn(0, 100)
    synchronized(lock) {
      val sendChanged = this.sendLevelPercent != cleanPercent
      this.desiredRoom = room
      this.masterEnabled = masterEnabled
      this.isPlaying = isPlaying
      this.audioSessionId = audioSessionId.coerceAtLeast(0)
      this.sendLevelPercent = cleanPercent
      reconcileLocked(forceReattachAux = sendChanged)
    }
  }

  fun onAudioSessionIdChanged(newSessionId: Int) {
    synchronized(lock) {
      val clean = newSessionId.coerceAtLeast(0)
      val changed = clean != this.audioSessionId
      this.audioSessionId = clean
      // Whenever ExoPlayer binds/rebuilds its AudioTrack (new audioSessionId > 0), re-apply AuxEffectInfo.
      reconcileLocked(forceReattachAux = changed || clean > 0)
    }
  }

  fun onPlayingChanged(playing: Boolean) {
    synchronized(lock) {
      if (this.isPlaying == playing) return
      this.isPlaying = playing
      reconcileLocked(forceReattachAux = playing)
    }
  }

  fun release() {
    synchronized(lock) {
      desiredRoom = ReverbRoom.NONE
      masterEnabled = false
      isPlaying = false
      audioSessionId = 0
      detachAndReleaseEffectLocked()
      playerSink = null
      _status.value = AuxReverbStatus.Off
      logger("Auxiliary reverb released and detached")
    }
  }

  private fun reconcileLocked(forceReattachAux: Boolean) {
    val room = desiredRoom
    if (!masterEnabled || room == ReverbRoom.NONE) {
      detachAndReleaseEffectLocked()
      _status.value = AuxReverbStatus.Off
      return
    }

    val sink = playerSink
    if (sendLevelPercent <= 0) {
      if (sink != null) {
        stopSendingWhileInactiveLocked(sink)
      }
      _status.value = AuxReverbStatus.ZeroSendMuted(room)
      logger("Auxiliary reverb muted at 0% send level (room=$room preserved)")
      return
    }

    if (sink == null) {
      detachAndReleaseEffectLocked()
      _status.value = AuxReverbStatus.WaitingForAudioTrack(room)
      return
    }

    // Pause / Idle / AudioTrack not yet ready: stop sending audio (0f / clear) cleanly.
    if (!isPlaying || audioSessionId <= 0) {
      stopSendingWhileInactiveLocked(sink)
      _status.value = AuxReverbStatus.WaitingForAudioTrack(room)
      return
    }

    // Ensure a single active PresetReverb instance on AudioSession 0.
    var handle = activeHandle
    if (handle == null) {
      val created = try {
        effectFactory.createOnSessionZero()
      } catch (t: Throwable) {
        val reason = t.message ?: t::class.java.simpleName
        logger("PresetReverb creation failed on session 0: $reason")
        runCatching { sink.clearAuxEffectInfo() }
        _status.value = AuxReverbStatus.CreationFailed(room, reason)
        return
      }

      val id = runCatching { created.id }.getOrDefault(0)
      if (id <= 0) {
        runCatching { created.release() }
        runCatching { sink.clearAuxEffectInfo() }
        val reason = "Invalid PresetReverb effectId=$id"
        logger(reason)
        _status.value = AuxReverbStatus.CreationFailed(room, reason)
        return
      }

      created.setControlLostListener {
        onAsyncControlLost(created)
      }
      handle = created
      activeHandle = created
      activeEffectId = id
      lastAppliedRoom = null
      logger("Created auxiliary PresetReverb on session 0 with effectId=$id")
      diagLogger(
        "PRESET_REVERB_CREATED effectId=$id sessionId=$GLOBAL_SESSION " +
          "playerSessionId=$audioSessionId room=$room " +
          "hasControl=${runCatching { created.hasControl() }.getOrNull()} " +
          "enabled=${runCatching { created.enabled }.getOrNull()} " +
          "timestampMs=${System.currentTimeMillis()} thread=${Thread.currentThread().name}"
      )
    }

    // Apply preset only when changed, enable effect, verify control, and bind AuxEffectInfo.
    val presetCode = presetCodeOf(room)
    try {
      val wrotePreset = lastAppliedRoom != room
      if (wrotePreset) {
        handle.preset = presetCode
        lastAppliedRoom = room
      }
      if (!handle.enabled) {
        handle.enabled = true
      }
      val hasCtrl = handle.hasControl()
      val isEnabledAfterSet = handle.enabled
      val readBackPreset = runCatching { handle.preset }.getOrNull()
      diagLogger(
        "PRESET_REVERB_STATE effectId=$activeEffectId sessionId=$GLOBAL_SESSION " +
          "playerSessionId=$audioSessionId room=$room wrotePreset=$wrotePreset " +
          "expectedPreset=$presetCode readBackPreset=$readBackPreset " +
          "presetMatches=${readBackPreset == presetCode} hasControl=$hasCtrl " +
          "enabled=$isEnabledAfterSet sendLevelPercent=$sendLevelPercent " +
          "thread=${Thread.currentThread().name}"
      )
      if (!hasCtrl) {
        runCatching { handle.enabled = false }
        runCatching { sink.clearAuxEffectInfo() }
        val reason = "PresetReverb control not granted (effectId=$activeEffectId)"
        logger(reason)
        _status.value = AuxReverbStatus.UnavailableOnDevice(room, reason)
        return
      }
      if (!isEnabledAfterSet) {
        runCatching { sink.clearAuxEffectInfo() }
        val reason = "PresetReverb failed to enable (effectId=$activeEffectId)"
        logger(reason)
        _status.value = AuxReverbStatus.UnavailableOnDevice(room, reason)
        return
      }
      val sendFloat = percentToSendLevel(sendLevelPercent)
      val previousStatus = _status.value
      val sendChanged = (previousStatus as? AuxReverbStatus.ActiveAttached)?.sendLevel != sendFloat
      if (forceReattachAux || previousStatus !is AuxReverbStatus.ActiveAttached || sendChanged) {
        sink.applyAuxEffectInfo(activeEffectId, sendFloat)
      }
      _status.value = AuxReverbStatus.ActiveAttached(
        room = room,
        effectId = activeEffectId,
        sendLevel = sendFloat,
      )
      logger(
        "Auxiliary PresetReverb ACTIVE (room=$room, effectId=$activeEffectId, " +
          "sendLevel=$sendFloat, playerAudioSessionId=$audioSessionId)"
      )
    } catch (t: Throwable) {
      val reason = t.message ?: t::class.java.simpleName
      logger("PresetReverb attach/apply failed (effectId=$activeEffectId): $reason")
      detachAndReleaseEffectLocked()
      _status.value = AuxReverbStatus.AttachFailed(room, reason)
    }
  }

  private fun onAsyncControlLost(lostHandle: AuxReverbEffectHandle) {
    synchronized(lock) {
      if (activeHandle !== lostHandle) return
      val room = desiredRoom
      logger("Auxiliary PresetReverb lost control (effectId=$activeEffectId)")
      diagLogger(
        "PRESET_REVERB_CONTROL_LOST effectId=$activeEffectId sessionId=$GLOBAL_SESSION " +
          "room=$room playerSessionId=$audioSessionId timestampMs=${System.currentTimeMillis()} " +
          "thread=${Thread.currentThread().name}"
      )
      detachAndReleaseEffectLocked()
      if (masterEnabled && room != ReverbRoom.NONE) {
        _status.value = AuxReverbStatus.UnavailableOnDevice(
          room = room,
          reason = "AudioEffect control lost to another app or system policy",
        )
      }
    }
  }

  private fun stopSendingWhileInactiveLocked(sink: AuxReverbPlayerSink) {
    val handle = activeHandle
    if (handle != null && activeEffectId > 0) {
      diagLogger(
        "PRESET_REVERB_STOP_SENDING effectId=$activeEffectId sessionId=$GLOBAL_SESSION " +
          "playerSessionId=$audioSessionId room=$desiredRoom sendLevelPercent=$sendLevelPercent " +
          "isPlaying=$isPlaying hasControl=${runCatching { handle.hasControl() }.getOrNull()} " +
          "enabledBefore=${runCatching { handle.enabled }.getOrNull()} " +
          "thread=${Thread.currentThread().name}"
      )
      runCatching { sink.applyAuxEffectInfo(activeEffectId, 0f) }
      runCatching { if (handle.enabled) handle.enabled = false }
    } else {
      runCatching { sink.clearAuxEffectInfo() }
    }
  }

  private fun detachAndReleaseEffectLocked() {
    runCatching { playerSink?.clearAuxEffectInfo() }
    activeHandle?.let { handle ->
      diagLogger(
        "PRESET_REVERB_RELEASING effectId=$activeEffectId sessionId=$GLOBAL_SESSION " +
          "lastRoom=$lastAppliedRoom desiredRoom=$desiredRoom playerSessionId=$audioSessionId " +
          "hasControl=${runCatching { handle.hasControl() }.getOrNull()} " +
          "enabledBefore=${runCatching { handle.enabled }.getOrNull()} " +
          "timestampMs=${System.currentTimeMillis()} thread=${Thread.currentThread().name}"
      )
      runCatching { handle.enabled = false }
      runCatching { handle.release() }
    }
    activeHandle = null
    activeEffectId = 0
    lastAppliedRoom = null
  }

  companion object {
    fun percentToSendLevel(percent: Int): Float =
      percent.coerceIn(0, 100) / 100f

    fun presetCodeOf(room: ReverbRoom): Short = when (room) {
      ReverbRoom.NONE -> PresetReverb.PRESET_NONE
      ReverbRoom.SMALL_ROOM -> PresetReverb.PRESET_SMALLROOM
      ReverbRoom.MEDIUM_ROOM -> PresetReverb.PRESET_MEDIUMROOM
      ReverbRoom.LARGE_ROOM -> PresetReverb.PRESET_LARGEROOM
      ReverbRoom.MEDIUM_HALL -> PresetReverb.PRESET_MEDIUMHALL
      ReverbRoom.LARGE_HALL -> PresetReverb.PRESET_LARGEHALL
      ReverbRoom.PLATE -> PresetReverb.PRESET_PLATE
    }
  }
}
