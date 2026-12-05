package com.example

import android.media.audiofx.PresetReverb
import com.example.data.pegel.PegelSessionPolicy
import com.example.data.pegel.PegelSettings
import com.example.playback.AuxReverbEffectFactory
import com.example.playback.AuxReverbEffectHandle
import com.example.playback.AuxReverbPlayerSink
import com.example.playback.AuxReverbStatus
import com.example.playback.DEFAULT_AUX_REVERB_SEND_LEVEL
import com.example.playback.PegelAudioCoordinator
import com.example.playback.PegelRuntimeStatus
import com.example.playback.PegelSessionStrategy
import com.example.playback.SonvaAuxReverbController
import com.example.playback.pegel.ChainPlan
import com.example.playback.pegel.ChainStatus
import com.example.playback.pegel.EffectChain
import com.example.playback.pegel.EffectChainFactory
import com.example.playback.pegel.ReverbRoom
import com.example.playback.pegel.SoundState
import com.example.ui.pegel.ArabicPegelStrings
import com.example.ui.pegel.EnglishPegelStrings
import com.example.ui.pegel.FrenchPegelStrings
import com.example.ui.pegel.sound.PegelActiveEffect
import com.example.ui.pegel.sound.buildPegelSoundUi
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SonvaAuxReverbTest {

  private class FakeAuxReverbHandle(
    override val id: Int,
  ) : AuxReverbEffectHandle {
    var controlGranted: Boolean = true
    override val hasControl: Boolean
      get() = controlGranted
    override var enabled: Boolean = false
    override var preset: Short = PresetReverb.PRESET_NONE
    var released: Boolean = false
    private var controlLostListener: (() -> Unit)? = null

    override fun setControlLostListener(listener: (() -> Unit)?) {
      controlLostListener = listener
    }

    fun triggerAsyncControlLoss() {
      controlGranted = false
      controlLostListener?.invoke()
    }

    override fun release() {
      released = true
      enabled = false
      controlLostListener = null
    }
  }

  private class FakeAuxReverbFactory(
    private var nextIdStart: Int = 500,
    private val throwOnCreate: Boolean = false,
    private val onCreated: (FakeAuxReverbHandle) -> Unit = {},
  ) : AuxReverbEffectFactory {
    val createdHandles = mutableListOf<FakeAuxReverbHandle>()

    override fun createOnSessionZero(): AuxReverbEffectHandle {
      if (throwOnCreate) throw IllegalStateException("PresetReverb unsupported")
      val id = nextIdStart++
      return FakeAuxReverbHandle(id).also {
        onCreated(it)
        createdHandles += it
      }
    }

    val liveHandles: List<FakeAuxReverbHandle>
      get() = createdHandles.filterNot { it.released }
  }

  private class FakePlayerSink(
    private val throwOnApply: Boolean = false,
  ) : AuxReverbPlayerSink {
    val appliedCalls = mutableListOf<Pair<Int, Float>>()
    var clearCalls: Int = 0

    override fun setAuxEffectInfo(effectId: Int, sendLevel: Float) {
      if (throwOnApply) throw IllegalStateException("setAuxEffectInfo rejected")
      appliedCalls += effectId to sendLevel
    }

    override fun clearAuxEffectInfo() {
      clearCalls++
    }
  }

  @Test
  fun `default auxiliary send level is fixed at 0_40f without user slider`() {
    assertEquals(0.40f, DEFAULT_AUX_REVERB_SEND_LEVEL, 0.0001f)
  }

  @Test
  fun `attaches PresetReverb on Session 0 via setAuxEffectInfo and cycles all 7 ReverbRoom presets`() {
    val factory = FakeAuxReverbFactory(nextIdStart = 777)
    val sink = FakePlayerSink()
    val controller = SonvaAuxReverbController(effectFactory = factory, logger = {})

    controller.attachPlayer(sink = sink, audioSessionId = 404, isPlaying = true)
    assertEquals(AuxReverbStatus.Off, controller.status.value)
    assertTrue(factory.createdHandles.isEmpty())

    val rooms = listOf(
      ReverbRoom.SMALL_ROOM to PresetReverb.PRESET_SMALLROOM,
      ReverbRoom.MEDIUM_ROOM to PresetReverb.PRESET_MEDIUMROOM,
      ReverbRoom.LARGE_ROOM to PresetReverb.PRESET_LARGEROOM,
      ReverbRoom.MEDIUM_HALL to PresetReverb.PRESET_MEDIUMHALL,
      ReverbRoom.LARGE_HALL to PresetReverb.PRESET_LARGEHALL,
      ReverbRoom.PLATE to PresetReverb.PRESET_PLATE,
    )
    rooms.forEach { (room, expectedPreset) ->
      controller.updateConfig(
        room = room,
        masterEnabled = true,
        isPlaying = true,
        audioSessionId = 404,
      )
      val handle = factory.liveHandles.single()
      assertEquals(expectedPreset, handle.preset)
      assertTrue(handle.enabled)
      val active = controller.status.value as AuxReverbStatus.ActiveAttached
      assertEquals(room, active.room)
      assertEquals(777, active.effectId)
      assertEquals(0.40f, active.sendLevel, 0.0001f)
    }

    // Reuses a single PresetReverb handle across room switches and keeps fixed 0.40f send
    assertEquals(1, factory.createdHandles.size)
    assertEquals(1, sink.appliedCalls.size)
    assertEquals(777 to 0.40f, sink.appliedCalls.single())

    // Selecting NONE clears ExoPlayer send and releases PresetReverb
    controller.updateConfig(
      room = ReverbRoom.NONE,
      masterEnabled = true,
      isPlaying = true,
      audioSessionId = 404,
    )
    assertEquals(AuxReverbStatus.Off, controller.status.value)
    assertTrue(factory.liveHandles.isEmpty())
    assertTrue(sink.clearCalls >= 1)
  }

  @Test
  fun `handles waiting states, audio session transitions, pause, and release cleanly`() {
    val factory = FakeAuxReverbFactory(nextIdStart = 950)
    val sink = FakePlayerSink()
    val controller = SonvaAuxReverbController(effectFactory = factory, logger = {})

    // Waiting while paused or before audioSessionId > 0
    controller.attachPlayer(sink = sink, audioSessionId = 0, isPlaying = false)
    controller.updateConfig(room = ReverbRoom.LARGE_HALL, masterEnabled = true, isPlaying = false, audioSessionId = 0)
    assertTrue(controller.status.value is AuxReverbStatus.WaitingForAudioTrack)

    // Session becomes active while playing -> creates & attaches
    controller.onAudioSessionIdChanged(120)
    controller.onPlayingChanged(true)
    val active = controller.status.value as AuxReverbStatus.ActiveAttached
    assertEquals(950, active.effectId)
    assertEquals(0.40f, active.sendLevel, 0.0001f)

    // New AudioTrack session ID re-attaches setAuxEffectInfo
    val callsBefore = sink.appliedCalls.size
    controller.onAudioSessionIdChanged(121)
    assertTrue(sink.appliedCalls.size > callsBefore)

    // Pause clears send and disables effect
    controller.onPlayingChanged(false)
    assertTrue(controller.status.value is AuxReverbStatus.WaitingForAudioTrack)
    assertFalse(factory.liveHandles.single().enabled)

    // Release clears and frees handle
    controller.release()
    assertEquals(AuxReverbStatus.Off, controller.status.value)
    assertTrue(factory.liveHandles.isEmpty())
  }

  @Test
  fun `handles creation failure, control loss, and attach failure gracefully and maps UI availability`() {
    val throwFactory = FakeAuxReverbFactory(throwOnCreate = true)
    val sink = FakePlayerSink()
    val ctrlCreateFail = SonvaAuxReverbController(effectFactory = throwFactory, logger = {})
    ctrlCreateFail.attachPlayer(sink = sink, audioSessionId = 33, isPlaying = true)
    ctrlCreateFail.updateConfig(room = ReverbRoom.PLATE, masterEnabled = true, isPlaying = true, audioSessionId = 33)
    assertTrue(ctrlCreateFail.status.value is AuxReverbStatus.CreationFailed)

    val failedUi = buildPegelSoundUi(
      settings = PegelSettings(enabled = true, showReverb = true),
      state = SoundState(reverb = ReverbRoom.PLATE),
      customPresets = emptyList(),
      activeProfile = null,
      modified = false,
      runtimeStatus = PegelRuntimeStatus(masterEnabled = true, strategy = PegelSessionStrategy.PRIVATE_SESSION),
      notificationsAllowed = true,
      auxReverbStatus = ctrlCreateFail.status.value,
    )
    assertFalse(failedUi.reverbAvailable)
    assertFalse(failedUi.effects.contains(PegelActiveEffect.REVERB))

    val noControlFactory = FakeAuxReverbFactory(nextIdStart = 701) { it.controlGranted = false }
    val ctrlNoControl = SonvaAuxReverbController(effectFactory = noControlFactory, logger = {})
    ctrlNoControl.attachPlayer(sink = sink, audioSessionId = 44, isPlaying = true)
    ctrlNoControl.updateConfig(room = ReverbRoom.PLATE, masterEnabled = true, isPlaying = true, audioSessionId = 44)
    assertTrue(ctrlNoControl.status.value is AuxReverbStatus.UnavailableOnDevice)

    val asyncLossFactory = FakeAuxReverbFactory(nextIdStart = 702)
    val ctrlAsyncLoss = SonvaAuxReverbController(effectFactory = asyncLossFactory, logger = {})
    ctrlAsyncLoss.attachPlayer(sink = sink, audioSessionId = 55, isPlaying = true)
    ctrlAsyncLoss.updateConfig(room = ReverbRoom.SMALL_ROOM, masterEnabled = true, isPlaying = true, audioSessionId = 55)
    assertTrue(ctrlAsyncLoss.status.value is AuxReverbStatus.ActiveAttached)
    asyncLossFactory.liveHandles.single().triggerAsyncControlLoss()
    assertTrue(ctrlAsyncLoss.status.value is AuxReverbStatus.UnavailableOnDevice)

    val attachFailFactory = FakeAuxReverbFactory(nextIdStart = 800)
    val failingSink = FakePlayerSink(throwOnApply = true)
    val ctrlAttachFail = SonvaAuxReverbController(effectFactory = attachFailFactory, logger = {})
    ctrlAttachFail.attachPlayer(sink = failingSink, audioSessionId = 66, isPlaying = true)
    ctrlAttachFail.updateConfig(room = ReverbRoom.MEDIUM_HALL, masterEnabled = true, isPlaying = true, audioSessionId = 66)
    assertTrue(ctrlAttachFail.status.value is AuxReverbStatus.AttachFailed)

    listOf(EnglishPegelStrings, ArabicPegelStrings, FrenchPegelStrings).forEach { s ->
      assertTrue(s.reverbStatusWaiting.isNotBlank())
      assertTrue(s.reverbStatusUnavailable.isNotBlank())
      assertTrue(s.reverbStatusActive(10).contains("10"))
      assertTrue(s.reverbStatusCreateFailed("err").contains("err"))
      assertTrue(s.reverbStatusAttachFailed("err").contains("err"))
    }
  }

  @Test
  fun `PegelAudioCoordinator with externalReverbManaged=true passes ReverbRoom_NONE to internal Pegel chain`() {
    val appliedPlans = mutableListOf<ChainPlan>()
    val fakeFactory = object : EffectChainFactory {
      override fun create(sessionId: Int): EffectChain = object : EffectChain {
        override val sessionId: Int = sessionId
        override val status = ChainStatus(dynamics = true, virtualizer = true, reverb = false)
        override var onControlLost: (() -> Unit)? = null
        override fun apply(plan: ChainPlan, enabled: Boolean) {
          appliedPlans += plan
        }
        override fun release() {}
      }
    }
    val coordinator = PegelAudioCoordinator(
      chainFactory = fakeFactory,
      logger = {},
      externalReverbManaged = true,
    )
    coordinator.initialize(
      packageName = "com.example",
      audioSessionId = 555,
      soundState = SoundState(reverb = ReverbRoom.LARGE_HALL),
      sessionPolicy = PegelSessionPolicy.PRIVATE_FIRST,
      masterEnabled = true,
      playing = true,
    )
    assertEquals(ReverbRoom.NONE, appliedPlans.last().reverb)
    assertEquals(ReverbRoom.LARGE_HALL, coordinator.status.value.soundState.reverb)
  }
}
