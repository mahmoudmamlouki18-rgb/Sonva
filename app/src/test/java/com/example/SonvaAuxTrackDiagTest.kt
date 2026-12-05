package com.example

import android.media.AudioTrack
import android.media.audiofx.PresetReverb
import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.audio.DefaultAudioSink
import com.example.data.pegel.PegelSessionPolicy
import com.example.playback.AuxReverbEffectFactory
import com.example.playback.AuxReverbEffectHandle
import com.example.playback.AuxReverbPlayerSink
import com.example.playback.AuxReverbStatus
import com.example.playback.AuxTrackDiagRecorder
import com.example.playback.DiagnosticAudioTrack
import com.example.playback.MediaEngineHolder
import com.example.playback.PegelAudioCoordinator
import com.example.playback.PegelSessionStrategy
import com.example.playback.SonvaAuxReverbController
import com.example.playback.SonvaDiagnosticAudioTrackProvider
import com.example.playback.SonvaMasterVolumeAudioProcessor
import com.example.playback.SonvaPcmTapProcessor
import com.example.playback.interpretAudioTrackReturnCode
import com.example.playback.pegel.ChainPlan
import com.example.playback.pegel.ChainStatus
import com.example.playback.pegel.EffectChain
import com.example.playback.pegel.EffectChainFactory
import com.example.playback.pegel.ReverbRoom
import com.example.playback.pegel.SoundState
import com.example.playback.pegel.Target
import com.example.playback.pegel.Tuning
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder

@androidx.annotation.OptIn(UnstableApi::class)
class SonvaAuxTrackDiagTest {

  private class FakeReverbHandle(
    override val id: Int,
    private val overrideReadBackPreset: Short? = null,
  ) : AuxReverbEffectHandle {
    private var backingPreset: Short = PresetReverb.PRESET_NONE
    override var preset: Short
      get() = overrideReadBackPreset ?: backingPreset
      set(value) {
        backingPreset = value
      }

    override var enabled: Boolean = false
    var controlGranted: Boolean = true
    var releaseCount: Int = 0
    private var onControlLost: (() -> Unit)? = null

    override fun hasControl(): Boolean = controlGranted

    override fun setControlLostListener(listener: () -> Unit) {
      onControlLost = listener
    }

    fun triggerControlLost() {
      controlGranted = false
      onControlLost?.invoke()
    }

    override fun release() {
      releaseCount++
    }
  }

  private class FakeReverbFactory(
    private val id: Int = 5403,
    private val overrideReadBackPreset: Short? = null,
  ) : AuxReverbEffectFactory {
    val handles = mutableListOf<FakeReverbHandle>()
    override fun createOnSessionZero(): AuxReverbEffectHandle =
      FakeReverbHandle(id, overrideReadBackPreset).also { handles += it }
  }

  private class FakeSink : AuxReverbPlayerSink {
    val events = mutableListOf<Pair<Int, Float>>()
    var clears = 0
    override fun applyAuxEffectInfo(effectId: Int, sendLevel: Float) {
      events += effectId to sendLevel
    }

    override fun clearAuxEffectInfo() {
      clears++
    }
  }

  @Test
  fun `1 and 3 - DiagnosticAudioTrack subclasses AudioTrack and declares actual method overrides`() {
    assertTrue(AudioTrack::class.java.isAssignableFrom(DiagnosticAudioTrack::class.java))
    assertTrue(
      DefaultAudioSink.AudioTrackProvider::class.java.isAssignableFrom(
        SonvaDiagnosticAudioTrackProvider::class.java
      )
    )
    val providerField = MediaEngineHolder::class.java.getDeclaredField("diagnosticAudioTrackProvider")
    assertEquals(SonvaDiagnosticAudioTrackProvider::class.java, providerField.type)

    val attachMethod = DiagnosticAudioTrack::class.java.getDeclaredMethod(
      "attachAuxEffect",
      Int::class.javaPrimitiveType,
    )
    assertEquals(Int::class.javaPrimitiveType, attachMethod.returnType)

    val sendMethod = DiagnosticAudioTrack::class.java.getDeclaredMethod(
      "setAuxEffectSendLevel",
      Float::class.javaPrimitiveType,
    )
    assertEquals(Int::class.javaPrimitiveType, sendMethod.returnType)

    // Lifecycle overrides exist directly on DiagnosticAudioTrack
    DiagnosticAudioTrack::class.java.getDeclaredMethod("play")
    DiagnosticAudioTrack::class.java.getDeclaredMethod("pause")
    DiagnosticAudioTrack::class.java.getDeclaredMethod("flush")
    DiagnosticAudioTrack::class.java.getDeclaredMethod("release")
  }

