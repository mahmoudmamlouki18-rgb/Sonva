package com.example.playback

import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioRouting
import android.media.AudioTrack
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.Log
import androidx.media3.common.AudioAttributes
import androidx.media3.common.util.UnstableApi
import androidx.media3.common.util.Util
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.DefaultAudioSink
import androidx.media3.exoplayer.audio.DefaultAudioTrackProvider
import java.util.concurrent.atomic.AtomicInteger

const val SONVA_AUX_TRACK_DIAG_TAG = "SonvaAuxTrackDiag"

internal fun safeDiagLog(msg: String) {
  try {
    Log.i(SONVA_AUX_TRACK_DIAG_TAG, msg)
  } catch (_: RuntimeException) {
    // Pure-JVM unit tests use android.jar stubs where android.util.Log is unmocked.
  }
}

/**
 * Interprets Android [AudioTrack] integer status codes returned by `attachAuxEffect` and
 * `setAuxEffectSendLevel` without modifying or throwing on error codes.
 */
fun interpretAudioTrackReturnCode(code: Int): String = when (code) {
  AudioTrack.SUCCESS -> "SUCCESS (0)"
  AudioTrack.ERROR_INVALID_OPERATION -> "ERROR_INVALID_OPERATION ($code)"
  AudioTrack.ERROR_BAD_VALUE -> "ERROR_BAD_VALUE ($code)"
  AudioTrack.ERROR_DEAD_OBJECT -> "ERROR_DEAD_OBJECT ($code)"
  AudioTrack.ERROR -> "ERROR ($code)"
  else -> "OTHER ($code)"
}

/**
 * Read-only formatter for [AudioDeviceInfo], guarding API 28+ `address` access for `minSdk = 24`.
 */
fun describeAudioDeviceInfo(device: AudioDeviceInfo?): String {
  if (device == null) return "none"
  val typeName = audioDeviceTypeName(device.type)
  val product = runCatching { device.productName?.toString()?.ifBlank { "unknown" } ?: "unknown" }
    .getOrDefault("unknown")
  val base = "id=${device.id},type=$typeName(${device.type}),name=$product"
  return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
    val addr = runCatching { device.address }.getOrNull().orEmpty()
    if (addr.isNotBlank()) "$base,addr=$addr" else base
  } else {
    base
  }
}

internal fun audioDeviceTypeName(type: Int): String = when (type) {
  AudioDeviceInfo.TYPE_BUILTIN_EARPIECE -> "BUILTIN_EARPIECE"
  AudioDeviceInfo.TYPE_BUILTIN_SPEAKER -> "BUILTIN_SPEAKER"
  AudioDeviceInfo.TYPE_WIRED_HEADSET -> "WIRED_HEADSET"
  AudioDeviceInfo.TYPE_WIRED_HEADPHONES -> "WIRED_HEADPHONES"
  AudioDeviceInfo.TYPE_LINE_ANALOG -> "LINE_ANALOG"
  AudioDeviceInfo.TYPE_LINE_DIGITAL -> "LINE_DIGITAL"
  AudioDeviceInfo.TYPE_BLUETOOTH_SCO -> "BLUETOOTH_SCO"
  AudioDeviceInfo.TYPE_BLUETOOTH_A2DP -> "BLUETOOTH_A2DP"
  AudioDeviceInfo.TYPE_HDMI -> "HDMI"
  AudioDeviceInfo.TYPE_HDMI_ARC -> "HDMI_ARC"
  AudioDeviceInfo.TYPE_USB_DEVICE -> "USB_DEVICE"
  AudioDeviceInfo.TYPE_USB_ACCESSORY -> "USB_ACCESSORY"
  AudioDeviceInfo.TYPE_DOCK -> "DOCK"
  AudioDeviceInfo.TYPE_USB_HEADSET -> "USB_HEADSET"
  AudioDeviceInfo.TYPE_HEARING_AID -> "HEARING_AID"
  AudioDeviceInfo.TYPE_BUILTIN_SPEAKER_SAFE -> "BUILTIN_SPEAKER_SAFE"
  AudioDeviceInfo.TYPE_BLE_HEADSET -> "BLE_HEADSET"
  AudioDeviceInfo.TYPE_BLE_SPEAKER -> "BLE_SPEAKER"
  AudioDeviceInfo.TYPE_HDMI_EARC -> "HDMI_EARC"
  AudioDeviceInfo.TYPE_BLE_BROADCAST -> "BLE_BROADCAST"
  else -> "TYPE_$type"
}

internal fun identityHex(instance: Any): String =
  "0x" + System.identityHashCode(instance).toUInt().toString(16)

