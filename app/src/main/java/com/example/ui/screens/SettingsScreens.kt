package com.example.ui.screens

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.Bedtime
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.ChevronLeft
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Language
import androidx.compose.material.icons.rounded.Notifications
import androidx.compose.material.icons.rounded.Palette
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.VolumeUp
import androidx.compose.material.icons.rounded.WbSunny
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.example.R
import com.example.data.model.AppLanguage
import com.example.data.model.BackgroundSettings
import com.example.data.model.NotificationSettings
import com.example.data.model.NotificationToneOption
import com.example.data.model.SonvaThemeMode
import com.example.playback.NewAudioNotificationHelper
import com.example.ui.components.GlassAppBar
import com.example.ui.components.GlassCard
import com.example.ui.components.SonvaBrandHeader
import com.example.ui.i18n.LocalSonvaStrings
import com.example.ui.pegel.PegelWrapRow
import com.example.ui.theme.LocalSonvaGlass
import com.example.ui.theme.SonvaAccentPalette
import java.io.File
import kotlin.math.roundToInt

@Composable
fun SettingsScreen(
  userName: String,
  language: AppLanguage,
  themeMode: SonvaThemeMode,
  onSetUserName: (String) -> Unit,
  onSetLanguage: (AppLanguage) -> Unit,
  onSetThemeMode: (SonvaThemeMode) -> Unit,
  onOpenBackgroundEditor: () -> Unit,
  onOpenNotificationSettings: () -> Unit,
  onBack: () -> Unit,
  accentColorArgb: Long = 0xFFFF9D2EL,
  onSelectAccentColor: (Long) -> Unit = {},
) {
  val strings = LocalSonvaStrings.current
  val glass = LocalSonvaGlass.current
  val accent = MaterialTheme.colorScheme.primary
  val context = LocalContext.current
  var showNameDialog by remember { mutableStateOf(false) }

  if (showNameDialog) {
    var editedName by remember { mutableStateOf(userName) }
    AlertDialog(
      onDismissRequest = { showNameDialog = false },
      title = { Text(strings.profileName) },
      text = {
        OutlinedTextField(
          value = editedName,
          onValueChange = { editedName = it },
          singleLine = true,
          label = { Text(strings.yourNameLabel) },
          modifier = Modifier.fillMaxWidth().testTag("settings_name_input"),
        )
      },
      confirmButton = {
        TextButton(
          onClick = {
            onSetUserName(editedName)
            showNameDialog = false
          },
          modifier = Modifier.testTag("settings_name_save"),
        ) { Text(strings.save) }
      },
      dismissButton = {
        TextButton(onClick = { showNameDialog = false }) { Text(strings.cancel) }
      },
    )
  }

  Column(modifier = Modifier.fillMaxSize().navigationBarsPadding()) {
    SonvaBrandHeader(
      subtitle = strings.settings,
      trailingIcon = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
      trailingContentDescription = stringResource(R.string.cd_back),
      trailingTestTag = "appbar_back_button",
      onTrailingClick = onBack,
    )

    Column(
      modifier = Modifier
        .weight(1f)
        .padding(horizontal = 14.dp)
        .verticalScroll(rememberScrollState()),
      verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
      // Card 1: Profile Avatar + Name Pill + 3 Equal Theme Mode Buttons (matching Screenshots 5, 7, 13)
      GlassCard(
        shape = RoundedCornerShape(24.dp),
        modifier = Modifier.fillMaxWidth(),
      ) {
        Column(
          modifier = Modifier
            .fillMaxWidth()
            .padding(18.dp),
          horizontalAlignment = Alignment.CenterHorizontally,
        ) {
          Box(
            modifier = Modifier
              .size(116.dp)
              .clip(CircleShape)
              .background(if (glass.isLight) Color(0xFF9C9E9F) else Color(0xFF9A9A9A))
              .clickable { showNameDialog = true },
            contentAlignment = Alignment.Center,
          ) {
            Icon(
              imageVector = Icons.Rounded.Person,
              contentDescription = strings.profileName,
              tint = if (glass.isLight) Color(0xFF422713) else Color(0xFFFFD8B8),
              modifier = Modifier.size(62.dp),
            )
          }

          Spacer(Modifier.height(16.dp))

          Surface(
            shape = RoundedCornerShape(16.dp),
            color = if (glass.isLight) Color(0xFFE7E9EE) else Color(0xFF1A1432),
            border = BorderStroke(1.dp, glass.cardBorder),
            onClick = { showNameDialog = true },
            modifier = Modifier
              .fillMaxWidth()
              .testTag("settings_profile_tile"),
          ) {
            Text(
              text = userName.ifBlank { strings.yourNameHint },
              style = MaterialTheme.typography.titleMedium,
              fontWeight = FontWeight.Bold,
              color = glass.textPrimary,
              textAlign = TextAlign.Center,
              modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 14.dp, horizontal = 12.dp),
            )
          }

          Spacer(Modifier.height(16.dp))

          Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
          ) {
            listOf(
              Triple(SonvaThemeMode.DARK, strings.themeDark to Icons.Rounded.Bedtime, "theme_dark"),
              Triple(SonvaThemeMode.LIGHT, strings.themeLight to Icons.Rounded.WbSunny, "theme_light"),
              Triple(SonvaThemeMode.COLORFUL, strings.themeColorfulShort to Icons.Rounded.Palette, "theme_colorful"),
            ).forEach { (mode, labelIcon, tag) ->
              val (label, icon) = labelIcon
              val selected = themeMode == mode
              Surface(
                shape = RoundedCornerShape(14.dp),
                color = if (selected) accent else if (glass.isLight) Color(0xFFF3F5FA) else Color(0xFF1A1530),
                border = BorderStroke(1.dp, if (selected) accent else glass.cardBorder),
                onClick = { onSetThemeMode(mode) },
                modifier = Modifier
                  .weight(1f)
                  .height(44.dp)
                  .testTag(tag),
              ) {
                Row(
                  verticalAlignment = Alignment.CenterVertically,
                  horizontalArrangement = Arrangement.Center,
                  modifier = Modifier.padding(horizontal = 6.dp),
                ) {
                  Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = if (selected) Color.White else glass.textPrimary,
                    modifier = Modifier.size(16.dp),
                  )
                  Spacer(Modifier.width(5.dp))
                  Text(
                    text = label,
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                    color = if (selected) Color.White else glass.textPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                  )
                }
              }
            }
          }
        }
      }

      // Card 2: 6 Glowing Color Swatches (all modes) + Background Editor (Colorful mode only) + Language
      GlassCard(
        shape = RoundedCornerShape(24.dp),
        modifier = Modifier.fillMaxWidth(),
      ) {
        Column(modifier = Modifier.padding(16.dp)) {
          Surface(
            shape = RoundedCornerShape(20.dp),
            color = if (glass.isLight) Color.White.copy(alpha = 0.55f) else Color.White.copy(alpha = 0.04f),
            border = BorderStroke(1.dp, glass.cardBorder),
            modifier = Modifier.fillMaxWidth(),
          ) {
            Column(modifier = Modifier.padding(horizontal = 14.dp, vertical = 14.dp)) {
              Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Rounded.Palette, contentDescription = null, tint = accent, modifier = Modifier.size(20.dp))
                Spacer(Modifier.width(10.dp))
                Text(
                  text = strings.choosePreferredColor,
                  style = MaterialTheme.typography.titleMedium,
                  fontWeight = FontWeight.SemiBold,
                  color = glass.textPrimary,
                )
              }

              Spacer(Modifier.height(14.dp))

              Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.CenterVertically,
              ) {
                SonvaAccentPalette.forEach { color ->
                  val argb = color.toArgb().toLong() and 0xFFFFFFFFL
                  val selected = (argb and 0xFFFFFFFFL) == (accentColorArgb and 0xFFFFFFFFL)
                  Box(
                    modifier = Modifier
                      .size(44.dp)
                      .then(
                        if (selected) Modifier.shadow(12.dp, CircleShape, ambientColor = color, spotColor = color)
                        else Modifier
                      )
                      .clip(CircleShape)
                      .background(color)
                      .border(if (selected) 3.dp else 0.dp, Color.White, CircleShape)
                      .clickable { onSelectAccentColor(argb) }
                      .testTag("settings_accent_$argb"),
                    contentAlignment = Alignment.Center,
                  ) {
                    if (selected) {
                      Icon(Icons.Rounded.Check, contentDescription = null, tint = Color.White, modifier = Modifier.size(20.dp))
                    }
                  }
                }
              }
            }
          }

          Spacer(Modifier.height(12.dp))

          if (themeMode == SonvaThemeMode.COLORFUL) {
            SettingsRowItem(
              icon = Icons.Rounded.Image,
              title = strings.backgroundRowTitle,
              subtitle = strings.backgroundRowSubtitle,
              testTag = "settings_background_tile",
              onClick = onOpenBackgroundEditor,
            )
            Spacer(Modifier.height(8.dp))
          }

          // Language Row with quick AR / EN / FR selection pills
          Column(
            modifier = Modifier
              .fillMaxWidth()
              .padding(vertical = 6.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
          ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
              Icon(Icons.Rounded.Language, contentDescription = null, tint = accent, modifier = Modifier.size(24.dp))
              Spacer(Modifier.width(14.dp))
              Column(modifier = Modifier.weight(1f)) {
                Text(strings.languageSetting, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, color = glass.textPrimary)
                Text(language.displayLabel, style = MaterialTheme.typography.bodySmall, color = glass.textSecondary)
              }
            }
            PegelWrapRow(
              horizontalSpacing = 8.dp,
              verticalSpacing = 6.dp,
            ) {
              AppLanguage.entries.forEach { lang ->
                val selected = language == lang
                FilterChip(
                  selected = selected,
                  onClick = { onSetLanguage(lang) },
                  label = { Text(lang.displayLabel, style = MaterialTheme.typography.labelMedium) },
                  colors = FilterChipDefaults.filterChipColors(
                    selectedContainerColor = accent.copy(alpha = 0.25f),
                    selectedLabelColor = glass.textPrimary,
                    containerColor = glass.pillFill,
                    labelColor = glass.textSecondary,
                  ),
                  modifier = Modifier.testTag("settings_lang_${lang.code}"),
                )
              }
            }
          }
        }
      }

      // Card 3: Notifications + Share App + About
      GlassCard(
        shape = RoundedCornerShape(24.dp),
        modifier = Modifier.fillMaxWidth(),
      ) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
          SettingsRowItem(
            icon = Icons.Rounded.Notifications,
            title = strings.notificationsTitle,
            subtitle = strings.chooseNotifTone,
            testTag = "settings_notifications_tile",
            onClick = onOpenNotificationSettings,
          )
          HorizontalDivider(color = glass.cardBorder.copy(alpha = 0.45f))
          SettingsRowItem(
            icon = Icons.Rounded.Share,
            title = strings.shareApp,
            subtitle = "SONVA",
            testTag = "settings_share_app_tile",
            onClick = {
              val intent = Intent(Intent.ACTION_SEND).apply {
                type = "text/plain"
                putExtra(Intent.EXTRA_TEXT, "Sonva Audio Player (${context.packageName})")
              }
              context.startActivity(
                Intent.createChooser(intent, strings.shareApp).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
              )
            },
          )
          HorizontalDivider(color = glass.cardBorder.copy(alpha = 0.45f))
          Row(
            modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
          ) {
            Icon(Icons.Rounded.Info, contentDescription = null, tint = accent, modifier = Modifier.size(22.dp))
            Spacer(Modifier.width(14.dp))
            Text(strings.aboutSonva, style = MaterialTheme.typography.bodyMedium, color = glass.textSecondary)
          }
        }
      }

      Spacer(Modifier.height(16.dp))
    }
  }
}

