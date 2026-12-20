package com.nocturne.app.ui

import androidx.compose.foundation.background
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Storage
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.nocturne.app.data.ArtistItem
import com.nocturne.app.data.Library
import com.nocturne.app.data.Shelf
import com.nocturne.app.data.ShelfItem
import com.nocturne.app.player.Downloads
import com.nocturne.app.player.PlayerController
import dev.chrisbanes.haze.HazeState

@Composable
fun LibraryScreen(
    hazeState: HazeState,
    onLiked: () -> Unit,
    onDownloads: () -> Unit,
    onCached: () -> Unit,
    onHistory: () -> Unit,
    onLocalPlaylist: (String) -> Unit,
    onArtist: (ArtistItem) -> Unit,
    bottomPadding: Dp
) {
    val liked by Library.liked.collectAsState()
    val playlists by Library.playlists.collectAsState()
    val follows by Library.follows.collectAsState()
    val history by Library.history.collectAsState()
    val downloaded by Downloads.downloadedSongs.collectAsState()
    val cached by Library.cachedSongs.collectAsState()
    var showCreate by remember { mutableStateOf(false) }
    val accent = LocalAccent.current

    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(top = 56.dp, bottom = bottomPadding)
    ) {
        item {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 20.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    "Your Library",
                    style = MaterialTheme.typography.headlineMedium,
                    color = NocturneColors.TextPrimary
                )
                Box(
                    Modifier.size(44.dp).glass(hazeState, RoundedCornerShape(14.dp))
                        .clickable { showCreate = true },
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        Icons.Filled.Add, contentDescription = "New playlist",
                        tint = NocturneColors.TextPrimary, modifier = Modifier.size(24.dp)
                    )
                }
            }
            Spacer(Modifier.height(20.dp))
        }

        item {
            LibraryRow(
                icon = Icons.Filled.Favorite,
                iconBg = Brush.linearGradient(listOf(accent, accent.copy(alpha = 0.5f))),
                title = "Liked Songs",
                subtitle = songCount(liked.size),
                onClick = onLiked
            )
            LibraryRow(
                icon = Icons.Filled.Download,
                iconBg = Brush.linearGradient(listOf(Color(0xFF2E7D6B), Color(0xFF173F36))),
                title = "Downloads",
                subtitle = "${downloaded.size} songs · offline",
                onClick = onDownloads
            )
            LibraryRow(
                icon = Icons.Filled.Storage,
                iconBg = Brush.linearGradient(listOf(Color(0xFF3A4A3F), Color(0xFF1B241E))),
                title = "Cached songs",
                subtitle = "${cached.size} songs · play instantly",
                onClick = onCached
            )
            LibraryRow(
                icon = Icons.Filled.History,
                iconBg = Brush.linearGradient(listOf(Color(0xFF2C362E), Color(0xFF161C17))),
                title = "Listening history",
                subtitle = "${history.size} songs played",
                onClick = onHistory
            )
            Spacer(Modifier.height(12.dp))
        }

        if (playlists.isNotEmpty()) {
            item { SectionHeader("Playlists") }
            items(playlists) { p ->
                Row(
                    Modifier.fillMaxWidth().clickable { onLocalPlaylist(p.id) }
                        .padding(horizontal = 20.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Artwork(p.songs.firstOrNull()?.thumbnail, Modifier.size(56.dp), RoundedCornerShape(10.dp))
                    Spacer(Modifier.width(14.dp))
                    Column(Modifier.weight(1f)) {
                        Text(
                            p.name, style = MaterialTheme.typography.bodyLarge,
                            fontWeight = FontWeight.SemiBold,
                            color = NocturneColors.TextPrimary,
                            maxLines = 1, overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            songCount(p.songs.size),
                            style = MaterialTheme.typography.bodySmall,
                            color = NocturneColors.TextSecondary
                        )
                    }
                }
            }
            item { Spacer(Modifier.height(12.dp)) }
        } else {
            item {
                EmptyState(
                    "No playlists yet",
                    "Create your first playlist and fill it with songs you love.",
                    actionText = "Create playlist",
                    onAction = { showCreate = true }
                )
            }
        }

        if (follows.isNotEmpty()) {
            item { SectionHeader("Artists you follow") }
            item {
                LazyRow(
                    contentPadding = PaddingValues(horizontal = 20.dp),
                    horizontalArrangement = Arrangement.spacedBy(16.dp)
                ) {
                    items(follows) { artist ->
                        CardItem(
                            title = artist.name,
                            subtitle = "Artist",
                            thumbnail = artist.thumbnail,
                            circle = true,
                            onClick = { onArtist(artist) }
                        )
                    }
                }
                Spacer(Modifier.height(20.dp))
            }
        }

        val topSongs = Library.topSongs(10)
        if (topSongs.size >= 3) {
            item {
                ShelfRow(
                    shelf = Shelf("Your top songs", topSongs.map { ShelfItem.SongItem(it) }),
                    hazeState = hazeState,
                    onSong = { song, songs ->
                        PlayerController.playSongs(
                            songs,
                            songs.indexOfFirst { it.key == song.key }.coerceAtLeast(0)
                        )
                    },
                    onAlbum = {}, onArtist = onArtist, onPlaylist = {}
                )
            }
            val topArtists = Library.topArtists(5)
            if (topArtists.isNotEmpty()) {
                item {
                    SectionHeader("Your top artists")
                    Column(Modifier.padding(horizontal = 20.dp)) {
                        topArtists.forEachIndexed { i, (name, count) ->
                            Row(
                                Modifier.fillMaxWidth().padding(vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    "${i + 1}",
                                    style = MaterialTheme.typography.titleMedium,
                                    color = accent,
                                    modifier = Modifier.width(32.dp)
                                )
                                Text(
                                    name,
                                    style = MaterialTheme.typography.bodyLarge,
                                    color = NocturneColors.TextPrimary,
                                    modifier = Modifier.weight(1f),
                                    maxLines = 1, overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    "$count plays",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = NocturneColors.TextSecondary
                                )
                            }
                        }
                    }
                    Spacer(Modifier.height(20.dp))
                }
            }
        }
    }

    if (showCreate) {
        CreatePlaylistDialog(
            onDismiss = { showCreate = false },
            onCreate = { name ->
                val p = Library.createPlaylist(name)
                showCreate = false
                onLocalPlaylist(p.id)
            }
        )
    }
}

@Composable
private fun LibraryRow(
    icon: ImageVector,
    iconBg: Brush,
    title: String,
    subtitle: String,
    onClick: () -> Unit
) {
    Row(
        Modifier.fillMaxWidth().clickable { onClick() }
            .padding(horizontal = 20.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            Modifier.size(56.dp).clip(RoundedCornerShape(10.dp)).background(iconBg),
            contentAlignment = Alignment.Center
        ) {
            Icon(icon, contentDescription = null, tint = Color.White, modifier = Modifier.size(26.dp))
        }
        Spacer(Modifier.width(14.dp))
        Column {
            Text(
                title, style = MaterialTheme.typography.bodyLarge,
                fontWeight = FontWeight.SemiBold, color = NocturneColors.TextPrimary
            )
            Text(
                subtitle, style = MaterialTheme.typography.bodySmall,
                color = NocturneColors.TextSecondary
            )
        }
    }
}
