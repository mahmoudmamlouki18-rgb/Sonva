package com.example.playback

import android.content.Context
import android.content.Intent
import android.media.audiofx.BassBoost
import android.media.audiofx.DynamicsProcessing
import android.media.audiofx.Equalizer
import android.media.audiofx.Virtualizer
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.Log
import androidx.annotation.OptIn
import androidx.annotation.RequiresApi
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.session.MediaSession
import com.example.data.model.AudioTrack
import com.example.data.model.BassBoostMode
import com.example.data.model.EqualizerState
import com.example.data.model.PlaybackSnapshot
import com.example.data.model.QueueEntry
import com.example.data.model.QueueEntryOrigin
import com.example.data.model.QueueSource
import com.example.data.preferences.MediaPreferences
import com.example.data.preferences.UserPreferencesRepository
import com.example.data.pegel.PegelSettings
import com.example.data.pegel.PegelSettingsStore
import com.example.data.pegel.SonvaPegelDatabase
import com.example.data.pegel.SonvaPegelRepository
import com.example.playback.device.AutoApplyState
import com.example.playback.device.OutputDevice
import com.example.playback.device.SonvaAutoApply
import com.example.playback.device.SonvaDeviceWatcher
import com.example.playback.device.SonvaHeadphoneCatalog
import com.example.playback.pegel.SoundState
import com.example.playback.pegel.Tuning
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import java.io.File
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Central audio engine coordinator holding the Media3 ExoPlayer, MediaSession, Equalizer,
 * BassBoost, Virtualizer, Visualizer FFT engine, and reactive playback state.
 */
object MediaEngineHolder {

  private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
  private val mainHandler = Handler(Looper.getMainLooper())

  @Volatile var appContext: Context? = null
    private set
  @Volatile var player: ExoPlayer? = null
    private set
  @Volatile var mediaSession: MediaSession? = null
    private set

  private var dynamicsProcessing: Any? = null
  private var equalizer: Equalizer? = null
  private var bassBoost: BassBoost? = null
  private var virtualizer: Virtualizer? = null
  val visualizerEngine = AndroidVisualizerEngine()

  val pegelCoordinator = PegelAudioCoordinator(externalReverbManaged = true)
  val pegelStatus: StateFlow<PegelRuntimeStatus> = pegelCoordinator.status

  val auxReverbController = SonvaAuxReverbController()
  val auxReverbStatus: StateFlow<AuxReverbStatus> = auxReverbController.status

  @OptIn(UnstableApi::class)
  val dspAudioProcessor = SonvaDspAudioProcessor()

  @OptIn(UnstableApi::class)
  val pcmTapProcessor = SonvaPcmTapProcessor { samples, sampleRateHz ->
    visualizerEngine.onPcmSamples(samples, sampleRateHz)
  }

  @OptIn(UnstableApi::class)
  val masterVolumeProcessor = SonvaMasterVolumeAudioProcessor()

  @OptIn(UnstableApi::class)
  val diagnosticAudioTrackProvider = SonvaDiagnosticAudioTrackProvider()

  private val preEqCutoffsHz = floatArrayOf(
    45f, 90f, 180f, 355f, 710f, 1415f, 2830f, 5650f, 11300f, 20000f,
  )

  private var currentEqState = EqualizerState()
  @Volatile private var currentSoundState = SoundState()
  @Volatile private var currentPegelSettings = PegelSettings()
  @Volatile private var currentActiveProfileId: Long? = null

  private var pegelSettingsStore: PegelSettingsStore? = null
  private var pegelRepository: SonvaPegelRepository? = null
  private var deviceWatcher: SonvaDeviceWatcher? = null
  private var autoApply: SonvaAutoApply? = null
  @Volatile private var headphoneCatalog: SonvaHeadphoneCatalog? = null
  private var deviceWatcherJob: Job? = null
  private var playerListener: Player.Listener? = null

  private val _activeOutputDevice = MutableStateFlow<OutputDevice?>(null)
  val activeOutputDevice: StateFlow<OutputDevice?> = _activeOutputDevice.asStateFlow()

  private val _autoApplyState = MutableStateFlow(AutoApplyState())
  val autoApplyState: StateFlow<AutoApplyState> = _autoApplyState.asStateFlow()

  private val _masterVolumePercent = MutableStateFlow(PegelSettings.MASTER_VOLUME_DEFAULT_PERCENT)
  val masterVolumePercent: StateFlow<Int> = _masterVolumePercent.asStateFlow()

  private val _reverbSendLevelPercent = MutableStateFlow(PegelSettings.REVERB_SEND_DEFAULT_PERCENT)
  val reverbSendLevelPercent: StateFlow<Int> = _reverbSendLevelPercent.asStateFlow()

  @Volatile private var hasDirectDspPipeline = false
  @Volatile private var usePegelOnlyMode = false
  @Volatile private var visualizerRequested = false
  private var queueEntries: List<QueueEntry> = emptyList()
  @Volatile var currentQueueSource: QueueSource = QueueSource.UNKNOWN
    private set
  val currentQueueEntries: List<QueueEntry>
    get() = queueEntries
  private var sessionGeneration: Long = 0L
  private var favoriteIds: MutableSet<String> = mutableSetOf()
  private var repeatMode: Int = 0
  private var shuffleMode: Boolean = false
  private var lastRecordedPlayTrackId: String? = null

  private var onNotificationUpdate: (() -> Unit)? = null

  private val _playbackState = MutableStateFlow(PlaybackSnapshot())
  val playbackState: StateFlow<PlaybackSnapshot> = _playbackState.asStateFlow()

