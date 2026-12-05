package com.example.data.lyrics

import android.content.ContentUris
import android.content.Context
import android.net.Uri
import android.provider.MediaStore
import com.example.data.model.AudioTrack
import com.example.data.model.LyricLine
import com.example.data.preferences.UserPreferencesRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

enum class LyricsSourceType {
  CUSTOM,
  LOCAL_FILE,
  EMBEDDED_ID3,
  ONLINE_LRCLIB,
  NONE,
}

data class LyricsLookupResult(
  val lines: List<LyricLine>,
  val source: LyricsSourceType,
)

object LyricsRepository {

  private val sidecarExtensions = listOf("lrc", "txt", "srt")

  suspend fun loadLyrics(
    context: Context,
    track: AudioTrack,
    prefs: UserPreferencesRepository,
    allowOnlineFallback: Boolean = false,
  ): LyricsLookupResult = withContext(Dispatchers.IO) {
    // 1. User-saved custom lyrics
    val custom = prefs.getCustomLyrics(track.id)
    if (custom.isNotEmpty()) {
      return@withContext LyricsLookupResult(custom, LyricsSourceType.CUSTOM)
    }

    // 2. Sibling local .lrc / .txt / .srt file next to audio file
    val sibling = findSiblingLyricsFile(track)
    if (sibling.isNotEmpty()) {
      prefs.markLyricsAvailable(track.id)
      return@withContext LyricsLookupResult(sibling, LyricsSourceType.LOCAL_FILE)
    }

    // 3. MediaStore Files search for matching .lrc/.txt/.srt
    val mediaStoreFile = searchMediaStoreLyricFiles(context, track)
    if (mediaStoreFile.isNotEmpty()) {
      prefs.markLyricsAvailable(track.id)
      return@withContext LyricsLookupResult(mediaStoreFile, LyricsSourceType.LOCAL_FILE)
    }

    // 4. Embedded ID3v2 USLT/SYLT/ULT/SLT
    val embeddedRaw = track.path?.takeIf { it.isNotBlank() }?.let { Id3LyricsExtractor.extract(File(it)) }
      ?: Id3LyricsExtractor.extract(context, Uri.parse(track.uri))
    if (!embeddedRaw.isNullOrBlank()) {
      val parsed = LyricsParser.parseSmart(embeddedRaw)
      if (parsed.isNotEmpty()) {
        prefs.markLyricsAvailable(track.id)
        return@withContext LyricsLookupResult(parsed, LyricsSourceType.EMBEDDED_ID3)
      }
    }

    // 5. Optional online fallback via lrclib.net
    if (allowOnlineFallback) {
      val online = LrclibApiClient.searchLyrics(
        title = track.displayTitle,
        artist = track.displayArtist,
        durationMs = track.durationMs,
      )
      if (online.isNotEmpty()) {
        prefs.markLyricsAvailable(track.id)
        return@withContext LyricsLookupResult(online, LyricsSourceType.ONLINE_LRCLIB)
      }
    }

    LyricsLookupResult(emptyList(), LyricsSourceType.NONE)
  }

  private fun findSiblingLyricsFile(track: AudioTrack): List<LyricLine> {
    val path = track.path?.takeIf { it.isNotBlank() } ?: return emptyList()
    val audioFile = File(path)
    val parent = audioFile.parentFile ?: return emptyList()
    if (!parent.exists() || !parent.isDirectory) return emptyList()

    val candidateBases = buildCandidateBases(track, audioFile.nameWithoutExtension)
    for (base in candidateBases) {
      for (ext in sidecarExtensions) {
        val candidate = File(parent, "$base.$ext")
        if (candidate.exists() && candidate.isFile && candidate.canRead()) {
          val parsed = runCatching { LyricsParser.parseSmart(candidate.readText()) }.getOrDefault(emptyList())
          if (parsed.isNotEmpty()) return parsed
        }
      }
    }
    return emptyList()
  }

  private fun searchMediaStoreLyricFiles(context: Context, track: AudioTrack): List<LyricLine> {
    val candidateBases = buildCandidateBases(track, null)
    if (candidateBases.isEmpty()) return emptyList()
    val collection = MediaStore.Files.getContentUri("external")
    val projection = arrayOf(
      MediaStore.Files.FileColumns._ID,
      MediaStore.Files.FileColumns.DISPLAY_NAME,
    )

    return runCatching {
      for (base in candidateBases.take(3)) {
        val selection = "${MediaStore.Files.FileColumns.DISPLAY_NAME} LIKE ?"
        val args = arrayOf("$base.%")
        context.contentResolver.query(collection, projection, selection, args, null)?.use { cursor ->
          val idCol = cursor.getColumnIndexOrThrow(MediaStore.Files.FileColumns._ID)
          val nameCol = cursor.getColumnIndexOrThrow(MediaStore.Files.FileColumns.DISPLAY_NAME)
          while (cursor.moveToNext()) {
            val name = cursor.getString(nameCol).orEmpty().lowercase()
            val ext = name.substringAfterLast('.', "")
            if (ext !in sidecarExtensions) continue
            val uri = ContentUris.withAppendedId(collection, cursor.getLong(idCol))
            val text = context.contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() }
            if (!text.isNullOrBlank()) {
              val parsed = LyricsParser.parseSmart(text)
              if (parsed.isNotEmpty()) return@runCatching parsed
            }
          }
        }
      }
      emptyList()
    }.getOrDefault(emptyList())
  }

  private fun buildCandidateBases(track: AudioTrack, fileBase: String?): List<String> {
    return listOfNotNull(
      fileBase?.takeIf { it.isNotBlank() },
      track.displayName.substringBeforeLast('.').takeIf { it.isNotBlank() },
      track.displayTitle.takeIf { it.isNotBlank() },
      if (track.displayArtist != "Unknown Artist" && track.displayTitle.isNotBlank()) {
        "${track.displayArtist} - ${track.displayTitle}"
      } else null,
    ).distinct()
  }
}
