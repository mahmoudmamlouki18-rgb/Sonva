package com.example.ui.screens

import android.Manifest
import android.content.pm.PackageManager
import android.graphics.BlurMaskFilter
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ShowChart
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.BookmarkAdd
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.PowerSettingsNew
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import com.example.R
import com.example.data.model.BassBoostMode
import com.example.data.model.EqualizerState
import com.example.data.model.VisualizerFrame
import com.example.ui.components.ProAudioVisualizer
import com.example.ui.i18n.LocalSonvaStrings
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

private val EqNeonCyan = Color(0xFF00D8FF)
private val EqNeonPurple = Color(0xFFAA00FF)
private val EqPink = Color(0xFFE91E63)
private val EqOrange = Color(0xFFFF7A00)
private val EqCyan = Color(0xFF00C4EB)
private val EqViolet = Color(0xFF7B4DFF)

@Composable
fun EqualizerScreen(
  eqState: EqualizerState,
  visualizerFrame: VisualizerFrame,
  visualizerNeedsMic: Boolean,
  onSetVisualizerActive: (Boolean) -> Unit,
  onToggleEnabled: (Boolean) -> Unit,
  onSelectPreset: (String) -> Unit,
  onUpdateBand: (Int, Float) -> Unit,
  onUpdateEffects: ((EqualizerState) -> EqualizerState) -> Unit,
  onReset: () -> Unit,
  onBack: () -> Unit,
  onSaveCustomPreset: () -> Unit = {},
  isPlaying: Boolean = false,
) {
  val strings = LocalSonvaStrings.current
  val context = LocalContext.current

  var micGranted by remember {
    mutableStateOf(
      ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
        PackageManager.PERMISSION_GRANTED
    )
  }

  val micLauncher = rememberLauncherForActivityResult(
    ActivityResultContracts.RequestPermission()
  ) { granted ->
    micGranted = granted
    if (granted && eqState.enabled) onSetVisualizerActive(true)
  }

  DisposableEffect(eqState.enabled, micGranted) {
    onSetVisualizerActive(eqState.enabled)
    onDispose {
      onSetVisualizerActive(false)
    }
  }

  val masterEnabled = eqState.enabled
  val controlsAlpha by animateFloatAsState(
    targetValue = if (masterEnabled) 1f else 0.42f,
    label = "eq_master_power_alpha",
  )

  var activeTab by remember { mutableIntStateOf(0) } // 0 = Equalizer, 1 = Sound Effects
  var savedCustomToast by remember { mutableStateOf(false) }

  val bandColors = remember {
    listOf(
      EqPink, EqPink,
      EqOrange, EqOrange, EqOrange,
      EqCyan, EqCyan,
      EqViolet, EqViolet, EqViolet,
    )
  }

  Box(
    modifier = Modifier
      .fillMaxSize()
      .background(
        Brush.verticalGradient(
          listOf(Color(0xFF0B0F1D), Color(0xFF101830), Color(0xFF080C18))
        )
      )
      .statusBarsPadding()
      .navigationBarsPadding(),
  ) {
    Column(modifier = Modifier.fillMaxSize()) {
      // Custom Pro Equalizer Header (matching Screenshots 12 & 14)
      Row(
        modifier = Modifier
          .fillMaxWidth()
          .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
      ) {
        IconButton(
          onClick = onBack,
          modifier = Modifier.size(44.dp).testTag("appbar_back_button"),
        ) {
          Icon(
            Icons.Rounded.KeyboardArrowDown,
            contentDescription = stringResource(R.string.cd_back),
            tint = EqNeonCyan,
            modifier = Modifier.size(28.dp),
          )
        }

        Image(
          painter = painterResource(R.drawable.circle_logo),
          contentDescription = stringResource(R.string.cd_sonva_logo),
          contentScale = ContentScale.Crop,
          modifier = Modifier.size(40.dp).clip(CircleShape),
        )

        Spacer(Modifier.width(10.dp))

        Column(modifier = Modifier.weight(1f)) {
          Image(
            painter = painterResource(R.drawable.sonva_w),
            contentDescription = strings.appName,
            alignment = Alignment.CenterStart,
            contentScale = ContentScale.Fit,
            modifier = Modifier.height(18.dp),
          )
          Text(
            text = strings.proEqualizerSubtitle,
            style = MaterialTheme.typography.bodySmall,
            color = EqNeonCyan,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
          )
        }

        IconButton(
          onClick = onReset,
          enabled = masterEnabled,
          modifier = Modifier
            .size(42.dp)
            .alpha(if (masterEnabled) 1f else 0.35f)
            .testTag("eq_reset_button"),
        ) {
          Icon(Icons.Rounded.Refresh, contentDescription = strings.eqReset, tint = Color.White.copy(alpha = 0.72f))
        }

        Switch(
          checked = masterEnabled,
          onCheckedChange = { on ->
            savedCustomToast = false
            onToggleEnabled(on)
          },
          colors = SwitchDefaults.colors(
            checkedThumbColor = EqNeonCyan,
            checkedTrackColor = EqNeonCyan.copy(alpha = 0.35f),
            uncheckedThumbColor = Color.LightGray,
            uncheckedTrackColor = Color(0xFF1D2436),
          ),
          modifier = Modifier.testTag("eq_master_switch"),
        )
      }

      AnimatedVisibility(visible = !masterEnabled) {
        Surface(
          shape = RoundedCornerShape(12.dp),
          color = Color(0xFF171E30).copy(alpha = 0.90f),
          border = BorderStroke(1.dp, Color.White.copy(alpha = 0.14f)),
          modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 14.dp)
            .padding(bottom = 8.dp)
            .testTag("eq_off_banner"),
        ) {
          Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
          ) {
            Icon(
              imageVector = Icons.Rounded.PowerSettingsNew,
              contentDescription = null,
              tint = Color.White.copy(alpha = 0.65f),
              modifier = Modifier.size(16.dp),
            )
            Text(
              text = strings.eqBypassedNotice,
              style = MaterialTheme.typography.bodySmall,
              color = Color.White.copy(alpha = 0.78f),
              maxLines = 1,
              overflow = TextOverflow.Ellipsis,
            )
          }
        }
      }

      Column(
        modifier = Modifier
          .weight(1f)
          .padding(horizontal = 14.dp)
          .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(12.dp),
      ) {
        // World-class Beat & Rhythm Visualizer with switchable patterns
        ProAudioVisualizer(
          frame = visualizerFrame,
          style = eqState.visualizerStyle,
          enabled = masterEnabled,
          isPlaying = isPlaying,
          micGranted = micGranted,
          visualizerNeedsMic = visualizerNeedsMic,
          onSelectStyle = { newStyle ->
            onUpdateEffects { it.copy(visualizerStyle = newStyle) }
          },
          onRequestMicPermission = {
            micLauncher.launch(Manifest.permission.RECORD_AUDIO)
          },
        )

        // Page-wide controls controlled by App Bar Master Switch
        Column(
          modifier = Modifier
            .fillMaxWidth()
            .alpha(controlsAlpha),
          verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
        // Purple-to-Cyan Gradient Segmented Toggle (المعادل | تأثيرات الصوت)
        Surface(
          shape = RoundedCornerShape(18.dp),
          color = Color(0xFF171E30),
          border = BorderStroke(1.dp, Color.White.copy(alpha = 0.12f)),
          modifier = Modifier.fillMaxWidth(),
        ) {
          Row(modifier = Modifier.fillMaxWidth().padding(3.dp)) {
            listOf(
              Triple(0, strings.equalizer, "eq_tab_bands"),
              Triple(1, strings.eqEffects, "eq_tab_effects"),
            ).forEach { (idx, label, tag) ->
              val selected = activeTab == idx
              val grad = Brush.horizontalGradient(listOf(EqNeonPurple, EqNeonCyan))
              Box(
                modifier = Modifier
                  .weight(1f)
                  .height(46.dp)
                  .clip(RoundedCornerShape(15.dp))
                  .then(
                    if (selected) Modifier.background(grad) else Modifier
                  )
                  .clickable(enabled = masterEnabled) { activeTab = idx }
                  .testTag(tag),
                contentAlignment = Alignment.Center,
              ) {
                Text(
                  text = label,
                  style = MaterialTheme.typography.titleSmall,
                  fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                  color = if (selected) Color.White else Color.White.copy(alpha = 0.65f),
                )
              }
            }
          }
        }

        if (activeTab == 0) {
          // Preset Chips Row
          val presetNames = remember(eqState.hasCustomPreset) {
            buildList {
              addAll(EqualizerState.Presets.keys)
              if (eqState.hasCustomPreset || eqState.selectedPreset == "Custom") add("Custom")
            }
          }

          Row(
            modifier = Modifier
              .fillMaxWidth()
              .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
          ) {
            presetNames.forEach { preset ->
              val selected = eqState.selectedPreset == preset
              val chipShape = RoundedCornerShape(14.dp)
              Box(
                modifier = Modifier
                  .clip(chipShape)
                  .then(
                    if (selected) {
                      Modifier
                        .background(Brush.horizontalGradient(listOf(EqNeonPurple, Color(0xFF4F5BFF))))
                        .border(1.5.dp, EqNeonCyan, chipShape)
                    } else {
                      Modifier
                        .background(Color(0xFF151C2C))
                        .border(1.dp, Color.White.copy(alpha = 0.16f), chipShape)
                    }
                  )
                  .clickable(enabled = masterEnabled) {
                    savedCustomToast = false
                    onSelectPreset(preset)
                  }
                  .padding(horizontal = 18.dp, vertical = 10.dp)
                  .testTag("eq_preset_$preset"),
                contentAlignment = Alignment.Center,
              ) {
                Text(
                  text = if (preset == "Custom") strings.eqCustom else preset,
                  style = MaterialTheme.typography.labelLarge,
                  fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                  color = Color.White,
                )
              }
            }
          }

          // 10 Vertical Multi-Colored Faders Card (matching Screenshot 12)
          Surface(
            shape = RoundedCornerShape(24.dp),
            color = Color(0xFF111726),
            border = BorderStroke(1.dp, Color.White.copy(alpha = 0.12f)),
            modifier = Modifier.fillMaxWidth(),
          ) {
            Column(modifier = Modifier.padding(14.dp)) {
              Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.padding(bottom = 14.dp),
              ) {
                Box(
                  modifier = Modifier
                    .size(40.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(EqNeonCyan.copy(alpha = 0.16f))
                    .border(1.dp, EqNeonCyan.copy(alpha = 0.35f), RoundedCornerShape(12.dp)),
                  contentAlignment = Alignment.Center,
                ) {
                  Icon(Icons.Rounded.Tune, contentDescription = null, tint = EqNeonCyan, modifier = Modifier.size(20.dp))
                }
                Spacer(Modifier.width(12.dp))
                Text(
                  text = strings.freqBandsTitle,
                  style = MaterialTheme.typography.titleMedium,
                  fontWeight = FontWeight.Bold,
                  color = Color.White,
                )
              }

              val effectiveBands = remember(eqState.bandsDb, eqState.bassDb, eqState.trebleDb, eqState.bassMode) {
                EqualizerState.effectiveBandsDb(eqState)
              }
              Box(modifier = Modifier.fillMaxWidth()) {
                EqFrequencyResponseCurveOverlay(
                  bandsDb = eqState.bandsDb,
                  effectiveBandsDb = effectiveBands,
                  enabled = masterEnabled,
                  modifier = Modifier
                    .fillMaxWidth()
                    .height(210.dp),
                )

                Row(
                  modifier = Modifier.fillMaxWidth(),
                  horizontalArrangement = Arrangement.spacedBy(3.dp),
                ) {
                  EqualizerState.BandLabels.forEachIndexed { idx, freqLabel ->
                    val db = eqState.bandsDb.getOrElse(idx) { 0f }
                    val bandColor = bandColors[idx]
                    VerticalEqBandColumn(
                      freqLabel = freqLabel,
                      db = db,
                      enabled = masterEnabled,
                      bandColor = bandColor,
                      testTag = "eq_band_slider_$idx",
                      onChangeDb = { newDb ->
                        savedCustomToast = false
                        onUpdateBand(idx, newDb)
                      },
                      modifier = Modifier.weight(1f),
                    )
                  }
                }
              }

              Spacer(Modifier.height(16.dp))

              Button(
                onClick = {
                  onSaveCustomPreset()
                  savedCustomToast = true
                },
                enabled = masterEnabled,
                colors = ButtonDefaults.buttonColors(
                  containerColor = EqNeonCyan,
                  contentColor = Color(0xFF07111C),
                  disabledContainerColor = EqNeonCyan.copy(alpha = 0.30f),
                  disabledContentColor = Color.White.copy(alpha = 0.55f),
                ),
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier
                  .fillMaxWidth()
                  .height(50.dp)
                  .testTag("eq_save_custom_btn"),
              ) {
                Icon(Icons.Rounded.BookmarkAdd, contentDescription = null, modifier = Modifier.size(20.dp))
                Spacer(Modifier.width(8.dp))
                Text(
                  text = if (savedCustomToast) strings.eqSavedCustomMsg else strings.saveCustomEq,
                  style = MaterialTheme.typography.titleSmall,
                  fontWeight = FontWeight.Bold,
                )
              }
            }
          }
        } else {
          // Sound Effects Tab with Circular Rotary Knobs (matching Screenshot 14)
          Surface(
            shape = RoundedCornerShape(24.dp),
            color = Color(0xFF111726),
            border = BorderStroke(1.dp, Color.White.copy(alpha = 0.12f)),
            modifier = Modifier.fillMaxWidth(),
          ) {
            Column(
              modifier = Modifier.padding(18.dp),
              horizontalAlignment = Alignment.CenterHorizontally,
              verticalArrangement = Arrangement.spacedBy(18.dp),
            ) {
              // Master Volume Header + Large Cyan Rotary Knob
              EffectHeaderBadgeRow(
                icon = Icons.AutoMirrored.Rounded.VolumeUp,
                title = strings.masterVolume,
                valueText = "${(eqState.masterVolume * 100).roundToInt()}%",
                color = EqNeonCyan,
                modifier = Modifier.fillMaxWidth(),
              )

              RotaryKnob(
                value = eqState.masterVolume,
                valueRange = 0f..1f,
                defaultValue = 0.7f,
                color = EqNeonCyan,
                size = 154.dp,
                enabled = eqState.enabled,
                onValueChange = { v -> onUpdateEffects { it.copy(masterVolume = v) } },
                modifier = Modifier.testTag("eq_master_volume_slider"),
              )

              // Bass & Treble Side-by-Side Rotary Knobs
              Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
              ) {
                Column(
                  modifier = Modifier.weight(1f),
                  horizontalAlignment = Alignment.CenterHorizontally,
                  verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                  EffectHeaderBadgeRow(
                    icon = Icons.Rounded.GraphicEq,
                    title = strings.bassBoosterTitle,
                    valueText = "+${eqState.bassDb.roundToInt()} dB",
                    color = EqPink,
                    compact = true,
                  )
                  RotaryKnob(
                    value = eqState.bassDb,
                    valueRange = 0f..10f,
                    defaultValue = 0f,
                    color = EqPink,
                    size = 124.dp,
                    enabled = eqState.enabled,
                    onValueChange = { v -> onUpdateEffects { it.copy(bassDb = v) } },
                    modifier = Modifier.testTag("eq_bass_slider"),
                  )
                }

                Column(
                  modifier = Modifier.weight(1f),
                  horizontalAlignment = Alignment.CenterHorizontally,
                  verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                  EffectHeaderBadgeRow(
                    icon = Icons.AutoMirrored.Rounded.ShowChart,
                    title = strings.trebleLabelShort,
                    valueText = "${eqState.trebleDb.roundToInt()} dB",
                    color = EqViolet,
                    compact = true,
                  )
                  RotaryKnob(
                    value = eqState.trebleDb,
                    valueRange = -10f..10f,
                    defaultValue = 0f,
                    color = EqViolet,
                    size = 124.dp,
                    enabled = eqState.enabled,
                    onValueChange = { v -> onUpdateEffects { it.copy(trebleDb = v) } },
                    modifier = Modifier.testTag("eq_treble_slider"),
                  )
                }
              }

              // Bass Booster Focus Profile & MBC Limiter Status Bar
              val modeHaptics = LocalHapticFeedback.current
              Surface(
                shape = RoundedCornerShape(16.dp),
                color = EqPink.copy(alpha = if (eqState.enabled && eqState.bassDb > 0.1f) 0.10f else 0.05f),
                border = BorderStroke(
                  1.dp,
                  EqPink.copy(alpha = if (eqState.enabled && eqState.bassDb > 0.1f) 0.35f else 0.14f),
                ),
                modifier = Modifier.fillMaxWidth(),
              ) {
                Column(
                  modifier = Modifier.padding(10.dp),
                  verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                  Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                  ) {
                    Text(
                      text = strings.bassBoosterTitle,
                      style = MaterialTheme.typography.labelLarge,
                      fontWeight = FontWeight.Bold,
                      color = EqPink,
                    )
                    Surface(
                      shape = RoundedCornerShape(8.dp),
                      color = if (eqState.enabled && eqState.bassDb > 0.1f) {
                        EqNeonCyan.copy(alpha = 0.16f)
                      } else {
                        Color.White.copy(alpha = 0.06f)
                      },
                      border = BorderStroke(
                        1.dp,
                        if (eqState.enabled && eqState.bassDb > 0.1f) {
                          EqNeonCyan.copy(alpha = 0.45f)
                        } else {
                          Color.White.copy(alpha = 0.12f)
                        },
                      ),
                    ) {
                      Text(
                        text = strings.bassMbcProtected,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = if (eqState.enabled && eqState.bassDb > 0.1f) {
                          EqNeonCyan
                        } else {
                          Color.White.copy(alpha = 0.55f)
                        },
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                      )
                    }
                  }

                  Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                  ) {
                    val modes = listOf(
                      BassBoostMode.DEEP to strings.bassModeDeep,
                      BassBoostMode.WARM to strings.bassModeWarm,
                      BassBoostMode.PUNCHY to strings.bassModePunchy,
                    )
                    modes.forEach { (mode, label) ->
                      val selected = eqState.bassMode == mode
                      val chipShape = RoundedCornerShape(12.dp)
                      Box(
                        modifier = Modifier
                          .weight(1f)
                          .height(48.dp)
                          .clip(chipShape)
                          .then(
                            if (selected) {
                              Modifier
                                .background(Brush.horizontalGradient(listOf(EqPink.copy(alpha = 0.72f), EqNeonPurple.copy(alpha = 0.65f))))
                                .border(1.dp, EqPink, chipShape)
                            } else {
                              Modifier
                                .background(Color(0xFF0C1220))
                                .border(1.dp, Color.White.copy(alpha = 0.12f), chipShape)
                            }
                          )
                          .clickable(enabled = eqState.enabled) {
                            modeHaptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            onUpdateEffects { it.copy(bassMode = mode) }
                          }
                          .testTag("eq_bass_mode_${mode.wireName}"),
                        contentAlignment = Alignment.Center,
                      ) {
                        Text(
                          text = label,
                          fontSize = 11.sp,
                          fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                          color = if (selected) Color.White else Color.White.copy(alpha = 0.72f),
                          maxLines = 1,
                          overflow = TextOverflow.Ellipsis,
                          modifier = Modifier.padding(horizontal = 4.dp),
                        )
                      }
                    }
                  }
                }
              }

              // Virtualizer Control
              Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
              ) {
                Text(
                  text = strings.virtualizer,
                  style = MaterialTheme.typography.titleSmall,
                  color = Color.White,
                )
                Switch(
                  checked = eqState.virtualizerEnabled,
                  enabled = eqState.enabled,
                  onCheckedChange = { on -> onUpdateEffects { it.copy(virtualizerEnabled = on) } },
                  colors = SwitchDefaults.colors(
                    checkedThumbColor = EqNeonCyan,
                    checkedTrackColor = EqNeonCyan.copy(alpha = 0.35f),
                  ),
                  modifier = Modifier.testTag("eq_virtualizer_switch"),
                )
              }

              if (eqState.virtualizerEnabled) {
                Slider(
                  value = eqState.virtualBass,
                  onValueChange = { v -> onUpdateEffects { it.copy(virtualBass = v) } },
                  valueRange = 0f..10f,
                  enabled = eqState.enabled,
                  colors = SliderDefaults.colors(
                    thumbColor = EqNeonCyan,
                    activeTrackColor = EqNeonCyan,
                    inactiveTrackColor = Color.White.copy(alpha = 0.15f),
                  ),
                  modifier = Modifier.fillMaxWidth().testTag("eq_virtualizer_strength_slider"),
                )
              }
            }
          }
        }
        } // end controlsAlpha wrapper

        Spacer(Modifier.height(14.dp))
      }
    }
  }
}

