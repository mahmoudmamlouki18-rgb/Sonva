package com.example.data.preferences

import android.content.Context
import android.net.Uri
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.doublePreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.example.data.model.AppLanguage
import com.example.data.model.BackgroundSettings
import com.example.data.model.BassBoostMode
import com.example.data.model.EqualizerState
import com.example.data.model.LyricLine
import com.example.data.model.NotificationSettings
import com.example.data.model.NotificationToneOption
import com.example.data.model.SonvaThemeMode
import com.example.data.model.SortDirection
import com.example.data.model.VideoIdentityRecord
import com.example.data.model.VideoSortField
import com.example.data.model.VideoSortSpec
import com.example.data.model.VideoViewMode
import com.example.data.model.VisualizerStyle
import com.example.data.model.VolumeSyncState
import com.example.security.HiddenVaultCrypto
import com.example.security.VaultLockoutRecord
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException

internal val Context.sonvaDataStore: DataStore<Preferences> by preferencesDataStore(name = "sonva_prefs")

enum class StartupDestination {
  SPLASH,
  WELCOME,
  HOME,
}

data class StartupDecision(
  val destination: StartupDestination,
  val welcomeShown: Boolean,
)

class UserPreferencesRepository private constructor(
  private val appContext: Context,
  private val dataStore: DataStore<Preferences> = appContext.sonvaDataStore,
  autoMigrate: Boolean = true,
) {

  private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

  init {
    if (autoMigrate) {
      scope.launch {
        ensureMigrated()
      }
    }
  }

  suspend fun ensureMigrated() {
    try {
      dataStore.edit { prefs ->
        LegacyFlutterPrefsMigrator.migrateInto(appContext, prefs)
      }
    } catch (e: CancellationException) {
      throw e
    } catch (_: Throwable) {
      // Safe fallback: allow app startup to continue even if DataStore migration fails.
    }
  }

  private val safeData: Flow<Preferences> = dataStore.data.catch { e ->
    if (e is IOException) emit(emptyPreferences()) else throw e
  }

  val appLaunchedBeforeFlow: Flow<Boolean> = safeData.map {
    it[UserPrefKeys.APP_LAUNCHED_BEFORE] == true
  }

  val welcomeShownFlow: Flow<Boolean> = safeData.map { it[UserPrefKeys.WELCOME_SHOWN] == true }

  /**
   * Resolves initial app destination from real DataStore state (including legacy migration)
   * and durably records `app_launched_before = true` on first launch before returning.
   * Existing users who already have `welcome_shown_v1 = true` skip Splash cleanly.
   */
  suspend fun resolveAndMarkStartupState(): StartupDecision {
    var destination = StartupDestination.SPLASH
    var welcomeShown = false
    var resolvedFromWrite = false

    try {
      dataStore.edit { prefs ->
        LegacyFlutterPrefsMigrator.migrateInto(appContext, prefs)
        val isWelcomeShown = prefs[UserPrefKeys.WELCOME_SHOWN] == true
        val launchedRaw = prefs[UserPrefKeys.APP_LAUNCHED_BEFORE]
        val launchedBefore = (launchedRaw == true) || (launchedRaw == null && isWelcomeShown)

        if (launchedRaw != true) {
          prefs[UserPrefKeys.APP_LAUNCHED_BEFORE] = true
        }

        welcomeShown = isWelcomeShown
        destination = when {
          !launchedBefore -> StartupDestination.SPLASH
          !isWelcomeShown -> StartupDestination.WELCOME
          else -> StartupDestination.HOME
        }
        resolvedFromWrite = true
      }
    } catch (e: CancellationException) {
      throw e
    } catch (_: Throwable) {
      resolvedFromWrite = false
    }

    if (!resolvedFromWrite) {
      val fallbackPrefs = try {
        safeData.first()
      } catch (e: CancellationException) {
        throw e
      } catch (_: Throwable) {
        emptyPreferences()
      }
      val isWelcomeShown = fallbackPrefs[UserPrefKeys.WELCOME_SHOWN] == true
      val launchedRaw = fallbackPrefs[UserPrefKeys.APP_LAUNCHED_BEFORE]
      val launchedBefore = (launchedRaw == true) || (launchedRaw == null && isWelcomeShown)
      welcomeShown = isWelcomeShown
      destination = when {
        !launchedBefore -> StartupDestination.SPLASH
        !isWelcomeShown -> StartupDestination.WELCOME
        else -> StartupDestination.HOME
      }
    }

    return StartupDecision(
      destination = destination,
      welcomeShown = welcomeShown,
    )
  }

  val userNameFlow: Flow<String> = safeData.map { it[UserPrefKeys.USER_NAME].orEmpty() }

  val languageFlow: Flow<AppLanguage> = safeData.map {
    AppLanguage.fromCode(it[UserPrefKeys.APP_LANGUAGE])
  }

  val themeModeFlow: Flow<SonvaThemeMode> = safeData.map {
    SonvaThemeMode.fromWireName(it[UserPrefKeys.THEME_MODE])
  }

  val backgroundSettingsFlow: Flow<BackgroundSettings> = safeData.map { prefs ->
    val path = prefs[UserPrefKeys.BACKGROUND_IMAGE_PATH]?.takeIf { p ->
      p.isNotBlank() && File(p).exists()
    }
    BackgroundSettings(
      imagePath = path,
      opacity = (prefs[UserPrefKeys.BACKGROUND_OPACITY] ?: 0.28).toFloat().coerceIn(0f, 0.85f),
      blur = (prefs[UserPrefKeys.BACKGROUND_BLUR] ?: 0.0).toFloat().coerceIn(0f, 20f),
      accentColorArgb = prefs[UserPrefKeys.ACCENT_COLOR_ARGB] ?: 0xFFFF9D2EL,
    )
  }

  val favoriteIdsFlow: Flow<Set<String>> = safeData.map { prefs ->
    prefs[UserPrefKeys.FAVORITE_IDS] ?: MediaPreferences.loadFavorites(appContext)
  }

  val playCountsFlow: Flow<Map<String, Int>> = safeData.map { prefs ->
    decodeKeyCountList(prefs[UserPrefKeys.PLAY_COUNTS_LIST_JSON])
  }

  val lastPlayedAtFlow: Flow<Map<String, Long>> = safeData.map { prefs ->
    decodeKeyLongList(prefs[UserPrefKeys.LAST_PLAYED_AT_LIST_JSON])
  }

  val allTracksCustomOrderFlow: Flow<List<String>> = safeData.map { prefs ->
    decodeJsonStringList(prefs[UserPrefKeys.ALL_TRACKS_ORDER])
  }

  val reorderHintShownFlow: Flow<Boolean> = safeData.map { prefs ->
    prefs[UserPrefKeys.REORDER_HINT_SHOWN] == true
  }

  val customPlaylistNamesFlow: Flow<List<String>> = safeData.map { prefs ->
    decodeJsonStringList(prefs[UserPrefKeys.CUSTOM_PLAYLIST_NAMES])
  }

  val customPlaylistsMapFlow: Flow<Map<String, List<String>>> = safeData.map { prefs ->
    val names = decodeJsonStringList(prefs[UserPrefKeys.CUSTOM_PLAYLIST_NAMES])
    linkedMapOf<String, List<String>>().apply {
      names.forEach { name ->
        val raw = prefs[stringPreferencesKey("playlist_tracks_$name")]
        put(name, decodeJsonStringList(raw))
      }
    }
  }

  val lyricsAvailableCountFlow: Flow<Int> = safeData.map { prefs ->
    prefs[UserPrefKeys.LYRICS_AVAILABLE_TRACKS]?.size ?: 0
  }

  val equalizerStateFlow: Flow<EqualizerState> = safeData.map { prefs ->
    val bands = (0 until 10).map { i ->
      (prefs[doublePreferencesKey("eq_band_$i")] ?: 0.0).toFloat()
    }
    val customBands = (0 until 10).map { i ->
      (prefs[doublePreferencesKey("eq_custom_band_$i")] ?: bands[i].toDouble()).toFloat()
    }
    EqualizerState(
      enabled = prefs[UserPrefKeys.EQ_ENABLED] ?: true,
      masterVolume = (prefs[UserPrefKeys.EQ_MASTER_VOLUME] ?: 0.7).toFloat().coerceIn(0f, 1f),
      bassDb = (prefs[UserPrefKeys.EQ_BASS_DB] ?: 0.0).toFloat().coerceIn(0f, 10f),
      bassMode = BassBoostMode.fromWireName(prefs[UserPrefKeys.EQ_BASS_MODE]),
      trebleDb = (prefs[UserPrefKeys.EQ_TREBLE_DB] ?: 0.0).toFloat().coerceIn(-10f, 10f),
      virtualizerEnabled = prefs[UserPrefKeys.EQ_VIRTUALIZER_ENABLED] ?: false,
      virtualBass = (prefs[UserPrefKeys.EQ_VIRTUAL_BASS] ?: 0.0).toFloat().coerceIn(-10f, 10f),
      selectedPreset = prefs[UserPrefKeys.EQ_SELECTED_PRESET] ?: "Flat",
      hasCustomPreset = prefs[UserPrefKeys.EQ_HAS_CUSTOM_PRESET] ?: false,
      bandsDb = bands,
      customBandsDb = customBands,
      visualizerStyle = VisualizerStyle.fromWireName(prefs[UserPrefKeys.EQ_VISUALIZER_STYLE]),
    )
  }

  val notificationSettingsFlow: Flow<NotificationSettings> = safeData.map { prefs ->
    NotificationSettings(
      enabled = prefs[UserPrefKeys.NEW_SONG_NOTIF_ENABLED] ?: true,
      soundEnabled = prefs[UserPrefKeys.NEW_SONG_NOTIF_SOUND_ENABLED] ?: true,
      toneKey = NotificationToneOption.fromKey(prefs[UserPrefKeys.NEW_SONG_NOTIF_TONE_KEY]).key,
    )
  }

  // Video Library & Hidden Vault flows (strictly isolated from Music tab)
  val videoViewModeFlow: Flow<VideoViewMode> = safeData.map { prefs ->
    VideoViewMode.fromWireName(prefs[UserPrefKeys.VIDEO_VIEW_MODE])
  }

  val videoSortSpecFlow: Flow<VideoSortSpec> = safeData.map { prefs ->
    val field = VideoSortField.fromWireName(prefs[UserPrefKeys.VIDEO_SORT_FIELD])
    val dir = SortDirection.fromWireName(
      raw = prefs[UserPrefKeys.VIDEO_SORT_DIRECTION],
      fallback = field.defaultDirection(),
    )
    VideoSortSpec(field = field, direction = dir)
  }

  val videoManualOrderFlow: Flow<List<String>> = safeData.map { prefs ->
    decodeJsonStringList(prefs[UserPrefKeys.VIDEO_MANUAL_ORDER])
  }

  val videoReorderHintShownFlow: Flow<Boolean> = safeData.map { prefs ->
    prefs[UserPrefKeys.VIDEO_REORDER_HINT_SHOWN] == true
  }

  // Hidden Videos view / sort / manual order (strictly isolated from Regular Videos and Music)
  val hiddenVideoViewModeFlow: Flow<VideoViewMode> = safeData.map { prefs ->
    VideoViewMode.fromWireName(prefs[UserPrefKeys.HIDDEN_VIDEO_VIEW_MODE])
  }

  val hiddenVideoSortSpecFlow: Flow<VideoSortSpec> = safeData.map { prefs ->
    val field = VideoSortField.fromWireName(prefs[UserPrefKeys.HIDDEN_VIDEO_SORT_FIELD])
    val dir = SortDirection.fromWireName(
      raw = prefs[UserPrefKeys.HIDDEN_VIDEO_SORT_DIRECTION],
      fallback = field.defaultDirection(),
    )
    VideoSortSpec(field = field, direction = dir)
  }

  val hiddenVideoManualOrderFlow: Flow<List<String>> = safeData.map { prefs ->
    decodeJsonStringList(prefs[UserPrefKeys.HIDDEN_VIDEO_MANUAL_ORDER])
  }

  val hiddenVideoReorderHintShownFlow: Flow<Boolean> = safeData.map { prefs ->
    prefs[UserPrefKeys.HIDDEN_VIDEO_REORDER_HINT_SHOWN] == true
  }

  val videoIdentityRecordsFlow: Flow<List<VideoIdentityRecord>> = safeData.map { prefs ->
    decodeVideoIdentityRecords(prefs[UserPrefKeys.VIDEO_IDENTITY_RECORDS_JSON])
  }

  val videoVolumeSyncStatesFlow: Flow<Map<String, VolumeSyncState>> = safeData.map { prefs ->
    decodeVolumeSyncStates(prefs[UserPrefKeys.VIDEO_VOLUME_SYNC_JSON])
  }

  val hiddenVaultPinEnvelopeFlow: Flow<String?> = safeData.map { prefs ->
    prefs[UserPrefKeys.HIDDEN_VAULT_PIN_ENVELOPE]
  }

  val hiddenVaultBiometricEnabledFlow: Flow<Boolean> = safeData.map { prefs ->
    prefs[UserPrefKeys.HIDDEN_VAULT_BIOMETRIC_ENABLED] == true
  }

  val hiddenVaultLockoutFlow: Flow<VaultLockoutRecord> = safeData.map { prefs ->
    HiddenVaultCrypto.decodeLockoutRecord(prefs[UserPrefKeys.HIDDEN_VAULT_LOCKOUT_JSON])
  }

  suspend fun setWelcomeCompleted(userName: String, language: AppLanguage, accentColorArgb: Long) {
    dataStore.edit { prefs ->
      prefs[UserPrefKeys.WELCOME_SHOWN] = true
      prefs[UserPrefKeys.USER_NAME] = userName.trim()
      prefs[UserPrefKeys.APP_LANGUAGE] = language.code
      prefs[UserPrefKeys.ACCENT_COLOR_ARGB] = accentColorArgb
    }
  }

  suspend fun setUserName(name: String) {
    dataStore.edit { it[UserPrefKeys.USER_NAME] = name.trim() }
  }

  suspend fun setLanguage(language: AppLanguage) {
    dataStore.edit { it[UserPrefKeys.APP_LANGUAGE] = language.code }
  }

  suspend fun setThemeMode(mode: SonvaThemeMode) {
    dataStore.edit { it[UserPrefKeys.THEME_MODE] = mode.wireName }
  }

  suspend fun setAccentColor(argb: Long) {
    dataStore.edit { it[UserPrefKeys.ACCENT_COLOR_ARGB] = argb }
  }

  suspend fun saveBackgroundSettings(
    pickedImageUri: Uri?,
    keepExistingImage: Boolean,
    opacity: Float,
    blur: Float,
    accentColorArgb: Long,
  ) {
    val existingPath = safeData.first()[UserPrefKeys.BACKGROUND_IMAGE_PATH]
    var savedPath: String? = if (keepExistingImage) existingPath else null

    if (pickedImageUri != null) {
      val destDir = File(appContext.filesDir, "sonva_backgrounds").apply { mkdirs() }
      val targetFile = File(destDir, "custom_background_${System.currentTimeMillis()}.jpg")
      runCatching {
        appContext.contentResolver.openInputStream(pickedImageUri)?.use { input ->
          targetFile.outputStream().use { output -> input.copyTo(output) }
        }
        if (targetFile.exists() && targetFile.length() > 0L) {
          existingPath?.let { old ->
            val oldFile = File(old)
            if (oldFile.exists() && oldFile.parentFile == destDir) oldFile.delete()
          }
          savedPath = targetFile.absolutePath
        }
      }
    }

    dataStore.edit { prefs ->
      if (savedPath.isNullOrBlank()) {
        prefs.remove(UserPrefKeys.BACKGROUND_IMAGE_PATH)
      } else {
        prefs[UserPrefKeys.BACKGROUND_IMAGE_PATH] = savedPath!!
      }
      prefs[UserPrefKeys.BACKGROUND_OPACITY] = opacity.coerceIn(0f, 0.85f).toDouble()
      prefs[UserPrefKeys.BACKGROUND_BLUR] = blur.coerceIn(0f, 20f).toDouble()
      prefs[UserPrefKeys.ACCENT_COLOR_ARGB] = accentColorArgb
    }
  }

  suspend fun removeBackgroundImage() {
    val existingPath = safeData.first()[UserPrefKeys.BACKGROUND_IMAGE_PATH]
    if (!existingPath.isNullOrBlank()) {
      runCatching { File(existingPath).delete() }
    }
    dataStore.edit { prefs ->
      prefs.remove(UserPrefKeys.BACKGROUND_IMAGE_PATH)
      prefs[UserPrefKeys.BACKGROUND_OPACITY] = 0.28
      prefs[UserPrefKeys.BACKGROUND_BLUR] = 0.0
    }
  }

  suspend fun syncFavorites(ids: Set<String>) {
    MediaPreferences.saveFavorites(appContext, ids)
    dataStore.edit { it[UserPrefKeys.FAVORITE_IDS] = ids.toSet() }
  }

  suspend fun recordTrackPlayed(trackId: String) {
    if (trackId.isBlank()) return
    dataStore.edit { prefs ->
      val counts = decodeKeyCountList(prefs[UserPrefKeys.PLAY_COUNTS_LIST_JSON]).toMutableMap()
      counts[trackId] = (counts[trackId] ?: 0) + 1
      prefs[UserPrefKeys.PLAY_COUNTS_LIST_JSON] = encodeKeyCountList(counts)

      val playedAt = decodeKeyLongList(prefs[UserPrefKeys.LAST_PLAYED_AT_LIST_JSON]).toMutableMap()
      playedAt[trackId] = System.currentTimeMillis()
      prefs[UserPrefKeys.LAST_PLAYED_AT_LIST_JSON] = encodeKeyLongList(playedAt)
    }
  }

  suspend fun saveAllTracksOrder(orderedIds: List<String>) {
    dataStore.edit { it[UserPrefKeys.ALL_TRACKS_ORDER] = JSONArray(orderedIds).toString() }
  }

  suspend fun markReorderHintShown() {
    dataStore.edit { it[UserPrefKeys.REORDER_HINT_SHOWN] = true }
  }

  suspend fun saveVideoViewMode(mode: VideoViewMode) {
    dataStore.edit { it[UserPrefKeys.VIDEO_VIEW_MODE] = mode.wireName }
  }

  suspend fun saveVideoSortSpec(spec: VideoSortSpec) {
    dataStore.edit { prefs ->
      prefs[UserPrefKeys.VIDEO_SORT_FIELD] = spec.field.wireName
      prefs[UserPrefKeys.VIDEO_SORT_DIRECTION] = spec.direction.wireName
    }
  }

  suspend fun saveVideoManualOrder(orderedKeys: List<String>) {
    dataStore.edit { it[UserPrefKeys.VIDEO_MANUAL_ORDER] = JSONArray(orderedKeys).toString() }
  }

  suspend fun markVideoReorderHintShown() {
    dataStore.edit { it[UserPrefKeys.VIDEO_REORDER_HINT_SHOWN] = true }
  }

  suspend fun saveHiddenVideoViewMode(mode: VideoViewMode) {
    dataStore.edit { it[UserPrefKeys.HIDDEN_VIDEO_VIEW_MODE] = mode.wireName }
  }

  suspend fun saveHiddenVideoSortSpec(spec: VideoSortSpec) {
    dataStore.edit { prefs ->
      prefs[UserPrefKeys.HIDDEN_VIDEO_SORT_FIELD] = spec.field.wireName
      prefs[UserPrefKeys.HIDDEN_VIDEO_SORT_DIRECTION] = spec.direction.wireName
    }
  }

  suspend fun saveHiddenVideoManualOrder(orderedKeys: List<String>) {
    dataStore.edit { it[UserPrefKeys.HIDDEN_VIDEO_MANUAL_ORDER] = JSONArray(orderedKeys).toString() }
  }

  suspend fun markHiddenVideoReorderHintShown() {
    dataStore.edit { it[UserPrefKeys.HIDDEN_VIDEO_REORDER_HINT_SHOWN] = true }
  }

  suspend fun saveVideoIdentityRecords(records: List<VideoIdentityRecord>) {
    val encoded = jsonCodec.encodeToString(records)
    dataStore.edit { it[UserPrefKeys.VIDEO_IDENTITY_RECORDS_JSON] = encoded }
  }

  suspend fun getVideoIdentityRecordsSnapshot(): List<VideoIdentityRecord> {
    val raw = safeData.first()[UserPrefKeys.VIDEO_IDENTITY_RECORDS_JSON]
    return decodeVideoIdentityRecords(raw)
  }

  suspend fun saveVideoVolumeSyncStates(states: Map<String, VolumeSyncState>) {
    val encoded = jsonCodec.encodeToString(states)
    dataStore.edit { it[UserPrefKeys.VIDEO_VOLUME_SYNC_JSON] = encoded }
  }

  suspend fun getVideoVolumeSyncStatesSnapshot(): Map<String, VolumeSyncState> {
    val raw = safeData.first()[UserPrefKeys.VIDEO_VOLUME_SYNC_JSON]
    return decodeVolumeSyncStates(raw)
  }

  suspend fun saveHiddenVaultPinEnvelope(envelopeJson: String) {
    dataStore.edit { it[UserPrefKeys.HIDDEN_VAULT_PIN_ENVELOPE] = envelopeJson }
  }

  suspend fun getHiddenVaultPinEnvelopeSnapshot(): String? =
    safeData.first()[UserPrefKeys.HIDDEN_VAULT_PIN_ENVELOPE]

  suspend fun setHiddenVaultBiometricEnabled(enabled: Boolean) {
    dataStore.edit { it[UserPrefKeys.HIDDEN_VAULT_BIOMETRIC_ENABLED] = enabled }
  }

  suspend fun saveHiddenVaultLockout(record: VaultLockoutRecord) {
    dataStore.edit {
      it[UserPrefKeys.HIDDEN_VAULT_LOCKOUT_JSON] = HiddenVaultCrypto.encodeLockoutRecord(record)
    }
  }

  suspend fun getHiddenVaultLockoutSnapshot(): VaultLockoutRecord =
    HiddenVaultCrypto.decodeLockoutRecord(safeData.first()[UserPrefKeys.HIDDEN_VAULT_LOCKOUT_JSON])

  suspend fun createPlaylist(name: String): Boolean {
    val trimmed = name.trim()
    if (trimmed.isEmpty()) return false
    dataStore.edit { prefs ->
      val names = decodeJsonStringList(prefs[UserPrefKeys.CUSTOM_PLAYLIST_NAMES]).toMutableList()
      if (!names.contains(trimmed)) {
        names.add(trimmed)
        prefs[UserPrefKeys.CUSTOM_PLAYLIST_NAMES] = JSONArray(names).toString()
      }
      val tracksKey = stringPreferencesKey("playlist_tracks_$trimmed")
      if (prefs[tracksKey] == null) {
        prefs[tracksKey] = "[]"
      }
    }
    return true
  }

  suspend fun renamePlaylist(oldName: String, newName: String): Boolean {
    val trimmedNew = newName.trim()
    if (trimmedNew.isEmpty() || oldName == trimmedNew) return false
    dataStore.edit { prefs ->
      val names = decodeJsonStringList(prefs[UserPrefKeys.CUSTOM_PLAYLIST_NAMES]).toMutableList()
      val idx = names.indexOf(oldName)
      if (idx < 0 || names.contains(trimmedNew)) return@edit
      names[idx] = trimmedNew
      prefs[UserPrefKeys.CUSTOM_PLAYLIST_NAMES] = JSONArray(names).toString()

      val oldKey = stringPreferencesKey("playlist_tracks_$oldName")
      val newKey = stringPreferencesKey("playlist_tracks_$trimmedNew")
      prefs[newKey] = prefs[oldKey] ?: "[]"
      prefs.remove(oldKey)
    }
    return true
  }

  suspend fun deletePlaylist(name: String) {
    dataStore.edit { prefs ->
      val names = decodeJsonStringList(prefs[UserPrefKeys.CUSTOM_PLAYLIST_NAMES])
        .filterNot { it == name }
      prefs[UserPrefKeys.CUSTOM_PLAYLIST_NAMES] = JSONArray(names).toString()
      prefs.remove(stringPreferencesKey("playlist_tracks_$name"))
    }
  }

  suspend fun addTracksToPlaylist(name: String, trackIds: List<String>) {
    val trimmed = name.trim()
    if (trimmed.isEmpty() || trackIds.isEmpty()) return
    dataStore.edit { prefs ->
      val names = decodeJsonStringList(prefs[UserPrefKeys.CUSTOM_PLAYLIST_NAMES]).toMutableList()
      if (!names.contains(trimmed)) {
        names.add(trimmed)
        prefs[UserPrefKeys.CUSTOM_PLAYLIST_NAMES] = JSONArray(names).toString()
      }
      val key = stringPreferencesKey("playlist_tracks_$trimmed")
      val current = decodeJsonStringList(prefs[key]).toMutableList()
      trackIds.forEach { id ->
        if (id.isNotBlank() && !current.contains(id)) current.add(id)
      }
      prefs[key] = JSONArray(current).toString()
    }
  }

  suspend fun updatePlaylistTracks(name: String, orderedIds: List<String>) {
    dataStore.edit { prefs ->
      prefs[stringPreferencesKey("playlist_tracks_$name")] = JSONArray(orderedIds).toString()
    }
  }

  suspend fun getCustomLyrics(trackId: String): List<LyricLine> {
    if (trackId.isBlank()) return emptyList()
    val raw = safeData.first()[stringPreferencesKey("custom_lyrics_$trackId")] ?: return emptyList()
    return runCatching {
      val arr = JSONArray(raw)
      List(arr.length()) { idx ->
        val obj = arr.getJSONObject(idx)
        LyricLine(
          timeMs = obj.optLong("timeMs", -1L),
          text = obj.optString("text", ""),
        )
      }.filter { it.text.isNotBlank() }
    }.getOrDefault(emptyList())
  }

  suspend fun saveCustomLyrics(trackId: String, lines: List<LyricLine>) {
    if (trackId.isBlank()) return
    val arr = JSONArray()
    lines.forEach { line ->
      arr.put(JSONObject().apply {
        put("timeMs", line.timeMs)
        put("text", line.text)
      })
    }
    dataStore.edit { prefs ->
      prefs[stringPreferencesKey("custom_lyrics_$trackId")] = arr.toString()
      val avail = (prefs[UserPrefKeys.LYRICS_AVAILABLE_TRACKS] ?: emptySet()).toMutableSet()
      avail.add(trackId.lowercase())
      prefs[UserPrefKeys.LYRICS_AVAILABLE_TRACKS] = avail
    }
  }

  suspend fun clearCustomLyrics(trackId: String) {
    if (trackId.isBlank()) return
    dataStore.edit { prefs ->
      prefs.remove(stringPreferencesKey("custom_lyrics_$trackId"))
    }
  }

  suspend fun markLyricsAvailable(trackKey: String) {
    if (trackKey.isBlank()) return
    dataStore.edit { prefs ->
      val avail = (prefs[UserPrefKeys.LYRICS_AVAILABLE_TRACKS] ?: emptySet()).toMutableSet()
      avail.add(trackKey.lowercase())
      prefs[UserPrefKeys.LYRICS_AVAILABLE_TRACKS] = avail
    }
  }

  suspend fun saveEqualizerState(state: EqualizerState) {
    dataStore.edit { prefs ->
      prefs[UserPrefKeys.EQ_ENABLED] = state.enabled
      prefs[UserPrefKeys.EQ_MASTER_VOLUME] = state.masterVolume.toDouble()
      prefs[UserPrefKeys.EQ_BASS_DB] = state.bassDb.toDouble()
      prefs[UserPrefKeys.EQ_BASS_MODE] = state.bassMode.wireName
      prefs[UserPrefKeys.EQ_TREBLE_DB] = state.trebleDb.toDouble()
      prefs[UserPrefKeys.EQ_VIRTUALIZER_ENABLED] = state.virtualizerEnabled
      prefs[UserPrefKeys.EQ_VIRTUAL_BASS] = state.virtualBass.toDouble()
      prefs[UserPrefKeys.EQ_SELECTED_PRESET] = state.selectedPreset
      prefs[UserPrefKeys.EQ_HAS_CUSTOM_PRESET] = state.hasCustomPreset
      prefs[UserPrefKeys.EQ_VISUALIZER_STYLE] = state.visualizerStyle.wireName
      state.bandsDb.take(10).forEachIndexed { idx, value ->
        prefs[doublePreferencesKey("eq_band_$idx")] = value.toDouble()
      }
      if (state.hasCustomPreset) {
        state.customBandsDb.take(10).forEachIndexed { idx, value ->
          prefs[doublePreferencesKey("eq_custom_band_$idx")] = value.toDouble()
        }
      }
    }
  }

  suspend fun saveNotificationSettings(settings: NotificationSettings) {
    dataStore.edit { prefs ->
      prefs[UserPrefKeys.NEW_SONG_NOTIF_ENABLED] = settings.enabled
      prefs[UserPrefKeys.NEW_SONG_NOTIF_SOUND_ENABLED] = settings.soundEnabled
      prefs[UserPrefKeys.NEW_SONG_NOTIF_TONE_KEY] = settings.toneKey
    }
  }

  suspend fun getCachedWaveform(sourceKey: String): List<Float>? {
    val hash = stableHash(sourceKey)
    val raw = safeData.first()[stringPreferencesKey("waveform_peaks_$hash")] ?: return null
    return runCatching {
      val arr = JSONArray(raw)
      List(arr.length()) { idx -> arr.optDouble(idx, 0.2).toFloat().coerceIn(0.05f, 1f) }
    }.getOrNull()?.takeIf { it.isNotEmpty() }
  }

  suspend fun saveCachedWaveform(sourceKey: String, peaks: List<Float>) {
    if (peaks.isEmpty()) return
    val hash = stableHash(sourceKey)
    val arr = JSONArray()
    peaks.forEach { arr.put(it.toDouble()) }
    dataStore.edit { prefs ->
      prefs[stringPreferencesKey("waveform_peaks_$hash")] = arr.toString()
    }
  }

  private fun stableHash(input: String): String {
    var h = 0x811c9dc5.toInt()
    input.forEach { ch ->
      h = h xor ch.code
      h *= 0x01000193
    }
    return Integer.toHexString(h)
  }

  private fun decodeJsonStringList(raw: String?): List<String> {
    if (raw.isNullOrBlank()) return emptyList()
    return runCatching {
      val arr = JSONArray(raw)
      List(arr.length()) { idx -> arr.optString(idx, "") }.filter { it.isNotBlank() }
    }.getOrDefault(emptyList())
  }

  private fun decodeKeyCountList(raw: String?): Map<String, Int> {
    val list = decodeJsonStringList(raw)
    return buildMap {
      list.forEach { entry ->
        val idx = entry.lastIndexOf(':')
        if (idx > 0) {
          val id = entry.substring(0, idx)
          val count = entry.substring(idx + 1).toIntOrNull() ?: 0
          if (id.isNotBlank() && count > 0) put(id, count)
        }
      }
    }
  }

  private fun encodeKeyCountList(map: Map<String, Int>): String {
    val arr = JSONArray()
    map.forEach { (id, count) -> arr.put("$id:$count") }
    return arr.toString()
  }

  private fun decodeKeyLongList(raw: String?): Map<String, Long> {
    val list = decodeJsonStringList(raw)
    return buildMap {
      list.forEach { entry ->
        val idx = entry.lastIndexOf(':')
        if (idx > 0) {
          val id = entry.substring(0, idx)
          val ts = entry.substring(idx + 1).toLongOrNull() ?: 0L
          if (id.isNotBlank() && ts > 0L) put(id, ts)
        }
      }
    }
  }

  private fun encodeKeyLongList(map: Map<String, Long>): String {
    val arr = JSONArray()
    map.forEach { (id, ts) -> arr.put("$id:$ts") }
    return arr.toString()
  }

  private fun decodeVideoIdentityRecords(raw: String?): List<VideoIdentityRecord> {
    if (raw.isNullOrBlank()) return emptyList()
    return runCatching {
      jsonCodec.decodeFromString<List<VideoIdentityRecord>>(raw)
    }.getOrDefault(emptyList())
  }

  private fun decodeVolumeSyncStates(raw: String?): Map<String, VolumeSyncState> {
    if (raw.isNullOrBlank()) return emptyMap()
    return runCatching {
      jsonCodec.decodeFromString<Map<String, VolumeSyncState>>(raw)
    }.getOrDefault(emptyMap())
  }

  private val jsonCodec = Json {
    ignoreUnknownKeys = true
    encodeDefaults = true
  }

  companion object {
    @Volatile
    private var INSTANCE: UserPreferencesRepository? = null

    fun getInstance(context: Context): UserPreferencesRepository {
      return INSTANCE ?: synchronized(this) {
        INSTANCE ?: UserPreferencesRepository(context.applicationContext).also { INSTANCE = it }
      }
    }

    internal fun createForTesting(
      appContext: Context,
      dataStore: DataStore<Preferences>,
      autoMigrate: Boolean = false,
    ): UserPreferencesRepository = UserPreferencesRepository(
      appContext = appContext.applicationContext,
      dataStore = dataStore,
      autoMigrate = autoMigrate,
    )

    internal fun setInstanceForTesting(instance: UserPreferencesRepository?) {
      synchronized(this) {
        INSTANCE = instance
      }
    }
  }
}
