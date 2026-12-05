package com.example.ui.pegel.sound

import android.Manifest
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.CompareArrows
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Speaker
import androidx.compose.material.icons.rounded.SurroundSound
import androidx.compose.material.icons.rounded.VolumeUp
import androidx.compose.material.icons.rounded.Waves
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.app.NotificationManagerCompat
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.playback.MediaEngineHolder
import com.example.playback.PegelSessionStrategy
import com.example.playback.pegel.Preset
import com.example.playback.pegel.Target
import com.example.playback.pegel.presetGroup
import com.example.ui.pegel.LocalPegelStrings
import com.example.ui.pegel.PegelNameDialog
import com.example.ui.pegel.formatDb
import com.example.ui.pegel.pegelAppLabel
import com.example.ui.pegel.suggest.PegelSuggestionBanner

@Composable
fun PegelSoundScreen(
  vm: PegelSoundViewModel,
  onOpenProfiles: () -> Unit,
) {
  val context = LocalContext.current
  val strings = LocalPegelStrings.current
  val ui by vm.ui.collectAsStateWithLifecycle()

  LifecycleResumeEffect(Unit) {
    vm.setNotificationsAllowed(NotificationManagerCompat.from(context).areNotificationsEnabled())
    onPauseOrDispose { }
  }
  val askNotifications = rememberLauncherForActivityResult(
    ActivityResultContracts.RequestPermission(),
  ) { granted ->
    vm.setNotificationsAllowed(granted)
  }
  fun requestNotifications() {
    if (Build.VERSION.SDK_INT >= 33) {
      askNotifications.launch(Manifest.permission.POST_NOTIFICATIONS)
    }
  }

  var showPresets by rememberSaveable { mutableStateOf(false) }
  var askPresetName by rememberSaveable { mutableStateOf(false) }

  Column(
    modifier = Modifier
      .fillMaxSize()
      .verticalScroll(rememberScrollState())
      .padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 24.dp),
    verticalArrangement = Arrangement.spacedBy(12.dp),
  ) {
    // Master Switch Header Card
    Surface(
      color = if (ui.enabled) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainer,
      contentColor = if (ui.enabled) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurface,
      shape = MaterialTheme.shapes.large,
      modifier = Modifier.fillMaxWidth(),
    ) {
      Row(
        modifier = Modifier
          .fillMaxWidth()
          .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
          Text(
            text = strings.appTitle,
            style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.Bold,
          )
          Text(
            text = if (ui.enabled) strings.soundMasterOn else strings.soundMasterOff,
            style = MaterialTheme.typography.bodyMedium,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
          )
        }
        Switch(
          checked = ui.enabled,
          onCheckedChange = { on ->
            vm.setEnabled(on)
            if (on && !NotificationManagerCompat.from(context).areNotificationsEnabled()) {
              requestNotifications()
            }
          },
          modifier = Modifier
            .semantics { contentDescription = strings.soundMasterSwitch }
            .testTag("pegel_master_switch"),
        )
      }
    }

    if (ui.enabled) {
      PegelStatusCard(
        ui = ui,
        onOpenProfiles = onOpenProfiles,
        onDetach = vm::detachPlayers,
        onRetryPrivate = vm::retryPrivateSession,
      )
    } else {
      Text(
        text = strings.soundOffHint,
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier
          .padding(horizontal = 4.dp)
          .testTag("pegel_off_hint"),
      )
    }

    ui.notice?.let { notice ->
      PegelNoticeBanner(notice = notice, onAllowNotifications = ::requestNotifications)
    }

    // SONVA independent 0% - 180% Master Volume card
    PegelMasterVolumeCard(
      percent = ui.masterVolumePercent,
      index = 0,
      onPercentChange = vm::setMasterVolumePercent,
    )

    PegelSuggestionBanner()

    val s = ui.state
    PegelEqCard(
      state = s,
      presets = ui.presets,
      index = 1,
      onToggle = { on -> vm.mutate { it.copy(eqOn = on) } },
      onGain = vm::setGain,
      onOpenPresets = { showPresets = true },
      onSavePreset = { askPresetName = true },
      onReset = vm::resetEqualizer,
    )

    PegelStrengthCard(
      title = strings.cardBass,
      icon = Icons.Rounded.Speaker,
      index = 2,
      on = s.bassOn,
      strength = s.bassStrength,
      available = true,
      switchTestTag = "pegel_bass_switch",
      sliderTestTag = "pegel_bass_slider",
      onToggle = { on -> vm.mutate { it.copy(bassOn = on) } },
      onStrength = { v -> vm.mutate { it.copy(bassStrength = v) } },
    )

    PegelStrengthCard(
      title = strings.cardLoudness,
      icon = Icons.Rounded.VolumeUp,
      index = 3,
      on = s.loudnessOn,
      strength = s.loudnessStrength,
      note = strings.loudnessNote,
      switchTestTag = "pegel_loudness_switch",
      sliderTestTag = "pegel_loudness_slider",
      onToggle = { on -> vm.mutate { it.copy(loudnessOn = on) } },
      onStrength = { v -> vm.mutate { it.copy(loudnessStrength = v) } },
    )

    PegelStrengthCard(
      title = strings.cardVirtualizer,
      icon = Icons.Rounded.SurroundSound,
      index = 4,
      on = s.virtualizerOn,
      strength = s.virtualizerStrength,
      available = ui.virtualizerAvailable,
      switchTestTag = "pegel_virtualizer_switch",
      sliderTestTag = "pegel_virtualizer_slider",
      onToggle = { on -> vm.mutate { it.copy(virtualizerOn = on) } },
      onStrength = { v -> vm.mutate { it.copy(virtualizerStrength = v) } },
    )

    if (ui.showReverb) {
      PegelReverbCard(
        icon = Icons.Rounded.Waves,
        index = 5,
        room = s.reverb,
        sendLevelPercent = ui.reverbSendLevelPercent,
        auxReverbStatus = ui.auxReverbStatus,
        onRoom = { room -> vm.mutate { it.copy(reverb = room) } },
        onSendLevelChange = vm::setReverbSendLevelPercent,
      )
    }

    if (ui.showBalance) {
      PegelBalanceCard(
        icon = Icons.Rounded.CompareArrows,
        index = 6,
        balance = s.balance,
        onBalance = { bal -> vm.mutate { it.copy(balance = bal) } },
      )
    }
  }

  if (showPresets) {
    PegelPresetSheet(
      presets = ui.presets,
      selectedId = ui.state.presetId,
      onSelect = { id -> vm.selectPreset(id); showPresets = false },
      onDelete = vm::deletePreset,
      onDismiss = { showPresets = false },
    )
  }

  if (askPresetName) {
    PegelNameDialog(
      title = strings.eqPresetDialogTitle,
      onDismiss = { askPresetName = false },
      onConfirm = vm::saveAsPreset,
    )
  }
}