@Composable
private fun EqFrequencyResponseCurveOverlay(
  bandsDb: List<Float>,
  effectiveBandsDb: List<Float>,
  enabled: Boolean,
  modifier: Modifier = Modifier,
) {
  val curvePath = remember { Path() }
  val fillPath = remember { Path() }
  val boostPath = remember { Path() }
  val dashEffect = remember { PathEffect.dashPathEffect(floatArrayOf(12f, 8f), 0f) }

  Canvas(modifier = modifier) {
    val count = 10
    val padY = 14.dp.toPx()
    val gapPx = 3.dp.toPx()
    val colW = ((size.width - (count - 1) * gapPx) / count).coerceAtLeast(1f)
    val trackTop = padY
    val trackBottom = size.height - padY
    val trackH = (trackBottom - trackTop).coerceAtLeast(1f)

    fun yForDb(db: Float): Float {
      val norm = ((db + 12f) / 24f).coerceIn(0f, 1f)
      return trackBottom - norm * trackH
    }

    // Subtle dB reference gridlines behind faders
    val gridLevels = floatArrayOf(12f, 6f, 0f, -6f, -12f)
    for (lvl in gridLevels) {
      val y = yForDb(lvl)
      val isZero = lvl == 0f
      drawLine(
        color = Color.White.copy(
          alpha = when {
            isZero && enabled -> 0.14f
            isZero -> 0.06f
            enabled -> 0.05f
            else -> 0.025f
          }
        ),
        start = Offset(0f, y),
        end = Offset(size.width, y),
        strokeWidth = if (isZero) 1.2.dp.toPx() else 0.75.dp.toPx(),
      )
    }

    // Combined Bass Booster + Treble effective DSP response curve (dashed preview when active)
    val hasTiltDifference = (0 until count).any { i ->
      abs(effectiveBandsDb.getOrElse(i) { 0f } - bandsDb.getOrElse(i) { 0f }) > 0.15f
    }
    if (hasTiltDifference) {
      boostPath.reset()
      var bPrevX = colW / 2f
      var bPrevY = yForDb(effectiveBandsDb.getOrElse(0) { 0f })
      boostPath.moveTo(bPrevX, bPrevY)
      for (i in 1 until count) {
        val bNextX = i * (colW + gapPx) + colW / 2f
        val bNextY = yForDb(effectiveBandsDb.getOrElse(i) { 0f })
        val bMidX = (bPrevX + bNextX) / 2f
        boostPath.cubicTo(bMidX, bPrevY, bMidX, bNextY, bNextX, bNextY)
        bPrevX = bNextX
        bPrevY = bNextY
      }
      drawPath(
        path = boostPath,
        brush = Brush.horizontalGradient(
          colors = listOf(EqPink, EqOrange, EqNeonCyan, EqViolet).map {
            it.copy(alpha = if (enabled) 0.75f else 0.22f)
          },
        ),
        style = Stroke(
          width = 1.6.dp.toPx(),
          cap = StrokeCap.Round,
          pathEffect = dashEffect,
        ),
      )
    }

    curvePath.reset()
    fillPath.reset()

    val zeroY = yForDb(0f)
    var prevX = colW / 2f
    var prevY = yForDb(bandsDb.getOrElse(0) { 0f })
    curvePath.moveTo(prevX, prevY)
    fillPath.moveTo(prevX, zeroY)
    fillPath.lineTo(prevX, prevY)

    for (i in 1 until count) {
      val nextX = i * (colW + gapPx) + colW / 2f
      val nextY = yForDb(bandsDb.getOrElse(i) { 0f })
      val midX = (prevX + nextX) / 2f
      curvePath.cubicTo(midX, prevY, midX, nextY, nextX, nextY)
      fillPath.cubicTo(midX, prevY, midX, nextY, nextX, nextY)
      prevX = nextX
      prevY = nextY
    }

    fillPath.lineTo(prevX, zeroY)
    fillPath.close()

    val curveColors = listOf(EqPink, EqOrange, EqNeonCyan, EqViolet)
    drawPath(
      path = fillPath,
      brush = Brush.horizontalGradient(
        colors = curveColors.map { it.copy(alpha = if (enabled) 0.14f else 0.04f) },
      ),
    )
    drawPath(
      path = curvePath,
      brush = Brush.horizontalGradient(
        colors = curveColors.map { it.copy(alpha = if (enabled) 0.24f else 0.06f) },
      ),
      style = Stroke(width = 4.5.dp.toPx(), cap = StrokeCap.Round),
    )
    drawPath(
      path = curvePath,
      brush = Brush.horizontalGradient(
        colors = curveColors.map { it.copy(alpha = if (enabled) 0.85f else 0.28f) },
      ),
      style = Stroke(width = 1.8.dp.toPx(), cap = StrokeCap.Round),
    )
  }
}

