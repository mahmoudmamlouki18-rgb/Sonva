package com.example

import android.media.audiofx.PresetReverb
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import com.example.data.pegel.PegelPrefKeys
import com.example.data.pegel.PegelSessionPolicy
import com.example.data.pegel.PegelSettings
import com.example.data.pegel.PegelSettingsStore
import com.example.playback.AuxReverbEffectFactory
import com.example.playback.AuxReverbEffectHandle
import com.example.playback.AuxReverbPlayerSink
import com.example.playback.AuxReverbStatus
import com.example.playback.DEFAULT_AUX_REVERB_SEND_LEVEL
import com.example.playback.DEFAULT_AUX_REVERB_SEND_PERCENT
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
import com.example.ui.pegel.ArabicPegelStrings
import com.example.ui.pegel.EnglishPegelStrings
import com.example.ui.pegel.FrenchPegelStrings
import com.example.ui.pegel.sound.PegelActiveEffect
import com.example.ui.pegel.sound.activePegelEffects
import com.example.ui.pegel.sound.buildPegelSoundUi
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class SonvaAuxReverbTest {

  @get:Rule
  val tempFolder = TemporaryFolder()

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
  fun `1 and 2 - default send level is 40 percent and converts 0 40 70 100 accurately`() = runBlocking {
    assertEquals(40, PegelSettings.REVERB_SEND_DEFAULT_PERCENT)
    assertEquals(40, DEFAULT_AUX_REVERB_SEND_PERCENT)
    assertEquals(0.40f, DEFAULT_AUX_REVERB_SEND_LEVEL, 0.0001f)
    assertEquals(0.0f, SonvaAuxReverbController.percentToSendLevel(0), 0.0001f)
    assertEquals(0.40f, SonvaAuxReverbController.percentToSendLevel(40), 0.0001f)
    assertEquals(0.70f, SonvaAuxReverbController.percentToSendLevel(70), 0.0001f)
    assertEquals(1.0f, SonvaAuxReverbController.percentToSendLevel(100), 0.0001f)
    // Out-of-bounds values clamp cleanly
    assertEquals(0.0f, SonvaAuxReverbController.percentToSendLevel(-25), 0.0001f)
    assertEquals(1.0f, SonvaAuxReverbController.percentToSendLevel(250), 0.0001f)

    // Fresh store with no saved key defaults to 40%
    val dsFile = File(tempFolder.newFolder(), "default_send.preferences_pb")
    val dsScope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    val ds = PreferenceDataStoreFactory.create(scope = dsScope) { dsFile }
    val store = PegelSettingsStore(ds)
    assertEquals(40, store.readSnapshot().settings.reverbSendLevelPercent)
    assertEquals(40, store.reverbSendLevelPercentFlow.first())
    dsScope.coroutineContext[Job]!!.cancelAndJoin()
  }

  @Test
  fun `3 and 4 - updates AuxEffectInfo live while playing without recreating PresetReverb`() {
    val factory = FakeAuxReverbFactory(nextIdStart = 777)
    val sink = FakePlayerSink()
    val controller = SonvaAuxReverbController(effectFactory = factory, logger = {})

    controller.attachPlayer(sink, audioSessionId = 301, isPlaying = true)
    controller.updateConfig(room = ReverbRoom.MEDIUM_HALL, masterEnabled = true, isPlaying = true, audioSessionId = 301)
    assertEquals(listOf(777 to 0.40f), sink.appliedEvents)

    // Dragging slider live through 70%, 100%, and 15% updates AuxEffectInfo without recreating PresetReverb
    controller.setSendLevelPercent(70)
    controller.setSendLevelPercent(100)
    controller.setSendLevelPercent(15)

    assertEquals(1, factory.createdHandles.size)
    val handle = factory.createdHandles.single()
    assertEquals(1, handle.presetHistory.size) // preset not redundantly reset
    assertEquals(0, handle.releasedCount)
    assertEquals(
      listOf(777 to 0.40f, 777 to 0.70f, 777 to 1.00f, 777 to 0.15f),
      sink.appliedEvents,
    )

    val active = controller.status.value as AuxReverbStatus.ActiveAttached
    assertEquals(0.15f, active.sendLevel, 0.0001f)
    assertEquals(15, controller.currentSendLevelPercent())
  }

  @Test
  fun `5 - persists reverb send level in PegelSettingsStore and restores across restart and backup`() = runBlocking {
    val dsFile = File(tempFolder.newFolder(), "persist_send.preferences_pb")
    val scope1 = CoroutineScope(Dispatchers.IO + SupervisorJob())
    val store1 = PegelSettingsStore(PreferenceDataStoreFactory.create(scope = scope1) { dsFile })

    // Clamping on write
    store1.writeReverbSendLevelPercent(180)
    assertEquals(100, store1.readSnapshot().settings.reverbSendLevelPercent)
    store1.writeReverbSendLevelPercent(-15)
    assertEquals(0, store1.readSnapshot().settings.reverbSendLevelPercent)
    store1.writeReverbSendLevelPercent(70)

    val raw = store1.rawPreferences()
    assertEquals(70, raw[PegelPrefKeys.SONVA_REVERB_SEND_LEVEL_PERCENT])
    scope1.coroutineContext[Job]!!.cancelAndJoin()

    // Simulate app restart with a fresh DataStore + controller instance
    val scope2 = CoroutineScope(Dispatchers.IO + SupervisorJob())
    val store2 = PegelSettingsStore(PreferenceDataStoreFactory.create(scope = scope2) { dsFile })
    val restored = store2.readSnapshot()
    scope2.coroutineContext[Job]!!.cancelAndJoin()
    assertEquals(70, restored.settings.reverbSendLevelPercent)

    val factory = FakeAuxReverbFactory(nextIdStart = 880)
    val sink = FakePlayerSink()
    val controller = SonvaAuxReverbController(
      effectFactory = factory,
      initialSendLevelPercent = restored.settings.reverbSendLevelPercent,
      logger = {},
    )
    controller.attachPlayer(sink, audioSessionId = 410, isPlaying = true)
    controller.updateConfig(
      room = ReverbRoom.PLATE,
      masterEnabled = true,
      isPlaying = true,
      audioSessionId = 410,
      sendLevelPercent = restored.settings.reverbSendLevelPercent,
    )
    assertEquals(listOf(880 to 0.70f), sink.appliedEvents)

    // Also verify PegelSettings.normalized() clamps out-of-range persisted/backup values
    assertEquals(100, restored.settings.copy(reverbSendLevelPercent = 180).normalized().reverbSendLevelPercent)
    assertEquals(0, restored.settings.copy(reverbSendLevelPercent = -12).normalized().reverbSendLevelPercent)
  }

  @Test
  fun `6 and 7 - preserves custom send level across Pause Resume and AudioSessionId rebuild`() {
    val factory = FakeAuxReverbFactory(nextIdStart = 901)
    val sink = FakePlayerSink()
    val controller = SonvaAuxReverbController(effectFactory = factory, logger = {})
    controller.attachPlayer(sink, audioSessionId = 500, isPlaying = true)
    controller.updateConfig(
      room = ReverbRoom.LARGE_ROOM,
      masterEnabled = true,
      isPlaying = true,
      audioSessionId = 500,
      sendLevelPercent = 70,
    )
    assertEquals(listOf(901 to 0.70f), sink.appliedEvents)

    // Pause stops sending audio (0f + disable) while remembering 70%
    controller.onPlayingChanged(false)
    assertEquals(901 to 0f, sink.appliedEvents.last())
    assertFalse(factory.liveHandles.single().enabled)
    assertEquals(70, controller.currentSendLevelPercent())

    // Resume restores user's saved 70% (not 40%)
    controller.onPlayingChanged(true)
    assertEquals(901 to 0.70f, sink.appliedEvents.last())
    assertTrue(factory.liveHandles.single().enabled)

    // New AudioTrack / audioSessionIdChanged re-applies 70%
    val appliesBefore = sink.appliedEvents.size
    controller.onAudioSessionIdChanged(505)
    assertEquals(appliesBefore + 1, sink.appliedEvents.size)
    assertEquals(901 to 0.70f, sink.appliedEvents.last())
  }

  @Test
  fun `8 - stores send level while waiting for AudioTrack and applies once session arrives`() {
    val factory = FakeAuxReverbFactory(nextIdStart = 950)
    val controller = SonvaAuxReverbController(effectFactory = factory, logger = {})

    // Before player / AudioTrack exists
    controller.updateConfig(room = ReverbRoom.SMALL_ROOM, masterEnabled = true, isPlaying = false, audioSessionId = 0)
    controller.setSendLevelPercent(85)
    assertEquals(85, controller.currentSendLevelPercent())
    assertTrue(controller.status.value is AuxReverbStatus.WaitingForAudioTrack)
    assertTrue(factory.createdHandles.isEmpty())

    // Player attached while audioSessionId == 0
    val sink = FakePlayerSink()
    controller.attachPlayer(sink, audioSessionId = 0, isPlaying = true)
    assertTrue(controller.status.value is AuxReverbStatus.WaitingForAudioTrack)
    assertTrue(sink.appliedEvents.isEmpty())

    // AudioTrack created -> audioSessionId > 0 arrives -> applies stored 85%
    controller.onAudioSessionIdChanged(606)
    assertEquals(listOf(950 to 0.85f), sink.appliedEvents)
    val active = controller.status.value as AuxReverbStatus.ActiveAttached
    assertEquals(0.85f, active.sendLevel, 0.0001f)
  }

  @Test
  fun `9 - zero percent mutes reverb send without losing selected room or claiming audible reverb`() {
    val factory = FakeAuxReverbFactory(nextIdStart = 612)
    val sink = FakePlayerSink()
    val controller = SonvaAuxReverbController(effectFactory = factory, logger = {})

    controller.attachPlayer(sink, audioSessionId = 202, isPlaying = true)
    controller.updateConfig(room = ReverbRoom.LARGE_HALL, masterEnabled = true, isPlaying = true, audioSessionId = 202)
    assertTrue(controller.status.value is AuxReverbStatus.ActiveAttached)

    // Lower slider to 0% -> keeps room selected, sends 0f, disables wet send, does NOT release PresetReverb
    controller.setSendLevelPercent(0)
    assertEquals(AuxReverbStatus.ZeroSendMuted(ReverbRoom.LARGE_HALL), controller.status.value)
    assertEquals(612 to 0f, sink.appliedEvents.last())
    assertFalse(factory.liveHandles.single().enabled)
    assertEquals(0, factory.liveHandles.single().releasedCount)

    // UI must NOT include REVERB in Active Effects when send level is 0%
    val uiZero = buildPegelSoundUi(
      settings = PegelSettings(enabled = true, showReverb = true, reverbSendLevelPercent = 0),
      state = SoundState(reverb = ReverbRoom.LARGE_HALL),
      customPresets = emptyList(),
      activeProfile = null,
      modified = false,
      runtimeStatus = PegelRuntimeStatus(masterEnabled = true, chainStatus = ChainStatus(true, true, false)),
      notificationsAllowed = true,
      auxReverbStatus = controller.status.value,
    )
    assertFalse(uiZero.effects.contains(PegelActiveEffect.REVERB))
    assertEquals(0, uiZero.reverbSendLevelPercent)

    // Raise back to 70% -> reuses the same single PresetReverb handle without creating another
    controller.setSendLevelPercent(70)
    assertEquals(1, factory.createdHandles.size)
    assertEquals(612 to 0.70f, sink.appliedEvents.last())
    assertTrue(factory.liveHandles.single().enabled)
    assertTrue(controller.status.value is AuxReverbStatus.ActiveAttached)
  }

  @Test
  fun `10 and 11 - preserves other effects and PRIVATE_FIRST and detaches plus releases on NONE or shutdown`() {
    val createdChains = mutableListOf<RecordingChain>()
    val coordinator = PegelAudioCoordinator(
      chainFactory = object : EffectChainFactory {
        override fun create(sessionId: Int): EffectChain = RecordingChain(sessionId).also { createdChains += it }
      },
      logger = {},
      externalReverbManaged = true,
    )

    val baseSound = SoundState(
      eqOn = true,
      gainsDb = listOf(3f, 2f, 1f, 0f, -1f, 0f, 1f, 2f, 3f, 4f),
      bassOn = true,
      bassStrength = 0.75f,
      loudnessOn = true,
      loudnessStrength = 0.5f,
      virtualizerOn = true,
      virtualizerStrength = 0.65f,
      reverb = ReverbRoom.PLATE,
      balance = -0.4f,
    )
    val tuning = Tuning(bassCutoffHz = 110, bassMaxDb = 24, loudnessMaxDb = 20)
    coordinator.initialize(
      packageName = "com.example",
      audioSessionId = 1122,
      soundState = baseSound,
      tuning = tuning,
      sessionPolicy = PegelSessionPolicy.PRIVATE_FIRST,
      masterEnabled = true,
      playing = true,
    )

    val factory = FakeAuxReverbFactory(nextIdStart = 333)
    val sink = FakePlayerSink()
    val controller = SonvaAuxReverbController(effectFactory = factory, logger = {})
    controller.attachPlayer(sink, audioSessionId = 1122, isPlaying = true)
    controller.updateConfig(room = ReverbRoom.PLATE, masterEnabled = true, isPlaying = true, audioSessionId = 1122)
    controller.setSendLevelPercent(100)

    // PRIVATE_FIRST and all other effects remain completely intact
    assertEquals(PegelSessionStrategy.PRIVATE_SESSION, coordinator.status.value.strategy)
    assertEquals(Target.Players(listOf("com.example")), coordinator.status.value.target)
    assertEquals(ReverbRoom.NONE, createdChains.single().appliedPlans.last().first.reverb)
    val expectedPlan = planFor(baseSound, tuning)
    assertEquals(expectedPlan, coordinator.currentPlan())

    // Selecting NONE detaches and releases PresetReverb cleanly (distinct from ZeroSendMuted)
    val handle = factory.liveHandles.single()
    controller.updateConfig(room = ReverbRoom.NONE, masterEnabled = true, isPlaying = true, audioSessionId = 1122)
    assertEquals(AuxReverbStatus.Off, controller.status.value)
    assertEquals(1, handle.releasedCount)
    assertTrue(sink.clearCount >= 1)

    // Re-attach then shutdown -> releases cleanly
    controller.updateConfig(room = ReverbRoom.SMALL_ROOM, masterEnabled = true, isPlaying = true, audioSessionId = 1122)
    val handle2 = factory.liveHandles.single()
    val clearsBeforeShutdown = sink.clearCount
    controller.release()
    assertEquals(1, handle2.releasedCount)
    assertTrue(sink.clearCount > clearsBeforeShutdown)
    assertEquals(AuxReverbStatus.Off, controller.status.value)
  }

  @Test
  fun `12 - failure handling and EN AR FR labels for Reverb Send Level and ZeroSendMuted`() {
    val throwFactory = FakeAuxReverbFactory(throwOnCreate = true)
    val ctrlA = SonvaAuxReverbController(effectFactory = throwFactory, logger = {})
    ctrlA.attachPlayer(FakePlayerSink(), audioSessionId = 700, isPlaying = true)
    ctrlA.updateConfig(room = ReverbRoom.SMALL_ROOM, masterEnabled = true, isPlaying = true, audioSessionId = 700)
    assertTrue(ctrlA.status.value is AuxReverbStatus.CreationFailed)
    assertFalse(
      activePegelEffects(
        state = SoundState(reverb = ReverbRoom.SMALL_ROOM),
        status = ChainStatus(true, true, true),
        auxReverbStatus = ctrlA.status.value,
      ).contains(PegelActiveEffect.REVERB)
    )

    val noCtrlFactory = FakeAuxReverbFactory(nextIdStart = 701) { it.controlGranted = false }
    val ctrlB = SonvaAuxReverbController(effectFactory = noCtrlFactory, logger = {})
    ctrlB.attachPlayer(FakePlayerSink(), audioSessionId = 701, isPlaying = true)
    ctrlB.updateConfig(room = ReverbRoom.PLATE, masterEnabled = true, isPlaying = true, audioSessionId = 701)
    assertTrue(ctrlB.status.value is AuxReverbStatus.UnavailableOnDevice)

    val ctrlCFactory = FakeAuxReverbFactory(nextIdStart = 702)
    val ctrlC = SonvaAuxReverbController(effectFactory = ctrlCFactory, logger = {})
    ctrlC.attachPlayer(FakePlayerSink(), audioSessionId = 702, isPlaying = true)
    ctrlC.updateConfig(room = ReverbRoom.MEDIUM_ROOM, masterEnabled = true, isPlaying = true, audioSessionId = 702)
    assertTrue(ctrlC.status.value is AuxReverbStatus.ActiveAttached)
    ctrlCFactory.createdHandles.single().triggerControlLost()
    assertTrue(ctrlC.status.value is AuxReverbStatus.UnavailableOnDevice)

    assertEquals("Reverb Send Level", EnglishPegelStrings.reverbSendLevelTitle)
    assertEquals("مستوى إرسال الصدى", ArabicPegelStrings.reverbSendLevelTitle)
    assertEquals("Niveau d’envoi de la réverbération", FrenchPegelStrings.reverbSendLevelTitle)
    listOf(EnglishPegelStrings, ArabicPegelStrings, FrenchPegelStrings).forEach { s ->
      assertTrue(s.reverbStatusZeroSend.isNotBlank())
      assertTrue(s.reverbStatusActive(10, 70).contains("70"))
    }
  }
}
