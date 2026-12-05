package com.example.ui.pegel

import android.app.Application
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.data.model.AppLanguage
import com.example.data.pegel.PegelThemeMode
import com.example.playback.MediaEngineHolder
import com.example.ui.pegel.profiles.PegelProfilesScreen
import com.example.ui.pegel.profiles.PegelProfilesViewModel
import com.example.ui.pegel.settings.PegelHelpScreen
import com.example.ui.pegel.settings.PegelSettingsScreen
import com.example.ui.pegel.sound.PegelSoundScreen
import com.example.ui.pegel.sound.PegelSoundViewModel

enum class PegelTab {
  SOUND,
  PROFILES,
  SETTINGS,
}

/**
 * Full embedded Pegel experience inside SONVA, using a **Top Navigation Bar** with the 3 Pegel
 * tabs (`Sound`, `Profiles`, `Settings`) plus nested navigation to [PegelHelpScreen] and back
 * button returning to SONVA's music player / home screen.
 */
@Composable
fun PegelHostScreen(
  language: AppLanguage,
  onSetLanguage: (AppLanguage) -> Unit,
  onBack: () -> Unit,
  soundViewModel: PegelSoundViewModel? = null,
  profilesViewModel: PegelProfilesViewModel? = null,
) {
  val context = LocalContext.current
  val app = context.applicationContext as Application
  val repository = remember(context) { MediaEngineHolder.ensurePegelRepository(context) }

  val soundVm = soundViewModel ?: viewModel(factory = PegelSoundViewModel.factory(app))
  val profilesVm = profilesViewModel ?: viewModel(factory = PegelProfilesViewModel.factory(app))

  val themeMode by repository.store.themeModeFlow.collectAsStateWithLifecycle(initialValue = PegelThemeMode.SYSTEM)
  val dynamicColor by repository.store.dynamicColorFlow.collectAsStateWithLifecycle(initialValue = false)

  var currentTab by rememberSaveable { mutableStateOf(PegelTab.SOUND) }
  var showHelp by rememberSaveable { mutableStateOf(false) }
  val stateHolder = rememberSaveableStateHolder()

  BackHandler(enabled = showHelp) {
    showHelp = false
  }

  val pegelStrings = remember(language) { pegelStringsFor(language) }

  CompositionLocalProvider(LocalPegelStrings provides pegelStrings) {
    PegelTheme(mode = themeMode, dynamicColor = dynamicColor) {
      Surface(
        color = MaterialTheme.colorScheme.background,
        contentColor = MaterialTheme.colorScheme.onBackground,
        modifier = Modifier.fillMaxSize(),
      ) {
        if (showHelp) {
          PegelHelpScreen(onBack = { showHelp = false })
        } else {
          Scaffold(
            topBar = {
              PegelTopNavigationBar(
                title = pegelStrings.appTitle,
                backContentDescription = pegelStrings.backToSonva,
                selectedTab = currentTab,
                onBack = onBack,
                onSelectTab = { currentTab = it },
              )
            },
          ) { innerPadding ->
            Box(
              modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
            ) {
              stateHolder.SaveableStateProvider(key = currentTab.name) {
                when (currentTab) {
                  PegelTab.SOUND -> PegelSoundScreen(
                    vm = soundVm,
                    onOpenProfiles = { currentTab = PegelTab.PROFILES },
                  )
                  PegelTab.PROFILES -> PegelProfilesScreen(
                    vm = profilesVm,
                  )
                  PegelTab.SETTINGS -> PegelSettingsScreen(
                    activeLanguage = language,
                    onSetLanguage = onSetLanguage,
                    onOpenHelp = { showHelp = true },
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
private fun PegelTopNavigationBar(
  title: String,
  backContentDescription: String,
  selectedTab: PegelTab,
  onBack: () -> Unit,
  onSelectTab: (PegelTab) -> Unit,
) {
  val strings = LocalPegelStrings.current
  Surface(
    color = MaterialTheme.colorScheme.surfaceContainer,
    tonalElevation = 2.dp,
    modifier = Modifier
      .fillMaxWidth()
      .testTag("pegel_top_nav_bar"),
  ) {
    Column(
      modifier = Modifier
        .fillMaxWidth()
        .statusBarsPadding()
        .padding(start = 8.dp, end = 12.dp, top = 4.dp, bottom = 10.dp),
      verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
      Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
      ) {
        IconButton(
          onClick = onBack,
          modifier = Modifier.testTag("pegel_back_to_sonva"),
        ) {
          Icon(
            imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
            contentDescription = backContentDescription,
          )
        }
        Spacer(Modifier.width(4.dp))
        Text(
          text = title,
          style = MaterialTheme.typography.titleLarge,
          fontWeight = FontWeight.Bold,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
        )
      }

      Row(
        modifier = Modifier
          .fillMaxWidth()
          .padding(horizontal = 4.dp)
          .clip(RoundedCornerShape(16.dp))
          .background(MaterialTheme.colorScheme.surfaceContainerHigh)
          .padding(4.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
      ) {
        PegelTopTabItem(
          label = strings.tabSound,
          icon = Icons.Rounded.GraphicEq,
          selected = selectedTab == PegelTab.SOUND,
          testTag = "pegel_nav_sound",
          modifier = Modifier.weight(1f),
          onClick = { onSelectTab(PegelTab.SOUND) },
        )
        PegelTopTabItem(
          label = strings.tabProfiles,
          icon = Icons.Rounded.Tune,
          selected = selectedTab == PegelTab.PROFILES,
          testTag = "pegel_nav_profiles",
          modifier = Modifier.weight(1f),
          onClick = { onSelectTab(PegelTab.PROFILES) },
        )
        PegelTopTabItem(
          label = strings.tabSettings,
          icon = Icons.Rounded.Settings,
          selected = selectedTab == PegelTab.SETTINGS,
          testTag = "pegel_nav_settings",
          modifier = Modifier.weight(1f),
          onClick = { onSelectTab(PegelTab.SETTINGS) },
        )
      }
    }
  }
}

@Composable
private fun PegelTopTabItem(
  label: String,
  icon: ImageVector,
  selected: Boolean,
  testTag: String,
  modifier: Modifier = Modifier,
  onClick: () -> Unit,
) {
  val containerColor by animateColorAsState(
    targetValue = if (selected) {
      MaterialTheme.colorScheme.secondaryContainer
    } else {
      Color.Transparent
    },
    animationSpec = PegelMotion.effectsFast(),
    label = "tab_bg",
  )
  val contentColor by animateColorAsState(
    targetValue = if (selected) {
      MaterialTheme.colorScheme.onSecondaryContainer
    } else {
      MaterialTheme.colorScheme.onSurfaceVariant
    },
    animationSpec = PegelMotion.effectsFast(),
    label = "tab_fg",
  )

  Row(
    modifier = modifier
      .heightIn(min = 48.dp)
      .clip(RoundedCornerShape(12.dp))
      .background(containerColor)
      .clickable(role = Role.Tab, onClick = onClick)
      .semantics { this.selected = selected }
      .padding(horizontal = 8.dp, vertical = 10.dp)
      .testTag(testTag),
    horizontalArrangement = Arrangement.Center,
    verticalAlignment = Alignment.CenterVertically,
  ) {
    Icon(
      imageVector = icon,
      contentDescription = null,
      tint = contentColor,
      modifier = Modifier.size(18.dp),
    )
    Spacer(Modifier.width(6.dp))
    Text(
      text = label,
      color = contentColor,
      style = MaterialTheme.typography.labelLarge,
      fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
      maxLines = 1,
      overflow = TextOverflow.Ellipsis,
    )
  }
}
