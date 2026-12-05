package com.example.ui.pegel.settings

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.BatteryAlert
import androidx.compose.material.icons.rounded.BluetoothAudio
import androidx.compose.material.icons.rounded.Cable
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.HelpOutline
import androidx.compose.material.icons.rounded.Layers
import androidx.compose.material.icons.rounded.LinkOff
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.VolumeOff
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.example.ui.pegel.LocalPegelStrings
import com.example.ui.pegel.PegelSectionCard

private data class PegelHelpTopic(
  val icon: ImageVector,
  val title: String,
  val body: String,
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PegelHelpScreen(
  onBack: () -> Unit,
) {
  BackHandler(onBack = onBack)
  val strings = LocalPegelStrings.current

  val topics = listOf(
    PegelHelpTopic(Icons.Rounded.Cable, strings.helpHowTitle, strings.helpHowText),
    PegelHelpTopic(Icons.Rounded.VolumeOff, strings.helpNothingTitle, strings.helpNothingText),
    PegelHelpTopic(Icons.Rounded.LinkOff, strings.helpStuckTitle, strings.helpStuckText),
    PegelHelpTopic(Icons.Rounded.MusicNote, strings.helpPlayersTitle, strings.helpPlayersText),
    PegelHelpTopic(Icons.Rounded.HelpOutline, strings.helpUnsupportedTitle, strings.helpUnsupportedText),
    PegelHelpTopic(Icons.Rounded.BluetoothAudio, strings.helpBluetoothTitle, strings.helpBluetoothText),
    PegelHelpTopic(Icons.Rounded.AutoAwesome, strings.helpSuggestTitle, strings.helpSuggestText),
    PegelHelpTopic(Icons.Rounded.Layers, strings.helpSamsungTitle, strings.helpSamsungText),
    PegelHelpTopic(Icons.Rounded.BatteryAlert, strings.helpStopsTitle, strings.helpStopsText),
    PegelHelpTopic(Icons.Rounded.GraphicEq, strings.helpDistortionTitle, strings.helpDistortionText),
  )

  Scaffold(
    containerColor = Color.Transparent,
    topBar = {
      TopAppBar(
        title = { Text(strings.helpTitle) },
        navigationIcon = {
          IconButton(
            onClick = onBack,
            modifier = Modifier.testTag("pegel_help_back_btn"),
          ) {
            Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = strings.dialogCancel)
          }
        },
      )
    },
  ) { innerPadding ->
    Column(
      modifier = Modifier
        .fillMaxSize()
        .verticalScroll(rememberScrollState())
        .padding(innerPadding)
        .padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 24.dp),
      verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
      topics.forEachIndexed { idx, topic ->
        PegelSectionCard(
          title = topic.title,
          icon = topic.icon,
          index = idx,
        ) {
          Text(
            text = topic.body,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
        }
      }
    }
  }
}