@Composable
private fun SettingsRowItem(
  icon: ImageVector,
  title: String,
  subtitle: String,
  testTag: String,
  onClick: () -> Unit,
) {
  val glass = LocalSonvaGlass.current
  val accent = MaterialTheme.colorScheme.primary
  Row(
    modifier = Modifier
      .fillMaxWidth()
      .clip(RoundedCornerShape(14.dp))
      .clickable(onClick = onClick)
      .padding(vertical = 8.dp, horizontal = 4.dp)
      .testTag(testTag),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    Icon(icon, contentDescription = title, tint = accent, modifier = Modifier.size(24.dp))
    Spacer(Modifier.width(14.dp))
    Column(modifier = Modifier.weight(1f)) {
      Text(title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, color = glass.textPrimary)
      Text(subtitle, style = MaterialTheme.typography.bodySmall, color = glass.textSecondary)
    }
    Icon(
      imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
      contentDescription = null,
      tint = glass.textSecondary,
    )
  }
}

@Composable
fun BackgroundEditorScreen(
  settings: BackgroundSettings,
  onSave: (pickedUri: Uri?, keepExisting: Boolean, opacity: Float, blur: Float, accentArgb: Long) -> Unit,
  onResetDefault: () -> Unit,
  onBack: () -> Unit,
) {
  val strings = LocalSonvaStrings.current
  val accent = MaterialTheme.colorScheme.primary

  var pickedUri by remember { mutableStateOf<Uri?>(null) }
  var keepExisting by remember(settings.imagePath) { mutableStateOf(settings.imagePath != null) }
  var opacity by remember(settings.opacity) { mutableFloatStateOf(settings.opacity) }
  var blur by remember(settings.blur) { mutableFloatStateOf(settings.blur) }

  // Zero-permission Android Photo Picker (Google Play policy compliant)
  val photoPickerLauncher = rememberLauncherForActivityResult(
    ActivityResultContracts.PickVisualMedia()
  ) { uri ->
    if (uri != null) {
      pickedUri = uri
      keepExisting = true
    }
  }

  val existingFile = remember(settings.imagePath, keepExisting) {
    if (keepExisting) {
      settings.imagePath?.takeIf { it.isNotBlank() }?.let { File(it) }?.takeIf { it.exists() }
    } else null
  }
  val hasCustomImage = pickedUri != null || existingFile != null

  Column(
    modifier = Modifier
      .fillMaxSize()
      .navigationBarsPadding(),
  ) {
    // Top Header matching original design: centered title + physical-left back chevron (always LTR)
    androidx.compose.runtime.CompositionLocalProvider(
      androidx.compose.ui.platform.LocalLayoutDirection provides androidx.compose.ui.unit.LayoutDirection.Ltr
    ) {
      Box(
        modifier = Modifier
          .fillMaxWidth()
          .statusBarsPadding()
          .padding(horizontal = 12.dp, vertical = 10.dp),
      ) {
        IconButton(
          onClick = onBack,
          modifier = Modifier
            .align(Alignment.CenterStart)
            .size(48.dp)
            .testTag("appbar_back_button"),
        ) {
          Icon(
            imageVector = Icons.Rounded.ChevronLeft,
            contentDescription = stringResource(R.string.cd_back),
            tint = Color.White,
            modifier = Modifier.size(30.dp),
          )
        }

        Text(
          text = strings.backgroundEditorTitle,
          style = MaterialTheme.typography.titleLarge,
          fontWeight = FontWeight.Bold,
          color = Color.White,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
          modifier = Modifier.align(Alignment.Center),
        )
      }
    }

    Spacer(Modifier.height(6.dp))

    // Large Rounded Background Preview Box (tap to pick image)
    val previewShape = RoundedCornerShape(24.dp)
    Box(
      modifier = Modifier
        .weight(1f)
        .fillMaxWidth()
        .padding(horizontal = 20.dp)
        .clip(previewShape)
        .border(1.dp, Color.White.copy(alpha = 0.30f), previewShape)
        .clickable {
          photoPickerLauncher.launch(
            PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
          )
        }
        .testTag("bg_preview_card"),
      contentAlignment = Alignment.Center,
    ) {
      if (hasCustomImage) {
        val imageModel: Any? = pickedUri ?: existingFile
        AsyncImage(
          model = imageModel,
          contentDescription = strings.backgroundPreviewTitle,
          contentScale = ContentScale.Crop,
          modifier = Modifier
            .fillMaxSize()
            .let { base -> if (blur > 0.5f) base.blur(blur.dp) else base },
        )
        Box(
          modifier = Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = opacity.coerceIn(0f, 0.85f))),
        )
        Surface(
          shape = RoundedCornerShape(50),
          color = Color.Black.copy(alpha = 0.55f),
          border = BorderStroke(1.dp, Color.White.copy(alpha = 0.25f)),
          modifier = Modifier
            .align(Alignment.BottomCenter)
            .padding(bottom = 16.dp),
        ) {
          Text(
            text = strings.backgroundTapToChange,
            style = MaterialTheme.typography.bodySmall,
            color = Color.White,
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp),
          )
        }
      } else {
        Box(
          modifier = Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = (0.58f + opacity * 0.35f).coerceIn(0.45f, 0.92f))),
        )
        Column(
          horizontalAlignment = Alignment.CenterHorizontally,
          verticalArrangement = Arrangement.Center,
          modifier = Modifier.padding(horizontal = 24.dp),
        ) {
          Text(
            text = strings.backgroundPreviewTitle,
            style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.Bold,
            color = Color.White,
            textAlign = TextAlign.Center,
          )
          Spacer(Modifier.height(10.dp))
          Text(
            text = strings.backgroundPreviewSubtitle,
            style = MaterialTheme.typography.bodyMedium,
            color = Color.White.copy(alpha = 0.68f),
            textAlign = TextAlign.Center,
          )
        }
      }
    }

    Spacer(Modifier.height(22.dp))

    // Opacity & Blur Sliders with percentage values
    Column(
      modifier = Modifier
        .fillMaxWidth()
        .padding(horizontal = 20.dp),
      verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
      Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
      ) {
        Text(
          text = strings.opacityShort,
          style = MaterialTheme.typography.bodyLarge,
          fontWeight = FontWeight.Medium,
          color = Color.White,
          modifier = Modifier.widthIn(min = 64.dp),
        )
        Slider(
          value = opacity,
          onValueChange = { opacity = it },
          valueRange = 0f..0.85f,
          colors = SliderDefaults.colors(
            thumbColor = accent,
            activeTrackColor = accent,
            inactiveTrackColor = Color.White.copy(alpha = 0.28f),
          ),
          modifier = Modifier
            .weight(1f)
            .testTag("bg_opacity_slider"),
        )
        Text(
          text = "${(opacity * 100f).roundToInt()}%",
          style = MaterialTheme.typography.bodyMedium,
          color = Color.White,
          textAlign = TextAlign.End,
          modifier = Modifier.widthIn(min = 42.dp),
        )
      }

      Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
      ) {
        Text(
          text = strings.blurShort,
          style = MaterialTheme.typography.bodyLarge,
          fontWeight = FontWeight.Medium,
          color = Color.White,
          modifier = Modifier.widthIn(min = 64.dp),
        )
        Slider(
          value = blur,
          onValueChange = { blur = it },
          valueRange = 0f..20f,
          colors = SliderDefaults.colors(
            thumbColor = accent,
            activeTrackColor = accent,
            inactiveTrackColor = Color.White.copy(alpha = 0.28f),
          ),
          modifier = Modifier
            .weight(1f)
            .testTag("bg_blur_slider"),
        )
        Text(
          text = "${((blur / 20f) * 100f).roundToInt()}%",
          style = MaterialTheme.typography.bodyMedium,
          color = Color.White,
          textAlign = TextAlign.End,
          modifier = Modifier.widthIn(min = 42.dp),
        )
      }
    }

    Spacer(Modifier.height(18.dp))

    // Bottom Action Buttons: Save + Remove
    Row(
      modifier = Modifier
        .fillMaxWidth()
        .padding(horizontal = 20.dp)
        .padding(bottom = 20.dp),
      horizontalArrangement = Arrangement.spacedBy(14.dp, Alignment.CenterHorizontally),
      verticalAlignment = Alignment.CenterVertically,
    ) {
      Button(
        onClick = {
          onSave(pickedUri, keepExisting, opacity, blur, settings.accentColorArgb)
          onBack()
        },
        shape = RoundedCornerShape(12.dp),
        colors = ButtonDefaults.buttonColors(
          containerColor = accent,
          contentColor = Color.White,
        ),
        contentPadding = PaddingValues(horizontal = 28.dp),
        modifier = Modifier
          .height(48.dp)
          .testTag("bg_save_btn"),
      ) {
        Text(
          text = strings.save,
          style = MaterialTheme.typography.titleSmall,
          fontWeight = FontWeight.Bold,
        )
      }

      Button(
        onClick = {
          pickedUri = null
          keepExisting = false
          opacity = 0.28f
          blur = 0f
          onResetDefault()
        },
        shape = RoundedCornerShape(12.dp),
        colors = ButtonDefaults.buttonColors(
          containerColor = Color(0xFF6B6B6E),
          contentColor = Color.White,
        ),
        contentPadding = PaddingValues(horizontal = 28.dp),
        modifier = Modifier
          .height(48.dp)
          .testTag("bg_reset_image_btn"),
      ) {
        Text(
          text = strings.removeShort,
          style = MaterialTheme.typography.titleSmall,
          fontWeight = FontWeight.Bold,
        )
      }
    }
  }
}

