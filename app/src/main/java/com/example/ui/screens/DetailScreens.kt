package com.example.ui.screens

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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Shuffle
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.example.data.model.AudioTrack
import com.example.data.model.PlaybackSnapshot
import com.example.ui.components.AddToPlaylistDialog
import com.example.ui.components.AlbumArtImage
import com.example.ui.components.GlassAppBar
import com.example.ui.components.GlassCard
import com.example.ui.components.MiniPlayer
import com.example.ui.components.SongActionsBottomSheet
import com.example.ui.components.shareAudioTrack
import com.example.ui.i18n.LocalSonvaStrings
import com.example.ui.theme.LocalSonvaGlass

@Composable
fun ArtistDetailScreen(
  artistName: String,
  tracks: List<AudioTrack>,
  favoriteIds: Set<String>,
  customPlaylistNames: List<String>,
  playbackState: PlaybackSnapshot,
  onBack: () -> Unit,
  onPlayQueue: (List<AudioTrack>, Int) -> Unit,
  onShuffleAll: (List<AudioTrack>) -> Unit,
  onToggleFavorite: (String) -> Unit,
  onAddTrackToPlaylist: (String, String) -> Unit,
  onCreatePlaylist: (String) -> Unit,
  onOpenLyrics: (String) -> Unit,
  onOpenEqualizer: () -> Unit,
  onOpenCutter: (String) -> Unit,
  onOpenPlayer: () -> Unit,
  onMiniPlayPause: () -> Unit,
  onMiniNext: () -> Unit,
  onMiniPrevious: () -> Unit,
  onPlayNext: (AudioTrack) -> Unit = {},
) {
  val strings = LocalSonvaStrings.current
  val glass = LocalSonvaGlass.current
  val accent = MaterialTheme.colorScheme.primary
  val context = LocalContext.current

  var actionTrack by remember { mutableStateOf<AudioTrack?>(null) }
  var addPlaylistTrack by remember { mutableStateOf<AudioTrack?>(null) }

  actionTrack?.let { selected ->
    SongActionsBottomSheet(
      track = selected,
      isFavorite = favoriteIds.contains(selected.id),
      onDismiss = { actionTrack = null },
      onPlayNow = {
        val idx = tracks.indexOfFirst { it.id == selected.id }.coerceAtLeast(0)
        onPlayQueue(tracks, idx)
      },
      onPlayNext = { onPlayNext(selected) },
      onToggleFavorite = { onToggleFavorite(selected.id) },
      onAddToPlaylist = { addPlaylistTrack = selected },
      onOpenLyrics = { onOpenLyrics(selected.id) },
      onOpenEqualizer = onOpenEqualizer,
      onOpenCutter = { onOpenCutter(selected.id) },
      onShare = { shareAudioTrack(context, selected) },
    )
  }

  addPlaylistTrack?.let { selected ->
    AddToPlaylistDialog(
      playlistNames = customPlaylistNames,
      onDismiss = { addPlaylistTrack = null },
      onSelectPlaylist = { onAddTrackToPlaylist(it, selected.id) },
      onCreateNewPlaylist = { name ->
        onCreatePlaylist(name)
        onAddTrackToPlaylist(name, selected.id)
      },
    )
  }

  Column(modifier = Modifier.fillMaxSize()) {
    GlassAppBar(
      title = artistName,
      subtitle = "${tracks.size} ${strings.tracksCountLabel}",
      showBack = true,
      onBackClick = onBack,
    )

    Column(modifier = Modifier.weight(1f).padding(horizontal = 14.dp)) {
      GlassCard(modifier = Modifier.fillMaxWidth()) {
        Row(
          modifier = Modifier.padding(14.dp),
          verticalAlignment = Alignment.CenterVertically,
        ) {
          val heroArt = tracks.firstOrNull { it.albumArtUri.isNotBlank() }?.albumArtUri
          AlbumArtImage(artUri = heroArt, size = 76.dp, cornerRadius = 18.dp)
          Spacer(Modifier.width(14.dp))
          Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
              GlassCard(
                fillColor = accent.copy(alpha = 0.24f),
                borderColor = accent,
                onClick = { if (tracks.isNotEmpty()) onPlayQueue(tracks, 0) },
                modifier = Modifier.weight(1f).testTag("artist_play_all"),
              ) {
                Row(
                  modifier = Modifier.padding(vertical = 10.dp),
                  horizontalArrangement = Arrangement.Center,
                  verticalAlignment = Alignment.CenterVertically,
                ) {
                  Icon(Icons.Rounded.PlayArrow, contentDescription = null, tint = accent)
                  Spacer(Modifier.width(4.dp))
                  Text(strings.playAll, style = MaterialTheme.typography.labelLarge, color = glass.textPrimary)
                }
              }
              GlassCard(
                onClick = { if (tracks.isNotEmpty()) onShuffleAll(tracks) },
                modifier = Modifier.weight(1f).testTag("artist_shuffle"),
              ) {
                Row(
                  modifier = Modifier.padding(vertical = 10.dp),
                  horizontalArrangement = Arrangement.Center,
                  verticalAlignment = Alignment.CenterVertically,
                ) {
                  Icon(Icons.Rounded.Shuffle, contentDescription = null, tint = glass.textPrimary)
                  Spacer(Modifier.width(4.dp))
                  Text(strings.shuffleAll, style = MaterialTheme.typography.labelLarge, color = glass.textPrimary)
                }
              }
            }
          }
        }
      }

      Spacer(Modifier.height(10.dp))

      LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(bottom = 12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        itemsIndexed(tracks, key = { _, t -> t.id }) { index, track ->
          TrackRowCard(
            track = track,
            isCurrent = track.id == playbackState.currentTrackId,
            isPlaying = playbackState.playing,
            onClick = { onPlayQueue(tracks, index) },
            onMoreClick = { actionTrack = track },
          )
        }
      }
    }

    if (playbackState.currentTrack != null) {
      MiniPlayer(
        playbackState = playbackState,
        onOpenPlayer = onOpenPlayer,
        onPlayPause = onMiniPlayPause,
        onNext = onMiniNext,
        onPrevious = onMiniPrevious,
        modifier = Modifier
          .padding(horizontal = 12.dp, vertical = 8.dp)
          .navigationBarsPadding(),
      )
    } else {
      Spacer(Modifier.navigationBarsPadding())
    }
  }
}

