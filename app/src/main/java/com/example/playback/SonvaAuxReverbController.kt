package com.example.playback

import android.media.audiofx.PresetReverb
import android.os.Handler
import android.os.Looper
import android.util.Log
import androidx.annotation.OptIn
import androidx.media3.common.AuxEffectInfo
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import com.example.playback.pegel.ReverbRoom
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

private const val AUX_REVERB_TAG = "SonvaAuxReverb"

/**
 * Production default auxiliary send level applied to ExoPlayer (`0.40f` = 40%).
 * Kept internal and fixed without exposing a user-facing Send Level slider.
 */
const val DEFAULT_AUX_REVERB_SEND_LEVEL = 0.40f

sealed interface AuxReverbStatus {
  data object Off : AuxReverbStatus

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

interface AuxReverbEffectHandle {
  val id: Int
  val hasControl: Boolean
  var enabled: Boolean
  var preset: Short
  fun setControlLostListener(listener: (() -> Unit)?)
  fun release()
}

interface AuxReverbEffectFactory {
  fun createOnSessionZero(): AuxReverbEffectHandle
}

/**
 * Abstraction over ExoPlayer's auxiliary effect send (`setAuxEffectInfo` / `clearAuxEffectInfo`)
 * so lifecycle transitions can be tested deterministically on the JVM.
 */
interface AuxReverbPlayerSink {
  fun setAuxEffectInfo(effectId: Int, sendLevel: Float)
  fun clearAuxEffectInfo()
}

class AndroidPresetReverbFactory(
  private val priority: Int = Int.MAX_VALUE,
) : AuxReverbEffectFactory {
  override fun createOnSessionZero(): AuxReverbEffectHandle {
    val reverb = PresetReverb(priority, 0)
    return object : AuxReverbEffectHandle {
      override val id: Int
        get() = reverb.id

      override val hasControl: Boolean
        get() = runCatching { reverb.hasControl() }.getOrDefault(false)

      override var enabled: Boolean
        get() = runCatching { reverb.enabled }.getOrDefault(false)
        set(value) {
          reverb.enabled = value
        }

      override var preset: Short
        get() = runCatching { reverb.preset }.getOrDefault(PresetReverb.PRESET_NONE)
        set(value) {
          reverb.preset = value
        }

      override fun setControlLostListener(listener: (() -> Unit)?) {
        runCatching {
          if (listener == null) {
            reverb.setControlStatusListener(null)
          } else {
            reverb.setControlStatusListener { _, controlGranted ->
              if (!controlGranted) listener.invoke()
            }
          }
        }
      }

      override fun release() {
        runCatching { reverb.setControlStatusListener(null) }
        runCatching { reverb.enabled = false }
        runCatching { reverb.release() }
      }
    }
  }
}

@OptIn(UnstableApi::class)
class ExoPlayerAuxReverbSink(
  private val exoPlayer: ExoPlayer,
) : AuxReverbPlayerSink {

  private fun runOnPlayerLooper(block: () -> Unit) {
    val looper = exoPlayer.applicationLooper
    if (Looper.myLooper() == looper) {
      block()
    } else {
      Handler(looper).post(block)
    }
  }

  override fun setAuxEffectInfo(effectId: Int, sendLevel: Float) {
    val coercedSend = sendLevel.coerceIn(0f, 1f)
    runOnPlayerLooper {
      exoPlayer.setAuxEffectInfo(AuxEffectInfo(effectId, coercedSend))
    }
  }

  override fun clearAuxEffectInfo() {
    runOnPlayerLooper {
      exoPlayer.clearAuxEffectInfo()
    }
  }
}

/**
 * External auxiliary [PresetReverb] controller for SONVA:
 * 1. Creates `PresetReverb` on global auxiliary Session 0 (as required by Android AudioFlinger for aux effects).
 * 2. Maps all 7 Pegel [ReverbRoom] presets without touching `com.example.playback.pegel.*`.
 * 3. Routes SONVA's [ExoPlayer] output into that effect via `setAuxEffectInfo(AuxEffectInfo(effectId, 0.40f))`
 *    without affecting other apps on the device.
 */
class SonvaAuxReverbController(
  private val effectFactory: AuxReverbEffectFactory = AndroidPresetReverbFactory(),
  sendLevel: Float = DEFAULT_AUX_REVERB_SEND_LEVEL,
  private val logger: (String) -> Unit = { msg -> runCatching { Log.i(AUX_REVERB_TAG, msg) } },
) {
  private val fixedSendLevel: Float = sendLevel.coerceIn(0f, 1f)

  private val _status = MutableStateFlow<AuxReverbStatus>(AuxReverbStatus.Off)
  val status: StateFlow<AuxReverbStatus> = _status.asStateFlow()

  private var playerSink: AuxReverbPlayerSink? = null
  private var activeHandle: AuxReverbEffectHandle? = null

  private var room: ReverbRoom = ReverbRoom.NONE
  private var masterEnabled: Boolean = false
  private var isPlaying: Boolean = false
  private var audioSessionId: Int = 0
  private var lastAppliedRoom: ReverbRoom? = null
  private var attachedSessionId: Int = 0

  @Synchronized
  fun attachPlayer(sink: AuxReverbPlayerSink, audioSessionId: Int, isPlaying: Boolean) {
    this.playerSink = sink
    this.audioSessionId = audioSessionId.coerceAtLeast(0)
    this.isPlaying = isPlaying
    this.attachedSessionId = 0
    reconcileLocked(forceReattachAux = true)
  }

  @OptIn(UnstableApi::class)
  @Synchronized
  fun attachExoPlayer(exoPlayer: ExoPlayer) {
    attachPlayer(
      sink = ExoPlayerAuxReverbSink(exoPlayer),
      audioSessionId = exoPlayer.audioSessionId,
      isPlaying = exoPlayer.isPlaying,
    )
  }

  @Synchronized
  fun updateConfig(
    room: ReverbRoom,
    masterEnabled: Boolean,
    isPlaying: Boolean,
    audioSessionId: Int,
  ) {
    val sessionChanged = audioSessionId.coerceAtLeast(0) != this.audioSessionId
    this.room = room
    this.masterEnabled = masterEnabled
    this.isPlaying = isPlaying
    this.audioSessionId = audioSessionId.coerceAtLeast(0)
    reconcileLocked(forceReattachAux = sessionChanged)
  }

  @Synchronized
  fun onAudioSessionIdChanged(audioSessionId: Int) {
    val cleanSession = audioSessionId.coerceAtLeast(0)
    if (cleanSession == this.audioSessionId) return
    this.audioSessionId = cleanSession
    reconcileLocked(forceReattachAux = true)
  }

  @Synchronized
  fun onPlayingChanged(isPlaying: Boolean) {
    if (isPlaying == this.isPlaying) return
    this.isPlaying = isPlaying
    reconcileLocked(forceReattachAux = isPlaying)
  }

  @Synchronized
  fun release() {
    runCatching { playerSink?.clearAuxEffectInfo() }
    releaseHandleLocked()
    playerSink = null
    attachedSessionId = 0
    _status.value = AuxReverbStatus.Off
  }

  private fun reconcileLocked(forceReattachAux: Boolean) {
    if (!masterEnabled || room == ReverbRoom.NONE) {
      stopSendingWhileInactiveLocked()
      releaseHandleLocked()
      _status.value = AuxReverbStatus.Off
      return
    }

    val sink = playerSink
    if (sink == null || !isPlaying || audioSessionId <= 0) {
      stopSendingWhileInactiveLocked()
      _status.value = AuxReverbStatus.WaitingForAudioTrack(room)
      return
    }

    val handle = activeHandle ?: run {
      val created = try {
        effectFactory.createOnSessionZero()
      } catch (t: Throwable) {
        val reason = t.message?.takeIf { it.isNotBlank() } ?: t::class.java.simpleName
        logger("PresetReverb creation failed on session 0: $reason")
        _status.value = AuxReverbStatus.CreationFailed(room, reason)
        return
      }
      created.setControlLostListener { onAsyncControlLost(created) }
      activeHandle = created
      lastAppliedRoom = null
      created
    }

    if (!handle.hasControl) {
      val reason = "AudioEffect control not granted"
      logger("PresetReverb(#${handle.id}) lost or lacks control: $reason")
      stopSendingWhileInactiveLocked()
      releaseHandleLocked()
      _status.value = AuxReverbStatus.UnavailableOnDevice(room, reason)
      return
    }

    val applyError = runCatching {
      val targetPreset = presetOf(room)
      if (lastAppliedRoom != room) {
        handle.preset = targetPreset
        lastAppliedRoom = room
      }
      if (!handle.enabled) {
        handle.enabled = true
      }
    }.exceptionOrNull()

    if (applyError != null) {
      val reason = applyError.message?.takeIf { it.isNotBlank() } ?: applyError::class.java.simpleName
      logger("PresetReverb(#${handle.id}) parameter/enable failed: $reason")
      stopSendingWhileInactiveLocked()
      releaseHandleLocked()
      _status.value = AuxReverbStatus.UnavailableOnDevice(room, reason)
      return
    }

    val needsAttach = forceReattachAux ||
      attachedSessionId != audioSessionId ||
      _status.value !is AuxReverbStatus.ActiveAttached

    if (needsAttach) {
      val attachError = runCatching {
        sink.setAuxEffectInfo(handle.id, fixedSendLevel)
      }.exceptionOrNull()

      if (attachError != null) {
        val reason = attachError.message?.takeIf { it.isNotBlank() } ?: attachError::class.java.simpleName
        logger("setAuxEffectInfo(${handle.id}, $fixedSendLevel) failed: $reason")
        _status.value = AuxReverbStatus.AttachFailed(room, reason)
        return
      }
      attachedSessionId = audioSessionId
    }

    _status.value = AuxReverbStatus.ActiveAttached(
      room = room,
      effectId = handle.id,
      sendLevel = fixedSendLevel,
    )
  }

  @Synchronized
  private fun onAsyncControlLost(lostHandle: AuxReverbEffectHandle) {
    if (lostHandle !== activeHandle) return
    val currentRoom = room
    logger("PresetReverb(#${lostHandle.id}) reported async control lost")
    stopSendingWhileInactiveLocked()
    releaseHandleLocked()
    if (masterEnabled && currentRoom != ReverbRoom.NONE) {
      _status.value = AuxReverbStatus.UnavailableOnDevice(
        room = currentRoom,
        reason = "Control lost to another audio effect",
      )
    }
  }

  private fun stopSendingWhileInactiveLocked() {
    runCatching { playerSink?.clearAuxEffectInfo() }
    attachedSessionId = 0
    runCatching {
      activeHandle?.let { h ->
        if (h.enabled) h.enabled = false
      }
    }
  }

  private fun releaseHandleLocked() {
    val handle = activeHandle
    activeHandle = null
    lastAppliedRoom = null
    if (handle != null) {
      runCatching { handle.release() }
    }
  }

  companion object {
    fun presetOf(room: ReverbRoom): Short = when (room) {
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
