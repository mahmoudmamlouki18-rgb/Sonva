package com.example.ui.pegel.settings

import android.content.Intent
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.HelpOutline
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.BatteryChargingFull
import androidx.compose.material.icons.rounded.Cable
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Palette
import androidx.compose.material.icons.rounded.SystemUpdate
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.BuildConfig
import com.example.data.model.AppLanguage
import com.example.data.pegel.PegelSessionPolicy
import com.example.data.pegel.PegelSettings
import com.example.data.pegel.PegelStoredSnapshot
import com.example.data.pegel.PegelThemeMode
import com.example.playback.MediaEngineHolder
import com.example.playback.pegel.Tuning
import com.example.ui.pegel.LocalPegelStrings
import com.example.ui.pegel.PegelSectionCard
import com.example.ui.pegel.PegelSwitchRow
import com.example.ui.pegel.PegelWrapRow
import kotlinx.coroutines.launch

@Composable
fun PegelSettingsScreen(
  activeLanguage: AppLanguage,
  onSetLanguage: (AppLanguage) -> Unit,
  onOpenHelp: () -> Unit,
) {
  val context = LocalContext.current
  val strings = LocalPegelStrings.current
  val repo = remember(context) { MediaEngineHolder.ensurePegelRepository(context) }
  val snapshot by repo.snapshotFlow.collectAsStateWithLifecycle(initialValue = PegelStoredSnapshot())
  val themeMode by repo.store.themeModeFlow.collectAsStateWithLifecycle(initialValue = PegelThemeMode.SYSTEM)
  val dynamicColor by repo.store.dynamicColorFlow.collectAsStateWithLifecycle(initialValue = false)

  val settings = snapshot.settings
  val scope = rememberCoroutineScope()
  val snackbar = remember { SnackbarHostState() }

  var batteryExempt by remember { mutableStateOf(isBatteryOptimizationIgnored(context)) }
  LifecycleResumeEffect(Unit) {
    batteryExempt = isBatteryOptimizationIgnored(context)
    onPauseOrDispose { }
  }

  fun updateSettings(transform: (PegelSettings) -> PegelSettings) {
    scope.launch {
      val next = repo.updateSettings(transform)
      MediaEngineHolder.applyPegelSettings(next, persist = false)
    }
  }

  fun notify(msg: String) {
    scope.launch { snackbar.showSnackbar(msg) }
  }

  fun openUrl(url: String) {
    if (!context.openPegelUrl(url)) notify(strings.openFailed)
  }

  Scaffold(
    snackbarHost = { SnackbarHost(snackbar) },
    contentWindowInsets = WindowInsets(0, 0, 0, 0),
    containerColor = Color.Transparent,
  ) { innerPadding ->
    Column(
      modifier = Modifier
        .fillMaxSize()
        .verticalScroll(rememberScrollState())
        .padding(innerPadding)
        .padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 24.dp),
      verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
      // 1. Sound & Tuning
      PegelSectionCard(
        title = strings.settingsSound,
        icon = Icons.Rounded.GraphicEq,
        index = 0,
      ) {
        PegelChoiceRow(
          title = strings.settingsBassCutoff,
          hint = strings.settingsBassCutoffHint,
          value = settings.tuning.bassCutoffHz,
          options = Tuning.BASS_CUTOFFS_HZ,
          label = { strings.unitHz(it) },
          testTag = "pegel_setting_bass_cutoff",
          onSelect = { hz -> updateSettings { it.copy(tuning = it.tuning.copy(bassCutoffHz = hz)) } },
        )
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        PegelChoiceRow(
          title = strings.settingsBassMax,
          hint = strings.settingsBassMaxHint,
          value = settings.tuning.bassMaxDb,
          options = Tuning.MAX_GAINS_DB,
          label = { strings.unitDb(it) },
          testTag = "pegel_setting_bass_max",
          onSelect = { db -> updateSettings { it.copy(tuning = it.tuning.copy(bassMaxDb = db)) } },
        )
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        PegelChoiceRow(
          title = strings.settingsLoudnessMax,
          hint = strings.settingsLoudnessMaxHint,
          value = settings.tuning.loudnessMaxDb,
          options = Tuning.MAX_GAINS_DB,
          label = { strings.unitDb(it) },
          testTag = "pegel_setting_loudness_max",
          onSelect = { db -> updateSettings { it.copy(tuning = it.tuning.copy(loudnessMaxDb = db)) } },
        )
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        PegelSwitchRow(
          title = strings.settingsShowReverb,
          hint = strings.settingsShowReverbHint,
          checked = settings.showReverb,
          switchTestTag = "pegel_setting_show_reverb",
          onChange = { show -> updateSettings { it.copy(showReverb = show) } },
        )
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        PegelSwitchRow(
          title = strings.settingsShowBalance,
          hint = strings.settingsShowBalanceHint,
          checked = settings.showBalance,
          switchTestTag = "pegel_setting_show_balance",
          onChange = { show -> updateSettings { it.copy(showBalance = show) } },
        )
      }

      // 2. Connection & Session Policy + Frame Duration
      PegelSectionCard(
        title = strings.settingsConnection,
        icon = Icons.Rounded.Cable,
        index = 1,
      ) {
        val policyOptions = listOf(
          Triple(PegelSessionPolicy.PRIVATE_FIRST, strings.policyPrivateFirstTitle, strings.policyPrivateFirstHint),
          Triple(PegelSessionPolicy.AUTO, strings.policyAutoTitle, strings.policyAutoHint),
          Triple(PegelSessionPolicy.PLAYERS_ONLY, strings.policyPlayersTitle, strings.policyPlayersHint),
          Triple(PegelSessionPolicy.GLOBAL_ONLY, strings.policyGlobalTitle, strings.policyGlobalHint),
        )
        policyOptions.forEachIndexed { idx, (policy, title, hint) ->
          if (idx > 0) {
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
          }
          PegelPolicyRadioRow(
            title = title,
            hint = hint,
            selected = settings.sessionPolicy == policy,
            testTag = "pegel_policy_${policy.name.lowercase()}",
            onClick = { updateSettings { it.copy(sessionPolicy = policy) } },
          )
        }
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        PegelChoiceRow(
          title = strings.settingsFrame,
          hint = strings.settingsFrameHint,
          value = settings.frameDurationMs,
          options = (listOf(10, 20, 50, 100, 200) + settings.frameDurationMs).distinct().sorted(),
          label = { strings.unitMs(it) },
          testTag = "pegel_setting_frame_duration",
          onSelect = { ms -> updateSettings { it.copy(frameDurationMs = ms) } },
        )
      }

      // 3. Running (Battery Optimization & Notifications)
      PegelSectionCard(
        title = strings.settingsOperation,
        icon = Icons.Rounded.BatteryChargingFull,
        index = 2,
      ) {
        Row(
          modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp),
          verticalAlignment = Alignment.CenterVertically,
        ) {
          Column(Modifier.weight(1f)) {
            Text(strings.settingsBattery, style = MaterialTheme.typography.bodyLarge)
            Text(
              text = if (batteryExempt) strings.settingsBatteryExempt else strings.settingsBatteryRestricted,
              style = MaterialTheme.typography.bodySmall,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
          }
          if (!batteryExempt) {
            Spacer(Modifier.width(8.dp))
            TextButton(
              onClick = {
                val intent = Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)
                if (runCatching { context.startActivity(intent) }.isFailure) {
                  notify(strings.openFailed)
                }
              },
              modifier = Modifier.testTag("pegel_battery_settings_btn"),
            ) { Text(strings.settingsBatteryAction) }
          }
        }
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        Row(
          modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .clickable {
              val intent = Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).apply {
                putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
              }
              if (runCatching { context.startActivity(intent) }.isFailure) {
                notify(strings.openFailed)
              }
            }
            .padding(vertical = 8.dp)
            .testTag("pegel_notification_settings_row"),
          verticalAlignment = Alignment.CenterVertically,
        ) {
          Text(
            text = strings.settingsNotifications,
            style = MaterialTheme.typography.bodyLarge,
            modifier = Modifier.weight(1f),
          )
          Icon(
            imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
          )
        }
      }

      // 4. Appearance & Language (Theme Mode, Dynamic Color, AR/EN/FR)
      PegelSectionCard(
        title = strings.settingsAppearance,
        icon = Icons.Rounded.Palette,
        index = 3,
      ) {
        val modes = listOf(
          PegelThemeMode.SYSTEM to strings.appearanceSystem,
          PegelThemeMode.LIGHT to strings.appearanceLight,
          PegelThemeMode.DARK to strings.appearanceDark,
        )
        SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
          modes.forEachIndexed { idx, (mode, label) ->
            SegmentedButton(
              selected = themeMode == mode,
              onClick = { scope.launch { repo.store.setThemeMode(mode) } },
              shape = SegmentedButtonDefaults.itemShape(index = idx, count = modes.size),
              modifier = Modifier.testTag("pegel_theme_mode_${mode.name.lowercase()}"),
            ) {
              Text(label, maxLines = 1)
            }
          }
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
          PegelSwitchRow(
            title = strings.appearanceDynamicTitle,
            hint = strings.appearanceDynamicHint,
            checked = dynamicColor,
            switchTestTag = "pegel_dynamic_color_switch",
            onChange = { enabled -> scope.launch { repo.store.setDynamicColor(enabled) } },
          )
        }
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        Text(
          text = strings.settingsLanguage,
          style = MaterialTheme.typography.bodyLarge,
          modifier = Modifier.padding(top = 4.dp),
        )
        PegelWrapRow(
          horizontalSpacing = 8.dp,
          verticalSpacing = 4.dp,
        ) {
          AppLanguage.entries.forEach { lang ->
            FilterChip(
              selected = activeLanguage == lang,
              onClick = { onSetLanguage(lang) },
              label = { Text(lang.displayLabel) },
              leadingIcon = if (activeLanguage == lang) {
                { Icon(Icons.Rounded.Check, contentDescription = null, modifier = Modifier.size(16.dp)) }
              } else {
                null
              },
              modifier = Modifier.testTag("pegel_lang_${lang.code}"),
            )
          }
        }
      }

      // 5. Backup & Restore
      PegelBackupSection(index = 4, notify = ::notify)

      // 6. Version & Project Notes (Google Play Policy Compliant - no sideloaded APK installs)
      PegelSectionCard(
        title = strings.settingsUpdates,
        icon = Icons.Rounded.SystemUpdate,
        index = 5,
      ) {
        Text(
          text = strings.updateIntegratedNote,
          style = MaterialTheme.typography.bodyMedium,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        TextButton(
          onClick = { openUrl(PegelAboutLinks.PEGEL_URL) },
          modifier = Modifier.testTag("pegel_project_page_btn"),
        ) {
          Text(strings.updateReleasePage)
        }
      }

      // 7. Help
      PegelSectionCard(
        title = strings.settingsHelp,
        icon = Icons.AutoMirrored.Rounded.HelpOutline,
        index = 6,
        modifier = Modifier
          .clickable(onClick = onOpenHelp)
          .testTag("pegel_open_help_card"),
        trailing = {
          Icon(
            imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
          )
        },
      ) {
        Text(
          text = strings.settingsHelpOpen,
          style = MaterialTheme.typography.bodyMedium,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
      }

      // 8. About, Attributions & Licenses (MIT + AutoEq)
      PegelSectionCard(
        title = strings.settingsAbout,
        icon = Icons.Rounded.Info,
        index = 7,
      ) {
        Text(
          text = strings.aboutVersion(BuildConfig.VERSION_NAME, BuildConfig.VERSION_CODE),
          style = MaterialTheme.typography.bodyLarge,
          fontWeight = FontWeight.Medium,
        )
        Text(
          text = strings.aboutMadeBy(PegelAboutLinks.AUTHOR),
          style = MaterialTheme.typography.bodyMedium,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(
          text = strings.aboutTaglineLong,
          style = MaterialTheme.typography.bodyMedium,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        PegelAboutLink(PegelAboutLinks.SITE_LABEL) { openUrl(PegelAboutLinks.SITE_URL) }
        PegelAboutLink("${strings.aboutLinkSource} (${PegelAboutLinks.REPO_LABEL})") {
          openUrl(PegelAboutLinks.REPO_URL)
        }
        PegelAboutLink(strings.aboutLinkChangelog) { openUrl(PegelAboutLinks.CHANGELOG_URL) }
        HorizontalDivider(
          modifier = Modifier.padding(vertical = 4.dp),
          color = MaterialTheme.colorScheme.outlineVariant,
        )
        Text(
          text = strings.aboutAutoEq,
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        PegelAboutLink(PegelAboutLinks.AUTOEQ_LABEL) { openUrl(PegelAboutLinks.AUTOEQ_URL) }
        PegelAboutLink(strings.aboutLicense(PegelAboutLinks.LICENSE_NAME)) {
          openUrl(PegelAboutLinks.LICENSE_URL)
        }
        HorizontalDivider(
          modifier = Modifier.padding(vertical = 4.dp),
          color = MaterialTheme.colorScheme.outlineVariant,
        )
        Row(
          modifier = Modifier
            .fillMaxWidth()
            .clickable { openUrl(PegelAboutLinks.DONATE_URL) }
            .padding(vertical = 6.dp),
          verticalAlignment = Alignment.CenterVertically,
        ) {
          Icon(
            imageVector = Icons.Rounded.Favorite,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier.size(18.dp),
          )
          Spacer(Modifier.width(10.dp))
          Column(Modifier.weight(1f)) {
            Text(strings.aboutDonate, style = MaterialTheme.typography.bodyLarge)
            Text(
              text = strings.aboutDonateHint,
              style = MaterialTheme.typography.bodySmall,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
          }
          Icon(
            imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
          )
        }
      }
    }
  }
}

@Composable
private fun PegelPolicyRadioRow(
  title: String,
  hint: String,
  selected: Boolean,
  testTag: String,
  onClick: () -> Unit,
) {
  Row(
    modifier = Modifier
      .fillMaxWidth()
      .heightIn(min = 48.dp)
      .selectable(selected = selected, role = Role.RadioButton, onClick = onClick)
      .padding(vertical = 6.dp)
      .testTag(testTag),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    RadioButton(selected = selected, onClick = null)
    Spacer(Modifier.width(10.dp))
    Column(Modifier.weight(1f)) {
      Text(title, style = MaterialTheme.typography.bodyLarge)
      Text(hint, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
  }
}

@Composable
private fun <T> PegelChoiceRow(
  title: String,
  hint: String,
  value: T,
  options: List<T>,
  label: (T) -> String,
  testTag: String,
  onSelect: (T) -> Unit,
) {
  var open by rememberSaveable { mutableStateOf(false) }
  Box(
    modifier = Modifier
      .fillMaxWidth()
      .heightIn(min = 48.dp)
      .clickable { open = true }
      .padding(vertical = 6.dp)
      .testTag(testTag),
  ) {
    Row(verticalAlignment = Alignment.CenterVertically) {
      Column(Modifier.weight(1f)) {
        Text(title, style = MaterialTheme.typography.bodyLarge)
        Text(hint, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
      }
      Spacer(Modifier.width(12.dp))
      Row(verticalAlignment = Alignment.CenterVertically) {
        Text(
          text = label(value),
          style = MaterialTheme.typography.bodyMedium,
          fontWeight = FontWeight.Medium,
          color = MaterialTheme.colorScheme.primary,
        )
        Spacer(Modifier.width(4.dp))
        Icon(
          imageVector = Icons.Rounded.ExpandMore,
          contentDescription = null,
          tint = MaterialTheme.colorScheme.primary,
          modifier = Modifier.size(18.dp),
        )
      }
    }
    DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
      options.forEach { option ->
        DropdownMenuItem(
          text = { Text(label(option)) },
          leadingIcon = if (option == value) {
            { Icon(Icons.Rounded.Check, contentDescription = null) }
          } else {
            null
          },
          onClick = { open = false; onSelect(option) },
        )
      }
    }
  }
}

@Composable
private fun PegelAboutLink(label: String, onClick: () -> Unit) {
  Text(
    text = label,
    style = MaterialTheme.typography.bodyMedium,
    color = MaterialTheme.colorScheme.primary,
    textDecoration = TextDecoration.Underline,
    modifier = Modifier
      .clickable(onClick = onClick)
      .padding(vertical = 4.dp),
  )
}

private fun isBatteryOptimizationIgnored(context: android.content.Context): Boolean =
  runCatching {
    val pm = context.getSystemService(android.content.Context.POWER_SERVICE) as? PowerManager
    pm?.isIgnoringBatteryOptimizations(context.packageName) ?: true
  }.getOrDefault(true)
