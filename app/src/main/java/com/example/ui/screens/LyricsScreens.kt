package com.example.ui.screens

import android.content.Intent
import android.net.Uri
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowLeft
import androidx.compose.material.icons.rounded.ChatBubbleOutline
import androidx.compose.material.icons.rounded.CloudDownload
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.SkipPrevious
import androidx.compose.material.icons.rounded.Translate
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.SubcomposeAsyncImage
import com.example.R
import com.example.data.lyrics.LyricsParser
import com.example.data.model.AudioTrack
import com.example.data.model.PlaybackSnapshot
import com.example.ui.components.AlbumArtImage
import com.example.ui.components.GlassAppBar
import com.example.ui.components.GlassCard
import com.example.ui.components.SonvaConcavePlayPauseButton
import com.example.ui.components.formatDurationMs
import com.example.ui.i18n.LocalSonvaStrings
import com.example.ui.theme.LocalSonvaGlass
import com.example.ui.viewmodel.LyricsUiState
import java.io.File
import kotlin.math.PI
import kotlin.math.sin

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LyricsScreen(
  track: AudioTrack?,
  playbackState: PlaybackSnapshot,
  lyricsState: LyricsUiState,
  onFetchOnline: (AudioTrack) -> Unit,
  onSeekTo: (Long) -> Unit,
  onOpenEdit: (String) -> Unit,
  onBack: () -> Unit,
  onPlayPause: () -> Unit = {},
  onNext: () -> Unit = {},
  onPrevious: () -> Unit = {},
) {
  val strings = LocalSonvaStrings.current
  val accent = MaterialTheme.colorScheme.primary
  val context = LocalContext.current

  var activeTab by remember { mutableIntStateOf(0) } // 0 = Lyrics, 1 = Details
  var showMoreMenu by remember { mutableStateOf(false) }
  val listState = rememberLazyListState()

  val activeLineIdx = remember(lyricsState.lines, playbackState.positionMs, track?.id, playbackState.currentTrackId) {
    if (track != null && track.id == playbackState.currentTrackId) {
      LyricsParser.findActiveLineIndex(lyricsState.lines, playbackState.positionMs)
    } else -1
  }

  LaunchedEffect(activeLineIdx) {
    if (activeLineIdx >= 0 && activeTab == 0) {
      listState.animateScrollToItem((activeLineIdx - 2).coerceAtLeast(0))
    }
  }

  val infinite = rememberInfiniteTransition(label = "lyric_wave")
  val wavePhase by infinite.animateFloat(
    initialValue = 0f,
    targetValue = 360f,
    animationSpec = infiniteRepeatable(tween(2200, easing = LinearEasing), RepeatMode.Restart),
    label = "wave",
  )

  val scrollFraction by remember {
    derivedStateOf {
      val total = listState.layoutInfo.totalItemsCount
      if (total <= 1) 0f else (listState.firstVisibleItemIndex.toFloat() / (total - 1).coerceAtLeast(1)).coerceIn(0f, 1f)
    }
  }

  Box(modifier = Modifier.fillMaxSize().background(Color(0xFF09070D))) {
    val artModel: Any? = remember(track?.albumArtUri) {
      val clean = track?.albumArtUri?.trim().orEmpty()
      when {
        clean.isEmpty() -> null
        clean.startsWith("/") -> File(clean)
        else -> Uri.parse(clean)
      }
    }
    if (artModel != null) {
      SubcomposeAsyncImage(
        model = artModel,
        contentDescription = null,
        contentScale = ContentScale.Crop,
        modifier = Modifier.fillMaxSize().blur(34.dp),
      )
    }
    Box(
      modifier = Modifier
        .fillMaxSize()
        .background(
          Brush.verticalGradient(
            colors = listOf(
              Color(0xFF0A0810).copy(alpha = 0.72f),
              Color(0xFF0D0A14).copy(alpha = 0.80f),
              Color(0xFF08070D).copy(alpha = 0.90f),
            )
          )
        )
    )

    Column(
      modifier = Modifier
        .fillMaxSize()
        .statusBarsPadding()
        .navigationBarsPadding()
        .padding(horizontal = 12.dp, vertical = 6.dp),
    ) {
      // Top Navigation Bar: Back Chevron | "كلمات الأغنية" | 3-dot menu
      Row(
        modifier = Modifier
          .fillMaxWidth()
          .padding(horizontal = 4.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
      ) {
        IconButton(
          onClick = onBack,
          modifier = Modifier.size(48.dp).testTag("appbar_back_button"),
        ) {
          Icon(
            imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowLeft,
            contentDescription = stringResource(R.string.cd_back),
            tint = Color.White,
            modifier = Modifier.size(28.dp),
          )
        }

        Text(
          text = strings.songLyricsTitle,
          style = MaterialTheme.typography.titleLarge,
          fontWeight = FontWeight.Bold,
          color = Color.White,
          textAlign = TextAlign.Center,
          modifier = Modifier.weight(1f),
        )

        Box {
          IconButton(
            onClick = { showMoreMenu = true },
            modifier = Modifier.size(48.dp).testTag("lyrics_more_button"),
          ) {
            Icon(
              imageVector = Icons.Rounded.MoreVert,
              contentDescription = strings.editLyrics,
              tint = Color.White,
            )
          }
          DropdownMenu(
            expanded = showMoreMenu,
            onDismissRequest = { showMoreMenu = false },
          ) {
            if (track != null) {
              DropdownMenuItem(
                text = { Text(strings.editLyrics) },
                leadingIcon = { Icon(Icons.Rounded.Edit, contentDescription = null) },
                onClick = {
                  showMoreMenu = false
                  onOpenEdit(track.id)
                },
                modifier = Modifier.testTag("lyrics_edit_button"),
              )
              DropdownMenuItem(
                text = { Text(strings.searchOnlineLyrics) },
                leadingIcon = { Icon(Icons.Rounded.CloudDownload, contentDescription = null) },
                onClick = {
                  showMoreMenu = false
                  onFetchOnline(track)
                },
                modifier = Modifier.testTag("lyrics_refresh_online_btn"),
              )
              DropdownMenuItem(
                text = { Text(strings.searchGoogle) },
                onClick = {
                  showMoreMenu = false
                  val q = Uri.encode("${track.displayTitle} ${track.displayArtist} lyrics")
                  context.startActivity(
                    Intent(Intent.ACTION_VIEW, Uri.parse("https://www.google.com/search?q=$q"))
                      .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                  )
                },
              )
              DropdownMenuItem(
                text = { Text(strings.searchGenius) },
                onClick = {
                  showMoreMenu = false
                  val q = Uri.encode("${track.displayTitle} ${track.displayArtist}")
                  context.startActivity(
                    Intent(Intent.ACTION_VIEW, Uri.parse("https://genius.com/search?q=$q"))
                      .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                  )
                },
              )
            }
          }
        }
      }

      if (track == null) {
        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
          Text(strings.noTracksFound, color = Color.White)
        }
        return@Column
      }

      // Outer Framed Glass Container matching Image 2
      Surface(
        shape = RoundedCornerShape(26.dp),
        color = Color(0xFF0D0B14).copy(alpha = 0.45f),
        border = BorderStroke(1.dp, Color.White.copy(alpha = 0.08f)),
        modifier = Modifier
          .fillMaxWidth()
          .weight(1f),
      ) {
        Column(
          modifier = Modifier
            .fillMaxSize()
            .padding(12.dp),
          verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
          // Track Artwork + Title + Artist + Duration + [الكلمات | التفاصيل] Tabs
          Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
          ) {
            Box {
              AlbumArtImage(
                artUri = track.albumArtUri,
                size = 108.dp,
                cornerRadius = 18.dp,
              )
              Surface(
                shape = RoundedCornerShape(8.dp),
                color = Color.Black.copy(alpha = 0.58f),
                modifier = Modifier
                  .align(Alignment.BottomEnd)
                  .padding(6.dp)
                  .size(24.dp),
              ) {
                Box(contentAlignment = Alignment.Center) {
                  Icon(
                    imageVector = Icons.Rounded.GraphicEq,
                    contentDescription = null,
                    tint = Color.White,
                    modifier = Modifier.size(15.dp),
                  )
                }
              }
            }

            Spacer(Modifier.width(14.dp))

            Column(modifier = Modifier.weight(1f)) {
              Text(
                text = track.displayTitle,
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
                color = Color.White,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
              )
              Spacer(Modifier.height(3.dp))
              Text(
                text = track.displayArtist,
                style = MaterialTheme.typography.titleSmall,
                color = accent,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
              )
              Spacer(Modifier.height(3.dp))
              Text(
                text = formatDurationMs(track.durationMs),
                style = MaterialTheme.typography.bodySmall,
                color = Color.White.copy(alpha = 0.58f),
              )

              Spacer(Modifier.height(10.dp))

              Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
              ) {
                LyricsModePillTab(
                  selected = activeTab == 0,
                  icon = Icons.Rounded.ChatBubbleOutline,
                  label = strings.lyrics,
                  accent = accent,
                  testTag = "lyrics_tab_text",
                  onClick = { activeTab = 0 },
                  modifier = Modifier.weight(1f),
                )
                LyricsModePillTab(
                  selected = activeTab == 1,
                  icon = Icons.Rounded.MusicNote,
                  label = strings.lyricsDetailsTab,
                  accent = accent,
                  testTag = "lyrics_tab_details",
                  onClick = { activeTab = 1 },
                  modifier = Modifier.weight(1f),
                )
              }
            }
          }

          // Main Glass Lyrics / Track Info Body
          Surface(
            shape = RoundedCornerShape(22.dp),
            color = Color(0xFF100E18).copy(alpha = 0.62f),
            border = BorderStroke(1.dp, Color.White.copy(alpha = 0.10f)),
            modifier = Modifier
              .fillMaxWidth()
              .weight(1f),
          ) {
            Box(modifier = Modifier.fillMaxSize()) {
              // Subtle atmospheric warm radial glow behind lyrics
              Canvas(modifier = Modifier.fillMaxSize()) {
                drawCircle(
                  brush = Brush.radialGradient(
                    colors = listOf(
                      accent.copy(alpha = 0.14f),
                      Color.Transparent,
                    ),
                    center = Offset(size.width * 0.5f, size.height * 0.45f),
                    radius = size.maxDimension * 0.45f,
                  )
                )
              }

              if (activeTab == 1) {
                Column(
                  modifier = Modifier
                    .fillMaxSize()
                    .padding(14.dp)
                    .verticalScroll(rememberScrollState()),
                  verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                  DetailInfoCard(strings.artistLabel, track.displayArtist)
                  DetailInfoCard(strings.albumLabel, track.album.ifBlank { "-" })
                  DetailInfoCard(strings.durationLabel, formatDurationMs(track.durationMs))
                  DetailInfoCard(strings.sizeLabel, "${(track.sizeBytes / (1024.0 * 1024.0)).let { "%.2f".format(it) }} MB")
                  DetailInfoCard(strings.folderLabel, track.path ?: track.uri)
                }
              } else {
                when {
                  lyricsState.isLoading -> {
                    CircularProgressIndicator(
                      color = accent,
                      modifier = Modifier.align(Alignment.Center),
                    )
                  }

                  lyricsState.lines.isEmpty() -> {
                    Column(
                      modifier = Modifier
                        .fillMaxSize()
                        .padding(20.dp),
                      horizontalAlignment = Alignment.CenterHorizontally,
                      verticalArrangement = Arrangement.Center,
                    ) {
                      Text(
                        text = strings.noLyricsFound,
                        style = MaterialTheme.typography.titleMedium,
                        color = Color.White,
                        textAlign = TextAlign.Center,
                      )
                      Spacer(Modifier.height(14.dp))
                      Button(
                        onClick = { onFetchOnline(track) },
                        colors = ButtonDefaults.buttonColors(containerColor = accent),
                        shape = RoundedCornerShape(50),
                        modifier = Modifier.height(48.dp).testTag("fetch_online_lyrics_btn"),
                      ) {
                        Icon(Icons.Rounded.CloudDownload, contentDescription = null)
                        Spacer(Modifier.width(8.dp))
                        Text(strings.searchOnlineLyrics, fontWeight = FontWeight.Bold)
                      }
                      Spacer(Modifier.height(12.dp))
                      Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(
                          onClick = {
                            val q = Uri.encode("${track.displayTitle} ${track.displayArtist} lyrics")
                            context.startActivity(
                              Intent(Intent.ACTION_VIEW, Uri.parse("https://www.google.com/search?q=$q"))
                                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                            )
                          },
                          modifier = Modifier.height(44.dp).testTag("lyrics_google_btn"),
                        ) {
                          Text(strings.searchGoogle, color = Color.White)
                        }
                        OutlinedButton(
                          onClick = { onOpenEdit(track.id) },
                          modifier = Modifier.height(44.dp),
                        ) {
                          Text(strings.editLyrics, color = Color.White)
                        }
                      }
                    }
                  }

                  else -> {
                    Row(modifier = Modifier.fillMaxSize()) {
                      LazyColumn(
                        state = listState,
                        modifier = Modifier
                          .weight(1f)
                          .fillMaxHeight(),
                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 22.dp),
                        verticalArrangement = Arrangement.spacedBy(14.dp),
                      ) {
                        itemsIndexed(lyricsState.lines) { idx, line ->
                          val isActive = idx == activeLineIdx
                          if (isActive) {
                            Column(
                              modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(14.dp))
                                .clickable(enabled = line.isSynced) {
                                  if (line.isSynced) onSeekTo(line.timeMs)
                                }
                                .padding(vertical = 8.dp),
                              horizontalAlignment = Alignment.CenterHorizontally,
                            ) {
                              Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.Center,
                              ) {
                                SyncedLyricSideWave(
                                  accent = accent,
                                  phaseDeg = wavePhase,
                                  playing = playbackState.playing,
                                )
                                Text(
                                  text = line.text,
                                  style = MaterialTheme.typography.titleLarge.copy(
                                    fontSize = 20.sp,
                                    lineHeight = 27.sp,
                                  ),
                                  fontWeight = FontWeight.Bold,
                                  color = Color.White,
                                  textAlign = TextAlign.Center,
                                  modifier = Modifier
                                    .weight(1f, fill = false)
                                    .padding(horizontal = 10.dp),
                                )
                                SyncedLyricSideWave(
                                  accent = accent,
                                  phaseDeg = wavePhase + 90f,
                                  playing = playbackState.playing,
                                )
                              }
                              Spacer(Modifier.height(10.dp))
                              // 3 indicator dots under active lyric line
                              Row(
                                horizontalArrangement = Arrangement.spacedBy(7.dp),
                                verticalAlignment = Alignment.CenterVertically,
                              ) {
                                Box(
                                  modifier = Modifier
                                    .size(6.dp)
                                    .clip(CircleShape)
                                    .background(Color.White.copy(alpha = 0.25f))
                                )
                                Box(
                                  modifier = Modifier
                                    .size(7.dp)
                                    .clip(CircleShape)
                                    .background(accent)
                                )
                                Box(
                                  modifier = Modifier
                                    .size(6.dp)
                                    .clip(CircleShape)
                                    .background(Color.White.copy(alpha = 0.25f))
                                )
                              }
                            }
                          } else {
                            Text(
                              text = line.text,
                              style = MaterialTheme.typography.bodyLarge,
                              color = Color.White.copy(alpha = 0.56f),
                              textAlign = TextAlign.Center,
                              modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .clickable(enabled = line.isSynced) {
                                  if (line.isSynced) onSeekTo(line.timeMs)
                                }
                                .padding(vertical = 4.dp, horizontal = 8.dp),
                            )
                          }
                        }
                      }

                      // Vertical right-edge progress/scroll indicator bar
                      Canvas(
                        modifier = Modifier
                          .width(10.dp)
                          .fillMaxHeight()
                          .padding(vertical = 18.dp, horizontal = 3.5.dp),
                      ) {
                        drawRoundRect(
                          color = Color.White.copy(alpha = 0.14f),
                          cornerRadius = CornerRadius(4f, 4f),
                        )
                        val thumbH = (size.height * 0.24f).coerceAtLeast(28f)
                        val thumbY = (size.height - thumbH) * scrollFraction
                        drawRoundRect(
                          color = accent,
                          topLeft = Offset(0f, thumbY),
                          size = Size(size.width, thumbH),
                          cornerRadius = CornerRadius(4f, 4f),
                        )
                      }
                    }
                  }
                }
              }
            }
          }

          // Bottom Glass Playback & Quick Actions Bar
          val isCurrentTrack = track.id == playbackState.currentTrackId
          val durMs = (if (isCurrentTrack && playbackState.durationMs > 0L) playbackState.durationMs else track.durationMs)
            .coerceAtLeast(1L)
          val posMs = if (isCurrentTrack) playbackState.positionMs.coerceIn(0L, durMs) else 0L
          var draggingSlider by remember { mutableStateOf(false) }
          var dragFrac by remember { mutableFloatStateOf(0f) }
          val liveFrac = (posMs.toFloat() / durMs.toFloat()).coerceIn(0f, 1f)
          val shownFrac = if (draggingSlider) dragFrac else liveFrac
          val shownMs = if (draggingSlider) (dragFrac * durMs).toLong() else posMs

          Surface(
            shape = RoundedCornerShape(22.dp),
            color = Color(0xFF100E18).copy(alpha = 0.78f),
            border = BorderStroke(1.dp, Color.White.copy(alpha = 0.10f)),
            modifier = Modifier.fillMaxWidth(),
          ) {
            Column(
              modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
            ) {
              CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                Row(
                  modifier = Modifier.fillMaxWidth(),
                  verticalAlignment = Alignment.CenterVertically,
                ) {
                  Text(
                    text = formatDurationMs(shownMs),
                    style = MaterialTheme.typography.labelMedium,
                    color = Color.White.copy(alpha = 0.75f),
                  )
                  LyricsSlimSeekBar(
                    value = shownFrac,
                    accent = accent,
                    onValueChange = {
                      draggingSlider = true
                      dragFrac = it
                    },
                    onValueChangeFinished = {
                      draggingSlider = false
                      onSeekTo((dragFrac * durMs).toLong())
                    },
                    modifier = Modifier
                      .weight(1f)
                      .padding(horizontal = 8.dp),
                  )
                  Text(
                    text = formatDurationMs(durMs),
                    style = MaterialTheme.typography.labelMedium,
                    color = Color.White.copy(alpha = 0.75f),
                  )
                }
              }

              Spacer(Modifier.height(6.dp))

              Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
              ) {
                // Translate Lyrics Button
                Surface(
                  shape = CircleShape,
                  color = Color.White.copy(alpha = 0.08f),
                  border = BorderStroke(1.dp, Color.White.copy(alpha = 0.12f)),
                  onClick = {
                    val allText = lyricsState.lines.joinToString("\n") { it.text }.take(1800)
                      .ifBlank { "${track.displayTitle} ${track.displayArtist}" }
                    val targetLang = if (strings.isArabic) "ar" else "en"
                    val url = "https://translate.google.com/?sl=auto&tl=$targetLang&text=${Uri.encode(allText)}"
                    context.startActivity(
                      Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    )
                  },
                  modifier = Modifier.size(48.dp).testTag("lyrics_translate_btn"),
                ) {
                  Box(contentAlignment = Alignment.Center) {
                    Icon(
                      imageVector = Icons.Rounded.Translate,
                      contentDescription = strings.translateLyrics,
                      tint = Color.White,
                      modifier = Modifier.size(20.dp),
                    )
                  }
                }

                CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                  Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                  ) {
                    IconButton(
                      onClick = onPrevious,
                      modifier = Modifier.size(48.dp).testTag("lyrics_prev_btn"),
                    ) {
                      Icon(
                        imageVector = Icons.Rounded.SkipPrevious,
                        contentDescription = null,
                        tint = Color.White,
                        modifier = Modifier.size(30.dp),
                      )
                    }

                    SonvaConcavePlayPauseButton(
                      playing = playbackState.playing,
                      onClick = onPlayPause,
                      size = 58.dp,
                      iconSize = 30.dp,
                      accent = accent,
                      testTag = "lyrics_play_pause_btn",
                    )

                    IconButton(
                      onClick = onNext,
                      modifier = Modifier.size(48.dp).testTag("lyrics_next_btn"),
                    ) {
                      Icon(
                        imageVector = Icons.Rounded.SkipNext,
                        contentDescription = null,
                        tint = Color.White,
                        modifier = Modifier.size(30.dp),
                      )
                    }
                  }
                }

                // Share Lyrics Button
                Surface(
                  shape = CircleShape,
                  color = Color.White.copy(alpha = 0.08f),
                  border = BorderStroke(1.dp, Color.White.copy(alpha = 0.12f)),
                  onClick = {
                    val body = if (lyricsState.lines.isNotEmpty()) {
                      "${track.displayTitle} - ${track.displayArtist}\n\n" +
                        lyricsState.lines.joinToString("\n") { it.text }.take(2000)
                    } else {
                      "${track.displayTitle} - ${track.displayArtist}"
                    }
                    val intent = Intent(Intent.ACTION_SEND).apply {
                      type = "text/plain"
                      putExtra(Intent.EXTRA_TEXT, body)
                    }
                    context.startActivity(
                      Intent.createChooser(intent, strings.shareLyrics).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    )
                  },
                  modifier = Modifier.size(48.dp).testTag("lyrics_share_btn"),
                ) {
                  Box(contentAlignment = Alignment.Center) {
                    Icon(
                      imageVector = Icons.Rounded.Share,
                      contentDescription = strings.shareLyrics,
                      tint = Color.White,
                      modifier = Modifier.size(20.dp),
                    )
                  }
                }
              }
            }
          }
        }
      }
    }
  }
}