@Composable
private fun PegelStatusCard(
  ui: PegelSoundUi,
  onOpenProfiles: () -> Unit,
  onDetach: () -> Unit,
  onRetryPrivate: () -> Unit,
) {
  val context = LocalContext.current
  val strings = LocalPegelStrings.current
  val watcher = remember(context) { MediaEngineHolder.ensureDeviceWatcher(context) }
  val output by watcher.activeDevice.collectAsStateWithLifecycle()

  val targetText = when (val t = ui.target) {
    is Target.GlobalMix -> if (ui.sessionStrategy == PegelSessionStrategy.GLOBAL_MIX_FALLBACK) {
      strings.targetGlobalFallback
    } else {
      strings.targetGlobal
    }
    is Target.Players -> {
      val names = t.packages.joinToString(", ") { pegelAppLabel(context, it) }
      strings.targetPlayers(names)
    }
    Target.None -> when (ui.sessionStrategy) {
      PegelSessionStrategy.WAITING_FOR_SESSION -> strings.targetWaiting
      else -> strings.targetNone
    }
  }

  val soundText = when (val p = ui.profileLabel) {
    PegelProfileLabel.Unsaved -> strings.statusSoundUnsaved
    is PegelProfileLabel.Named -> if (p.modified) {
      strings.statusSoundModified(p.name)
    } else {
      strings.statusSoundProfile(p.name)
    }
  }

  val effectNames = ui.effects.map {
    when (it) {
      PegelActiveEffect.EQUALIZER -> strings.cardEqualizer
      PegelActiveEffect.BASS -> strings.cardBass
      PegelActiveEffect.LOUDNESS -> strings.cardLoudness
      PegelActiveEffect.VIRTUALIZER -> strings.cardVirtualizer
      PegelActiveEffect.REVERB -> strings.cardReverb
      PegelActiveEffect.BALANCE -> strings.cardBalance
    }
  }
  val effectsText = if (effectNames.isEmpty()) {
    strings.statusEffectsNone
  } else {
    strings.statusEffects(effectNames.joinToString(", "))
  }

  Surface(
    color = MaterialTheme.colorScheme.secondaryContainer,
    contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
    shape = MaterialTheme.shapes.large,
    modifier = Modifier
      .fillMaxWidth()
      .clickable(onClickLabel = strings.statusOpenProfiles, onClick = onOpenProfiles)
      .testTag("pegel_status_card"),
  ) {
    Row(
      modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
      verticalAlignment = Alignment.CenterVertically,
    ) {
      Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(targetText, style = MaterialTheme.typography.titleSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
        output?.let {
          Text(
            text = strings.statusOutput(strings.deviceLabel(it.label, it.kind)),
            style = MaterialTheme.typography.bodyMedium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
          )
        }
        Text(soundText, style = MaterialTheme.typography.bodyMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
        Text(effectsText, style = MaterialTheme.typography.bodyMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
        if (ui.headroomDb > 0f) {
          Text(
            text = strings.statusHeadroom(formatDb(ui.headroomDb)),
            style = MaterialTheme.typography.bodyMedium,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.testTag("pegel_headroom_text"),
          )
        }
      }
      when {
        ui.target is Target.Players -> {
          TextButton(
            onClick = onDetach,
            modifier = Modifier.testTag("pegel_detach_btn"),
          ) { Text(strings.soundDetach) }
        }
        ui.sessionStrategy == PegelSessionStrategy.GLOBAL_MIX_FALLBACK -> {
          TextButton(
            onClick = onRetryPrivate,
            modifier = Modifier.testTag("pegel_retry_private_btn"),
          ) { Text(strings.soundRetryPrivate) }
        }
      }
    }
  }
}

@Composable
private fun PegelNoticeBanner(
  notice: PegelNotice,
  onAllowNotifications: () -> Unit,
) {
  val strings = LocalPegelStrings.current
  val serious = notice != PegelNotice.NOTIFICATIONS_OFF
  Surface(
    color = if (serious) MaterialTheme.colorScheme.errorContainer else MaterialTheme.colorScheme.tertiaryContainer,
    contentColor = if (serious) MaterialTheme.colorScheme.onErrorContainer else MaterialTheme.colorScheme.onTertiaryContainer,
    shape = MaterialTheme.shapes.large,
    modifier = Modifier
      .fillMaxWidth()
      .testTag("pegel_notice_banner"),
  ) {
    Column(Modifier.padding(16.dp)) {
      Text(
        text = when (notice) {
          PegelNotice.ENGINE_FAILED -> strings.noticeEngineFailed
          PegelNotice.EQ_UNAVAILABLE -> strings.noticeEqUnavailable
          PegelNotice.NOTIFICATIONS_OFF -> strings.noticeNotificationsOff
        },
        style = MaterialTheme.typography.bodyMedium,
      )
      if (notice == PegelNotice.NOTIFICATIONS_OFF && Build.VERSION.SDK_INT >= 33) {
        TextButton(onClick = onAllowNotifications, contentPadding = PaddingValues(0.dp)) {
          Text(strings.noticeNotificationsAllow)
        }
      }
    }
  }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PegelPresetSheet(
  presets: List<Preset>,
  selectedId: String?,
  onSelect: (String) -> Unit,
  onDelete: (String) -> Unit,
  onDismiss: () -> Unit,
) {
  val strings = LocalPegelStrings.current
  ModalBottomSheet(onDismissRequest = onDismiss) {
    Text(
      text = strings.presetsTitle,
      style = MaterialTheme.typography.titleLarge,
      modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp),
    )
    LazyColumn(
      modifier = Modifier.navigationBarsPadding(),
      contentPadding = PaddingValues(bottom = 48.dp),
    ) {
      presets.groupBy { presetGroup(it) }.toSortedMap().forEach { (group, inGroup) ->
        item(key = "group:$group") {
          Text(
            text = strings.presetGroupName(group),
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.padding(start = 24.dp, end = 24.dp, top = 16.dp, bottom = 4.dp),
          )
        }
        items(inGroup, key = { it.id }) { preset ->
          val label = strings.presetName(preset)
          ListItem(
            headlineContent = { Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis) },
            leadingContent = {
              Icon(
                imageVector = Icons.Rounded.Check,
                contentDescription = null,
                tint = if (preset.id == selectedId) MaterialTheme.colorScheme.primary else Color.Transparent,
              )
            },
            trailingContent = if (preset.builtIn) null else {
              {
                IconButton(
                  onClick = { onDelete(preset.id) },
                  modifier = Modifier.testTag("pegel_delete_preset_${preset.id}"),
                ) {
                  Icon(
                    Icons.Rounded.DeleteOutline,
                    contentDescription = strings.presetsDelete(label),
                  )
                }
              }
            },
            colors = ListItemDefaults.colors(containerColor = Color.Transparent),
            modifier = Modifier
              .clickable { onSelect(preset.id) }
              .testTag("pegel_preset_item_${preset.id}"),
          )
        }
      }
    }
  }
}