@Composable
fun PlaylistDetailScreen(
  playlistKeyOrName: String,
  isSmart: Boolean,
  tracks: List<AudioTrack>,
  favoriteIds: Set<String>,
  playbackState: PlaybackSnapshot,
  onBack: () -> Unit,
  onPlayQueue: (List<AudioTrack>, Int) -> Unit,
  onShuffleAll: (List<AudioTrack>) -> Unit,
  onToggleFavorite: (String) -> Unit,
  onRemoveFromPlaylist: (String) -> Unit,
  onOpenLyrics: (String) -> Unit,
  onOpenEqualizer: () -> Unit,
  onOpenCutter: (String) -> Unit,
  onOpenPlayer: () -> Unit,
  onMiniPlayPause: () -> Unit,
  onMiniNext: () -> Unit,
  onMiniPrevious: () -> Unit,
  onPlayNext: (AudioTrack) -> Unit = {},
) {
  val strings = LocalSonvaStrings.current
  val glass = LocalSonvaGlass.current
  val accent = MaterialTheme.colorScheme.primary
  val context = LocalContext.current

  val displayTitle = when (playlistKeyOrName) {
    "smart_favorites" -> strings.favoritesPlaylist
    "smart_most_played" -> strings.mostPlayedPlaylist
    "smart_recently_played" -> strings.recentlyPlayedPlaylist
    else -> playlistKeyOrName
  }

  var actionTrack by remember { mutableStateOf<AudioTrack?>(null) }

  actionTrack?.let { selected ->
    SongActionsBottomSheet(
      track = selected,
      isFavorite = favoriteIds.contains(selected.id),
      onDismiss = { actionTrack = null },
      onPlayNow = {
        val idx = tracks.indexOfFirst { it.id == selected.id }.coerceAtLeast(0)
        onPlayQueue(tracks, idx)
      },
      onPlayNext = { onPlayNext(selected) },
      onToggleFavorite = { onToggleFavorite(selected.id) },
      onAddToPlaylist = {},
      onOpenLyrics = { onOpenLyrics(selected.id) },
      onOpenEqualizer = onOpenEqualizer,
      onOpenCutter = { onOpenCutter(selected.id) },
      onShare = { shareAudioTrack(context, selected) },
    )
  }

  Column(modifier = Modifier.fillMaxSize()) {
    GlassAppBar(
      title = displayTitle,
      subtitle = "${tracks.size} ${strings.tracksCountLabel}",
      showBack = true,
      onBackClick = onBack,
    )

    Column(modifier = Modifier.weight(1f).padding(horizontal = 14.dp)) {
      if (tracks.isNotEmpty()) {
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
          GlassCard(
            shape = RoundedCornerShape(14.dp),
            fillColor = accent.copy(alpha = 0.24f),
            borderColor = accent,
            onClick = { onPlayQueue(tracks, 0) },
            modifier = Modifier.weight(1f).testTag("playlist_play_all"),
          ) {
            Row(
              modifier = Modifier.padding(vertical = 11.dp),
              horizontalArrangement = Arrangement.Center,
              verticalAlignment = Alignment.CenterVertically,
            ) {
              Icon(Icons.Rounded.PlayArrow, contentDescription = null, tint = accent)
              Spacer(Modifier.width(4.dp))
              Text(strings.playAll, style = MaterialTheme.typography.labelLarge, color = glass.textPrimary)
            }
          }
          GlassCard(
            shape = RoundedCornerShape(14.dp),
            onClick = { onShuffleAll(tracks) },
            modifier = Modifier.weight(1f).testTag("playlist_shuffle_all"),
          ) {
            Row(
              modifier = Modifier.padding(vertical = 11.dp),
              horizontalArrangement = Arrangement.Center,
              verticalAlignment = Alignment.CenterVertically,
            ) {
              Icon(Icons.Rounded.Shuffle, contentDescription = null, tint = glass.textPrimary)
              Spacer(Modifier.width(4.dp))
              Text(strings.shuffleAll, style = MaterialTheme.typography.labelLarge, color = glass.textPrimary)
            }
          }
        }
        Spacer(Modifier.height(10.dp))
      }

      if (tracks.isEmpty()) {
        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
          Text(strings.noTracksFound, style = MaterialTheme.typography.bodyLarge, color = glass.textSecondary)
        }
      } else {
        LazyColumn(
          modifier = Modifier.fillMaxSize(),
          contentPadding = PaddingValues(bottom = 12.dp),
          verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
          itemsIndexed(tracks, key = { _, t -> t.id }) { index, track ->
            Row(verticalAlignment = Alignment.CenterVertically) {
              Box(modifier = Modifier.weight(1f)) {
                TrackRowCard(
                  track = track,
                  isCurrent = track.id == playbackState.currentTrackId,
                  isPlaying = playbackState.playing,
                  onClick = { onPlayQueue(tracks, index) },
                  onMoreClick = { actionTrack = track },
                )
              }
              if (!isSmart) {
                IconButton(
                  onClick = { onRemoveFromPlaylist(track.id) },
                  modifier = Modifier.testTag("remove_from_playlist_${track.id}"),
                ) {
                  Icon(
                    Icons.Rounded.DeleteOutline,
                    contentDescription = strings.delete,
                    tint = glass.textSecondary,
                  )
                }
              }
            }
          }
        }
      }
    }

    if (playbackState.currentTrack != null) {
      MiniPlayer(
        playbackState = playbackState,
        onOpenPlayer = onOpenPlayer,
        onPlayPause = onMiniPlayPause,
        onNext = onMiniNext,
        onPrevious = onMiniPrevious,
        modifier = Modifier
          .padding(horizontal = 12.dp, vertical = 8.dp)
          .navigationBarsPadding(),
      )
    } else {
      Spacer(Modifier.navigationBarsPadding())
    }
  }
}