/**
 * Resolved parameters mirroring Media3 1.5.1 `DefaultAudioTrackProvider.createAudioTrackV23`.
 */
@UnstableApi
data class DiagnosticAudioTrackParams(
  val audioAttributes: android.media.AudioAttributes,
  val audioFormat: AudioFormat,
  val bufferSizeInBytes: Int,
  val transferMode: Int,
  val sessionId: Int,
  val tunneling: Boolean,
  val offload: Boolean,
)

/**
 * Builds the exact `android.media.AudioAttributes` and [AudioFormat] used by Media3 1.5.1
 * `DefaultAudioTrackProvider` (including tunneling attributes when `config.tunneling == true`).
 */
@UnstableApi
fun resolveDiagnosticAudioTrackParams(
  config: AudioSink.AudioTrackConfig,
  audioAttributes: AudioAttributes,
  audioSessionId: Int,
): DiagnosticAudioTrackParams {
  val platformAttributes = if (config.tunneling) {
    android.media.AudioAttributes.Builder()
      .setContentType(android.media.AudioAttributes.CONTENT_TYPE_MOVIE)
      .setFlags(android.media.AudioAttributes.FLAG_HW_AV_SYNC)
      .setUsage(android.media.AudioAttributes.USAGE_MEDIA)
      .build()
  } else {
    audioAttributes.audioAttributesV21.audioAttributes
  }
  val audioFormat = Util.getAudioFormat(config.sampleRate, config.channelConfig, config.encoding)
  return DiagnosticAudioTrackParams(
    audioAttributes = platformAttributes,
    audioFormat = audioFormat,
    bufferSizeInBytes = config.bufferSize,
    transferMode = AudioTrack.MODE_STREAM,
    sessionId = audioSessionId,
    tunneling = config.tunneling,
    offload = config.offload,
  )
}

/**
 * Per-track diagnostic state & log formatter shared by [DiagnosticAudioTrack] and JVM unit tests.
 */
internal class AuxTrackDiagRecorder(
  val trackSeq: Int,
  val trackIdentity: String,
  private val logger: (String) -> Unit,
) {
  @Volatile var lastAttachedEffectId: Int = 0
    private set

  @Volatile var lastAttachResult: Int? = null
    private set

  @Volatile var lastSendLevel: Float? = null
    private set

  @Volatile var lastSendResult: Int? = null
    private set

  private val attachCalls = AtomicInteger(0)
  private val sendLevelCalls = AtomicInteger(0)

  fun onAttachAuxEffect(
    effectId: Int,
    result: Int,
    sessionId: Int,
    playState: Int,
    routedDeviceDesc: String,
    threadName: String = Thread.currentThread().name,
  ) {
    val callNo = attachCalls.incrementAndGet()
    lastAttachedEffectId = effectId
    lastAttachResult = result
    logger(
      "ATTACH_AUX_EFFECT trackSeq=#$trackSeq trackIdentity=$trackIdentity call=#$callNo " +
        "effectId=$effectId sessionId=$sessionId playState=$playState " +
        "result=$result (${interpretAudioTrackReturnCode(result)}) " +
        "routedDevice=[$routedDeviceDesc] thread=$threadName"
    )
  }

  fun onSetAuxEffectSendLevel(
    level: Float,
    result: Int,
    sessionId: Int,
    playState: Int,
    routedDeviceDesc: String,
    threadName: String = Thread.currentThread().name,
  ) {
    val callNo = sendLevelCalls.incrementAndGet()
    lastSendLevel = level
    lastSendResult = result
    val attachNote = lastAttachResult?.let(::interpretAudioTrackReturnCode) ?: "not_called"
    logger(
      "SET_AUX_SEND_LEVEL trackSeq=#$trackSeq trackIdentity=$trackIdentity call=#$callNo " +
        "sendLevel=$level lastAttachedEffectId=$lastAttachedEffectId (lastAttach=$attachNote) " +
        "sessionId=$sessionId playState=$playState " +
        "result=$result (${interpretAudioTrackReturnCode(result)}) " +
        "routedDevice=[$routedDeviceDesc] thread=$threadName"
    )
  }

  fun onLifecycleEvent(
    event: String,
    sessionId: Int,
    playState: Int,
    routedDeviceDesc: String,
    extra: String? = null,
    threadName: String = Thread.currentThread().name,
  ) {
    val suffix = if (extra.isNullOrBlank()) "" else " $extra"
    logger(
      "$event trackSeq=#$trackSeq trackIdentity=$trackIdentity sessionId=$sessionId " +
        "playState=$playState lastAttachedEffectId=$lastAttachedEffectId " +
        "lastSendLevel=$lastSendLevel routedDevice=[$routedDeviceDesc]$suffix thread=$threadName"
    )
  }
}