  @Test
  fun `3 and 4 - interprets AudioTrack return codes and logs attachAuxEffect plus 1_0f sendLevel`() {
    assertEquals("SUCCESS (0)", interpretAudioTrackReturnCode(AudioTrack.SUCCESS))
    assertEquals(
      "ERROR_INVALID_OPERATION (-3)",
      interpretAudioTrackReturnCode(AudioTrack.ERROR_INVALID_OPERATION),
    )
    assertEquals("ERROR_BAD_VALUE (-2)", interpretAudioTrackReturnCode(AudioTrack.ERROR_BAD_VALUE))
    assertEquals("ERROR_DEAD_OBJECT (-6)", interpretAudioTrackReturnCode(AudioTrack.ERROR_DEAD_OBJECT))
    assertEquals("ERROR (-1)", interpretAudioTrackReturnCode(AudioTrack.ERROR))
    assertEquals("OTHER (-99)", interpretAudioTrackReturnCode(-99))

    val logs = mutableListOf<String>()
    val recorder = AuxTrackDiagRecorder(
      trackSeq = 1,
      trackIdentity = "0x1a2b3c4d",
      logger = logs::add,
    )

    recorder.onAttachAuxEffect(
      effectId = 5403,
      result = AudioTrack.ERROR_INVALID_OPERATION,
      sessionId = 13609,
      playState = AudioTrack.PLAYSTATE_PLAYING,
      routedDeviceDesc = "id=21,type=WIRED_HEADSET(4),name=Headset",
      threadName = "ExoPlayer:Playback",
    )
    recorder.onSetAuxEffectSendLevel(
      level = 1.0f,
      result = AudioTrack.SUCCESS,
      sessionId = 13609,
      playState = AudioTrack.PLAYSTATE_PLAYING,
      routedDeviceDesc = "id=21,type=WIRED_HEADSET(4),name=Headset",
      threadName = "ExoPlayer:Playback",
    )

    assertEquals(2, logs.size)
    val attachLog = logs[0]
    assertTrue(attachLog.contains("ATTACH_AUX_EFFECT"))
    assertTrue(attachLog.contains("trackSeq=#1"))
    assertTrue(attachLog.contains("trackIdentity=0x1a2b3c4d"))
    assertTrue(attachLog.contains("effectId=5403"))
    assertTrue(attachLog.contains("sessionId=13609"))
    assertTrue(attachLog.contains("result=-3 (ERROR_INVALID_OPERATION (-3))"))
    assertTrue(attachLog.contains("thread=ExoPlayer:Playback"))

    val sendLog = logs[1]
    assertTrue(sendLog.contains("SET_AUX_SEND_LEVEL"))
    assertTrue(sendLog.contains("trackSeq=#1"))
    assertTrue(sendLog.contains("trackIdentity=0x1a2b3c4d"))
    assertTrue(sendLog.contains("sendLevel=1.0"))
    assertTrue(sendLog.contains("lastAttachedEffectId=5403"))
    assertTrue(sendLog.contains("sessionId=13609"))
    assertTrue(sendLog.contains("result=0 (SUCCESS (0))"))
    assertTrue(sendLog.contains("thread=ExoPlayer:Playback"))
  }