@Composable
private fun VerticalEqBandColumn(
  freqLabel: String,
  db: Float,
  enabled: Boolean,
  bandColor: Color,
  testTag: String,
  onChangeDb: (Float) -> Unit,
  modifier: Modifier = Modifier,
) {
  val norm = ((db + 12f) / 24f).coerceIn(0f, 1f)
  val activeTint = if (enabled) bandColor else bandColor.copy(alpha = 0.35f)
  val haptics = LocalHapticFeedback.current
  val latestDb by rememberUpdatedState(db)

  Column(
    modifier = modifier.testTag(testTag),
    horizontalAlignment = Alignment.CenterHorizontally,
  ) {
    Canvas(
      modifier = Modifier
        .fillMaxWidth()
        .height(210.dp)
        .pointerInput(enabled) {
          if (!enabled) return@pointerInput
          detectTapGestures(
            onDoubleTap = {
              haptics.performHapticFeedback(HapticFeedbackType.LongPress)
              onChangeDb(0f)
            },
            onTap = { offset ->
              val padY = 14.dp.toPx()
              val usableH = (size.height - 2 * padY).coerceAtLeast(1f)
              val frac = 1f - ((offset.y - padY) / usableH).coerceIn(0f, 1f)
              val nextDb = -12f + frac * 24f
              if (abs(nextDb) < 0.8f && abs(latestDb) >= 0.8f) {
                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
              }
              onChangeDb(nextDb)
            },
          )
        }
        .pointerInput(enabled) {
          if (!enabled) return@pointerInput
          var lastTrackedDb = latestDb
          detectDragGestures(
            onDragStart = {
              lastTrackedDb = latestDb
            },
            onDrag = { change, _ ->
              change.consume()
              val padY = 14.dp.toPx()
              val usableH = (size.height - 2 * padY).coerceAtLeast(1f)
              val frac = 1f - ((change.position.y - padY) / usableH).coerceIn(0f, 1f)
              val nextDb = -12f + frac * 24f
              if ((lastTrackedDb < 0f && nextDb >= 0f) || (lastTrackedDb > 0f && nextDb <= 0f)) {
                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
              }
              lastTrackedDb = nextDb
              onChangeDb(nextDb)
            },
          )
        },
    ) {
      val padY = 14.dp.toPx()
      val cx = size.width / 2f
      val trackW = 14.dp.toPx().coerceAtMost(size.width * 0.65f)
      val trackTop = padY
      val trackBottom = size.height - padY
      val trackH = (trackBottom - trackTop).coerceAtLeast(1f)

      // Dark outer track capsule
      drawRoundRect(
        color = Color(0xFF0A0D18),
        topLeft = Offset(cx - trackW / 2f, trackTop),
        size = Size(trackW, trackH),
        cornerRadius = CornerRadius(trackW / 2f, trackW / 2f),
      )

      // Subtle center 0dB tick
      drawLine(
        color = Color.White.copy(alpha = 0.25f),
        start = Offset(cx - trackW * 0.35f, trackTop + trackH / 2f),
        end = Offset(cx + trackW * 0.35f, trackTop + trackH / 2f),
        strokeWidth = 2f,
      )

      // Colored active bar from bottom up to thumb
      val thumbY = trackBottom - norm * trackH
      val fillH = (trackBottom - thumbY).coerceAtLeast(trackW / 2f)
      drawRoundRect(
        brush = Brush.verticalGradient(
          colors = listOf(activeTint, activeTint.copy(alpha = 0.65f)),
          startY = thumbY,
          endY = trackBottom,
        ),
        topLeft = Offset(cx - trackW / 2f, thumbY),
        size = Size(trackW, fillH),
        cornerRadius = CornerRadius(trackW / 2f, trackW / 2f),
      )

      // Glowing thumb ring + crisp white center dot
      val haloR = 11.dp.toPx().coerceAtMost(size.width * 0.45f)
      drawCircle(
        color = activeTint.copy(alpha = 0.45f),
        radius = haloR,
        center = Offset(cx, thumbY),
      )
      drawCircle(
        color = Color.White,
        radius = haloR * 0.56f,
        center = Offset(cx, thumbY),
      )
    }

    Spacer(Modifier.height(4.dp))

    Text(
      text = freqLabel,
      fontSize = 9.sp,
      color = Color.White.copy(alpha = 0.85f),
      fontWeight = FontWeight.Medium,
      maxLines = 1,
      softWrap = false,
    )

    Spacer(Modifier.height(4.dp))

    val dbInt = db.roundToInt()
    val dbLabel = "${if (dbInt > 0) "+" else ""}${dbInt}dB"
    Surface(
      shape = RoundedCornerShape(8.dp),
      color = activeTint.copy(alpha = 0.18f),
      border = BorderStroke(1.dp, activeTint.copy(alpha = 0.45f)),
    ) {
      Text(
        text = dbLabel,
        fontSize = 8.sp,
        lineHeight = 10.sp,
        letterSpacing = (-0.3).sp,
        maxLines = 1,
        softWrap = false,
        color = activeTint,
        fontWeight = FontWeight.SemiBold,
        textAlign = TextAlign.Center,
        modifier = Modifier.padding(horizontal = 3.dp, vertical = 3.dp),
      )
    }
  }
}

