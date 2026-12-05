package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Alarm
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.NotificationsActive
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PhoneAndroid
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Save
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.media.AudioTrimActionMode
import com.example.data.media.AudioTrimResult
import com.example.data.media.AudioTrimmer
import com.example.data.media.WaveformExtractor
import com.example.data.model.AudioTrack
import com.example.data.preferences.UserPreferencesRepository
import com.example.ui.components.AlbumArtImage
import com.example.ui.components.GlassCard
import com.example.ui.components.formatDurationMs
import com.example.ui.i18n.LocalSonvaStrings
import com.example.ui.theme.LocalSonvaGlass
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AudioCutterScreen(
  track: AudioTrack?,
  onBack: () -> Unit,
) {
  val context = LocalContext.current
  val strings = LocalSonvaStrings.current
  val glass = LocalSonvaGlass.current
  val accent = MaterialTheme.colorScheme.primary
  val scope = rememberCoroutineScope()
  val prefs = remember { UserPreferencesRepository.getInstance(context) }

  if (track == null) {
    Column(modifier = Modifier.fillMaxSize().statusBarsPadding()) {
      Row(
        modifier = Modifier.fillMaxWidth().padding(12.dp),
        verticalAlignment = Alignment.CenterVertically,
      ) {
        IconButton(onClick = onBack, modifier = Modifier.size(48.dp)) {
          Icon(Icons.Rounded.KeyboardArrowDown, contentDescription = stringResource(R.string.cd_back), tint = glass.textPrimary)
        }
        Text(strings.cutterTitle, style = MaterialTheme.typography.titleLarge, color = glass.textPrimary)
      }
      Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Text(strings.noTracksFound, color = glass.textPrimary)
      }
    }
    return
  }

  val totalMs = track.durationMs.coerceAtLeast(1000L)
  var peaks by remember(track.id) { mutableStateOf<List<Float>>(emptyList()) }
  var loadingWaveform by remember(track.id) { mutableStateOf(true) }

  var startMs by remember(track.id) { mutableLongStateOf(0L) }
  var endMs by remember(track.id) { mutableLongStateOf(totalMs) }
  var previewing by remember { mutableStateOf(false) }
  var previewCursorMs by remember { mutableLongStateOf(0L) }

  var clipTitle by remember(track.id) { mutableStateOf("${track.displayTitle} (Clip)") }
  var isSaving by remember { mutableStateOf(false) }
  var statusMessage by remember { mutableStateOf<String?>(null) }
  var showWriteSettingsDialog by remember { mutableStateOf(false) }
  var showExportSheet by remember { mutableStateOf(false) }

  LaunchedEffect(track.id) {
    loadingWaveform = true
    val cached = prefs.getCachedWaveform(track.sourceForPlayback)
    if (cached != null) {
      peaks = cached
      loadingWaveform = false
    } else {
      val extracted = WaveformExtractor.extractPeaks(
        context = context,
        source = track.sourceForPlayback,
        durationMs = totalMs,
        targetBins = 128,
      )
      peaks = extracted
      prefs.saveCachedWaveform(track.sourceForPlayback, extracted)
      loadingWaveform = false
    }
  }

  DisposableEffect(Unit) {
    onDispose {
      AudioTrimmer.stopPreview()
    }
  }

  if (showWriteSettingsDialog) {
    AlertDialog(
      onDismissRequest = { showWriteSettingsDialog = false },
      title = { Text(strings.audioCutter) },
      text = { Text(strings.writeSettingsNeeded) },
      confirmButton = {
        TextButton(onClick = {
          showWriteSettingsDialog = false
          context.startActivity(AudioTrimmer.buildWriteSettingsIntent(context))
        }) {
          Text(strings.openSettings)
        }
      },
      dismissButton = {
        TextButton(onClick = { showWriteSettingsDialog = false }) { Text(strings.cancel) }
      },
    )
  }

  fun triggerTrim(mode: AudioTrimActionMode) {
    if (isSaving) return
    AudioTrimmer.stopPreview()
    previewing = false
    isSaving = true
    statusMessage = null
    scope.launch {
      val result = AudioTrimmer.trimAndSave(
        context = context,
        track = track,
        startMs = startMs,
        endMs = endMs,
        clipTitle = clipTitle,
        mode = mode,
      )
      isSaving = false
      when (result) {
        is AudioTrimResult.Success -> {
          showExportSheet = false
          if (result.requiresWriteSettingsPermission) {
            showWriteSettingsDialog = true
            statusMessage = strings.clipSavedSuccess
          } else if (result.assignedAsSystemTone) {
            statusMessage = strings.systemToneUpdated
          } else {
            statusMessage = "${strings.clipSavedSuccess} (${result.displayPath})"
          }
        }
        is AudioTrimResult.Error -> {
          statusMessage = result.message
        }
      }
    }
  }

  if (showExportSheet) {
    ModalBottomSheet(
      onDismissRequest = { if (!isSaving) showExportSheet = false },
      containerColor = if (glass.isLight) Color(0xFFFDFEFF) else Color(0xFF141822),
      contentColor = glass.textPrimary,
      shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
    ) {
      Column(
        modifier = Modifier
          .fillMaxWidth()
          .padding(horizontal = 20.dp)
          .padding(bottom = 26.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
      ) {
        Text(
          text = strings.saveClip,
          style = MaterialTheme.typography.titleLarge,
          fontWeight = FontWeight.Bold,
          color = glass.textPrimary,
        )

        OutlinedTextField(
          value = clipTitle,
          onValueChange = { clipTitle = it },
          singleLine = true,
          label = { Text(strings.saveClip) },
          colors = OutlinedTextFieldDefaults.colors(
            focusedContainerColor = glass.cardFill,
            unfocusedContainerColor = glass.cardFill,
            focusedTextColor = glass.textPrimary,
            unfocusedTextColor = glass.textPrimary,
            focusedBorderColor = accent,
            unfocusedBorderColor = glass.cardBorder,
          ),
          modifier = Modifier.fillMaxWidth().testTag("cutter_clip_title_input"),
        )

        if (isSaving) {
          Box(modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp), contentAlignment = Alignment.Center) {
            CircularProgressIndicator(color = accent)
          }
        }

        CutterExportButton(
          icon = Icons.Rounded.Save,
          label = strings.saveClip,
          enabled = !isSaving,
          testTag = "cutter_save_btn",
          onClick = { triggerTrim(AudioTrimActionMode.SAVE) },
        )
        CutterExportButton(
          icon = Icons.Rounded.PhoneAndroid,
          label = strings.setAsRingtone,
          enabled = !isSaving,
          testTag = "cutter_ringtone_btn",
          onClick = { triggerTrim(AudioTrimActionMode.RINGTONE) },
        )
        CutterExportButton(
          icon = Icons.Rounded.NotificationsActive,
          label = strings.setAsNotification,
          enabled = !isSaving,
          testTag = "cutter_notification_btn",
          onClick = { triggerTrim(AudioTrimActionMode.NOTIFICATION) },
        )
        CutterExportButton(
          icon = Icons.Rounded.Alarm,
          label = strings.setAsAlarm,
          enabled = !isSaving,
          testTag = "cutter_alarm_btn",
          onClick = { triggerTrim(AudioTrimActionMode.ALARM) },
        )
      }
    }
  }

  Column(
    modifier = Modifier
      .fillMaxSize()
      .background(if (glass.isLight) Color(0xFFF3F5FA) else Color(0xFF101116))
      .statusBarsPadding()
      .navigationBarsPadding()
      .padding(horizontal = 16.dp, vertical = 10.dp),
    horizontalAlignment = Alignment.CenterHorizontally,
  ) {
    // Header matching Screenshot 6
    Box(modifier = Modifier.fillMaxWidth()) {
      IconButton(
        onClick = onBack,
        modifier = Modifier
          .align(Alignment.CenterStart)
          .size(48.dp)
          .testTag("appbar_back_button"),
      ) {
        Icon(
          Icons.Rounded.KeyboardArrowDown,
          contentDescription = stringResource(R.string.cd_back),
          tint = glass.textPrimary,
          modifier = Modifier.size(30.dp),
        )
      }
      Text(
        text = strings.cutterTitle,
        style = MaterialTheme.typography.titleLarge,
        fontWeight = FontWeight.Bold,
        color = glass.textPrimary,
        modifier = Modifier.align(Alignment.Center),
      )
    }

    Spacer(Modifier.height(10.dp))

    Text(
      text = track.displayTitle,
      style = MaterialTheme.typography.titleMedium,
      fontWeight = FontWeight.Bold,
      color = glass.textPrimary,
      textAlign = TextAlign.Center,
      maxLines = 1,
      overflow = TextOverflow.Ellipsis,
    )
    Spacer(Modifier.height(4.dp))
    Text(
      text = track.displayArtist,
      style = MaterialTheme.typography.bodyMedium,
      color = glass.textSecondary,
      textAlign = TextAlign.Center,
      maxLines = 1,
      overflow = TextOverflow.Ellipsis,
    )

    Spacer(Modifier.height(18.dp))

    // Center Glass Card Art Display
    Surface(
      shape = RoundedCornerShape(22.dp),
      color = if (glass.isLight) Color.White.copy(alpha = 0.72f) else Color(0xFF28292E),
      border = BorderStroke(1.dp, glass.cardBorder),
      modifier = Modifier
        .fillMaxWidth()
        .weight(1f),
    ) {
      Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        if (track.albumArtUri.isNotBlank()) {
          AlbumArtImage(
            artUri = track.albumArtUri,
            size = 220.dp,
            cornerRadius = 20.dp,
          )
        }
      }
    }

    if (!statusMessage.isNullOrBlank()) {
      Spacer(Modifier.height(8.dp))
      GlassCard(fillColor = accent.copy(alpha = 0.22f), borderColor = accent, modifier = Modifier.fillMaxWidth()) {
        Text(
          text = statusMessage.orEmpty(),
          color = glass.textPrimary,
          style = MaterialTheme.typography.bodySmall,
          modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
        )
      }
    }

    Spacer(Modifier.height(14.dp))

    // Selection Timestamp Summary Row
    Row(
      modifier = Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.SpaceBetween,
      verticalAlignment = Alignment.CenterVertically,
    ) {
      Text(
        text = "${strings.selectedDurationLabel} ${formatDurationMs(endMs - startMs)}",
        style = MaterialTheme.typography.bodySmall,
        color = glass.textSecondary,
      )
      Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(
          text = formatDurationMs(startMs),
          style = MaterialTheme.typography.bodySmall,
          color = glass.textSecondary,
        )
        Text(
          text = formatDurationMs(endMs),
          style = MaterialTheme.typography.bodySmall,
          color = glass.textSecondary,
        )
      }
    }

    Spacer(Modifier.height(8.dp))

    // Warm Orange-Tinted PCM Waveform Strip with draggable handles & floating bubble (Screenshot 6)
    val stripOrange = Color(0xFFFF8C1A)
    BoxWithConstraints(
      modifier = Modifier
        .fillMaxWidth()
        .height(94.dp)
        .clip(RoundedCornerShape(14.dp))
        .background(Color(0xFF8C4914).copy(alpha = 0.56f))
        .testTag("cutter_range_slider"),
    ) {
      val widthPx = constraints.maxWidth.toFloat().coerceAtLeast(1f)
      val startFrac = (startMs.toFloat() / totalMs.toFloat()).coerceIn(0f, 1f)
      val endFrac = (endMs.toFloat() / totalMs.toFloat()).coerceIn(0f, 1f)
      val cursorFrac = (previewCursorMs.toFloat() / totalMs.toFloat()).coerceIn(0f, 1f)

      if (loadingWaveform) {
        CircularProgressIndicator(color = stripOrange, modifier = Modifier.align(Alignment.Center))
      } else {
        var draggingStart by remember { mutableStateOf(true) }

        Canvas(
          modifier = Modifier
            .fillMaxSize()
            .pointerInput(totalMs) {
              detectDragGestures(
                onDragStart = { down ->
                  val frac = (down.x / size.width.toFloat()).coerceIn(0f, 1f)
                  val curStartFrac = startMs.toFloat() / totalMs.toFloat()
                  val curEndFrac = endMs.toFloat() / totalMs.toFloat()
                  draggingStart = abs(frac - curStartFrac) <= abs(frac - curEndFrac)
                },
                onDrag = { change, _ ->
                  change.consume()
                  val frac = (change.position.x / size.width.toFloat()).coerceIn(0f, 1f)
                  val ms = (frac * totalMs).toLong()
                  if (draggingStart) {
                    startMs = min(ms, endMs - 1000L).coerceAtLeast(0L)
                  } else {
                    endMs = max(ms, startMs + 1000L).coerceAtMost(totalMs)
                  }
                },
              )
            },
        ) {
          val count = peaks.size.coerceAtLeast(1)
          val gap = 2.2f
          val barW = ((size.width - (count - 1) * gap) / count).coerceAtLeast(1.5f)
          for (i in 0 until count) {
            val frac = i.toFloat() / count.toFloat()
            val inside = frac in startFrac..endFrac
            val amp = peaks[i].coerceIn(0.12f, 1f)
            val barH = size.height * 0.86f * amp
            val x = i * (barW + gap)
            val y = (size.height - barH) / 2f
            drawRoundRect(
              color = if (inside) Color(0xFFFFB26B).copy(alpha = 0.85f) else Color.White.copy(alpha = 0.25f),
              topLeft = Offset(x, y),
              size = Size(barW, barH),
              cornerRadius = CornerRadius(2f, 2f),
            )
          }

          val sx = (startFrac * size.width).coerceIn(6f, size.width - 6f)
          val ex = (endFrac * size.width).coerceIn(6f, size.width - 6f)
          drawLine(stripOrange, Offset(sx, 0f), Offset(sx, size.height), strokeWidth = 5f)
          drawLine(stripOrange, Offset(ex, 0f), Offset(ex, size.height), strokeWidth = 5f)
          drawCircle(stripOrange, radius = 12f, center = Offset(sx, size.height * 0.78f))
          drawCircle(stripOrange, radius = 12f, center = Offset(ex, size.height * 0.78f))

          if (previewing) {
            val cx = (cursorFrac * size.width).coerceIn(0f, size.width)
            drawLine(Color.White, Offset(cx, 0f), Offset(cx, size.height), strokeWidth = 4f)
          }
        }

        // Floating start time pill chip
        val bubbleX = (startFrac * widthPx).roundToInt().coerceIn(8, (widthPx - 140).roundToInt().coerceAtLeast(8))
        Surface(
          shape = RoundedCornerShape(10.dp),
          color = Color.Black.copy(alpha = 0.65f),
          modifier = Modifier
            .offset { IntOffset(bubbleX, 8) },
        ) {
          Text(
            text = formatDurationMs(startMs),
            style = MaterialTheme.typography.labelMedium,
            color = Color.White,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
          )
        }
      }
    }

    Spacer(Modifier.height(18.dp))

    // Bottom Side-by-Side Preview & Save Buttons (matching Screenshot 6)
    Row(
      modifier = Modifier
        .fillMaxWidth()
        .padding(bottom = 8.dp),
      horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
      Surface(
        shape = RoundedCornerShape(16.dp),
        color = if (glass.isLight) Color.White else Color(0xFF1D1E24),
        border = BorderStroke(1.dp, glass.cardBorder),
        onClick = {
          if (previewing) {
            AudioTrimmer.stopPreview()
            previewing = false
          } else {
            previewing = true
            previewCursorMs = startMs
            AudioTrimmer.startPreview(
              context = context,
              track = track,
              startMs = startMs,
              endMs = endMs,
              scope = scope,
              onProgressMs = { previewCursorMs = it },
              onCompleted = { previewing = false },
            )
          }
        },
        modifier = Modifier
          .weight(1f)
          .height(54.dp)
          .testTag("cutter_preview_button"),
      ) {
        Row(
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.Center,
        ) {
          Box(
            modifier = Modifier
              .size(24.dp)
              .clip(CircleShape)
              .background(glass.textPrimary),
            contentAlignment = Alignment.Center,
          ) {
            Icon(
              imageVector = if (previewing) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
              contentDescription = null,
              tint = if (glass.isLight) Color.White else Color.Black,
              modifier = Modifier.size(16.dp),
            )
          }
          Spacer(Modifier.width(10.dp))
          Text(
            text = if (previewing) strings.stopPreview else strings.previewShort,
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.Bold,
            color = glass.textPrimary,
          )
        }
      }

      Surface(
        shape = RoundedCornerShape(16.dp),
        color = if (glass.isLight) Color.White else Color(0xFF1D1E24),
        border = BorderStroke(1.dp, glass.cardBorder),
        onClick = { showExportSheet = true },
        modifier = Modifier
          .weight(1f)
          .height(54.dp)
          .testTag("cutter_save_sheet_btn"),
      ) {
        Row(
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.Center,
        ) {
          Icon(
            imageVector = Icons.Rounded.Download,
            contentDescription = null,
            tint = glass.textPrimary,
            modifier = Modifier.size(22.dp),
          )
          Spacer(Modifier.width(10.dp))
          Text(
            text = strings.saveShort,
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.Bold,
            color = glass.textPrimary,
          )
        }
      }
    }
  }
}

@Composable
private fun CutterExportButton(
  icon: ImageVector,
  label: String,
  enabled: Boolean,
  testTag: String,
  onClick: () -> Unit,
) {
  val glass = LocalSonvaGlass.current
  val accent = MaterialTheme.colorScheme.primary
  OutlinedButton(
    onClick = onClick,
    enabled = enabled,
    shape = RoundedCornerShape(16.dp),
    modifier = Modifier
      .fillMaxWidth()
      .height(50.dp)
      .testTag(testTag),
  ) {
    Icon(icon, contentDescription = null, tint = accent)
    Spacer(Modifier.width(10.dp))
    Text(label, color = glass.textPrimary, style = MaterialTheme.typography.titleSmall)
  }
}