  @Test
  fun `7 - distinguishes old and new AudioTrack objects across rebuild and sessionId changes`() {
    val logs = mutableListOf<String>()
    val oldRec = AuxTrackDiagRecorder(1, "0xaaaa0001", logs::add)
    val newRec = AuxTrackDiagRecorder(2, "0xbbbb0002", logs::add)

    oldRec.onAttachAuxEffect(
      effectId = 5403,
      result = AudioTrack.SUCCESS,
      sessionId = 13609,
      playState = AudioTrack.PLAYSTATE_PLAYING,
      routedDeviceDesc = "id=21,type=WIRED_HEADSET(4),name=Wired",
      threadName = "ExoPlayer:Playback",
    )
    oldRec.onSetAuxEffectSendLevel(
      level = 1.0f,
      result = AudioTrack.SUCCESS,
      sessionId = 13609,
      playState = AudioTrack.PLAYSTATE_PLAYING,
      routedDeviceDesc = "id=21,type=WIRED_HEADSET(4),name=Wired",
      threadName = "ExoPlayer:Playback",
    )
    oldRec.onLifecycleEvent(
      event = "TRACK_RELEASE",
      sessionId = 13609,
      playState = AudioTrack.PLAYSTATE_STOPPED,
      routedDeviceDesc = "id=21,type=WIRED_HEADSET(4),name=Wired",
      threadName = "ExoPlayer:AudioTrackReleaseThread",
    )

    // Recreated track on new session ID must retain independent identity and never inherit old state
    assertEquals(0, newRec.lastAttachedEffectId)
    assertEquals(null, newRec.lastSendLevel)
    newRec.onLifecycleEvent(
      event = "TRACK_PLAY",
      sessionId = 13650,
      playState = AudioTrack.PLAYSTATE_PLAYING,
      routedDeviceDesc = "id=25,type=BUILTIN_SPEAKER(2),name=Speaker",
      threadName = "ExoPlayer:Playback",
    )

    assertTrue(logs.any { it.contains("TRACK_RELEASE trackSeq=#1 trackIdentity=0xaaaa0001 sessionId=13609") })
    assertTrue(
      logs.any {
        it.contains("TRACK_PLAY trackSeq=#2 trackIdentity=0xbbbb0002 sessionId=13650") &&
          it.contains("lastAttachedEffectId=0")
      }
    )
  }

  @Test
  fun `6 - logs PresetReverb preset write vs readBack control loss and release timing without extra instances`() {
    val diagLogs = mutableListOf<String>()
    val factory = FakeReverbFactory(id = 5403)
    val sink = FakeSink()
    val controller = SonvaAuxReverbController(
      effectFactory = factory,
      initialSendLevelPercent = 100,
      logger = {},
      diagLogger = diagLogs::add,
    )

    controller.attachPlayer(sink, audioSessionId = 13609, isPlaying = true)
    controller.updateConfig(
      room = ReverbRoom.LARGE_HALL,
      masterEnabled = true,
      isPlaying = true,
      audioSessionId = 13609,
      sendLevelPercent = 100,
    )

    // Exactly one PresetReverb created; state log includes written & readBack preset
    assertEquals(1, factory.handles.size)
    assertTrue(controller.status.value is AuxReverbStatus.ActiveAttached)
    assertTrue(diagLogs.any { it.contains("PRESET_REVERB_CREATED effectId=5403 sessionId=0 playerSessionId=13609") })
    assertTrue(
      diagLogs.any {
        it.contains("PRESET_REVERB_STATE effectId=5403 sessionId=0 playerSessionId=13609") &&
          it.contains("room=LARGE_HALL") &&
          it.contains("expectedPreset=${PresetReverb.PRESET_LARGEHALL}") &&
          it.contains("readBackPreset=${PresetReverb.PRESET_LARGEHALL}") &&
          it.contains("presetMatches=true") &&
          it.contains("hasControl=true") &&
          it.contains("enabled=true") &&
          it.contains("sendLevelPercent=100")
      }
    )

    // Control lost diagnostic
    factory.handles.single().triggerControlLost()
    assertTrue(diagLogs.any { it.contains("PRESET_REVERB_CONTROL_LOST effectId=5403 sessionId=0") })
    assertTrue(diagLogs.any { it.contains("PRESET_REVERB_RELEASING effectId=5403 sessionId=0") })
    assertEquals(1, factory.handles.single().releaseCount)

    // Readback mismatch detection (e.g., if HAL ignores preset writes)
    val mismatchLogs = mutableListOf<String>()
    val mismatchFactory = FakeReverbFactory(id = 5404, overrideReadBackPreset = PresetReverb.PRESET_NONE)
    val mismatchController = SonvaAuxReverbController(
      effectFactory = mismatchFactory,
      initialSendLevelPercent = 100,
      logger = {},
      diagLogger = mismatchLogs::add,
    )
    mismatchController.attachPlayer(FakeSink(), audioSessionId = 13609, isPlaying = true)
    mismatchController.updateConfig(
      room = ReverbRoom.PLATE,
      masterEnabled = true,
      isPlaying = true,
      audioSessionId = 13609,
      sendLevelPercent = 100,
    )
    assertTrue(
      mismatchLogs.any {
        it.contains("expectedPreset=${PresetReverb.PRESET_PLATE}") &&
          it.contains("readBackPreset=${PresetReverb.PRESET_NONE}") &&
          it.contains("presetMatches=false")
      }
    )
  }

