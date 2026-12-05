package com.example.ui.screens

import android.net.Uri
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.PlaylistAdd
import androidx.compose.material.icons.automirrored.rounded.QueueMusic
import androidx.compose.material.icons.rounded.ContentCut
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.FavoriteBorder
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.Lyrics
import androidx.compose.material.icons.rounded.Repeat
import androidx.compose.material.icons.rounded.RepeatOne
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.Shuffle
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.SkipPrevious
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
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
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import coil.compose.SubcomposeAsyncImage
import com.example.R
import com.example.data.lyrics.LyricsParser
import com.example.data.model.AudioTrack
import com.example.data.model.PlaybackSnapshot
import com.example.data.model.PlaylistSummary
import com.example.ui.components.AddToPlaylistDialog
import com.example.ui.components.AlbumArtImage
import com.example.ui.components.GlassCard
import com.example.ui.components.SonvaConcavePlayPauseButton
import com.example.ui.components.formatDurationMs
import com.example.ui.components.shareAudioTrack
import com.example.ui.i18n.LocalSonvaStrings
import com.example.ui.viewmodel.LyricsUiState
import java.io.File

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MusicPlayerScreen(
  playbackState: PlaybackSnapshot,
  lyricsState: LyricsUiState,
  customPlaylistNames: List<String>,
  onClose: () -> Unit,
  onPlayPause: () -> Unit,
  onNext: () -> Unit,
  onPrevious: () -> Unit,
  onSeekTo: (Long) -> Unit,
  onToggleFavorite: () -> Unit,
  onToggleShuffle: () -> Unit,
  onCycleRepeat: () -> Unit,
  onJumpToQueueIndex: (Int) -> Unit,
  onAddTrackToPlaylist: (String, String) -> Unit,
  onCreatePlaylist: (String) -> Unit,
  onOpenLyrics: (String) -> Unit,
  onOpenEqualizer: () -> Unit,
  onOpenCutter: (String) -> Unit,
  customPlaylists: List<PlaylistSummary> = emptyList(),
  favoriteCount: Int = if (playbackState.isFavorite) 1 else 0,
  onCreatePlaylistWithTrack: ((String, String) -> Unit)? = null,
) {
  val track = playbackState.currentTrack
  val strings = LocalSonvaStrings.current
  val accent = MaterialTheme.colorScheme.primary
  val context = LocalContext.current

  var showQueueSheet by remember { mutableStateOf(false) }
  var showAddToPlaylist by remember { mutableStateOf(false) }

  if (track != null && showAddToPlaylist) {
    val resolvedNames = remember(customPlaylists, customPlaylistNames) {
      if (customPlaylists.isNotEmpty()) customPlaylists.map { it.name } else customPlaylistNames
    }
    val resolvedCounts = remember(customPlaylists) {
      customPlaylists.associate { it.name to it.tracks.size }
    }
    val alreadyInPlaylists = remember(customPlaylists, track.id) {
      customPlaylists
        .filter { pl -> pl.tracks.any { it.id == track.id } }
        .map { it.name }
        .toSet()
    }
    AddToPlaylistDialog(
      playlistNames = resolvedNames,
      playlistCounts = resolvedCounts,
      includeFavorites = true,
      isFavorite = playbackState.isFavorite,
      favoritesCount = favoriteCount,
      onSelectFavorites = {
        if (!playbackState.isFavorite) {
          onToggleFavorite()
        }
      },
      alreadyInPlaylists = alreadyInPlaylists,
      onDismiss = { showAddToPlaylist = false },
      onSelectPlaylist = { pl -> onAddTrackToPlaylist(pl, track.id) },
      onCreateNewPlaylist = { name ->
        if (onCreatePlaylistWithTrack != null) {
          onCreatePlaylistWithTrack(name, track.id)
        } else {
          onCreatePlaylist(name)
          onAddTrackToPlaylist(name, track.id)
        }
      },
    )
  }

  if (showQueueSheet) {
    ModalBottomSheet(
      onDismissRequest = { showQueueSheet = false },
      containerColor = Color(0xFF0A0B10),
      contentColor = Color.White,
      shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
    ) {
      Column(
        modifier = Modifier
          .fillMaxWidth()
          .padding(horizontal = 20.dp)
          .padding(bottom = 26.dp),
      ) {
        Row(
          modifier = Modifier
            .fillMaxWidth()
            .padding(bottom = 14.dp),
          horizontalArrangement = Arrangement.SpaceBetween,
          verticalAlignment = Alignment.CenterVertically,
        ) {
          Text(
            text = strings.queueSheetTitle,
            style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.Bold,
            color = Color.White,
          )
          Text(
            text = "${playbackState.queue.size} ${strings.songCountLabel}",
            style = MaterialTheme.typography.titleMedium,
            color = Color.White.copy(alpha = 0.72f),
          )
        }

        LazyColumn(
          modifier = Modifier.height(400.dp),
          verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
          itemsIndexed(playbackState.queue) { idx, qTrack ->
            val isCur = idx == playbackState.currentIndex
            Row(
              modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(16.dp))
                .background(if (isCur) accent.copy(alpha = 0.16f) else Color.Transparent)
                .clickable {
                  onJumpToQueueIndex(idx)
                  showQueueSheet = false
                }
                .padding(horizontal = 8.dp, vertical = 6.dp)
                .testTag("queue_item_$idx"),
              verticalAlignment = Alignment.CenterVertically,
            ) {
              AlbumArtImage(artUri = qTrack.albumArtUri, size = 50.dp, cornerRadius = 12.dp)
              Spacer(Modifier.width(12.dp))
              Column(modifier = Modifier.weight(1f)) {
                Text(
                  text = qTrack.displayTitle,
                  style = MaterialTheme.typography.titleSmall.copy(textDirection = TextDirection.Content),
                  fontWeight = FontWeight.SemiBold,
                  color = if (isCur) accent else Color.White,
                  maxLines = 1,
                  overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(2.dp))
                Text(
                  text = qTrack.displayArtist,
                  style = MaterialTheme.typography.bodySmall.copy(textDirection = TextDirection.Content),
                  color = Color.White.copy(alpha = 0.65f),
                  maxLines = 1,
                  overflow = TextOverflow.Ellipsis,
                )
              }
            }
          }
        }
      }
    }
  }

  val activeLyricPair = remember(lyricsState.lines, playbackState.positionMs) {
    val lines = lyricsState.lines
    if (lines.isEmpty()) {
      null to null
    } else {
      val idx = LyricsParser.findActiveLineIndex(lines, playbackState.positionMs)
      if (idx in lines.indices) {
        lines[idx].text to lines.getOrNull(idx + 1)?.text
      } else {
        lines.firstOrNull()?.text to lines.getOrNull(1)?.text
      }
    }
  }

  val density = LocalDensity.current
  val closeThresholdPx = with(density) { 88.dp.toPx() }
  var dragOffsetY by remember { mutableFloatStateOf(0f) }
  var isDraggingDown by remember { mutableStateOf(false) }
  var closeTriggered by remember { mutableStateOf(false) }
  val animatedOffsetY by animateFloatAsState(
    targetValue = dragOffsetY,
    animationSpec = if (isDraggingDown) snap() else spring(),
    label = "player_swipe_down_offset",
  )

  Box(
    modifier = Modifier
      .fillMaxSize()
      .graphicsLayer {
        translationY = animatedOffsetY
        alpha = (1f - (animatedOffsetY / 1200f)).coerceIn(0.60f, 1f)
      }
      .background(Color(0xFF141312))
      .pointerInput(Unit) {
        var cumulativeUp = 0f
        detectVerticalDragGestures(
          onDragStart = {
            isDraggingDown = false
            cumulativeUp = 0f
          },
          onDragEnd = {
            isDraggingDown = false
            if (dragOffsetY >= closeThresholdPx && !closeTriggered) {
              closeTriggered = true
              onClose()
            } else {
              dragOffsetY = 0f
            }
            cumulativeUp = 0f
          },
          onDragCancel = {
            isDraggingDown = false
            dragOffsetY = 0f
            cumulativeUp = 0f
          },
          onVerticalDrag = { _, dragAmount ->
            if (dragOffsetY > 0f || dragAmount > 0f) {
              isDraggingDown = true
              dragOffsetY = (dragOffsetY + dragAmount).coerceAtLeast(0f)
              cumulativeUp = 0f
            } else {
              cumulativeUp += dragAmount
              if (cumulativeUp < -56f) {
                showQueueSheet = true
                cumulativeUp = 0f
              }
            }
          },
        )
      },
  ) {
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
        modifier = Modifier
          .fillMaxSize()
          .blur(42.dp),
      )
    } else {
      Image(
        painter = painterResource(R.drawable.sonva_background),
        contentDescription = null,
        contentScale = ContentScale.Crop,
        modifier = Modifier
          .fillMaxSize()
          .blur(32.dp),
      )
    }

    // Deep charcoal moody gradient matching original MusicPlayer screenshot
    Box(
      modifier = Modifier
        .fillMaxSize()
        .background(
          Brush.verticalGradient(
            listOf(
              Color(0xFF1E1D1B).copy(alpha = 0.72f),
              Color(0xFF181716).copy(alpha = 0.84f),
              Color(0xFF0E0D0C).copy(alpha = 0.94f),
            )
          )
        )
    )

    if (track == null) {
      Column(
        modifier = Modifier.fillMaxSize().safeDrawingPadding().padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
      ) {
        Text(strings.noTracksFound, color = Color.White, style = MaterialTheme.typography.titleMedium)
        Spacer(Modifier.height(16.dp))
        IconButton(onClick = onClose, modifier = Modifier.size(48.dp)) {
          Icon(Icons.Rounded.KeyboardArrowDown, contentDescription = stringResource(R.string.cd_back), tint = Color.White)
        }
      }
      return@Box
    }

    BoxWithConstraints(
      modifier = Modifier
        .fillMaxSize()
        .safeDrawingPadding()
        .padding(horizontal = 20.dp, vertical = 10.dp),
    ) {
      val isWideLandscape = maxWidth >= 640.dp || maxWidth > maxHeight
      LaunchedEffect(isWideLandscape) {
        if (isWideLandscape && showAddToPlaylist) {
          showAddToPlaylist = false
        }
      }

      if (!isWideLandscape) {
        // PORTRAIT FULL PLAYER (structural LTR lock, natural script directionality for text)
        CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
          Column(
            modifier = Modifier
              .fillMaxSize()
              .testTag("player_portrait_layout"),
            horizontalAlignment = Alignment.CenterHorizontally,
          ) {
            PlayerTopBar(
              isFavorite = playbackState.isFavorite,
              accent = accent,
              onClose = onClose,
              onToggleFavorite = onToggleFavorite,
              onAddToPlaylist = { showAddToPlaylist = true },
            )

            Spacer(Modifier.weight(0.35f))

            Surface(
              shape = RoundedCornerShape(24.dp),
              color = Color.Black.copy(alpha = 0.25f),
              border = BorderStroke(1.dp, Color.White.copy(alpha = 0.14f)),
              shadowElevation = 18.dp,
              modifier = Modifier.size(290.dp),
            ) {
              AlbumArtImage(
                artUri = track.albumArtUri,
                size = 290.dp,
                cornerRadius = 24.dp,
              )
            }

            Spacer(Modifier.height(22.dp))

            Text(
              text = track.displayTitle,
              style = MaterialTheme.typography.headlineSmall.copy(textDirection = TextDirection.Content),
              color = Color.White,
              fontWeight = FontWeight.Bold,
              textAlign = TextAlign.Center,
              maxLines = 1,
              modifier = Modifier
                .fillMaxWidth()
                .basicMarquee(),
            )
            Spacer(Modifier.height(6.dp))
            Text(
              text = track.displayArtist,
              style = MaterialTheme.typography.bodyMedium.copy(textDirection = TextDirection.Content),
              color = Color.White.copy(alpha = 0.72f),
              textAlign = TextAlign.Center,
              maxLines = 1,
              overflow = TextOverflow.Ellipsis,
            )

            Spacer(Modifier.height(6.dp))

            PlayerInlineSeekRow(
              positionMs = playbackState.positionMs,
              durationMs = playbackState.durationMs,
              accent = accent,
              onSeekTo = onSeekTo,
            )

            Spacer(Modifier.height(6.dp))

            // 2-line centered synced lyrics preview directly beneath the slider
            Column(
              horizontalAlignment = Alignment.CenterHorizontally,
              modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(14.dp))
                .clickable { onOpenLyrics(track.id) }
                .padding(horizontal = 12.dp, vertical = 6.dp)
                .testTag("player_lyric_preview_pill"),
            ) {
              val firstLine = activeLyricPair.first
              val secondLine = activeLyricPair.second
              if (!firstLine.isNullOrBlank()) {
                Text(
                  text = firstLine,
                  style = MaterialTheme.typography.bodyMedium.copy(textDirection = TextDirection.Content),
                  color = Color.White.copy(alpha = 0.88f),
                  textAlign = TextAlign.Center,
                  maxLines = 1,
                  overflow = TextOverflow.Ellipsis,
                )
                if (!secondLine.isNullOrBlank()) {
                  Spacer(Modifier.height(4.dp))
                  Text(
                    text = secondLine,
                    style = MaterialTheme.typography.bodySmall.copy(textDirection = TextDirection.Content),
                    color = Color.White.copy(alpha = 0.54f),
                    textAlign = TextAlign.Center,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                  )
                }
              } else {
                Text(
                  text = strings.lyrics,
                  style = MaterialTheme.typography.bodySmall.copy(textDirection = TextDirection.Content),
                  color = Color.White.copy(alpha = 0.45f),
                  textAlign = TextAlign.Center,
                )
              }
            }

            Spacer(Modifier.weight(0.55f))

            PlayerTransportControls(
              playing = playbackState.playing,
              shuffleMode = playbackState.shuffleMode,
              repeatMode = playbackState.repeatMode,
              accent = accent,
              onToggleShuffle = onToggleShuffle,
              onPrevious = onPrevious,
              onPlayPause = onPlayPause,
              onNext = onNext,
              onCycleRepeat = onCycleRepeat,
            )

            Spacer(Modifier.height(16.dp))

            // Clean 3-icon Bottom Dock (Queue | Equalizer | Audio Cutter)
            Row(
              modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = 8.dp),
              horizontalArrangement = Arrangement.SpaceEvenly,
              verticalAlignment = Alignment.CenterVertically,
            ) {
              DockIcon(
                icon = Icons.AutoMirrored.Rounded.QueueMusic,
                cd = stringResource(R.string.cd_queue),
                tag = "player_queue_button",
                tint = Color.White.copy(alpha = 0.72f),
                onClick = { showQueueSheet = true },
              )
              DockIcon(
                icon = Icons.Rounded.GraphicEq,
                cd = stringResource(R.string.cd_equalizer),
                tag = "player_eq_button",
                tint = Color.White.copy(alpha = 0.88f),
                onClick = onOpenEqualizer,
              )
              DockIcon(
                icon = Icons.Rounded.ContentCut,
                cd = stringResource(R.string.cd_cutter),
                tag = "player_cutter_button",
                tint = Color.White.copy(alpha = 0.72f),
                onClick = { onOpenCutter(track.id) },
              )
            }
          }
        }
      } else {
        // LANDSCAPE 3-COLUMN PLAYER (matching original landscape design)
        val queueListState = rememberLazyListState()
        val lyricsListState = rememberLazyListState()
        val activeLyricIdx = remember(lyricsState.lines, playbackState.positionMs) {
          if (lyricsState.lines.isEmpty()) -1
          else LyricsParser.findActiveLineIndex(lyricsState.lines, playbackState.positionMs)
        }

        LaunchedEffect(playbackState.currentIndex, playbackState.queue.size) {
          if (playbackState.currentIndex in playbackState.queue.indices) {
            queueListState.animateScrollToItem(
              index = (playbackState.currentIndex - 1).coerceAtLeast(0)
            )
          }
        }

        LaunchedEffect(activeLyricIdx) {
          if (activeLyricIdx >= 0 && activeLyricIdx < lyricsState.lines.size) {
            lyricsListState.animateScrollToItem(
              index = (activeLyricIdx - 1).coerceAtLeast(0)
            )
          }
        }

        CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
          Row(
            modifier = Modifier
              .fillMaxSize()
              .testTag("player_landscape_layout"),
            horizontalArrangement = Arrangement.spacedBy(14.dp),
            verticalAlignment = Alignment.CenterVertically,
          ) {
            // LEFT PANE: Large Rounded Album Art + Pill Transport Card + Artist & Title
            Column(
              modifier = Modifier
                .weight(0.29f)
                .fillMaxHeight()
                .testTag("player_art_controls_pane"),
              horizontalAlignment = Alignment.CenterHorizontally,
              verticalArrangement = Arrangement.Center,
            ) {
              BoxWithConstraints(
                modifier = Modifier
                  .weight(1f, fill = false)
                  .fillMaxWidth(),
                contentAlignment = Alignment.Center,
              ) {
                val artSize = minOf(maxWidth, maxHeight).coerceAtLeast(96.dp)
                Surface(
                  shape = RoundedCornerShape(22.dp),
                  color = Color.Black.copy(alpha = 0.25f),
                  border = BorderStroke(1.dp, Color.White.copy(alpha = 0.14f)),
                  shadowElevation = 12.dp,
                  modifier = Modifier.size(artSize),
                ) {
                  AlbumArtImage(
                    artUri = track.albumArtUri,
                    size = artSize,
                    cornerRadius = 22.dp,
                  )
                }
              }

              Spacer(Modifier.height(10.dp))

              Surface(
                shape = RoundedCornerShape(20.dp),
                color = Color.White.copy(alpha = 0.06f),
                border = BorderStroke(1.dp, Color.White.copy(alpha = 0.16f)),
                modifier = Modifier.fillMaxWidth(),
              ) {
                Row(
                  modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 8.dp, vertical = 7.dp),
                  horizontalArrangement = Arrangement.SpaceEvenly,
                  verticalAlignment = Alignment.CenterVertically,
                ) {
                  IconButton(
                    onClick = onPrevious,
                    modifier = Modifier
                      .size(48.dp)
                      .testTag("player_prev_button"),
                  ) {
                    Icon(
                      imageVector = Icons.Rounded.SkipPrevious,
                      contentDescription = stringResource(R.string.cd_previous),
                      tint = Color.White,
                      modifier = Modifier.size(26.dp),
                    )
                  }

                  SonvaConcavePlayPauseButton(
                    playing = playbackState.playing,
                    onClick = onPlayPause,
                    size = 50.dp,
                    iconSize = 26.dp,
                    accent = accent,
                    testTag = "player_play_pause_button",
                  )

                  IconButton(
                    onClick = onNext,
                    modifier = Modifier
                      .size(48.dp)
                      .testTag("player_next_button"),
                  ) {
                    Icon(
                      imageVector = Icons.Rounded.SkipNext,
                      contentDescription = stringResource(R.string.cd_next),
                      tint = Color.White,
                      modifier = Modifier.size(26.dp),
                    )
                  }
                }
              }

              Spacer(Modifier.height(10.dp))

              Text(
                text = track.displayArtist,
                style = MaterialTheme.typography.titleMedium.copy(textDirection = TextDirection.Content),
                fontWeight = FontWeight.Bold,
                color = accent,
                textAlign = TextAlign.Center,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.fillMaxWidth(),
              )
              Spacer(Modifier.height(3.dp))
              Text(
                text = track.displayTitle,
                style = MaterialTheme.typography.bodySmall.copy(textDirection = TextDirection.Content),
                color = Color.White.copy(alpha = 0.78f),
                textAlign = TextAlign.Center,
                maxLines = 1,
                modifier = Modifier
                  .fillMaxWidth()
                  .basicMarquee(),
              )
            }

            // CENTER PANE: Scrollable Curved Queue List + Luminous Gold Curved Divider bowing toward Right Pane
            Box(
              modifier = Modifier
                .weight(0.37f)
                .fillMaxHeight()
                .testTag("player_queue_pane"),
            ) {
              LazyColumn(
                state = queueListState,
                modifier = Modifier
                  .fillMaxSize()
                  .padding(end = 18.dp),
                contentPadding = PaddingValues(vertical = 4.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
              ) {
                itemsIndexed(playbackState.queue) { idx, qTrack ->
                  val isCur = idx == playbackState.currentIndex
                  val curveEndIndent = when (kotlin.math.abs(idx - playbackState.currentIndex)) {
                    0 -> 0.dp
                    1 -> 5.dp
                    else -> 10.dp
                  }
                  Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = if (isCur) accent.copy(alpha = 0.16f) else Color.White.copy(alpha = 0.05f),
                    border = BorderStroke(
                      1.dp,
                      if (isCur) accent else Color.White.copy(alpha = 0.10f),
                    ),
                    onClick = { onJumpToQueueIndex(idx) },
                    modifier = Modifier
                      .fillMaxWidth()
                      .padding(end = curveEndIndent)
                      .testTag("queue_item_$idx"),
                  ) {
                    Row(
                      modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                      verticalAlignment = Alignment.CenterVertically,
                    ) {
                      AlbumArtImage(
                        artUri = qTrack.albumArtUri,
                        size = 38.dp,
                        cornerRadius = 8.dp,
                      )
                      Spacer(Modifier.width(10.dp))
                      Column(modifier = Modifier.weight(1f)) {
                        Text(
                          text = qTrack.displayTitle,
                          style = MaterialTheme.typography.bodyMedium.copy(textDirection = TextDirection.Content),
                          fontWeight = if (isCur) FontWeight.Bold else FontWeight.Medium,
                          color = Color.White,
                          maxLines = 1,
                          overflow = TextOverflow.Ellipsis,
                        )
                        Spacer(Modifier.height(2.dp))
                        Text(
                          text = formatDurationMs(qTrack.durationMs),
                          style = MaterialTheme.typography.labelSmall,
                          color = Color.White.copy(alpha = 0.55f),
                        )
                      }
                    }
                  }
                }
              }

              // Luminous metallic Gold curved divider bowing toward Region 1 (Lyrics, SeekBar & Controls)
              Canvas(
                modifier = Modifier
                  .align(Alignment.CenterEnd)
                  .width(18.dp)
                  .fillMaxHeight()
                  .padding(vertical = 8.dp)
                  .testTag("landscape_gold_curved_divider"),
              ) {
                val geom = computeGoldDividerGeometry(
                  widthPx = size.width,
                  heightPx = size.height,
                  startInsetPx = 3.dp.toPx(),
                  endInsetPx = 2.dp.toPx(),
                )
                val arcPath = Path().apply {
                  moveTo(geom.startX, 0f)
                  quadraticTo(geom.ctrlX, geom.midY, geom.startX, size.height)
                }

                // Soft outer ambient golden glow
                drawPath(
                  path = arcPath,
                  brush = Brush.verticalGradient(
                    colorStops = arrayOf(
                      0.00f to Color.Transparent,
                      0.25f to Color(0xFFF6C453).copy(alpha = 0.08f),
                      0.50f to Color(0xFFFFD875).copy(alpha = 0.16f),
                      0.75f to Color(0xFFF6C453).copy(alpha = 0.08f),
                      1.00f to Color.Transparent,
                    ),
                  ),
                  style = Stroke(width = 8.dp.toPx(), cap = StrokeCap.Round),
                )

                // Inner warm golden glow
                drawPath(
                  path = arcPath,
                  brush = Brush.verticalGradient(
                    colorStops = arrayOf(
                      0.00f to Color.Transparent,
                      0.20f to Color(0xFFF6C453).copy(alpha = 0.22f),
                      0.50f to Color(0xFFFFDF8E).copy(alpha = 0.34f),
                      0.80f to Color(0xFFF6C453).copy(alpha = 0.22f),
                      1.00f to Color.Transparent,
                    ),
                  ),
                  style = Stroke(width = 4.dp.toPx(), cap = StrokeCap.Round),
                )

                // Crisp metallic gold arc core
                drawPath(
                  path = arcPath,
                  brush = Brush.verticalGradient(
                    colorStops = arrayOf(
                      0.00f to Color(0xFFC88A2B).copy(alpha = 0.18f),
                      0.18f to Color(0xFFE5B14B).copy(alpha = 0.80f),
                      0.50f to Color(0xFFFFE6A1),
                      0.82f to Color(0xFFE5B14B).copy(alpha = 0.80f),
                      1.00f to Color(0xFFC88A2B).copy(alpha = 0.18f),
                    ),
                  ),
                  style = Stroke(width = 1.6.dp.toPx(), cap = StrokeCap.Round),
                )

                // Luminous gold center bead on exact Bezier apex
                val dotCenter = Offset(geom.apexX, geom.midY)
                drawCircle(
                  brush = Brush.radialGradient(
                    colors = listOf(
                      Color(0xFFFFE6A1).copy(alpha = 0.45f),
                      Color(0xFFF6C453).copy(alpha = 0.16f),
                      Color.Transparent,
                    ),
                    center = dotCenter,
                    radius = 8.dp.toPx(),
                  ),
                  radius = 8.dp.toPx(),
                  center = dotCenter,
                )
                drawCircle(
                  brush = Brush.radialGradient(
                    colors = listOf(Color(0xFFFFF5CC), Color(0xFFE7B348), Color(0xFFC88A2B)),
                    center = Offset(geom.apexX - 0.6.dp.toPx(), geom.midY - 0.6.dp.toPx()),
                    radius = 3.6.dp.toPx(),
                  ),
                  radius = 3.2.dp.toPx(),
                  center = dotCenter,
                )
              }
            }

            // RIGHT PANE (Region 1): Dark Rounded Lyrics Card + Slim Seek Bar & Times + Repeat/Heart/Shuffle Row
            Column(
              modifier = Modifier
                .weight(0.34f)
                .fillMaxHeight()
                .testTag("player_lyrics_seek_pane"),
              verticalArrangement = Arrangement.SpaceBetween,
            ) {
              Surface(
                shape = RoundedCornerShape(22.dp),
                color = Color.Black.copy(alpha = 0.30f),
                border = BorderStroke(1.dp, Color.White.copy(alpha = 0.14f)),
                onClick = { onOpenLyrics(track.id) },
                modifier = Modifier
                  .weight(1f)
                  .fillMaxWidth()
                  .testTag("player_lyric_preview_pill"),
              ) {
                if (lyricsState.lines.isNotEmpty()) {
                  LazyColumn(
                    state = lyricsListState,
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 18.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                  ) {
                    itemsIndexed(lyricsState.lines) { idx, line ->
                      val isActive = idx == activeLyricIdx
                      Text(
                        text = line.text,
                        style = (if (isActive) MaterialTheme.typography.bodyLarge else MaterialTheme.typography.bodyMedium)
                          .copy(textDirection = TextDirection.Content),
                        fontWeight = if (isActive) FontWeight.Bold else FontWeight.Normal,
                        color = if (isActive) Color.White else Color.White.copy(alpha = 0.52f),
                        textAlign = TextAlign.Center,
                        modifier = Modifier.fillMaxWidth(),
                      )
                    }
                  }
                } else {
                  Box(
                    modifier = Modifier
                      .fillMaxSize()
                      .padding(16.dp),
                    contentAlignment = Alignment.Center,
                  ) {
                    Text(
                      text = strings.lyrics,
                      style = MaterialTheme.typography.bodyMedium.copy(textDirection = TextDirection.Content),
                      color = Color.White.copy(alpha = 0.50f),
                      textAlign = TextAlign.Center,
                    )
                  }
                }
              }

              Spacer(Modifier.height(2.dp))

              val dur = playbackState.durationMs.coerceAtLeast(1L)
              val pos = playbackState.positionMs.coerceIn(0L, dur)
              SonvaSlimSeekBar(
                positionMs = pos,
                durationMs = dur,
                accent = accent,
                onSeekTo = onSeekTo,
                modifier = Modifier.fillMaxWidth(),
              )

              Row(
                modifier = Modifier
                  .fillMaxWidth()
                  .padding(horizontal = 4.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
              ) {
                Text(
                  text = formatDurationMs(pos),
                  style = MaterialTheme.typography.labelMedium,
                  color = Color.White.copy(alpha = 0.72f),
                  modifier = Modifier.testTag("player_elapsed_time"),
                )
                Text(
                  text = formatDurationMs(dur),
                  style = MaterialTheme.typography.labelMedium,
                  color = Color.White.copy(alpha = 0.72f),
                  modifier = Modifier.testTag("player_total_time"),
                )
              }

              Spacer(Modifier.height(6.dp))

              Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.CenterVertically,
              ) {
                IconButton(
                  onClick = onCycleRepeat,
                  modifier = Modifier
                    .size(48.dp)
                    .testTag("player_repeat_button"),
                ) {
                  Icon(
                    imageVector = if (playbackState.repeatMode == 1) Icons.Rounded.RepeatOne else Icons.Rounded.Repeat,
                    contentDescription = stringResource(R.string.cd_repeat),
                    tint = if (playbackState.repeatMode > 0) accent else Color.White.copy(alpha = 0.85f),
                    modifier = Modifier.size(26.dp),
                  )
                }

                IconButton(
                  onClick = onToggleFavorite,
                  modifier = Modifier
                    .size(48.dp)
                    .testTag("player_favorite_button"),
                ) {
                  Icon(
                    imageVector = if (playbackState.isFavorite) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder,
                    contentDescription = stringResource(R.string.cd_favorite),
                    tint = if (playbackState.isFavorite) Color(0xFFFF4D6D) else Color.White.copy(alpha = 0.85f),
                    modifier = Modifier.size(26.dp),
                  )
                }

                IconButton(
                  onClick = onToggleShuffle,
                  modifier = Modifier
                    .size(48.dp)
                    .testTag("player_shuffle_button"),
                ) {
                  Icon(
                    imageVector = Icons.Rounded.Shuffle,
                    contentDescription = stringResource(R.string.cd_shuffle),
                    tint = if (playbackState.shuffleMode) accent else Color.White.copy(alpha = 0.85f),
                    modifier = Modifier.size(26.dp),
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

@Composable
private fun PlayerTopBar(
  isFavorite: Boolean,
  accent: Color,
  onClose: () -> Unit,
  onToggleFavorite: () -> Unit,
  onAddToPlaylist: () -> Unit,
) {
  Row(
    modifier = Modifier.fillMaxWidth(),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.SpaceBetween,
  ) {
    IconButton(
      onClick = onClose,
      modifier = Modifier
        .size(48.dp)
        .testTag("player_close_button"),
    ) {
      Icon(
        Icons.Rounded.KeyboardArrowDown,
        contentDescription = stringResource(R.string.cd_back),
        tint = Color.White.copy(alpha = 0.85f),
        modifier = Modifier.size(30.dp),
      )
    }

    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
      IconButton(
        onClick = onToggleFavorite,
        modifier = Modifier
          .size(48.dp)
          .testTag("player_favorite_button"),
      ) {
        Icon(
          imageVector = if (isFavorite) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder,
          contentDescription = stringResource(R.string.cd_favorite),
          tint = if (isFavorite) Color(0xFFFF4D6D) else Color.White.copy(alpha = 0.78f),
          modifier = Modifier.size(26.dp),
        )
      }
      IconButton(
        onClick = onAddToPlaylist,
        modifier = Modifier
          .size(48.dp)
          .testTag("player_playlist_add_button"),
      ) {
        Icon(
          imageVector = Icons.AutoMirrored.Rounded.PlaylistAdd,
          contentDescription = stringResource(R.string.cd_add_to_playlist),
          tint = Color.White.copy(alpha = 0.78f),
          modifier = Modifier.size(26.dp),
        )
      }
    }
  }
}

@Composable
private fun PlayerInlineSeekRow(
  positionMs: Long,
  durationMs: Long,
  accent: Color,
  onSeekTo: (Long) -> Unit,
) {
  val dur = durationMs.coerceAtLeast(1L)
  val pos = positionMs.coerceIn(0L, dur)
  CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
    Row(
      modifier = Modifier
        .fillMaxWidth()
        .testTag("player_seek_row"),
      verticalAlignment = Alignment.CenterVertically,
    ) {
      Text(
        text = formatDurationMs(pos),
        style = MaterialTheme.typography.labelMedium,
        color = Color.White.copy(alpha = 0.78f),
        modifier = Modifier.testTag("player_elapsed_time"),
      )
      SonvaSlimSeekBar(
        positionMs = pos,
        durationMs = dur,
        accent = accent,
        onSeekTo = onSeekTo,
        modifier = Modifier
          .weight(1f)
          .padding(horizontal = 12.dp),
      )
      Text(
        text = formatDurationMs(dur),
        style = MaterialTheme.typography.labelMedium,
        color = Color.White.copy(alpha = 0.78f),
        modifier = Modifier.testTag("player_total_time"),
      )
    }
  }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SonvaSlimSeekBar(
  positionMs: Long,
  durationMs: Long,
  accent: Color,
  onSeekTo: (Long) -> Unit,
  modifier: Modifier = Modifier,
) {
  val dur = durationMs.coerceAtLeast(1L)
  val pos = positionMs.coerceIn(0L, dur)
  val interactionSource = remember { MutableInteractionSource() }
  val isDragged by interactionSource.collectIsDraggedAsState()
  val isPressed by interactionSource.collectIsPressedAsState()
  val isInteracting = isDragged || isPressed

  CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
    Slider(
      value = pos.toFloat() / dur.toFloat(),
      onValueChange = { frac -> onSeekTo((frac * dur).toLong()) },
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
              .testTag("player_seek_thumb"),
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
            .testTag("player_seek_track"),
        ) {
          val trackH = size.height
          val corner = CornerRadius(trackH / 2f, trackH / 2f)
          // Quiet, translucent remaining track
          drawRoundRect(
            color = Color.White.copy(alpha = 0.16f),
            topLeft = Offset.Zero,
            size = Size(size.width, trackH),
            cornerRadius = corner,
          )
          // Elapsed track preserving accent gradient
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
        .testTag("player_seek_slider"),
    )
  }
}

@Composable
private fun PlayerTransportControls(
  playing: Boolean,
  shuffleMode: Boolean,
  repeatMode: Int,
  accent: Color,
  onToggleShuffle: () -> Unit,
  onPrevious: () -> Unit,
  onPlayPause: () -> Unit,
  onNext: () -> Unit,
  onCycleRepeat: () -> Unit,
) {
  Row(
    modifier = Modifier.fillMaxWidth(),
    horizontalArrangement = Arrangement.SpaceEvenly,
    verticalAlignment = Alignment.CenterVertically,
  ) {
    IconButton(
      onClick = onToggleShuffle,
      modifier = Modifier.size(48.dp).testTag("player_shuffle_button"),
    ) {
      Icon(
        Icons.Rounded.Shuffle,
        contentDescription = stringResource(R.string.cd_shuffle),
        tint = if (shuffleMode) accent else Color.White.copy(alpha = 0.7f),
      )
    }
    IconButton(
      onClick = onPrevious,
      modifier = Modifier.size(54.dp).testTag("player_prev_button"),
    ) {
      Icon(
        Icons.Rounded.SkipPrevious,
        contentDescription = stringResource(R.string.cd_previous),
        tint = Color.White,
        modifier = Modifier.size(34.dp),
      )
    }
    SonvaConcavePlayPauseButton(
      playing = playing,
      onClick = onPlayPause,
      size = 68.dp,
      iconSize = 34.dp,
      accent = accent,
      testTag = "player_play_pause_button",
    )
    IconButton(
      onClick = onNext,
      modifier = Modifier.size(54.dp).testTag("player_next_button"),
    ) {
      Icon(
        Icons.Rounded.SkipNext,
        contentDescription = stringResource(R.string.cd_next),
        tint = Color.White,
        modifier = Modifier.size(34.dp),
      )
    }
    IconButton(
      onClick = onCycleRepeat,
      modifier = Modifier.size(48.dp).testTag("player_repeat_button"),
    ) {
      Icon(
        imageVector = if (repeatMode == 1) Icons.Rounded.RepeatOne else Icons.Rounded.Repeat,
        contentDescription = stringResource(R.string.cd_repeat),
        tint = if (repeatMode > 0) accent else Color.White.copy(alpha = 0.7f),
      )
    }
  }
}

@Composable
private fun DockIcon(
  icon: ImageVector,
  cd: String,
  tag: String,
  tint: Color,
  onClick: () -> Unit,
) {
  IconButton(
    onClick = onClick,
    modifier = Modifier.size(52.dp).testTag(tag),
  ) {
    Icon(icon, contentDescription = cd, tint = tint, modifier = Modifier.size(26.dp))
  }
}

internal data class GoldDividerGeometry(
  val startX: Float,
  val ctrlX: Float,
  val apexX: Float,
  val midY: Float,
)

internal fun computeGoldDividerGeometry(
  widthPx: Float,
  heightPx: Float,
  startInsetPx: Float,
  endInsetPx: Float,
): GoldDividerGeometry {
  val startX = startInsetPx.coerceAtMost(widthPx * 0.4f)
  val ctrlX = (widthPx - endInsetPx).coerceAtLeast(startX + 1f)
  val apexX = (startX + ctrlX) / 2f
  val midY = heightPx / 2f
  return GoldDividerGeometry(
    startX = startX,
    ctrlX = ctrlX,
    apexX = apexX,
    midY = midY,
  )
}