@Composable
private fun EffectHeaderBadgeRow(
  icon: ImageVector,
  title: String,
  valueText: String,
  color: Color,
  modifier: Modifier = Modifier,
  compact: Boolean = false,
) {
  Row(
    modifier = modifier,
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(8.dp),
  ) {
    Box(
      modifier = Modifier
        .size(if (compact) 32.dp else 40.dp)
        .clip(RoundedCornerShape(10.dp))
        .background(color.copy(alpha = 0.16f)),
      contentAlignment = Alignment.Center,
    ) {
      Icon(icon, contentDescription = null, tint = color, modifier = Modifier.size(if (compact) 18.dp else 22.dp))
    }
    Text(
      text = title,
      style = if (compact) MaterialTheme.typography.titleSmall else MaterialTheme.typography.titleMedium,
      fontWeight = FontWeight.Bold,
      color = Color.White,
      maxLines = 1,
      overflow = TextOverflow.Ellipsis,
      modifier = if (compact) Modifier else Modifier.weight(1f),
    )
    Surface(
      shape = RoundedCornerShape(10.dp),
      color = color.copy(alpha = 0.16f),
      border = BorderStroke(1.dp, color.copy(alpha = 0.40f)),
    ) {
      Text(
        text = valueText,
        style = MaterialTheme.typography.labelLarge,
        color = color,
        fontWeight = FontWeight.Bold,
        modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
      )
    }
  }
}