  @Test
  fun `5 and 6 - PCM masterVolume at 100 percent and PRIVATE_FIRST Pegel effects remain untouched`() {
    // PCM bit-exact pass-through when Master Volume == 100%
    val tap = SonvaPcmTapProcessor { _, _ -> }
    val vol = SonvaMasterVolumeAudioProcessor()
    val fmt = AudioProcessor.AudioFormat(48000, 2, C.ENCODING_PCM_FLOAT)
    tap.configure(fmt)
    tap.flush()
    vol.configure(fmt)
    vol.flush()
    vol.setMasterVolumePercent(100)

    val input = floatArrayOf(0.25f, -0.5f, 0.75f, -0.125f)
    val inBuf = ByteBuffer.allocateDirect(input.size * 4).order(ByteOrder.nativeOrder())
    input.forEach { inBuf.putFloat(it) }
    inBuf.flip()
    tap.queueInput(inBuf)
    val afterTap = tap.output
    vol.queueInput(afterTap)
    val afterVol = vol.output
    for (expected in input) {
      assertEquals(expected, afterVol.float, 0.0f)
    }

    // PRIVATE_FIRST and other Pegel effects unaffected
    val created = mutableListOf<Int>()
    val coordinator = PegelAudioCoordinator(
      chainFactory = object : EffectChainFactory {
        override fun create(sessionId: Int): EffectChain {
          created += sessionId
          return object : EffectChain {
            override val sessionId: Int = sessionId
            override val status = ChainStatus(dynamics = true, virtualizer = true, reverb = false)
            override var onControlLost: (() -> Unit)? = null
            override fun apply(plan: ChainPlan, enabled: Boolean) {}
            override fun release() {}
          }
        }
      },
      logger = {},
      externalReverbManaged = true,
    )
    coordinator.initialize(
      packageName = "com.example",
      audioSessionId = 13609,
      soundState = SoundState(
        eqOn = true,
        bassOn = true,
        bassStrength = 0.6f,
        loudnessOn = true,
        loudnessStrength = 0.5f,
        virtualizerOn = true,
        virtualizerStrength = 0.4f,
        reverb = ReverbRoom.LARGE_HALL,
        balance = 0.1f,
      ),
      tuning = Tuning(),
      sessionPolicy = PegelSessionPolicy.PRIVATE_FIRST,
      masterEnabled = true,
      playing = true,
    )
    assertEquals(PegelSessionStrategy.PRIVATE_SESSION, coordinator.status.value.strategy)
    assertEquals(Target.Players(listOf("com.example")), coordinator.status.value.target)
    assertEquals(listOf(13609), created)
    assertFalse(coordinator.status.value.chainStatus?.reverb == true)
  }
}