  fun ensureServiceStarted(context: Context) {
    val ctx = context.applicationContext
    appContext = ctx
    if (player != null) return
    val intent = Intent(ctx, PlaybackService::class.java)
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
      ctx.startForegroundService(intent)
    } else {
      ctx.startService(intent)
    }
  }

  @OptIn(UnstableApi::class)
  fun attach(
    context: Context,
    exoPlayer: ExoPlayer,
    session: MediaSession,
    notificationUpdater: () -> Unit,
    hasPcmTap: Boolean = false,
    hasDirectDsp: Boolean = false,
    usePegelOnly: Boolean = false,
  ) {
    val ctx = context.applicationContext
    playerListener?.let { prev -> runCatching { player?.removeListener(prev) } }
    deviceWatcherJob?.cancel()
    deviceWatcher?.stop()

    appContext = ctx
    player = exoPlayer
    mediaSession = session
    onNotificationUpdate = notificationUpdater
    visualizerEngine.hasPcmPipeline = hasPcmTap
    hasDirectDspPipeline = hasDirectDsp && !usePegelOnly
    usePegelOnlyMode = usePegelOnly

    if (usePegelOnly) {
      exoPlayer.volume = 1f
      val store = PegelSettingsStore(ctx)
      val pegelRepo = SonvaPegelRepository(
        db = SonvaPegelDatabase.getInstance(ctx),
        store = store,
      )
      pegelSettingsStore = store
      pegelRepository = pegelRepo

      masterVolumeProcessor.setMasterVolumePercent(currentPegelSettings.masterVolumePercent)
      _masterVolumePercent.value = currentPegelSettings.masterVolumePercent
      _reverbSendLevelPercent.value = currentPegelSettings.reverbSendLevelPercent

      pegelCoordinator.initialize(
        packageName = ctx.packageName,
        audioSessionId = exoPlayer.audioSessionId,
        soundState = currentSoundState,
        tuning = currentPegelSettings.tuning,
        sessionPolicy = currentPegelSettings.sessionPolicy,
        frameDurationMs = currentPegelSettings.frameDurationMs,
        masterEnabled = currentPegelSettings.enabled,
        playing = exoPlayer.isPlaying,
      )
      auxReverbController.setSendLevelPercent(currentPegelSettings.reverbSendLevelPercent)
      auxReverbController.attachExoPlayer(exoPlayer)
      auxReverbController.updateConfig(
        room = currentSoundState.reverb,
        masterEnabled = currentPegelSettings.enabled,
        isPlaying = exoPlayer.isPlaying,
        audioSessionId = exoPlayer.audioSessionId,
        sendLevelPercent = currentPegelSettings.reverbSendLevelPercent,
      )
    } else {
      dspAudioProcessor.updateState(currentEqState)
    }

    favoriteIds = MediaPreferences.loadFavorites(ctx)
    repeatMode = MediaPreferences.loadRepeatMode(ctx)
    shuffleMode = MediaPreferences.loadShuffleMode(ctx)
    applyModesToPlayer(exoPlayer)

    scope.launch {
      val repo = UserPreferencesRepository.getInstance(ctx)
      repo.ensureMigrated()
      val eq = repo.equalizerStateFlow.first()
      val dsFavs = repo.favoriteIdsFlow.first()
      if (dsFavs.isNotEmpty()) {
        favoriteIds = dsFavs.toMutableSet()
        MediaPreferences.saveFavorites(ctx, favoriteIds)
      } else if (favoriteIds.isNotEmpty()) {
        repo.syncFavorites(favoriteIds)
      }

      if (usePegelOnlyMode) {
        val pegelRepo = pegelRepository ?: SonvaPegelRepository(
          db = SonvaPegelDatabase.getInstance(ctx),
          store = pegelSettingsStore ?: PegelSettingsStore(ctx),
        ).also { pegelRepository = it }
        val store = pegelRepo.store
        pegelSettingsStore = store

        runCatching { pegelRepo.migrateLegacyEqIfNeeded() }
        val snap = store.readSnapshot()
        val volPercent = snap.settings.masterVolumePercent

        val watcher = SonvaDeviceWatcher(ctx, mainHandler)
        val applyEngine = SonvaAutoApply(
          repository = pegelRepo,
          catalogProvider = { getHeadphoneCatalog(ctx) },
          onApplySoundState = { nextSound, profileId ->
            mainHandler.post {
              currentSoundState = nextSound.normalized()
              currentActiveProfileId = profileId
              pegelCoordinator.updateSoundState(currentSoundState)
              auxReverbController.updateConfig(
                room = currentSoundState.reverb,
                masterEnabled = currentPegelSettings.enabled,
                isPlaying = player?.isPlaying == true,
                audioSessionId = player?.audioSessionId ?: 0,
              )
            }
          },
        )
        deviceWatcher = watcher
        autoApply = applyEngine

        mainHandler.post {
          currentEqState = eq
          currentPegelSettings = snap.settings
          currentSoundState = snap.working
          currentActiveProfileId = snap.activeProfileId
          masterVolumeProcessor.setMasterVolumePercent(volPercent)
          _masterVolumePercent.value = volPercent
          _reverbSendLevelPercent.value = snap.settings.reverbSendLevelPercent
          exoPlayer.volume = resolveSonvaPlayerVolume(usePegelOnly = true, eq)

          pegelCoordinator.initialize(
            packageName = ctx.packageName,
            audioSessionId = exoPlayer.audioSessionId,
            soundState = snap.working,
            tuning = snap.settings.tuning,
            sessionPolicy = snap.settings.sessionPolicy,
            frameDurationMs = snap.settings.frameDurationMs,
            masterEnabled = snap.settings.enabled,
            playing = exoPlayer.isPlaying,
          )
          auxReverbController.setSendLevelPercent(snap.settings.reverbSendLevelPercent)
          auxReverbController.attachExoPlayer(exoPlayer)
          auxReverbController.updateConfig(
            room = snap.working.reverb,
            masterEnabled = snap.settings.enabled,
            isPlaying = exoPlayer.isPlaying,
            audioSessionId = exoPlayer.audioSessionId,
            sendLevelPercent = snap.settings.reverbSendLevelPercent,
          )
          syncVisualizerPipeline()
          emitPlaybackState()
        }

        watcher.start()
        deviceWatcherJob = scope.launch {
          watcher.activeDevice.collect { device ->
            _activeOutputDevice.value = device
            val nextAutoState = applyEngine.onActiveDeviceChanged(device)
            _autoApplyState.value = nextAutoState
          }
        }
      } else {
        mainHandler.post {
          currentEqState = eq
          exoPlayer.volume = resolvedPlayerVolume(usePegelOnlyMode, eq)
          dspAudioProcessor.updateState(eq)
          attachAudioEffects(exoPlayer.audioSessionId)
          emitPlaybackState()
        }
      }
    }

    val listener = object : Player.Listener {
      override fun onAudioSessionIdChanged(audioSessionId: Int) {
        Log.i(
          SONVA_AUX_TRACK_DIAG_TAG,
          "PLAYER_AUDIO_SESSION_CHANGED newSessionId=$audioSessionId " +
            "isPlaying=${exoPlayer.isPlaying} playbackState=${exoPlayer.playbackState} " +
            "thread=${Thread.currentThread().name}"
        )
        if (usePegelOnlyMode) {
          pegelCoordinator.onAudioSessionIdChanged(audioSessionId)
          auxReverbController.onAudioSessionIdChanged(audioSessionId)
          syncVisualizerPipeline()
        } else {
          attachAudioEffects(audioSessionId)
        }
      }

      override fun onIsPlayingChanged(isPlaying: Boolean) {
        Log.i(
          SONVA_AUX_TRACK_DIAG_TAG,
          "PLAYER_IS_PLAYING_CHANGED isPlaying=$isPlaying " +
            "audioSessionId=${exoPlayer.audioSessionId} playbackState=${exoPlayer.playbackState} " +
            "posMs=${exoPlayer.currentPosition} thread=${Thread.currentThread().name}"
        )
        if (usePegelOnlyMode) {
          pegelCoordinator.onPlayingChanged(isPlaying)
          auxReverbController.onPlayingChanged(isPlaying)
        }
        if (isPlaying) {
          VideoPlaybackEngine.pauseIfPlaying()
          val current = currentTrackOrNull()
          if (current != null && current.id != lastRecordedPlayTrackId) {
            lastRecordedPlayTrackId = current.id
            scope.launch {
              UserPreferencesRepository.getInstance(ctx).recordTrackPlayed(current.id)
            }
          }
        } else {
          persistPlaybackProgress()
          visualizerEngine.resetToZero()
        }
        syncVisualizerPipeline()
        emitPlaybackState()
        onNotificationUpdate?.invoke()
      }

      override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
        Log.i(
          SONVA_AUX_TRACK_DIAG_TAG,
          "PLAYER_MEDIA_ITEM_TRANSITION mediaId=${mediaItem?.mediaId} reason=$reason " +
            "audioSessionId=${exoPlayer.audioSessionId} isPlaying=${exoPlayer.isPlaying} " +
            "thread=${Thread.currentThread().name}"
        )
        persistPlaybackProgress()
        val current = currentTrackOrNull()
        if (current != null && exoPlayer.isPlaying && current.id != lastRecordedPlayTrackId) {
          lastRecordedPlayTrackId = current.id
          scope.launch {
            UserPreferencesRepository.getInstance(ctx).recordTrackPlayed(current.id)
          }
        }
        emitPlaybackState()
        onNotificationUpdate?.invoke()
      }

      override fun onPositionDiscontinuity(
        oldPosition: Player.PositionInfo,
        newPosition: Player.PositionInfo,
        reason: Int,
      ) {
        Log.i(
          SONVA_AUX_TRACK_DIAG_TAG,
          "PLAYER_POSITION_DISCONTINUITY reason=$reason " +
            "oldPosMs=${oldPosition.positionMs} newPosMs=${newPosition.positionMs} " +
            "audioSessionId=${exoPlayer.audioSessionId} isPlaying=${exoPlayer.isPlaying} " +
            "thread=${Thread.currentThread().name}"
        )
      }

      override fun onPlaybackStateChanged(playbackState: Int) {
        Log.i(
          SONVA_AUX_TRACK_DIAG_TAG,
          "PLAYER_PLAYBACK_STATE_CHANGED state=$playbackState " +
            "audioSessionId=${exoPlayer.audioSessionId} isPlaying=${exoPlayer.isPlaying} " +
            "thread=${Thread.currentThread().name}"
        )
        if (usePegelOnlyMode) {
          when (playbackState) {
            Player.STATE_ENDED -> {
              pegelCoordinator.onPlaybackEnded()
              auxReverbController.onPlayingChanged(false)
            }
            Player.STATE_IDLE -> {
              pegelCoordinator.onPlaybackStopped()
              auxReverbController.onPlayingChanged(false)
            }
            else -> pegelCoordinator.checkControlHealth()
          }
        }
        emitPlaybackState()
        onNotificationUpdate?.invoke()
      }
    }
    playerListener = listener
    exoPlayer.addListener(listener)

    restoreLastSession(ctx)
    emitPlaybackState()
  }

  @OptIn(UnstableApi::class)
  fun releaseAudioEffects() {
    deviceWatcherJob?.cancel()
    deviceWatcherJob = null
    deviceWatcher?.stop()
    deviceWatcher = null
    autoApply = null
    playerListener?.let { prev -> runCatching { player?.removeListener(prev) } }
    playerListener = null

    pcmTapProcessor.tapEnabled = false
    masterVolumeProcessor.reset()
    visualizerEngine.release()
    auxReverbController.release()
    pegelCoordinator.shutdown()
    releaseDynamicsProcessing()
    runCatching { equalizer?.release() }
    runCatching { bassBoost?.release() }
    runCatching { virtualizer?.release() }
    equalizer = null
    bassBoost = null
    virtualizer = null
  }

  fun setVisualizerActive(active: Boolean) {
    visualizerRequested = active
    syncVisualizerPipeline()
  }

  @OptIn(UnstableApi::class)
  private fun syncVisualizerPipeline() {
    val playing = player?.isPlaying == true
    val eqEnabled = if (usePegelOnlyMode) currentPegelSettings.enabled else currentEqState.enabled
    val effective = visualizerRequested && eqEnabled
    visualizerEngine.setActive(effective)
    pcmTapProcessor.tapEnabled = effective && playing
    if (effective && playing) {
      val sid = player?.audioSessionId ?: 0
      if (sid != 0) visualizerEngine.attach(sid)
    }
  }

  fun getHeadphoneCatalog(context: Context): SonvaHeadphoneCatalog {
    headphoneCatalog?.let { return it }
    return synchronized(this) {
      headphoneCatalog ?: SonvaHeadphoneCatalog.loadFromAssets(context).also { headphoneCatalog = it }
    }
  }

  fun ensurePegelRepository(context: Context): SonvaPegelRepository {
    pegelRepository?.let { return it }
    return synchronized(this) {
      pegelRepository ?: run {
        val ctx = context.applicationContext
        appContext = ctx
        val store = pegelSettingsStore ?: PegelSettingsStore(ctx).also { pegelSettingsStore = it }
        SonvaPegelRepository(
          db = SonvaPegelDatabase.getInstance(ctx),
          store = store,
        ).also { pegelRepository = it }
      }
    }
  }

  fun ensureDeviceWatcher(context: Context): SonvaDeviceWatcher {
    deviceWatcher?.let { return it }
    return synchronized(this) {
      deviceWatcher ?: SonvaDeviceWatcher(context.applicationContext, mainHandler).also {
        it.start()
        deviceWatcher = it
      }
    }
  }

  /**
   * Updates SONVA's independent Master Volume (`0..180%`) live during playback without recreating
   * ExoPlayer, rejecting values outside `0..180%` with [IllegalArgumentException].
   */
  @OptIn(UnstableApi::class)
  fun setMasterVolumePercent(percent: Int, persist: Boolean = true) {
    masterVolumeProcessor.setMasterVolumePercent(percent)
    _masterVolumePercent.value = percent
    currentPegelSettings = currentPegelSettings.copy(masterVolumePercent = percent)
    if (usePegelOnlyMode) {
      player?.volume = 1f
    }
    if (persist) {
      val store = pegelSettingsStore ?: appContext?.let(::PegelSettingsStore)?.also { pegelSettingsStore = it }
      if (store != null) {
        scope.launch {
          store.writeMasterVolumePercent(percent)
        }
      }
    }
  }

  /**
   * Updates SONVA's auxiliary Reverb Send Level (`0..100%`) live without recreating `PresetReverb`.
   */
  fun setReverbSendLevelPercent(percent: Int, persist: Boolean = true) {
    val cleanPercent = percent.coerceIn(
      PegelSettings.REVERB_SEND_MIN_PERCENT,
      PegelSettings.REVERB_SEND_MAX_PERCENT,
    )
    _reverbSendLevelPercent.value = cleanPercent
    currentPegelSettings = currentPegelSettings.copy(reverbSendLevelPercent = cleanPercent)
    if (usePegelOnlyMode) {
      auxReverbController.setSendLevelPercent(cleanPercent)
    }
    if (persist) {
      val store = pegelSettingsStore ?: appContext?.let(::PegelSettingsStore)?.also { pegelSettingsStore = it }
      if (store != null) {
        scope.launch {
          store.writeReverbSendLevelPercent(cleanPercent)
        }
      }
    }
  }

  /**
   * Applies Pegel's full [SoundState] directly without SONVA scaling or truncation.
   */
  fun applySoundState(
    state: SoundState,
    activeProfileId: Long? = currentActiveProfileId,
    persist: Boolean = true,
  ) {
    val clean = state.normalized()
    currentSoundState = clean
    currentActiveProfileId = activeProfileId
    if (usePegelOnlyMode) {
      player?.volume = 1f
      pegelCoordinator.updateSoundState(clean)
      auxReverbController.updateConfig(
        room = clean.reverb,
        masterEnabled = currentPegelSettings.enabled,
        isPlaying = player?.isPlaying == true,
        audioSessionId = player?.audioSessionId ?: 0,
      )
    }
    if (persist) {
      val store = pegelSettingsStore ?: appContext?.let(::PegelSettingsStore)?.also { pegelSettingsStore = it }
      if (store != null) {
        scope.launch {
          store.writeWorking(clean, activeProfileId)
        }
      }
    }
  }

  /**
   * Applies full [PegelSettings] (master enable, session policy, tuning, frameDurationMs, and
   * masterVolumePercent), recreating DynamicsProcessing chains whenever `frameDurationMs` changes.
   */
  @OptIn(UnstableApi::class)
  fun applyPegelSettings(settings: PegelSettings, persist: Boolean = true) {
    val clean = settings.normalized()
    val previous = currentPegelSettings
    currentPegelSettings = clean

    masterVolumeProcessor.setMasterVolumePercent(clean.masterVolumePercent)
    _masterVolumePercent.value = clean.masterVolumePercent
    _reverbSendLevelPercent.value = clean.reverbSendLevelPercent

    if (usePegelOnlyMode) {
      player?.volume = 1f
      if (clean.frameDurationMs != previous.frameDurationMs) {
        pegelCoordinator.updateFrameDurationMs(clean.frameDurationMs)
      }
      if (clean.sessionPolicy != previous.sessionPolicy) {
        pegelCoordinator.updateSessionPolicy(clean.sessionPolicy)
      }
      if (clean.tuning != previous.tuning) {
        pegelCoordinator.updateTuning(clean.tuning)
      }
      if (clean.enabled != previous.enabled) {
        pegelCoordinator.setMasterEnabled(clean.enabled)
      }
      auxReverbController.updateConfig(
        room = currentSoundState.reverb,
        masterEnabled = clean.enabled,
        isPlaying = player?.isPlaying == true,
        audioSessionId = player?.audioSessionId ?: 0,
        sendLevelPercent = clean.reverbSendLevelPercent,
      )
    }
    syncVisualizerPipeline()

    if (persist) {
      val store = pegelSettingsStore ?: appContext?.let(::PegelSettingsStore)?.also { pegelSettingsStore = it }
      if (store != null) {
        scope.launch {
          store.writeSettings(clean)
        }
      }
    }
  }

  fun retryPrivateSession() {
    if (usePegelOnlyMode) {
      pegelCoordinator.retryPrivateSession()
    }
  }

  fun detachPlayers() {
    if (usePegelOnlyMode) {
      pegelCoordinator.detachPlayers()
    }
  }

  /**
   * Synchronizes in-memory DSP, coordinator, and Master Volume state directly from a persisted
   * [com.example.data.pegel.PegelStoredSnapshot] (for example after Discard, Profile Load, or Backup Restore).
   */
  @OptIn(UnstableApi::class)
  fun syncFromRepositorySnapshot(snapshot: com.example.data.pegel.PegelStoredSnapshot) {
    val cleanSettings = snapshot.settings.normalized()
    val cleanSound = snapshot.working.normalized()
    val previousSettings = currentPegelSettings

    currentPegelSettings = cleanSettings
    currentSoundState = cleanSound
    currentActiveProfileId = snapshot.activeProfileId

    masterVolumeProcessor.setMasterVolumePercent(cleanSettings.masterVolumePercent)
    _masterVolumePercent.value = cleanSettings.masterVolumePercent
    _reverbSendLevelPercent.value = cleanSettings.reverbSendLevelPercent

    if (usePegelOnlyMode) {
      player?.volume = 1f
      if (cleanSettings.frameDurationMs != previousSettings.frameDurationMs) {
        pegelCoordinator.updateFrameDurationMs(cleanSettings.frameDurationMs)
      }
      if (cleanSettings.sessionPolicy != previousSettings.sessionPolicy) {
        pegelCoordinator.updateSessionPolicy(cleanSettings.sessionPolicy)
      }
      pegelCoordinator.updateSoundAndTuning(
        soundState = cleanSound,
        tuning = cleanSettings.tuning,
        masterEnabled = cleanSettings.enabled,
      )
      auxReverbController.updateConfig(
        room = cleanSound.reverb,
        masterEnabled = cleanSettings.enabled,
        isPlaying = player?.isPlaying == true,
        audioSessionId = player?.audioSessionId ?: 0,
        sendLevelPercent = cleanSettings.reverbSendLevelPercent,
      )
    }
    syncVisualizerPipeline()
  }

  /**
   * Resolves the linear `ExoPlayer.volume`.
   *
   * In Pegel-only mode (`usePegelOnly = true`), `ExoPlayer.volume` is pinned to `1f` regardless of
   * `EqualizerState.enabled` or legacy `masterVolume` (which defaults to `0.7f`), preventing an
   * unintended -3.1 dB pre-attenuation and level jump when toggling the equalizer. Master Volume
   * is handled independently by [masterVolumeProcessor] (`0..180%`).
   */
  internal fun resolvedPlayerVolume(usePegelOnly: Boolean, state: EqualizerState): Float =
    resolveSonvaPlayerVolume(usePegelOnly, state)

  /**
   * Legacy UI bridge invoked by the pre-Phase-3 `EqualizerScreen` / `SonvaPlayerViewModel`.
   * Preserves `loudness`, `reverb`, `balance`, `bassMaxDb`, `loudnessMaxDb`, `frameDurationMs`,
   * `sessionPolicy`, and `sonva_master_volume_percent` untouched when mapping legacy EQ changes.
   */
  @OptIn(UnstableApi::class)
  fun applyEqualizerState(state: EqualizerState, persist: Boolean = true) {
    currentEqState = state
    player?.volume = resolveSonvaPlayerVolume(usePegelOnlyMode, state)
    if (usePegelOnlyMode) {
      val (mappedSound, mappedTuning) = SonvaLegacyEqAdapter.toPegelInputs(
        state = state,
        loudnessOn = currentSoundState.loudnessOn,
        loudnessStrength = currentSoundState.loudnessStrength,
        reverb = currentSoundState.reverb,
        tuningOverride = currentPegelSettings.tuning,
      )
      val preservedSound = mappedSound.copy(balance = currentSoundState.balance).normalized()
      currentSoundState = preservedSound
      currentPegelSettings = currentPegelSettings.copy(
        enabled = state.enabled,
        tuning = mappedTuning,
      )
      pegelCoordinator.updateSoundAndTuning(
        soundState = preservedSound,
        tuning = mappedTuning,
        masterEnabled = state.enabled,
      )
      auxReverbController.updateConfig(
        room = preservedSound.reverb,
        masterEnabled = state.enabled,
        isPlaying = player?.isPlaying == true,
        audioSessionId = player?.audioSessionId ?: 0,
      )
      if (persist) {
        val store = pegelSettingsStore ?: appContext?.let(::PegelSettingsStore)?.also { pegelSettingsStore = it }
        if (store != null) {
          val settingsSnapshot = currentPegelSettings
          val profileIdSnapshot = currentActiveProfileId
          scope.launch {
            store.writeSettings(settingsSnapshot)
            store.writeWorking(preservedSound, profileIdSnapshot)
          }
        }
      }
    } else {
      dspAudioProcessor.updateState(state)
      if (!hasDirectDspPipeline) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
          (dynamicsProcessing as? DynamicsProcessing)?.let { dp ->
            applyDynamicsProcessingBands(dp, state)
          }
        }
        equalizer?.let { applyEqualizerBands(it, state) }
        applyBassBoost(state)
        applyVirtualizer(state)
      }
    }

    syncVisualizerPipeline()

    if (persist) {
      appContext?.let { ctx ->
        scope.launch {
          UserPreferencesRepository.getInstance(ctx).saveEqualizerState(state)
        }
      }
    }
  }

  private fun attachAudioEffects(audioSessionId: Int) {
    if (usePegelOnlyMode) return
    if (audioSessionId == 0) return
    releaseDynamicsProcessing()
    runCatching { equalizer?.release() }
    runCatching { bassBoost?.release() }
    runCatching { virtualizer?.release() }
    equalizer = null
    bassBoost = null
    virtualizer = null

    if (hasDirectDspPipeline) {
      player?.volume = if (currentEqState.enabled) currentEqState.masterVolume.coerceIn(0f, 1f) else 1f
      syncVisualizerPipeline()
      return
    }

    val usingDynamicsProcessing = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
      attachDynamicsProcessing(audioSessionId, currentEqState)
    } else {
      false
    }

    if (!usingDynamicsProcessing) {
      runCatching {
        equalizer = Equalizer(0, audioSessionId).apply {
          enabled = currentEqState.enabled
          applyEqualizerBands(this, currentEqState)
        }
      }
      runCatching {
        bassBoost = BassBoost(0, audioSessionId).apply {
          enabled = currentEqState.enabled
        }
        applyBassBoost(currentEqState)
      }
    }

    runCatching {
      virtualizer = Virtualizer(0, audioSessionId).apply {
        enabled = currentEqState.enabled && currentEqState.virtualizerEnabled
      }
      applyVirtualizer(currentEqState)
    }

    player?.volume = if (currentEqState.enabled) currentEqState.masterVolume.coerceIn(0f, 1f) else 1f
    syncVisualizerPipeline()
  }

  private fun releaseDynamicsProcessing() {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
      runCatching { (dynamicsProcessing as? DynamicsProcessing)?.release() }
    }
    dynamicsProcessing = null
  }

  @RequiresApi(Build.VERSION_CODES.P)
  private fun attachDynamicsProcessing(audioSessionId: Int, state: EqualizerState): Boolean {
    return runCatching {
      val config = DynamicsProcessing.Config.Builder(
        DynamicsProcessing.VARIANT_FAVOR_FREQUENCY_RESOLUTION,
        2,
        true,   // PreEQ: 10-band EQ + directional Bass/Treble curve
        10,
        true,   // MBC: 3-band compressor isolating bass punch without pumping mids/highs
        3,
        true,   // PostEQ: 2-band anti-mud low-mid clarity trim
        2,
        true,   // Limiter: peak ceiling protection
      ).build()
      val dp = DynamicsProcessing(0, audioSessionId, config).apply {
        enabled = state.enabled
      }
      applyDynamicsProcessingBands(dp, state)
      dynamicsProcessing = dp
      true
    }.getOrDefault(false)
  }

  @RequiresApi(Build.VERSION_CODES.P)
  private fun applyDynamicsProcessingBands(dp: DynamicsProcessing, state: EqualizerState) {
    runCatching {
      dp.enabled = state.enabled

      // 0. Headroom InputGain compensation so boosted bass stays crisp and undistorted
      val bassDrive = state.bassDb.coerceIn(0f, 10f)
      val trebleDrive = state.trebleDb.coerceAtLeast(0f)
      val inputGainDb = if (state.enabled && (bassDrive > 0.5f || trebleDrive > 2f)) {
        -(bassDrive * 0.28f + trebleDrive * 0.12f).coerceIn(0f, 3.0f)
      } else {
        0f
      }
      dp.setInputGainAllChannelsTo(inputGainDb)

      // 1. PreEQ: 10 bands combining user faders + BassBoostMode curve + treble tilt
      val bands = EqualizerState.effectiveBandsDb(state)
      val preEq = DynamicsProcessing.Eq(true, state.enabled, 10)
      for (i in 0 until 10) {
        preEq.setBand(i, DynamicsProcessing.EqBand(state.enabled, preEqCutoffsHz[i], bands[i]))
      }
      dp.setPreEqAllChannelsTo(preEq)

      // 2. MBC: compress & tighten low frequencies only, keeping mids/vocals and highs untouched
      val bassActive = state.enabled && bassDrive > 0.1f
      val bassCutoffHz = when (state.bassMode) {
        BassBoostMode.DEEP -> 120f
        BassBoostMode.WARM -> 150f
        BassBoostMode.PUNCHY -> 185f
      }
      val mbc = DynamicsProcessing.Mbc(true, bassActive, 3)
      mbc.setBand(
        0,
        DynamicsProcessing.MbcBand(
          bassActive,
          bassCutoffHz,
          4f,     // fast attack preserves transient snap
          95f,    // smooth release
          if (bassActive) 2.5f else 1f,
          -15f,   // threshold dBFS
          6f,     // soft knee
          -90f,   // noise gate
          1f,     // expander ratio
          if (bassActive) (bassDrive * 0.22f).coerceIn(0f, 2.2f) else 0f,
          0f,
        ),
      )
      mbc.setBand(
        1,
        DynamicsProcessing.MbcBand(false, 3200f, 10f, 100f, 1f, 0f, 0f, -90f, 1f, 0f, 0f),
      )
      mbc.setBand(
        2,
        DynamicsProcessing.MbcBand(false, 20000f, 10f, 100f, 1f, 0f, 0f, -90f, 1f, 0f, 0f),
      )
      dp.setMbcAllChannelsTo(mbc)

      // 3. PostEQ: subtle anti-mud trim below 240Hz when Bass Booster is elevated
      val mudTrimDb = if (state.enabled && bassDrive > 1.5f) {
        -((bassDrive - 1.5f) * 0.24f).coerceIn(0f, 2.0f)
      } else {
        0f
      }
      val postEq = DynamicsProcessing.Eq(true, state.enabled && mudTrimDb < -0.05f, 2)
      postEq.setBand(0, DynamicsProcessing.EqBand(mudTrimDb < -0.05f, 240f, mudTrimDb))
      postEq.setBand(1, DynamicsProcessing.EqBand(false, 20000f, 0f))
      dp.setPostEqAllChannelsTo(postEq)

      // 4. Master anti-clipping Limiter
      val limiter = DynamicsProcessing.Limiter(
        true,
        state.enabled,
        0,
        2f,
        60f,
        10f,
        -1.2f,
        0f,
      )
      dp.setLimiterAllChannelsTo(limiter)
    }
  }

  private fun applyBassBoost(state: EqualizerState) {
    val boost = bassBoost ?: return
    runCatching {
      boost.enabled = state.enabled && state.bassDb > 0.1f
      val strength = ((state.bassDb.coerceIn(0f, 10f) / 10f) * 1000f)
        .roundToInt()
        .coerceIn(0, 1000)
        .toShort()
      if (boost.strengthSupported) boost.setStrength(strength)
    }
  }

  private fun applyVirtualizer(state: EqualizerState) {
    val virt = virtualizer ?: return
    runCatching {
      virt.enabled = state.enabled && state.virtualizerEnabled
      val strength = ((state.virtualBass.coerceIn(0f, 10f) / 10f) * 1000f)
        .roundToInt()
        .coerceIn(0, 1000)
        .toShort()
      if (virt.strengthSupported) virt.setStrength(strength)
    }
  }

  private fun applyEqualizerBands(eq: Equalizer, state: EqualizerState) {
    runCatching {
      eq.enabled = state.enabled
      val minMb = eq.bandLevelRange[0].toFloat()
      val maxMb = eq.bandLevelRange[1].toFloat()
      val nativeCount = eq.numberOfBands.toInt()
      if (nativeCount <= 0) return@runCatching

      val nativeCenterFreqs = IntArray(nativeCount) { idx -> eq.getCenterFreq(idx.toShort()) / 1000 }
      val mappedBands = mapUiBandsToNativeBands(
        uiBandsDb = state.bandsDb,
        bassDb = state.bassDb,
        trebleDb = state.trebleDb,
        nativeCenterFreqsHz = nativeCenterFreqs,
        bassMode = state.bassMode,
      )
      mappedBands.forEachIndexed { nativeIdx, db ->
        val levelMb = (db * 100f).coerceIn(minMb, maxMb).roundToInt().toShort()
        eq.setBandLevel(nativeIdx.toShort(), levelMb)
      }
    }
  }

  /**
   * Pure mapping function converting SONVA's 10 UI bands (32Hz–16kHz) + bass/treble tilt into
   * the device's N hardware Equalizer bands using nearest logarithmic center frequency aggregation.
   */
  fun mapUiBandsToNativeBands(
    uiBandsDb: List<Float>,
    bassDb: Float,
    trebleDb: Float,
    nativeCenterFreqsHz: IntArray,
    bassMode: BassBoostMode = BassBoostMode.WARM,
  ): List<Float> = EqualizerState.mapUiBandsToNativeBands(
    uiBandsDb = uiBandsDb,
    bassDb = bassDb,
    trebleDb = trebleDb,
    nativeCenterFreqsHz = nativeCenterFreqsHz,
    bassMode = bassMode,
  )

  private fun runOnPlayerLooper(p: ExoPlayer, action: () -> Unit) {
    val looper = p.applicationLooper
    if (Looper.myLooper() == looper) {
      action()
    } else {
      Handler(looper).post(action)
    }
  }

  private fun buildMediaItem(entry: QueueEntry): MediaItem {
    val track = entry.track
    val uri = buildTrackUri(track)
    return MediaItem.Builder()
      .setMediaId(entry.entryId)
      .setUri(uri)
      .setMediaMetadata(
        MediaMetadata.Builder()
          .setTitle(track.displayTitle)
          .setArtist(track.displayArtist)
          .setAlbumTitle(track.album)
          .build()
      )
      .build()
  }

  fun loadQueue(
    tracks: List<AudioTrack>,
    startIndex: Int,
    startPositionMs: Long = 0L,
    autoPlay: Boolean = true,
  ) {
    loadQueue(
      tracks = tracks,
      source = QueueSource.UNKNOWN,
      startIndex = startIndex,
      startPositionMs = startPositionMs,
      autoPlay = autoPlay,
    )
  }

  fun loadQueue(
    tracks: List<AudioTrack>,
    source: QueueSource,
    startIndex: Int,
    startPositionMs: Long = 0L,
    autoPlay: Boolean = true,
  ) {
    val p = player ?: return
    val ctx = appContext ?: return
    val gen = ++sessionGeneration
    runOnPlayerLooper(p) {
      if (player !== p || sessionGeneration != gen) return@runOnPlayerLooper
      val entries = tracks.map { QueueEntry.fromTrack(it, origin = QueueEntryOrigin.SOURCE_TRACK) }
      queueEntries = entries
      currentQueueSource = source
      val safeIndex = if (entries.isEmpty()) 0 else startIndex.coerceIn(0, entries.lastIndex)
      val safePos = startPositionMs.coerceAtLeast(0L)

      p.setMediaItems(entries.map(::buildMediaItem), safeIndex, safePos)
      p.prepare()
      p.playWhenReady = autoPlay

      MediaPreferences.saveQueueSession(ctx, queueEntries, currentQueueSource, safeIndex, safePos)
      emitPlaybackState()
      onNotificationUpdate?.invoke()
    }
  }

  fun playAllFromLibrary(tracks: List<AudioTrack>, source: QueueSource) {
    if (tracks.isEmpty()) return
    val p = player ?: return
    val ctx = appContext ?: return
    val gen = ++sessionGeneration
    runOnPlayerLooper(p) {
      if (player !== p || sessionGeneration != gen) return@runOnPlayerLooper
      val plan = QueueReorderResolver.resolvePlayAllPlan(source = source, currentRepeatMode = repeatMode)
      shuffleMode = plan.modes.shuffleMode
      repeatMode = plan.modes.repeatMode
      MediaPreferences.saveShuffleMode(ctx, shuffleMode)
      MediaPreferences.saveRepeatMode(ctx, repeatMode)
      applyModesToPlayer(p)

      val entries = tracks.map { QueueEntry.fromTrack(it, origin = QueueEntryOrigin.SOURCE_TRACK) }
      queueEntries = entries
      currentQueueSource = plan.source

      p.setMediaItems(entries.map(::buildMediaItem), plan.modes.startIndex, 0L)
      p.prepare()
      p.playWhenReady = true

      MediaPreferences.saveQueueSession(ctx, queueEntries, plan.source, plan.modes.startIndex, 0L)
      emitPlaybackState()
      onNotificationUpdate?.invoke()
    }
  }

  fun restoreLastSession(context: Context) {
    val p = player ?: return
    if (p.mediaItemCount > 0 || queueEntries.isNotEmpty()) return
    val restoreGen = sessionGeneration
    scope.launch {
      val outcome = MediaPreferences.loadQueueEntriesReady(context)
      if (outcome !is MediaPreferences.QueueLoadOutcome.Ready) return@launch
      val entries = outcome.entries
      if (entries.isEmpty()) return@launch
      val savedSource = MediaPreferences.loadQueueSource(context)
      val savedIndex = MediaPreferences.loadIndex(context).coerceIn(0, entries.lastIndex)
      val savedPos = MediaPreferences.loadPosition(context).coerceAtLeast(0L)

      val libraryOrder = if (savedSource == QueueSource.ALL_SONGS) {
        runCatching {
          val repo = UserPreferencesRepository.getInstance(context)
          repo.ensureMigrated()
          repo.allTracksCustomOrderFlow.first()
        }.getOrDefault(emptyList())
      } else {
        emptyList()
      }

      val (finalEntries, finalIndex) = if (savedSource == QueueSource.ALL_SONGS && libraryOrder.isNotEmpty()) {
        val currentEntryId = entries[savedIndex].entryId
        when (
          val reconciled = QueueReorderResolver.reconcileRestoredQueueWithLibraryOrder(
            entries = entries,
            source = savedSource,
            currentEntryId = currentEntryId,
            libraryOrderIds = libraryOrder,
          )
        ) {
          is QueueReorderResolver.ReconcileResult.Reconciled -> {
            MediaPreferences.saveQueueSessionCommitted(
              context = context,
              entries = reconciled.entries,
              source = savedSource,
              index = reconciled.newCurrentIndex,
              positionMs = savedPos,
            )
            reconciled.entries to reconciled.newCurrentIndex
          }
          QueueReorderResolver.ReconcileResult.Unchanged -> entries to savedIndex
        }
      } else {
        entries to savedIndex
      }

      runOnPlayerLooper(p) {
        if (player !== p || sessionGeneration != restoreGen) return@runOnPlayerLooper
        if (p.mediaItemCount > 0 || queueEntries.isNotEmpty()) return@runOnPlayerLooper

        queueEntries = finalEntries
        currentQueueSource = savedSource
        p.setMediaItems(finalEntries.map(::buildMediaItem), finalIndex, savedPos)
        p.prepare()
        p.playWhenReady = false

        emitPlaybackState()
        onNotificationUpdate?.invoke()
      }
    }
  }

  fun playNext(track: AudioTrack) {
    val p = player ?: return
    val ctx = appContext ?: return
    if (queueEntries.isEmpty() || p.mediaItemCount == 0) {
      loadQueue(listOf(track), QueueSource.UNKNOWN, 0, 0L, autoPlay = true)
      return
    }
    sessionGeneration++
    runOnPlayerLooper(p) {
      if (player !== p) return@runOnPlayerLooper
      val insertIndex = (p.currentMediaItemIndex + 1).coerceIn(0, queueEntries.size)
      val injected = QueueEntry.fromTrack(track, origin = QueueEntryOrigin.PLAY_NEXT_INJECTED)
      queueEntries = queueEntries.toMutableList().also { it.add(insertIndex, injected) }

      p.addMediaItem(insertIndex, buildMediaItem(injected))
      MediaPreferences.saveQueueSession(
        context = ctx,
        entries = queueEntries,
        source = currentQueueSource,
        index = p.currentMediaItemIndex.coerceAtLeast(0),
        positionMs = p.currentPosition.coerceAtLeast(0L),
      )
      emitPlaybackState()
      onNotificationUpdate?.invoke()
    }
  }

  fun jumpToQueueIndex(index: Int) {
    val p = player ?: return
    val ctx = appContext ?: return
    runOnPlayerLooper(p) {
      if (player !== p || index !in queueEntries.indices) return@runOnPlayerLooper
      if (p.mediaItemCount != queueEntries.size) {
        val preservedSource = currentQueueSource
        val preservedEntries = queueEntries
        sessionGeneration++
        p.setMediaItems(preservedEntries.map(::buildMediaItem), index, 0L)
        p.prepare()
        VideoPlaybackEngine.pauseIfPlaying()
        p.playWhenReady = true
        MediaPreferences.saveQueueSession(ctx, preservedEntries, preservedSource, index, 0L)
      } else {
        VideoPlaybackEngine.pauseIfPlaying()
        p.seekTo(index, 0L)
        p.play()
        MediaPreferences.saveQueueSession(ctx, queueEntries, currentQueueSource, index, 0L)
      }
      emitPlaybackState()
      onNotificationUpdate?.invoke()
    }
  }

  fun syncLibraryTrackMove(
    movedTrackId: String,
    newLibraryOrderIds: List<String>,
    onResult: ((Boolean) -> Unit)? = null,
  ) {
    val p = player ?: run {
      onResult?.invoke(false)
      return
    }
    val ctx = appContext ?: run {
      onResult?.invoke(false)
      return
    }
    runOnPlayerLooper(p) {
      if (player !== p) {
        onResult?.invoke(false)
        return@runOnPlayerLooper
      }
      if (!p.isCommandAvailable(Player.COMMAND_CHANGE_MEDIA_ITEMS)) {
        onResult?.invoke(false)
        return@runOnPlayerLooper
      }
      if (p.mediaItemCount != queueEntries.size) {
        onResult?.invoke(false)
        return@runOnPlayerLooper
      }
      val liveCurrentIndex = p.currentMediaItemIndex
      val decision = QueueReorderResolver.resolveLibraryTrackMove(
        queueEntries = queueEntries,
        queueSource = currentQueueSource,
        currentQueueIndex = liveCurrentIndex,
        movedTrackId = movedTrackId,
        newLibraryOrderIds = newLibraryOrderIds,
      )
      when (decision) {
        is QueueReorderResolver.MoveDecision.Ignored -> {
          onResult?.invoke(false)
        }
        is QueueReorderResolver.MoveDecision.Move -> {
          val expectedFromEntry = queueEntries[decision.fromIndex]
          val playerFromId = p.getMediaItemAt(decision.fromIndex).mediaId
          if (playerFromId != expectedFromEntry.entryId) {
            onResult?.invoke(false)
            return@runOnPlayerLooper
          }
          val moved = runCatching {
            p.moveMediaItem(decision.fromIndex, decision.toIndex)
            true
          }.getOrDefault(false)
          if (!moved) {
            onResult?.invoke(false)
            return@runOnPlayerLooper
          }
          val afterIndex = p.currentMediaItemIndex
          if (liveCurrentIndex in queueEntries.indices) {
            val expectedEntryId = queueEntries[liveCurrentIndex].entryId
            if (afterIndex !in decision.updatedEntries.indices ||
              decision.updatedEntries[afterIndex].entryId != expectedEntryId
            ) {
              onResult?.invoke(false)
              return@runOnPlayerLooper
            }
          }
          queueEntries = decision.updatedEntries
          MediaPreferences.saveQueueSession(
            context = ctx,
            entries = queueEntries,
            source = currentQueueSource,
            index = afterIndex.coerceAtLeast(0),
            positionMs = p.currentPosition.coerceAtLeast(0L),
          )
          emitPlaybackState()
          onNotificationUpdate?.invoke()
          onResult?.invoke(true)
        }
      }
    }
  }

  fun togglePlayPause() {
    val p = player ?: return
    if (p.isPlaying) {
      p.pause()
    } else {
      VideoPlaybackEngine.pauseIfPlaying()
      p.play()
    }
    emitPlaybackState()
    onNotificationUpdate?.invoke()
  }

  fun play() {
    val p = player ?: return
    VideoPlaybackEngine.pauseIfPlaying()
    p.play()
    emitPlaybackState()
    onNotificationUpdate?.invoke()
  }

  fun pause() {
    player?.pause()
    emitPlaybackState()
    onNotificationUpdate?.invoke()
  }

  fun next() {
    val p = player ?: return
    if (p.hasNextMediaItem()) p.seekToNextMediaItem()
    else if (p.mediaItemCount > 0) p.seekTo(0, 0L)
    p.play()
    emitPlaybackState()
    onNotificationUpdate?.invoke()
  }

  fun previous() {
    val p = player ?: return
    if (p.currentPosition > 3000L) {
      p.seekTo(0L)
    } else if (p.hasPreviousMediaItem()) {
      p.seekToPreviousMediaItem()
    } else if (p.mediaItemCount > 0) {
      p.seekTo(p.mediaItemCount - 1, 0L)
    }
    p.play()
    emitPlaybackState()
    onNotificationUpdate?.invoke()
  }

  fun seekTo(positionMs: Long) {
    val p = player ?: return
    p.seekTo(positionMs.coerceAtLeast(0L))
    persistPlaybackProgress()
    emitPlaybackState()
  }

  fun cycleRepeatMode(): Int {
    val next = (repeatMode + 1) % 3
    setRepeatMode(next)
    return next
  }

  fun setRepeatMode(mode: Int) {
    repeatMode = mode.coerceIn(0, 2)
    player?.let(::applyModesToPlayer)
    appContext?.let { MediaPreferences.saveRepeatMode(it, repeatMode) }
    emitPlaybackState()
    onNotificationUpdate?.invoke()
  }

  fun toggleShuffleMode(): Boolean {
    setShuffleMode(!shuffleMode)
    return shuffleMode
  }

  fun setShuffleMode(on: Boolean) {
    shuffleMode = on
    player?.let(::applyModesToPlayer)
    appContext?.let { MediaPreferences.saveShuffleMode(it, shuffleMode) }
    emitPlaybackState()
    onNotificationUpdate?.invoke()
  }

  private fun applyModesToPlayer(p: ExoPlayer) {
    p.repeatMode = when (repeatMode) {
      1 -> Player.REPEAT_MODE_ONE
      2 -> Player.REPEAT_MODE_ALL
      else -> Player.REPEAT_MODE_OFF
    }
    p.shuffleModeEnabled = shuffleMode
  }

  fun toggleFavoriteForCurrent(): Boolean {
    val id = currentTrackOrNull()?.id ?: return false
    return toggleFavoriteById(id)
  }

  fun toggleFavoriteById(id: String): Boolean {
    if (id.isBlank()) return false
    val nowFav = if (favoriteIds.contains(id)) {
      favoriteIds.remove(id)
      false
    } else {
      favoriteIds.add(id)
      true
    }
    appContext?.let { ctx ->
      val snapshotFavs = favoriteIds.toSet()
      MediaPreferences.saveFavorites(ctx, snapshotFavs)
      scope.launch {
        UserPreferencesRepository.getInstance(ctx).syncFavorites(snapshotFavs)
      }
    }
    emitPlaybackState()
    onNotificationUpdate?.invoke()
    return nowFav
  }

  fun persistPlaybackProgress() {
    val ctx = appContext ?: return
    val p = player ?: return
    if (queueEntries.isEmpty() || p.mediaItemCount == 0) return
    MediaPreferences.saveIndex(ctx, p.currentMediaItemIndex.coerceAtLeast(0))
    MediaPreferences.savePosition(ctx, p.currentPosition.coerceAtLeast(0L))
  }

  fun currentTrackOrNull(): AudioTrack? {
    val idx = player?.currentMediaItemIndex ?: -1
    return if (idx in queueEntries.indices) queueEntries[idx].track else null
  }

  fun emitPlaybackState() {
    val p = player
    val idx = p?.currentMediaItemIndex ?: -1
    val current = if (idx in queueEntries.indices) queueEntries[idx].track else null
    val duration = (p?.duration ?: 0L).let { if (it < 0L) (current?.durationMs ?: 0L) else it }
    _playbackState.value = PlaybackSnapshot(
      playing = p?.isPlaying ?: false,
      positionMs = (p?.currentPosition ?: 0L).coerceAtLeast(0L),
      durationMs = duration.coerceAtLeast(0L),
      bufferedPositionMs = (p?.bufferedPosition ?: 0L).coerceAtLeast(0L),
      currentIndex = idx,
      currentTrack = current,
      repeatMode = repeatMode,
      shuffleMode = shuffleMode,
      isFavorite = current != null && favoriteIds.contains(current.id),
      favoriteIds = favoriteIds.toSet(),
      queue = queueEntries.map { it.track },
    )
  }

  private fun buildTrackUri(track: AudioTrack): Uri {
    val path = track.path
    return if (!path.isNullOrBlank() && File(path).exists()) {
      Uri.fromFile(File(path))
    } else {
      Uri.parse(track.uri)
    }
  }
}

/**
 * Resolves the linear `ExoPlayer.volume`.
 *
 * In Pegel-only mode (`usePegelOnly = true`), `ExoPlayer.volume` is pinned to `1f` regardless of
 * `EqualizerState.enabled` or legacy `masterVolume` (which defaults to `0.7f`), preventing an
 * unintended -3.1 dB pre-attenuation and level jump when toggling the equalizer. Legacy
 * `masterVolume` temporarily has no effect in Pegel mode until `EqualizerScreen` is rebuilt.
 */
internal fun resolveSonvaPlayerVolume(usePegelOnly: Boolean, state: EqualizerState): Float =
  if (usePegelOnly) 1f else if (state.enabled) state.masterVolume.coerceIn(0f, 1f) else 1f

