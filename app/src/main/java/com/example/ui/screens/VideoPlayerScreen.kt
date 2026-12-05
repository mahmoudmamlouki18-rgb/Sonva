package com.example.ui.screens

import android.app.Activity
import android.content.pm.ActivityInfo
import android.view.LayoutInflater
import android.widget.FrameLayout
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Forward10
import androidx.compose.material.icons.rounded.Fullscreen
import androidx.compose.material.icons.rounded.FullscreenExit
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Repeat
import androidx.compose.material.icons.rounded.RepeatOne
import androidx.compose.material.icons.rounded.Replay10
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.media3.ui.PlayerView
import com.example.R
import com.example.data.model.VideoItem
import com.example.playback.VideoPlaybackEngine
import com.example.playback.VideoPlaybackSnapshot
import com.example.ui.components.formatDurationMs
import com.example.ui.i18n.LocalSonvaStrings
import kotlinx.coroutines.delay

@Composable
fun VideoPlayerScreen(
  video: VideoItem?,
  videoState: VideoPlaybackSnapshot,
  onStartVideo: (VideoItem) -> Unit,
  onTogglePlayPause: () -> Unit,
  onSeekTo: (Long) -> Unit,
  onSeekBy: (Long) -> Unit,
  onSetSpeed: (Float) -> Unit,
  onToggleRepeat: () -> Unit,
  onBack: () -> Unit,
  fromHiddenVault: Boolean = false,
  manageFlagSecureLocally: Boolean = true,
) {
  val context = LocalContext.current
  val activity = context as? Activity
  val strings = LocalSonvaStrings.current
  val accent = MaterialTheme.colorScheme.primary
  val activePlayer by VideoPlaybackEngine.playerFlow.collectAsStateWithLifecycle()

  if (manageFlagSecureLocally && fromHiddenVault) {
    FlagSecureEffect(enabled = true, manageStandalone = true)
  }

  var showControls by remember { mutableStateOf(true) }
  var isLandscape by remember { mutableStateOf(false) }
  var showSpeedMenu by remember { mutableStateOf(false) }

  BackHandler {
    onBack()
  }

  LaunchedEffect(video?.id) {
    if (video != null && (videoState.currentVideo?.id != video.id || activePlayer == null)) {
      onStartVideo(video)
    }
  }

  LaunchedEffect(showControls, videoState.playing) {
    if (showControls && videoState.playing) {
      delay(3500L)
      showControls = false
    }
  }

  DisposableEffect(Unit) {
    onDispose {
      activity?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
    }
  }

  Box(
    modifier = Modifier
      .fillMaxSize()
      .background(Color.Black)
      .clickable(
        interactionSource = remember { MutableInteractionSource() },
        indication = null,
      ) {
        showControls = !showControls
      },
  ) {
    AndroidView(
      factory = { ctx ->
        val inflated = runCatching {
          LayoutInflater.from(ctx).inflate(R.layout.view_sonva_player, FrameLayout(ctx), false) as PlayerView
        }.getOrElse {
          PlayerView(ctx)
        }
        inflated.apply {
          useController = false
          keepScreenOn = true
          player = activePlayer
        }
      },
      update = { view ->
        if (view.player !== activePlayer) {
          view.player = activePlayer
        }
      },
      onRelease = { view ->
        view.player = null
      },
      modifier = Modifier.fillMaxSize(),
    )

    if (videoState.isBuffering && videoState.errorMessage == null) {
      CircularProgressIndicator(
        color = accent,
        modifier = Modifier
          .align(Alignment.Center)
          .size(44.dp),
      )
    }

    if (videoState.errorMessage != null) {
      Surface(
        shape = RoundedCornerShape(20.dp),
        color = Color(0xFF1A1B22).copy(alpha = 0.92f),
        modifier = Modifier
          .align(Alignment.Center)
          .padding(24.dp),
      ) {
        Column(
          modifier = Modifier.padding(20.dp),
          horizontalAlignment = Alignment.CenterHorizontally,
        ) {
          Text(
            text = strings.videoErrorMsg,
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold,
            color = Color.White,
            textAlign = TextAlign.Center,
          )
          Spacer(Modifier.height(6.dp))
          Text(
            text = videoState.errorMessage.orEmpty(),
            style = MaterialTheme.typography.bodySmall,
            color = Color.White.copy(alpha = 0.65f),
            textAlign = TextAlign.Center,
          )
          if (video != null) {
            Spacer(Modifier.height(14.dp))
            Button(
              onClick = { onStartVideo(video) },
              colors = ButtonDefaults.buttonColors(containerColor = accent),
              modifier = Modifier.height(48.dp),
            ) {
              Text(strings.retryBtn, color = Color.White, fontWeight = FontWeight.Bold)
            }
          }
        }
      }
    }

    AnimatedVisibility(
      visible = showControls,
      enter = fadeIn(),
      exit = fadeOut(),
      modifier = Modifier.fillMaxSize(),
    ) {
      Box(
        modifier = Modifier
          .fillMaxSize()
          .background(Color.Black.copy(alpha = 0.42f))
          .safeDrawingPadding()
          .padding(14.dp),
      ) {
        // Top bar
        Row(
          modifier = Modifier
            .fillMaxWidth()
            .align(Alignment.TopCenter),
          verticalAlignment = Alignment.CenterVertically,
        ) {
          IconButton(
            onClick = onBack,
            modifier = Modifier
              .size(48.dp)
              .clip(CircleShape)
              .background(Color.White.copy(alpha = 0.14f))
              .testTag("video_back_button"),
          ) {
            Icon(
              Icons.AutoMirrored.Rounded.ArrowBack,
              contentDescription = stringResource(R.string.cd_back),
              tint = Color.White,
            )
          }

          Spacer(Modifier.width(12.dp))

          Text(
            text = (videoState.currentVideo ?: video)?.displayTitle.orEmpty(),
            style = MaterialTheme.typography.titleMedium,
            color = Color.White,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
          )

          Box {
            Surface(
              shape = RoundedCornerShape(12.dp),
              color = Color.White.copy(alpha = 0.16f),
              modifier = Modifier
                .clickable { showSpeedMenu = true }
                .testTag("video_speed_button"),
            ) {
              Text(
                text = "${videoState.speed}x",
                color = Color.White,
                style = MaterialTheme.typography.labelLarge,
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
              )
            }
            DropdownMenu(
              expanded = showSpeedMenu,
              onDismissRequest = { showSpeedMenu = false },
            ) {
              listOf(0.5f, 0.75f, 1.0f, 1.25f, 1.5f, 2.0f).forEach { spd ->
                DropdownMenuItem(
                  text = { Text("${spd}x") },
                  onClick = { onSetSpeed(spd); showSpeedMenu = false },
                )
              }
            }
          }

          Spacer(Modifier.width(8.dp))

          IconButton(
            onClick = onToggleRepeat,
            modifier = Modifier
              .size(48.dp)
              .clip(CircleShape)
              .background(if (videoState.repeatOne) accent.copy(alpha = 0.35f) else Color.White.copy(alpha = 0.14f))
              .testTag("video_repeat_button"),
          ) {
            Icon(
              imageVector = if (videoState.repeatOne) Icons.Rounded.RepeatOne else Icons.Rounded.Repeat,
              contentDescription = strings.repeatOne,
              tint = if (videoState.repeatOne) accent else Color.White,
            )
          }

          Spacer(Modifier.width(8.dp))

          IconButton(
            onClick = {
              isLandscape = !isLandscape
              activity?.requestedOrientation = if (isLandscape) {
                ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
              } else {
                ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
              }
            },
            modifier = Modifier
              .size(48.dp)
              .clip(CircleShape)
              .background(Color.White.copy(alpha = 0.14f))
              .testTag("video_fullscreen_button"),
          ) {
            Icon(
              imageVector = if (isLandscape) Icons.Rounded.FullscreenExit else Icons.Rounded.Fullscreen,
              contentDescription = null,
              tint = Color.White,
            )
          }
        }

        // Center transport controls
        if (videoState.errorMessage == null) {
          Row(
            modifier = Modifier.align(Alignment.Center),
            horizontalArrangement = Arrangement.spacedBy(24.dp),
            verticalAlignment = Alignment.CenterVertically,
          ) {
            IconButton(
              onClick = { onSeekBy(-10_000L) },
              modifier = Modifier
                .size(56.dp)
                .clip(CircleShape)
                .background(Color.Black.copy(alpha = 0.45f))
                .testTag("video_replay_10"),
            ) {
              Icon(Icons.Rounded.Replay10, contentDescription = "-10s", tint = Color.White, modifier = Modifier.size(30.dp))
            }

            IconButton(
              onClick = onTogglePlayPause,
              modifier = Modifier
                .size(72.dp)
                .clip(CircleShape)
                .background(accent)
                .testTag("video_play_pause_button"),
            ) {
              Icon(
                imageVector = if (videoState.playing) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                contentDescription = stringResource(R.string.cd_play_pause),
                tint = Color.Black,
                modifier = Modifier.size(38.dp),
              )
            }

            IconButton(
              onClick = { onSeekBy(10_000L) },
              modifier = Modifier
                .size(56.dp)
                .clip(CircleShape)
                .background(Color.Black.copy(alpha = 0.45f))
                .testTag("video_forward_10"),
            ) {
              Icon(Icons.Rounded.Forward10, contentDescription = "+10s", tint = Color.White, modifier = Modifier.size(30.dp))
            }
          }
        }

        // Bottom timeline bar
        Column(
          modifier = Modifier
            .fillMaxWidth()
            .align(Alignment.BottomCenter),
        ) {
          val dur = videoState.durationMs.coerceAtLeast(1L)
          val pos = videoState.positionMs.coerceIn(0L, dur)
          Slider(
            value = pos.toFloat() / dur.toFloat(),
            onValueChange = { frac -> onSeekTo((frac * dur).toLong()) },
            colors = SliderDefaults.colors(
              thumbColor = accent,
              activeTrackColor = accent,
              inactiveTrackColor = Color.White.copy(alpha = 0.28f),
            ),
            modifier = Modifier.fillMaxWidth().testTag("video_seek_slider"),
          )
          Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
          ) {
            Text(
              text = formatDurationMs(pos),
              style = MaterialTheme.typography.labelMedium,
              color = Color.White,
              fontWeight = FontWeight.Medium,
            )
            Text(
              text = formatDurationMs(dur),
              style = MaterialTheme.typography.labelMedium,
              color = Color.White.copy(alpha = 0.78f),
            )
          }
        }
      }
    }
  }
}
