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
import com.example.playback.pegel.Target
import com.example.playback.pegel.Tuning
import com.example.playback.pegel.planFor
import com.example.ui.pegel.sound.PegelActiveEffect
import com.example.ui.pegel.sound.activePegelEffects
import com.example.ui.pegel.sound.buildPegelSoundUi
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SonvaAuxReverbTest {

  private class FakeAuxReverbHandle(
    override val id: Int,
    var controlGranted: Boolean = true,
    var failEnable: Boolean = false,
    var throwOnSetPreset: Boolean = false,
  ) : AuxReverbEffectHandle {
    override var preset: Short = PresetReverb.PRESET_NONE
      set(value) {
        if (throwOnSetPreset) throw IllegalStateException("setPreset failed")
        presetHistory += value
        field = value
      }

    override var enabled: Boolean = false
      set(value) {
        if (value && failEnable) {
          field = false
          return
        }
        field = value
      }

    val presetHistory = mutableListOf<Short>()
    var releasedCount = 0
    private var controlLostListener: (() -> Unit)? = null

    override fun hasControl(): Boolean = controlGranted

    override fun setControlLostListener(listener: () -> Unit) {
      controlLostListener = listener
    }

    fun triggerControlLost() {
      controlGranted = false
      controlLostListener?.invoke()
    }

    override fun release() {
      releasedCount++
    }
  }

  private class FakeAuxReverbFactory(
    private val nextIdStart: Int = 501,
    private val throwOnCreate: Boolean = false,
    private val returnInvalidId: Boolean = false,
    private val handleCustomizer: (FakeAuxReverbHandle) -> Unit = {},
  ) : AuxReverbEffectFactory {
    private var nextId = nextIdStart
    val createdHandles = mutableListOf<FakeAuxReverbHandle>()

    override fun createOnSessionZero(): AuxReverbEffectHandle {
      if (throwOnCreate) throw UnsupportedOperationException("PresetReverb unsupported")
      val id = if (returnInvalidId) 0 else nextId++
      return FakeAuxReverbHandle(id).also {
        handleCustomizer(it)
        createdHandles += it
      }
    }

    val liveHandles: List<FakeAuxReverbHandle>
      get() = createdHandles.filter { it.releasedCount == 0 }
  }

  private class FakePlayerSink(
    private val throwOnApply: Boolean = false,
  ) : AuxReverbPlayerSink {
    val appliedEvents = mutableListOf<Pair<Int, Float>>()
    var clearCount = 0

    override fun applyAuxEffectInfo(effectId: Int, sendLevel: Float) {
      if (throwOnApply) throw IllegalStateException("setAuxEffectInfo rejected")
      appliedEvents += effectId to sendLevel
    }

    override fun clearAuxEffectInfo() {
      clearCount++
    }
  }

  private class RecordingChain(override val sessionId: Int) : EffectChain {
    override val status = ChainStatus(dynamics = true, virtualizer = true, reverb = false)
    override var onControlLost: (() -> Unit)? = null
    val appliedPlans = mutableListOf<Pair<ChainPlan, Boolean>>()
    var releasedCount = 0

    override fun apply(plan: ChainPlan, enabled: Boolean) {
      appliedPlans += plan to enabled
    }

    override fun release() {
      releasedCount++
    }
  }

  @Test
  fun `1 and 2 - creates PresetReverb on session 0, reads id, and attaches AuxEffectInfo with non-zero sendLevel`() {
    val factory = FakeAuxReverbFactory(nextIdStart = 777)
    val sink = FakePlayerSink()
    val controller = SonvaAuxReverbController(effectFactory = factory, logger = {})

    controller.attachPlayer(sink, audioSessionId = 301, isPlaying = true)
    controller.updateConfig(room = ReverbRoom.MEDIUM_HALL, masterEnabled = true, isPlaying = true, audioSessionId = 301)

    val handle = factory.createdHandles.single()
    assertEquals(777, handle.id)
    assertTrue(handle.enabled)
    assertEquals(PresetReverb.PRESET_MEDIUMHALL, handle.preset)
    assertEquals(listOf(777 to DEFAULT_AUX_REVERB_SEND_LEVEL), sink.appliedEvents)
    assertTrue(DEFAULT_AUX_REVERB_SEND_LEVEL > 0f && DEFAULT_AUX_REVERB_SEND_LEVEL <= 1f)

    val status = controller.status.value
    assertTrue(status is AuxReverbStatus.ActiveAttached)
    val active = status as AuxReverbStatus.ActiveAttached
    assertEquals(ReverbRoom.MEDIUM_HALL, active.room)
    assertEquals(777, active.effectId)
    assertEquals(DEFAULT_AUX_REVERB_SEND_LEVEL, active.sendLevel, 0.0001f)
  }

  @Test
  fun `3 and 4 - switches all 7 ReverbRoom presets and detaches plus releases cleanly on NONE`() {
    val factory = FakeAuxReverbFactory(nextIdStart = 810)
    val sink = FakePlayerSink()
    val controller = SonvaAuxReverbController(effectFactory = factory, logger = {})
    controller.attachPlayer(sink, audioSessionId = 401, isPlaying = true)

    val expectedCodes = mapOf(
      ReverbRoom.SMALL_ROOM to PresetReverb.PRESET_SMALLROOM,
      ReverbRoom.MEDIUM_ROOM to PresetReverb.PRESET_MEDIUMROOM,
      ReverbRoom.LARGE_ROOM to PresetReverb.PRESET_LARGEROOM,
      ReverbRoom.MEDIUM_HALL to PresetReverb.PRESET_MEDIUMHALL,
      ReverbRoom.LARGE_HALL to PresetReverb.PRESET_LARGEHALL,
      ReverbRoom.PLATE to PresetReverb.PRESET_PLATE,
    )

    expectedCodes.forEach { (room, code) ->
      controller.updateConfig(room = room, masterEnabled = true, isPlaying = true, audioSessionId = 401)
      val handle = factory.liveHandles.single()
      assertEquals(code, handle.preset)
      val st = controller.status.value as AuxReverbStatus.ActiveAttached
      assertEquals(room, st.room)
    }

    // Reuses the exact single PresetReverb instance across all 6 active rooms (no duplicate creation)
    assertEquals(1, factory.createdHandles.size)
    val originalHandle = factory.createdHandles.single()

    // Selecting NONE detaches AuxEffectInfo and releases PresetReverb
    controller.updateConfig(room = ReverbRoom.NONE, masterEnabled = true, isPlaying = true, audioSessionId = 401)
    assertEquals(AuxReverbStatus.Off, controller.status.value)
    assertFalse(originalHandle.enabled)
    assertEquals(1, originalHandle.releasedCount)
    assertTrue(factory.liveHandles.isEmpty())
    assertTrue(sink.clearCount >= 1)
  }

  @Test
  fun `5 - stops send on pause and reapplies AuxEffectInfo on resume and AudioSessionId rebuild`() {
    val factory = FakeAuxReverbFactory(nextIdStart = 901)
    val sink = FakePlayerSink()
    val controller = SonvaAuxReverbController(effectFactory = factory, logger = {})
    controller.attachPlayer(sink, audioSessionId = 500, isPlaying = true)
    controller.updateConfig(room = ReverbRoom.LARGE_ROOM, masterEnabled = true, isPlaying = true, audioSessionId = 500)
    assertEquals(listOf(901 to DEFAULT_AUX_REVERB_SEND_LEVEL), sink.appliedEvents)

    // Pause stops sending audio (0f send + disable)
    controller.onPlayingChanged(false)
    assertEquals(901 to 0f, sink.appliedEvents.last())
    assertFalse(factory.liveHandles.single().enabled)
    assertTrue(controller.status.value is AuxReverbStatus.WaitingForAudioTrack)

    // Resume re-enables and restores send level
    controller.onPlayingChanged(true)
    assertEquals(901 to DEFAULT_AUX_REVERB_SEND_LEVEL, sink.appliedEvents.last())
    assertTrue(factory.liveHandles.single().enabled)
    assertTrue(controller.status.value is AuxReverbStatus.ActiveAttached)

    // New AudioTrack / audioSessionIdChanged forces AuxEffectInfo re-bind
    val appliesBefore = sink.appliedEvents.size
    controller.onAudioSessionIdChanged(505)
    assertEquals(appliesBefore + 1, sink.appliedEvents.size)
    assertEquals(901 to DEFAULT_AUX_REVERB_SEND_LEVEL, sink.appliedEvents.last())
  }

  @Test
  fun `6 and 8 - prevents dual Reverb instances and preserves PRIVATE_FIRST without Global fallback`() {
    val createdChains = mutableListOf<RecordingChain>()
    val coordinator = PegelAudioCoordinator(
      chainFactory = object : EffectChainFactory {
        override fun create(sessionId: Int): EffectChain {
          return RecordingChain(sessionId).also { createdChains += it }
        }
      },
      logger = {},
      externalReverbManaged = true,
    )

    val fullSound = SoundState(
      eqOn = true,
      gainsDb = List(10) { if (it == 0) 4f else 0f },
      bassOn = true,
      bassStrength = 0.6f,
      loudnessOn = true,
      loudnessStrength = 0.4f,
      virtualizerOn = true,
      virtualizerStrength = 0.5f,
      reverb = ReverbRoom.LARGE_HALL,
      balance = -0.3f,
    )

    coordinator.initialize(
      packageName = "com.example",
      audioSessionId = 1122,
      soundState = fullSound,
      tuning = Tuning(),
      sessionPolicy = PegelSessionPolicy.PRIVATE_FIRST,
      masterEnabled = true,
      playing = true,
    )

    // PRIVATE_FIRST stays on private audioSessionId 1122 (DynamicsProcessing & Virtualizer private)
    val rt = coordinator.status.value
    assertEquals(PegelSessionStrategy.PRIVATE_SESSION, rt.strategy)
    assertEquals(Target.Players(listOf("com.example")), rt.target)
    assertEquals(1122, rt.audioSessionId)

    // Coordinator suppresses internal chain reverb -> EffectChain receives ReverbRoom.NONE (no second reverb)
    val chainPlan = createdChains.single().appliedPlans.last().first
    assertEquals(ReverbRoom.NONE, chainPlan.reverb)

    // Meanwhile external controller attaches only one auxiliary PresetReverb on session 0
    val factory = FakeAuxReverbFactory(nextIdStart = 123)
    val sink = FakePlayerSink()
    val reverbController = SonvaAuxReverbController(effectFactory = factory, logger = {})
    reverbController.attachPlayer(sink, audioSessionId = 1122, isPlaying = true)
    reverbController.updateConfig(room = ReverbRoom.LARGE_HALL, masterEnabled = true, isPlaying = true, audioSessionId = 1122)

    assertEquals(1, factory.liveHandles.size)
    assertEquals(PegelSessionStrategy.PRIVATE_SESSION, coordinator.status.value.strategy)
  }

  @Test
  fun `7 - releases PresetReverb and clears AuxEffectInfo on service shutdown`() {
    val factory = FakeAuxReverbFactory(nextIdStart = 333)
    val sink = FakePlayerSink()
    val controller = SonvaAuxReverbController(effectFactory = factory, logger = {})
    controller.attachPlayer(sink, audioSessionId = 600, isPlaying = true)
    controller.updateConfig(room = ReverbRoom.PLATE, masterEnabled = true, isPlaying = true, audioSessionId = 600)

    val handle = factory.liveHandles.single()
    val clearsBefore = sink.clearCount
    controller.release()

    assertEquals(1, handle.releasedCount)
    assertFalse(handle.enabled)
    assertTrue(sink.clearCount > clearsBefore)
    assertEquals(AuxReverbStatus.Off, controller.status.value)
  }

  @Test
  fun `9 - failure to create or attach does not claim success or include REVERB in active effects`() {
    // Case A: PresetReverb creation throws
    val throwFactory = FakeAuxReverbFactory(throwOnCreate = true)
    val sinkA = FakePlayerSink()
    val ctrlA = SonvaAuxReverbController(effectFactory = throwFactory, logger = {})
    ctrlA.attachPlayer(sinkA, audioSessionId = 700, isPlaying = true)
    ctrlA.updateConfig(room = ReverbRoom.SMALL_ROOM, masterEnabled = true, isPlaying = true, audioSessionId = 700)

    assertTrue(ctrlA.status.value is AuxReverbStatus.CreationFailed)
    val uiA = buildPegelSoundUi(
      settings = PegelSettings(enabled = true, showReverb = true),
      state = SoundState(reverb = ReverbRoom.SMALL_ROOM),
      customPresets = emptyList(),
      activeProfile = null,
      modified = false,
      runtimeStatus = PegelRuntimeStatus(masterEnabled = true, chainStatus = ChainStatus(true, true, false)),
      notificationsAllowed = true,
      auxReverbStatus = ctrlA.status.value,
    )
    assertFalse(uiA.effects.contains(PegelActiveEffect.REVERB))
    assertFalse(uiA.reverbAvailable)

    // Case B: hasControl() is false -> UnavailableOnDevice
    val noControlFactory = FakeAuxReverbFactory(nextIdStart = 701) { it.controlGranted = false }
    val ctrlB = SonvaAuxReverbController(effectFactory = noControlFactory, logger = {})
    ctrlB.attachPlayer(FakePlayerSink(), audioSessionId = 701, isPlaying = true)
    ctrlB.updateConfig(room = ReverbRoom.PLATE, masterEnabled = true, isPlaying = true, audioSessionId = 701)
    assertTrue(ctrlB.status.value is AuxReverbStatus.UnavailableOnDevice)
    assertFalse(
      activePegelEffects(
        state = SoundState(reverb = ReverbRoom.PLATE),
        status = ChainStatus(dynamics = true, virtualizer = true, reverb = true),
        auxReverbStatus = ctrlB.status.value,
      ).contains(PegelActiveEffect.REVERB)
    )

    // Case C: ExoPlayer sink throws during attach -> AttachFailed
    val okFactory = FakeAuxReverbFactory(nextIdStart = 702)
    val badSink = FakePlayerSink(throwOnApply = true)
    val ctrlC = SonvaAuxReverbController(effectFactory = okFactory, logger = {})
    ctrlC.attachPlayer(badSink, audioSessionId = 702, isPlaying = true)
    ctrlC.updateConfig(room = ReverbRoom.LARGE_HALL, masterEnabled = true, isPlaying = true, audioSessionId = 702)
    assertTrue(ctrlC.status.value is AuxReverbStatus.AttachFailed)
    assertEquals(1, okFactory.createdHandles.single().releasedCount)

    // Case D: Runtime control loss transitions cleanly away from ActiveAttached
    val ctrlDFactory = FakeAuxReverbFactory(nextIdStart = 703)
    val ctrlD = SonvaAuxReverbController(effectFactory = ctrlDFactory, logger = {})
    ctrlD.attachPlayer(FakePlayerSink(), audioSessionId = 703, isPlaying = true)
    ctrlD.updateConfig(room = ReverbRoom.MEDIUM_ROOM, masterEnabled = true, isPlaying = true, audioSessionId = 703)
    assertTrue(ctrlD.status.value is AuxReverbStatus.ActiveAttached)
    ctrlDFactory.createdHandles.single().triggerControlLost()
    assertTrue(ctrlD.status.value is AuxReverbStatus.UnavailableOnDevice)
  }

  @Test
  fun `10 - changing Reverb does not alter EQ, Bass, Loudness, Virtualizer, or Balance`() {
    val base = SoundState(
      eqOn = true,
      gainsDb = listOf(3f, 2f, 1f, 0f, -1f, 0f, 1f, 2f, 3f, 4f),
      presetId = null,
      bassOn = true,
      bassStrength = 0.75f,
      loudnessOn = true,
      loudnessStrength = 0.5f,
      virtualizerOn = true,
      virtualizerStrength = 0.65f,
      reverb = ReverbRoom.NONE,
      balance = -0.4f,
    )
    val tuning = Tuning(bassCutoffHz = 110, bassMaxDb = 24, loudnessMaxDb = 20)

    val coordinator = PegelAudioCoordinator(
      chainFactory = object : EffectChainFactory {
        override fun create(sessionId: Int): EffectChain = RecordingChain(sessionId)
      },
      logger = {},
      externalReverbManaged = true,
    )
    coordinator.initialize(
      packageName = "com.example",
      audioSessionId = 808,
      soundState = base,
      tuning = tuning,
      masterEnabled = true,
      playing = true,
    )
    val planBefore = planFor(base, tuning)

    val withReverb = base.copy(reverb = ReverbRoom.PLATE)
    coordinator.updateSoundState(withReverb)
    val planAfter = coordinator.currentPlan()

    assertEquals(ReverbRoom.PLATE, planAfter.reverb)
    assertEquals(planBefore.postEqGainsDb, planAfter.postEqGainsDb)
    assertEquals(planBefore.bassCutoffHz, planAfter.bassCutoffHz, 0.0001f)
    assertEquals(planBefore.bassGainDb, planAfter.bassGainDb, 0.0001f)
    assertEquals(planBefore.loudnessGainDb, planAfter.loudnessGainDb, 0.0001f)
    assertEquals(planBefore.virtualizerStrength, planAfter.virtualizerStrength)
    assertEquals(planBefore.leftGainDb, planAfter.leftGainDb, 0.0001f)
    assertEquals(planBefore.rightGainDb, planAfter.rightGainDb, 0.0001f)
    assertEquals(planBefore.headroomDb, planAfter.headroomDb, 0.0001f)
  }

  @Test
  fun `11 - UI status and EN AR FR copy accurately distinguish waiting, active, unavailable, create failed, and attach failed`() {
    val activeUi = buildPegelSoundUi(
      settings = PegelSettings(enabled = true, showReverb = true),
      state = SoundState(reverb = ReverbRoom.PLATE),
      customPresets = emptyList(),
      activeProfile = null,
      modified = false,
      runtimeStatus = PegelRuntimeStatus(
        masterEnabled = true,
        strategy = PegelSessionStrategy.GLOBAL_MIX_FALLBACK,
        chainStatus = ChainStatus(dynamics = true, virtualizer = true, reverb = false),
      ),
      notificationsAllowed = true,
      auxReverbStatus = AuxReverbStatus.ActiveAttached(ReverbRoom.PLATE, 55, 0.40f),
    )
    // Even if chainStatus.reverb is false (Global Mix fallback), AuxReverbStatus.ActiveAttached marks REVERB active!
    assertTrue(activeUi.effects.contains(PegelActiveEffect.REVERB))
    assertTrue(activeUi.reverbAvailable)

    val waitingUi = buildPegelSoundUi(
      settings = PegelSettings(enabled = true, showReverb = true),
      state = SoundState(reverb = ReverbRoom.SMALL_ROOM),
      customPresets = emptyList(),
      activeProfile = null,
      modified = false,
      runtimeStatus = PegelRuntimeStatus(
        masterEnabled = true,
        chainStatus = ChainStatus(dynamics = true, virtualizer = true, reverb = true),
      ),
      notificationsAllowed = true,
      auxReverbStatus = AuxReverbStatus.WaitingForAudioTrack(ReverbRoom.SMALL_ROOM),
    )
    // Even if chainStatus.reverb is true, WaitingForAudioTrack must NOT claim REVERB is active
    assertFalse(waitingUi.effects.contains(PegelActiveEffect.REVERB))

    listOf(
      com.example.ui.pegel.EnglishPegelStrings,
      com.example.ui.pegel.ArabicPegelStrings,
      com.example.ui.pegel.FrenchPegelStrings,
    ).forEach { strings ->
      assertTrue(strings.reverbStatusWaiting.isNotBlank())
      assertTrue(strings.reverbStatusActive(55, 40).contains("55"))
      assertTrue(strings.reverbStatusActive(55, 40).contains("40"))
      assertTrue(strings.reverbStatusUnavailable.isNotBlank())
      assertTrue(strings.reverbStatusCreateFailed("err").contains("err"))
      assertTrue(strings.reverbStatusAttachFailed("err2").contains("err2"))
    }
  }
}