@Composable
private fun LyricsModePillTab(
  selected: Boolean,
  icon: androidx.compose.ui.graphics.vector.ImageVector,
  label: String,
  accent: Color,
  testTag: String,
  onClick: () -> Unit,
  modifier: Modifier = Modifier,
) {
  Surface(
    shape = RoundedCornerShape(50),
    color = if (selected) accent.copy(alpha = 0.14f) else Color.White.copy(alpha = 0.06f),
    border = BorderStroke(
      width = 1.dp,
      color = if (selected) accent else Color.White.copy(alpha = 0.16f),
    ),
    onClick = onClick,
    modifier = modifier
      .height(38.dp)
      .testTag(testTag),
  ) {
    Row(
      modifier = Modifier
        .fillMaxSize()
        .padding(horizontal = 10.dp),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.Center,
    ) {
      Icon(
        imageVector = icon,
        contentDescription = null,
        tint = if (selected) accent else Color.White.copy(alpha = 0.85f),
        modifier = Modifier.size(16.dp),
      )
      Spacer(Modifier.width(6.dp))
      Text(
        text = label,
        style = MaterialTheme.typography.labelLarge,
        fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
        color = if (selected) accent else Color.White.copy(alpha = 0.85f),
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
      )
    }
  }
}

@Composable
private fun SyncedLyricSideWave(
  accent: Color,
  phaseDeg: Float,
  playing: Boolean,
) {
  val baseHeights = listOf(0.28f, 0.55f, 0.82f, 1.0f, 0.72f, 0.45f, 0.25f)
  Canvas(modifier = Modifier.width(34.dp).height(26.dp)) {
    val barCount = baseHeights.size
    val barW = 3.dp.toPx()
    val step = (size.width - barW) / (barCount - 1).coerceAtLeast(1)
    for (i in 0 until barCount) {
      val osc = if (playing) {
        0.55f + 0.45f * ((sin((phaseDeg + i * 48f) * PI / 180.0).toFloat() + 1f) * 0.5f)
      } else {
        1f
      }
      val h = (size.height * baseHeights[i] * osc).coerceAtLeast(4f)
      val y = (size.height - h) * 0.5f
      drawRoundRect(
        color = accent,
        topLeft = Offset(i * step, y),
        size = Size(barW, h),
        cornerRadius = CornerRadius(barW / 2f, barW / 2f),
      )
    }
  }
}