@Composable
private fun RotaryKnob(
  value: Float,
  valueRange: ClosedFloatingPointRange<Float>,
  color: Color,
  size: Dp,
  enabled: Boolean,
  onValueChange: (Float) -> Unit,
  modifier: Modifier = Modifier,
  defaultValue: Float = valueRange.start,
) {
  val span = (valueRange.endInclusive - valueRange.start).coerceAtLeast(0.001f)
  val norm = ((value - valueRange.start) / span).coerceIn(0f, 1f)
  val activeColor = if (enabled) color else color.copy(alpha = 0.35f)
  val haptics = LocalHapticFeedback.current
  val latestValue by rememberUpdatedState(value)

  Canvas(
    modifier = modifier
      .size(size)
      .pointerInput(enabled, valueRange, defaultValue) {
        if (!enabled) return@pointerInput
        detectTapGestures(
          onDoubleTap = {
            haptics.performHapticFeedback(HapticFeedbackType.LongPress)
            onValueChange(defaultValue.coerceIn(valueRange.start, valueRange.endInclusive))
          },
        )
      }
      .pointerInput(enabled, valueRange, defaultValue) {
        if (!enabled) return@pointerInput
        var currentNorm = ((latestValue - valueRange.start) / span).coerceIn(0f, 1f)
        var lastVal = latestValue
        detectDragGestures(
          onDragStart = {
            lastVal = latestValue
            currentNorm = ((lastVal - valueRange.start) / span).coerceIn(0f, 1f)
          },
          onDrag = { change, dragAmount ->
            change.consume()
            val delta = (-dragAmount.y + dragAmount.x) / (size.toPx() * 1.15f)
            currentNorm = (currentNorm + delta).coerceIn(0f, 1f)
            val nextVal = valueRange.start + currentNorm * span
            if ((lastVal < defaultValue && nextVal >= defaultValue) ||
              (lastVal > defaultValue && nextVal <= defaultValue)
            ) {
              haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
            }
            lastVal = nextVal
            onValueChange(nextVal)
          },
        )
      },
  ) {
    val cx = this.size.width / 2f
    val cy = this.size.height / 2f
    val center = Offset(cx, cy)
    val outerR = this.size.minDimension * 0.47f
    val tickRStart = outerR * 0.77f
    val tickREnd = outerR * 0.94f
    val knobOuterR = outerR * 0.71f
    val capRadius = knobOuterR * 0.73f

    // 0. Dark recessed outer dial housing ring
    drawCircle(
      radius = outerR,
      center = center,
      brush = Brush.radialGradient(
        colorStops = arrayOf(
          0.00f to Color(0xFF0A0D14),
          0.72f to Color(0xFF07090E),
          0.95f to Color(0xFF10141D),
          1.00f to Color(0xFF06080C),
        ),
        center = center,
        radius = outerR,
      ),
    )
    drawCircle(
      radius = outerR - 0.75.dp.toPx(),
      center = center,
      brush = Brush.linearGradient(
        colors = listOf(Color.Black.copy(alpha = 0.75f), Color.White.copy(alpha = 0.10f)),
        start = Offset(cx - outerR, cy - outerR),
        end = Offset(cx + outerR, cy + outerR),
      ),
      style = Stroke(width = 1.2.dp.toPx()),
    )

    // 1. 360-degree precision radial grooves with glowing spectrum ticks across 135°..405°
    val tickCount = 60
    val tickStrokeW = (outerR * 0.032f).coerceIn(1.5.dp.toPx(), 2.6.dp.toPx())
    val glowStrokeW = tickStrokeW * 2.15f
    for (i in 0 until tickCount) {
      val relAngle = i * (360f / tickCount)
      val angleDeg = 135f + relAngle
      val rad = angleDeg * PI / 180.0
      val cosA = cos(rad).toFloat()
      val sinA = sin(rad).toFloat()
      val startPt = Offset(cx + cosA * tickRStart, cy + sinA * tickRStart)
      val endPt = Offset(cx + cosA * tickREnd, cy + sinA * tickREnd)

      val inSweep = relAngle <= 270.5f
      val tickFrac = (relAngle / 270f).coerceIn(0f, 1f)
      val lit = inSweep && tickFrac <= norm + 0.005f

      if (lit) {
        val specColor = spectrumColorForFraction(tickFrac)
        val displayColor = if (enabled) specColor else specColor.copy(alpha = 0.30f)
        if (enabled) {
          drawLine(
            color = displayColor.copy(alpha = 0.30f),
            start = startPt,
            end = endPt,
            strokeWidth = glowStrokeW,
            cap = StrokeCap.Butt,
          )
        }
        drawLine(
          color = displayColor,
          start = startPt,
          end = endPt,
          strokeWidth = tickStrokeW,
          cap = StrokeCap.Butt,
        )
      } else {
        drawLine(
          color = Color(0xFF1A1F29).copy(alpha = if (enabled) 0.90f else 0.45f),
          start = startPt,
          end = endPt,
          strokeWidth = tickStrokeW * 0.85f,
          cap = StrokeCap.Butt,
        )
      }
    }

    // 2. Soft physical drop shadow cast by the rotary knob over the LED bed
    drawIntoCanvas { canvas ->
      val shadowPaint = Paint().apply {
        this.color = Color.Black.copy(alpha = 0.72f)
        asFrameworkPaint().maskFilter = BlurMaskFilter(
          (knobOuterR * 0.22f).coerceAtLeast(1f),
          BlurMaskFilter.Blur.NORMAL,
        )
      }
      val shadowShift = knobOuterR * 0.07f
      canvas.drawCircle(
        center = Offset(cx + shadowShift, cy + shadowShift * 1.25f),
        radius = knobOuterR * 1.01f,
        paint = shadowPaint,
      )
    }

    // 3. Dark anodized beveled collar surrounding the brushed-metal cap
    drawCircle(
      radius = knobOuterR,
      center = center,
      brush = Brush.linearGradient(
        colorStops = arrayOf(
          0.00f to Color(0xFF2B303A),
          0.48f to Color(0xFF171A21),
          1.00f to Color(0xFF0A0C10),
        ),
        start = Offset(cx - knobOuterR, cy - knobOuterR),
        end = Offset(cx + knobOuterR, cy + knobOuterR),
      ),
    )
    drawCircle(
      radius = knobOuterR - 0.6.dp.toPx(),
      center = center,
      brush = Brush.linearGradient(
        colors = listOf(Color.White.copy(alpha = 0.22f), Color.Black.copy(alpha = 0.55f)),
        start = Offset(cx - knobOuterR, cy - knobOuterR),
        end = Offset(cx + knobOuterR, cy + knobOuterR),
      ),
      style = Stroke(width = 1.dp.toPx()),
    )

    // 4. Brushed radial metallic center cap (conical sweep gradient + subtle lathe grooves)
    drawCircle(
      radius = capRadius,
      center = center,
      brush = Brush.sweepGradient(
        colorStops = arrayOf(
          0.00f to Color(0xFF6B727E),
          0.09f to Color(0xFFD2D8E2),
          0.20f to Color(0xFF30353E),
          0.34f to Color(0xFF8C94A2),
          0.45f to Color(0xFFE7ECF4),
          0.56f to Color(0xFF626974),
          0.70f to Color(0xFF272B33),
          0.84f to Color(0xFFA0A8B6),
          0.93f to Color(0xFFC5CCD7),
          1.00f to Color(0xFF6B727E),
        ),
        center = center,
      ),
    )

    // Subtle radial dimensionality & concentric micro-grooves on steel cap
    drawCircle(
      radius = capRadius,
      center = center,
      brush = Brush.radialGradient(
        colorStops = arrayOf(
          0.00f to Color.White.copy(alpha = 0.14f),
          0.62f to Color.Transparent,
          1.00f to Color.Black.copy(alpha = 0.26f),
        ),
        center = center,
        radius = capRadius,
      ),
    )
    val grooveFactors = floatArrayOf(0.32f, 0.52f, 0.72f, 0.88f)
    for (gf in grooveFactors) {
      drawCircle(
        radius = capRadius * gf,
        center = center,
        color = Color.Black.copy(alpha = 0.08f),
        style = Stroke(width = 0.6.dp.toPx()),
      )
    }

    // Machined bevel edge around the brushed-metal cap
    drawCircle(
      radius = capRadius,
      center = center,
      brush = Brush.linearGradient(
        colors = listOf(Color.White.copy(alpha = 0.52f), Color.Black.copy(alpha = 0.62f)),
        start = Offset(cx - capRadius, cy - capRadius),
        end = Offset(cx + capRadius, cy + capRadius),
      ),
      style = Stroke(width = 1.25.dp.toPx()),
    )

    // 5. Glowing LED indicator dot inset on the dark collar at the current angle
    val needleAngle = (135f + norm * 270f) * PI / 180.0
    val ledTrackR = (knobOuterR + capRadius) * 0.50f
    val ledPos = Offset(
      x = cx + (cos(needleAngle) * ledTrackR).toFloat(),
      y = cy + (sin(needleAngle) * ledTrackR).toFloat(),
    )
    val ledRadius = ((knobOuterR - capRadius) * 0.26f).coerceIn(2.4.dp.toPx(), 4.2.dp.toPx())
    val ledCoreColor = lerp(activeColor, Color.White, 0.68f)

    if (enabled) {
      drawCircle(
        brush = Brush.radialGradient(
          colors = listOf(activeColor.copy(alpha = 0.85f), activeColor.copy(alpha = 0.25f), Color.Transparent),
          center = ledPos,
          radius = ledRadius * 3.1f,
        ),
        radius = ledRadius * 3.1f,
        center = ledPos,
      )
    }
    drawCircle(
      color = Color.Black.copy(alpha = 0.72f),
      radius = ledRadius * 1.28f,
      center = ledPos,
    )
    drawCircle(
      color = if (enabled) activeColor else activeColor.copy(alpha = 0.35f),
      radius = ledRadius,
      center = ledPos,
    )
    drawCircle(
      color = if (enabled) ledCoreColor else Color.White.copy(alpha = 0.30f),
      radius = ledRadius * 0.52f,
      center = ledPos,
    )
  }
}

private fun spectrumColorForFraction(frac: Float): Color {
  val stops = arrayOf(
    0.00f to Color(0xFF00E676),
    0.18f to Color(0xFF00E5FF),
    0.36f to Color(0xFF2979FF),
    0.54f to Color(0xFF9D00FF),
    0.72f to Color(0xFFFF007F),
    0.88f to Color(0xFFFF2A2A),
    1.00f to Color(0xFFFF9800),
  )
  val clamped = frac.coerceIn(0f, 1f)
  for (i in 0 until stops.lastIndex) {
    val (p0, c0) = stops[i]
    val (p1, c1) = stops[i + 1]
    if (clamped <= p1) {
      val localT = ((clamped - p0) / (p1 - p0).coerceAtLeast(0.0001f)).coerceIn(0f, 1f)
      return lerp(c0, c1, localT)
    }
  }
  return stops.last().second
}