/**
 * TEMPORARY DIAGNOSTIC `AudioTrack` subclass created for and held directly by `DefaultAudioSink`.
 *
 * Preserves all native construction parameters (`AudioAttributes`, `AudioFormat`, `bufferSize`,
 * `MODE_STREAM`, `sessionId`) and forwards every method call to `super` **exactly once** without
 * altering return codes, throwing exceptions, retrying, or modifying PCM audio.
 */
@UnstableApi
class DiagnosticAudioTrack internal constructor(
  params: DiagnosticAudioTrackParams,
  val trackSeq: Int,
  private val logger: (String) -> Unit,
) : AudioTrack(
  params.audioAttributes,
  params.audioFormat,
  params.bufferSizeInBytes,
  params.transferMode,
  params.sessionId,
) {
  val trackIdentity: String = identityHex(this)
  private val recorder = AuxTrackDiagRecorder(
    trackSeq = trackSeq,
    trackIdentity = trackIdentity,
    logger = logger,
  )
  private var routingListener: AudioRouting.OnRoutingChangedListener? = null

  init {
    val listener = AudioRouting.OnRoutingChangedListener { router ->
      val deviceDesc = describeAudioDeviceInfo(runCatching { router.routedDevice }.getOrNull())
      recorder.onLifecycleEvent(
        event = "TRACK_ROUTING_CHANGED",
        sessionId = safeSessionId(),
        playState = safePlayState(),
        routedDeviceDesc = deviceDesc,
      )
    }
    val registered = runCatching {
      val mainLooper = Looper.getMainLooper()
      val handler = if (mainLooper != null) Handler(mainLooper) else null
      addOnRoutingChangedListener(listener, handler)
      true
    }.getOrDefault(false)
    if (registered) {
      routingListener = listener
    }
  }

  override fun attachAuxEffect(effectId: Int): Int {
    val result = super.attachAuxEffect(effectId)
    recorder.onAttachAuxEffect(
      effectId = effectId,
      result = result,
      sessionId = safeSessionId(),
      playState = safePlayState(),
      routedDeviceDesc = safeRoutedDeviceDesc(),
    )
    return result
  }

  override fun setAuxEffectSendLevel(level: Float): Int {
    val result = super.setAuxEffectSendLevel(level)
    recorder.onSetAuxEffectSendLevel(
      level = level,
      result = result,
      sessionId = safeSessionId(),
      playState = safePlayState(),
      routedDeviceDesc = safeRoutedDeviceDesc(),
    )
    return result
  }

  override fun play() {
    super.play()
    recorder.onLifecycleEvent(
      event = "TRACK_PLAY",
      sessionId = safeSessionId(),
      playState = safePlayState(),
      routedDeviceDesc = safeRoutedDeviceDesc(),
    )
  }

  override fun pause() {
    super.pause()
    recorder.onLifecycleEvent(
      event = "TRACK_PAUSE",
      sessionId = safeSessionId(),
      playState = safePlayState(),
      routedDeviceDesc = safeRoutedDeviceDesc(),
    )
  }

  override fun flush() {
    super.flush()
    recorder.onLifecycleEvent(
      event = "TRACK_FLUSH",
      sessionId = safeSessionId(),
      playState = safePlayState(),
      routedDeviceDesc = safeRoutedDeviceDesc(),
    )
  }

  override fun release() {
    val sid = safeSessionId()
    val ps = safePlayState()
    val routed = safeRoutedDeviceDesc()
    val listener = routingListener
    routingListener = null
    if (listener != null) {
      runCatching { removeOnRoutingChangedListener(listener) }
    }
    super.release()
    recorder.onLifecycleEvent(
      event = "TRACK_RELEASE",
      sessionId = sid,
      playState = ps,
      routedDeviceDesc = routed,
    )
  }

  private fun safeSessionId(): Int = runCatching { audioSessionId }.getOrDefault(-1)

  private fun safePlayState(): Int = runCatching { playState }.getOrDefault(-1)

  private fun safeRoutedDeviceDesc(): String =
    describeAudioDeviceInfo(runCatching { routedDevice }.getOrNull())
}

/**
 * Custom Media3 1.5.1 [DefaultAudioSink.AudioTrackProvider] installed directly on `DefaultAudioSink`
 * in `PlaybackService`.
 *
 * Returns a single [DiagnosticAudioTrack] instance per sink track allocation for standard PCM
 * tracks (`config.offload == false`) while preserving every default [AudioTrack] creation property.
 * If `config.offload == true` ever occurs, delegates to [DefaultAudioTrackProvider] (since
 * `AudioTrack`'s public constructor does not expose `setOffloadedPlayback(true)`) and logs it.
 */