@Composable
private fun DetailInfoCard(label: String, value: String) {
  GlassCard(fillColor = Color.White.copy(alpha = 0.10f), borderColor = Color.White.copy(alpha = 0.18f), modifier = Modifier.fillMaxWidth()) {
    Column(modifier = Modifier.padding(14.dp)) {
      Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
      Spacer(Modifier.height(4.dp))
      Text(value, style = MaterialTheme.typography.bodyLarge, color = Color.White)
    }
  }
}

@Composable
fun EditLyricsScreen(
  track: AudioTrack?,
  initialRawText: String,
  onSave: (AudioTrack, String) -> Unit,
  onClear: (AudioTrack) -> Unit,
  onBack: () -> Unit,
) {
  val strings = LocalSonvaStrings.current
  val glass = LocalSonvaGlass.current
  val accent = MaterialTheme.colorScheme.primary
  var text by remember(track?.id, initialRawText) { mutableStateOf(initialRawText) }

  Column(modifier = Modifier.fillMaxSize().navigationBarsPadding()) {
    GlassAppBar(
      title = strings.editLyrics,
      subtitle = track?.displayTitle,
      showBack = true,
      onBackClick = onBack,
      actions = {
        if (track != null) {
          IconButton(
            onClick = {
              onClear(track)
              onBack()
            },
            modifier = Modifier.size(48.dp).testTag("edit_lyrics_clear_btn"),
          ) {
            Icon(Icons.Rounded.Delete, contentDescription = strings.clearLyrics, tint = glass.textPrimary)
          }
        }
      },
    )

    if (track == null) {
      Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Text(strings.noTracksFound, color = glass.textPrimary)
      }
      return
    }

    Column(modifier = Modifier.weight(1f).padding(16.dp)) {
      OutlinedTextField(
        value = text,
        onValueChange = { text = it },
        label = { Text("[00:12.50] ... / Plain text") },
        colors = OutlinedTextFieldDefaults.colors(
          focusedContainerColor = glass.cardFill,
          unfocusedContainerColor = glass.cardFill,
          focusedTextColor = glass.textPrimary,
          unfocusedTextColor = glass.textPrimary,
          focusedBorderColor = accent,
          unfocusedBorderColor = glass.cardBorder,
        ),
        modifier = Modifier
          .weight(1f)
          .fillMaxWidth()
          .testTag("edit_lyrics_field"),
      )

      Spacer(Modifier.height(14.dp))

      Button(
        onClick = {
          onSave(track, text)
          onBack()
        },
        colors = ButtonDefaults.buttonColors(containerColor = accent),
        modifier = Modifier
          .fillMaxWidth()
          .height(50.dp)
          .testTag("edit_lyrics_save_btn"),
      ) {
        Text(strings.save, fontWeight = FontWeight.Bold)
      }
    }
  }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun LyricsSlimSeekBar(
  value: Float,
  accent: Color,
  onValueChange: (Float) -> Unit,
  onValueChangeFinished: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val interactionSource = remember { MutableInteractionSource() }
  val isDragged by interactionSource.collectIsDraggedAsState()
  val isPressed by interactionSource.collectIsPressedAsState()
  val isInteracting = isDragged || isPressed

  Slider(
    value = value,
    onValueChange = onValueChange,
    onValueChangeFinished = onValueChangeFinished,
    interactionSource = interactionSource,
    colors = SliderDefaults.colors(
      thumbColor = accent,
      activeTrackColor = accent,
      inactiveTrackColor = Color.White.copy(alpha = 0.16f),
    ),
    thumb = {
      Box(
        modifier = Modifier
          .width(18.dp)
          .height(48.dp),
        contentAlignment = Alignment.Center,
      ) {
        Box(
          modifier = Modifier
            .size(18.dp)
            .testTag("lyrics_seek_thumb"),
          contentAlignment = Alignment.Center,
        ) {
          if (isInteracting) {
            Box(
              modifier = Modifier
                .size(18.dp)
                .clip(CircleShape)
                .background(accent.copy(alpha = 0.28f)),
            )
          }
          Box(
            modifier = Modifier
              .size(if (isInteracting) 12.dp else 10.dp)
              .clip(CircleShape)
              .background(lerp(accent, Color.White, 0.18f))
              .border(0.75.dp, Color.White.copy(alpha = 0.45f), CircleShape),
          )
        }
      }
    },
    track = { sliderState ->
      val rangeSpan = sliderState.valueRange.endInclusive - sliderState.valueRange.start
      val activeFraction = if (rangeSpan > 0f) {
        ((sliderState.value - sliderState.valueRange.start) / rangeSpan).coerceIn(0f, 1f)
      } else 0f

      Canvas(
        modifier = Modifier
          .fillMaxWidth()
          .height(2.8.dp)
          .testTag("lyrics_seek_track"),
      ) {
        val trackH = size.height
        val corner = CornerRadius(trackH / 2f, trackH / 2f)
        drawRoundRect(
          color = Color.White.copy(alpha = 0.16f),
          topLeft = Offset.Zero,
          size = Size(size.width, trackH),
          cornerRadius = corner,
        )
        val activeW = (size.width * activeFraction).coerceIn(0f, size.width)
        if (activeW > 0f) {
          drawRoundRect(
            brush = Brush.horizontalGradient(
              colors = listOf(
                accent.copy(alpha = 0.80f),
                accent,
                lerp(accent, Color.White, 0.25f),
              ),
              startX = 0f,
              endX = activeW.coerceAtLeast(1f),
            ),
            topLeft = Offset.Zero,
            size = Size(activeW, trackH),
            cornerRadius = corner,
          )
        }
      }
    },
    modifier = modifier
      .heightIn(min = 48.dp)
      .testTag("lyrics_seek_slider"),
  )
}