@Composable
fun NotificationsSettingsScreen(
  settings: NotificationSettings,
  onUpdate: (NotificationSettings) -> Unit,
  onBack: () -> Unit,
) {
  val strings = LocalSonvaStrings.current
  val glass = LocalSonvaGlass.current
  val accent = MaterialTheme.colorScheme.primary
  val context = LocalContext.current

  Column(modifier = Modifier.fillMaxSize().navigationBarsPadding()) {
    GlassAppBar(
      title = strings.notificationsTitle,
      showBack = true,
      onBackClick = onBack,
    )

    Column(
      modifier = Modifier
        .weight(1f)
        .padding(horizontal = 14.dp)
        .verticalScroll(rememberScrollState()),
      verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
      GlassCard(modifier = Modifier.fillMaxWidth()) {
        Column(
          modifier = Modifier.padding(14.dp),
          verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
          Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
          ) {
            Text(strings.enableNewSongNotif, style = MaterialTheme.typography.titleSmall, color = glass.textPrimary, modifier = Modifier.weight(1f))
            Switch(
              checked = settings.enabled,
              onCheckedChange = { onUpdate(settings.copy(enabled = it)) },
              modifier = Modifier.testTag("notif_enable_switch"),
            )
          }

          Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
          ) {
            Text(strings.notifSoundEnabled, style = MaterialTheme.typography.titleSmall, color = glass.textPrimary, modifier = Modifier.weight(1f))
            Switch(
              checked = settings.soundEnabled,
              enabled = settings.enabled,
              onCheckedChange = { onUpdate(settings.copy(soundEnabled = it)) },
              modifier = Modifier.testTag("notif_sound_switch"),
            )
          }
        }
      }

      Text(strings.chooseNotifTone, style = MaterialTheme.typography.titleMedium, color = glass.textPrimary)

      NotificationToneOption.entries.forEach { option ->
        val selected = settings.toneKey == option.key
        GlassCard(
          fillColor = if (selected) accent.copy(alpha = 0.22f) else glass.cardFill,
          borderColor = if (selected) accent else glass.cardBorder,
          onClick = { onUpdate(settings.copy(toneKey = option.key)) },
          modifier = Modifier.fillMaxWidth().testTag("notif_tone_${option.key}"),
        ) {
          Row(
            modifier = Modifier.padding(14.dp),
            verticalAlignment = Alignment.CenterVertically,
          ) {
            Column(modifier = Modifier.weight(1f)) {
              Text(
                text = option.titleFor(strings.language),
                style = MaterialTheme.typography.titleSmall,
                color = glass.textPrimary,
                fontWeight = FontWeight.Bold,
              )
              Text(
                text = option.subtitleFor(strings.language),
                style = MaterialTheme.typography.bodySmall,
                color = glass.textSecondary,
              )
            }
            IconButton(
              onClick = { NewAudioNotificationHelper.previewTone(context, option.key) },
              modifier = Modifier.size(48.dp).testTag("notif_preview_${option.key}"),
            ) {
              Icon(Icons.Rounded.VolumeUp, contentDescription = strings.testTone, tint = accent)
            }
          }
        }
      }

      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
        OutlinedButton(
          onClick = {
            val intent = Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).apply {
              putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
              addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
          },
          modifier = Modifier.fillMaxWidth().height(48.dp).testTag("notif_os_settings_btn"),
        ) {
          Text(strings.openSettings, color = glass.textPrimary)
        }
      }
    }
  }
}