@UnstableApi
class SonvaDiagnosticAudioTrackProvider internal constructor(
  private val logger: (String) -> Unit = ::safeDiagLog,
  private val offloadDelegate: DefaultAudioSink.AudioTrackProvider = DefaultAudioTrackProvider(),
  private val paramsResolver: (AudioSink.AudioTrackConfig, AudioAttributes, Int) -> DiagnosticAudioTrackParams? =
    ::resolveDiagnosticAudioTrackParams,
  private val trackFactory: (DiagnosticAudioTrackParams?, Int, (String) -> Unit) -> AudioTrack =
    { params, seq, log -> DiagnosticAudioTrack(requireNotNull(params), seq, log) },
) : DefaultAudioSink.AudioTrackProvider {

  constructor() : this(
    logger = ::safeDiagLog,
  )

  private val sequenceCounter = AtomicInteger(0)
  @Volatile private var previousTrackInfo: String? = null

  fun createdTrackCount(): Int = sequenceCounter.get()

  override fun getAudioTrack(
    audioTrackConfig: AudioSink.AudioTrackConfig,
    audioAttributes: AudioAttributes,
    audioSessionId: Int,
  ): AudioTrack {
    val seq = sequenceCounter.incrementAndGet()
    val prev = previousTrackInfo

    if (audioTrackConfig.offload) {
      val offloadedTrack = offloadDelegate.getAudioTrack(audioTrackConfig, audioAttributes, audioSessionId)
      val idHex = identityHex(offloadedTrack)
      val actualSid = runCatching { offloadedTrack.audioSessionId }.getOrDefault(-1)
      val routed = describeAudioDeviceInfo(runCatching { offloadedTrack.routedDevice }.getOrNull())
      previousTrackInfo = "seq=#$seq,id=$idHex,sessionId=$actualSid,offload=true"
      logger(
        "TRACK_CREATED_OFFLOAD_DELEGATED trackSeq=#$seq trackIdentity=$idHex " +
          "recreated=${prev != null} prevTrack=[${prev ?: "none"}] " +
          "requestedSessionId=$audioSessionId actualSessionId=$actualSid " +
          "sampleRate=${audioTrackConfig.sampleRate} channelConfig=0x${audioTrackConfig.channelConfig.toString(16)} " +
          "encoding=${audioTrackConfig.encoding} bufferSize=${audioTrackConfig.bufferSize} " +
          "tunneling=${audioTrackConfig.tunneling} offload=true " +
          "reason=AudioTrack_public_constructor_lacks_offload_flag " +
          "routedDevice=[$routed] thread=${Thread.currentThread().name}"
      )
      return offloadedTrack
    }

    val params = paramsResolver(audioTrackConfig, audioAttributes, audioSessionId)
    val track = trackFactory(params, seq, logger)
    val trackIdHex = (track as? DiagnosticAudioTrack)?.trackIdentity ?: identityHex(track)
    val actualSid = runCatching { track.audioSessionId }.getOrDefault(-1)
    val trackState = runCatching { track.state }.getOrDefault(-1)
    val routed = describeAudioDeviceInfo(runCatching { track.routedDevice }.getOrNull())
    previousTrackInfo = "seq=#$seq,id=$trackIdHex,sessionId=$actualSid"
    val usageDesc = params?.let { runCatching { it.audioAttributes.usage }.getOrNull() }?.toString() ?: "unknown"
    val contentDesc = params?.let { runCatching { it.audioAttributes.contentType }.getOrNull() }?.toString() ?: "unknown"
    val flagsDesc = params?.let { runCatching { "0x" + it.audioAttributes.flags.toString(16) }.getOrNull() } ?: "unknown"
    logger(
      "TRACK_CREATED trackSeq=#$seq trackIdentity=$trackIdHex " +
        "recreated=${prev != null} prevTrack=[${prev ?: "none"}] " +
        "requestedSessionId=$audioSessionId actualSessionId=$actualSid state=$trackState " +
        "sampleRate=${audioTrackConfig.sampleRate} " +
        "channelConfig=0x${audioTrackConfig.channelConfig.toString(16)} " +
        "encoding=${audioTrackConfig.encoding} bufferSize=${audioTrackConfig.bufferSize} " +
        "transferMode=MODE_STREAM(${params?.transferMode ?: AudioTrack.MODE_STREAM}) " +
        "tunneling=${params?.tunneling ?: audioTrackConfig.tunneling} " +
        "offload=${params?.offload ?: audioTrackConfig.offload} " +
        "usage=$usageDesc contentType=$contentDesc flags=$flagsDesc " +
        "routedDevice=[$routed] thread=${Thread.currentThread().name}"
    )
    return track
  }
}
