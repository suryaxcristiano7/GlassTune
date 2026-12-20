package com.nocturne.app.ui

import android.content.Intent
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.PlaylistAdd
import androidx.compose.material.icons.filled.QueueMusic
import androidx.compose.material.icons.filled.Radio
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.nocturne.app.data.AlbumItem
import com.nocturne.app.data.ArtistItem
import com.nocturne.app.data.Library
import com.nocturne.app.data.PlaylistItem
import com.nocturne.app.data.Shelf
import com.nocturne.app.data.ShelfItem
import com.nocturne.app.data.Song
import com.nocturne.app.data.Source
import com.nocturne.app.data.formatDuration
import com.nocturne.app.player.Downloads
import com.nocturne.app.player.PlayerController
import dev.chrisbanes.haze.HazeState
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Slide-to-remove row whose background is fully transparent, so it
 * always matches the page behind it (no ash/black band). While swiping,
 * only the revealed strip turns red with a delete icon on the side the
 * user swiped from. Past the threshold [onRemove] fires and the row
 * slides back (the caller decides: confirm popup or instant removal).
 */
@Composable
fun SwipeRemoveRow(
    onRemove: () -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit
) {
    var offsetX by remember { mutableFloatStateOf(0f) }
    val scope = rememberCoroutineScope()
    val threshold = with(LocalDensity.current) { 96.dp.toPx() }
    Box(modifier.fillMaxWidth()) {
        if (offsetX != 0f) {
            val widthDp = with(LocalDensity.current) { abs(offsetX).toDp() }
            // matchParentSize: the strip takes the row's height, never
            // the full available height (that was the giant red glitch).
            Box(Modifier.matchParentSize()) {
            Box(
                Modifier.fillMaxHeight()
                    .width(widthDp)
                    .align(if (offsetX > 0) Alignment.CenterStart else Alignment.CenterEnd)
                    .background(Color(0xFF8E2323)),
                contentAlignment = Alignment.Center
            ) {
                if (widthDp > 44.dp) {
                    Icon(
                        Icons.Filled.Delete, contentDescription = "Remove",
                        tint = Color.White, modifier = Modifier.size(24.dp)
                    )
                }
            }
            }
        }
        Box(
            Modifier.fillMaxWidth()
                .offset { IntOffset(offsetX.roundToInt(), 0) }
                .pointerInput(Unit) {
                    detectHorizontalDragGestures(
                        onDragEnd = {
                            if (abs(offsetX) > threshold) onRemove()
                            scope.launch {
                                androidx.compose.animation.core.animate(
                                    offsetX, 0f
                                ) { value, _ -> offsetX = value }
                            }
                        },
                        onDragCancel = {
                            scope.launch {
                                androidx.compose.animation.core.animate(
                                    offsetX, 0f
                                ) { value, _ -> offsetX = value }
                            }
                        }
                    ) { change, dragAmount ->
                        change.consume()
                        offsetX = (offsetX + dragAmount)
                            .coerceIn(-threshold * 1.6f, threshold * 1.6f)
                    }
                }
        ) {
            content()
        }
    }
}


@Composable
fun SongRow(
    song: Song,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    showArtwork: Boolean = true,
    index: Int? = null,
    trailing: @Composable (() -> Unit)? = null
) {
    // Narrow flow: collecting full player state recomposed every visible
    // song row on every position tick while a song played.
    val currentKey by PlayerController.currentKey.collectAsState()
    val isCurrent = currentKey == song.key
    val downloadStates by Downloads.states.collectAsState()
    val dlState = downloadStates[song.key]?.first
    var showMenu by remember { mutableStateOf(false) }

    Row(
        modifier
            .fillMaxWidth()
            .clickable { onClick() }
            .padding(horizontal = 20.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (index != null) {
            Text(
                "${index + 1}",
                style = MaterialTheme.typography.bodyMedium,
                color = if (isCurrent) LocalAccent.current else NocturneColors.TextTertiary,
                modifier = Modifier.width(28.dp)
            )
        }
        if (showArtwork) {
            Artwork(song.thumbnail, Modifier.size(52.dp))
            Spacer(Modifier.width(14.dp))
        }
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (dlState == Downloads.State.DONE) {
                    Icon(
                        Icons.Filled.CheckCircle, contentDescription = "Downloaded",
                        tint = LocalAccent.current, modifier = Modifier.size(15.dp)
                    )
                    Spacer(Modifier.width(5.dp))
                }
                Text(
                    song.title,
                    style = MaterialTheme.typography.bodyLarge,
                    fontWeight = if (isCurrent) FontWeight.SemiBold else FontWeight.Normal,
                    color = if (isCurrent) LocalAccent.current
                        else NocturneColors.TextPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Spacer(Modifier.height(2.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    buildString {
                        append(song.artist)
                        if (song.source == Source.SOUNDCLOUD) append("  ·  SoundCloud")
                        if (song.durationSec > 0) append("  ·  " + formatDuration(song.durationSec))
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = NocturneColors.TextSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
        if (trailing != null) {
            trailing()
        } else {
            IconButton(onClick = { showMenu = true }) {
                Icon(
                    Icons.Filled.MoreVert, contentDescription = "More",
                    tint = NocturneColors.TextSecondary
                )
            }
        }
    }
    if (showMenu) {
        SongActionsSheet(song = song, onDismiss = { showMenu = false })
    }
}

@Composable
fun CardItem(
    title: String,
    subtitle: String,
    thumbnail: String?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    circle: Boolean = false
) {
    Column(
        modifier
            .width(148.dp)
            .clickable { onClick() }
    ) {
        Artwork(
            thumbnail,
            Modifier.size(148.dp),
            shape = if (circle) CircleShape else RoundedCornerShape(16.dp),
            iconSize = 40.dp
        )
        Spacer(Modifier.height(10.dp))
        Text(
            title,
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.SemiBold,
            color = NocturneColors.TextPrimary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        Spacer(Modifier.height(2.dp))
        Text(
            subtitle,
            style = MaterialTheme.typography.bodySmall,
            color = NocturneColors.TextSecondary,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
fun ShelfRow(
    shelf: Shelf,
    hazeState: HazeState?,
    onSong: (Song, List<Song>) -> Unit,
    onAlbum: (AlbumItem) -> Unit,
    onArtist: (ArtistItem) -> Unit,
    onPlaylist: (PlaylistItem) -> Unit
) {
    if (shelf.items.isEmpty()) return
    if (shelf.title.isNotBlank()) SectionHeader(shelf.title)
    val songsInShelf = shelf.items.filterIsInstance<ShelfItem.SongItem>().map { it.song }
    LazyRow(
        contentPadding = PaddingValues(horizontal = 20.dp),
        horizontalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        items(shelf.items) { item ->
            when (item) {
                is ShelfItem.SongItem -> CardItem(
                    title = item.song.title,
                    subtitle = item.song.artist,
                    thumbnail = item.song.thumbnail,
                    onClick = { onSong(item.song, songsInShelf) }
                )
                is ShelfItem.AlbumShelfItem -> CardItem(
                    title = item.album.title,
                    subtitle = listOfNotNull(
                        if (item.album.isSingle) "Single" else "Album",
                        item.album.year, item.album.artist.ifEmpty { null }
                    ).joinToString(" · "),
                    thumbnail = item.album.thumbnail,
                    onClick = { onAlbum(item.album) }
                )
                is ShelfItem.ArtistShelfItem -> CardItem(
                    title = item.artist.name,
                    subtitle = "Artist",
                    thumbnail = item.artist.thumbnail,
                    circle = true,
                    onClick = { onArtist(item.artist) }
                )
                is ShelfItem.PlaylistShelfItem -> CardItem(
                    title = item.playlist.title,
                    subtitle = item.playlist.author ?: "Playlist",
                    thumbnail = item.playlist.thumbnail,
                    onClick = { onPlaylist(item.playlist) }
                )
            }
        }
    }
    Spacer(Modifier.height(20.dp))
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SongActionsSheet(song: Song, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val liked by Library.liked.collectAsState()
    val isLiked = liked.any { it.key == song.key }
    val downloadStates by Downloads.states.collectAsState()
    val dlState = downloadStates[song.key]?.first
    var showAddToPlaylist by remember { mutableStateOf(false) }
    var confirmRemoveDownload by remember { mutableStateOf(false) }
    if (confirmRemoveDownload) {
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { confirmRemoveDownload = false },
            containerColor = Color(0xFF141A16),
            title = { Text("Remove download?") },
            text = {
                Text("\"${song.title}\" will be removed from downloads.")
            },
            confirmButton = {
                androidx.compose.material3.TextButton(onClick = {
                    Downloads.remove(context, song)
                    confirmRemoveDownload = false
                    onDismiss()
                }) { Text("Remove", color = Color(0xFFE05252)) }
            },
            dismissButton = {
                androidx.compose.material3.TextButton(
                    onClick = { confirmRemoveDownload = false }
                ) { Text("Cancel") }
            }
        )
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = Color(0xFF131916),
        contentColor = NocturneColors.TextPrimary
    ) {
        Column(Modifier.padding(horizontal = 8.dp, vertical = 8.dp)) {
            Row(
                Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Artwork(song.thumbnail, Modifier.size(52.dp))
                Spacer(Modifier.width(14.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        song.title, style = MaterialTheme.typography.titleMedium,
                        maxLines = 1, overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        song.artist, style = MaterialTheme.typography.bodySmall,
                        color = NocturneColors.TextSecondary,
                        maxLines = 1, overflow = TextOverflow.Ellipsis
                    )
                }
            }
            ActionRow(Icons.Filled.PlayArrow, "Play") {
                PlayerController.playSong(song); onDismiss()
            }
            ActionRow(Icons.Filled.SkipNext, "Play next") {
                PlayerController.playNext(song); onDismiss()
            }
            ActionRow(Icons.Filled.QueueMusic, "Add to queue") {
                PlayerController.addToQueue(song); onDismiss()
            }
            ActionRow(
                if (isLiked) Icons.Filled.Favorite else Icons.Filled.FavoriteBorder,
                if (isLiked) "Remove from Liked Songs" else "Add to Liked Songs"
            ) {
                Library.toggleLike(song); onDismiss()
            }
            ActionRow(Icons.Filled.PlaylistAdd, "Add to playlist") {
                showAddToPlaylist = true
            }
            if (dlState == Downloads.State.DONE) {
                ActionRow(Icons.Filled.CheckCircle, "Downloaded — remove") {
                    confirmRemoveDownload = true
                }
            } else {
                ActionRow(Icons.Filled.Download, "Download") {
                    Downloads.download(context, song); onDismiss()
                }
            }
            if (song.source == Source.YOUTUBE) {
                ActionRow(Icons.Filled.Radio, "Start radio") {
                    PlayerController.startRadio(song); onDismiss()
                }
            }
            ActionRow(Icons.Filled.Share, "Share") {
                val link = when (song.source) {
                    Source.YOUTUBE -> "https://music.youtube.com/watch?v=${song.id}"
                    Source.SOUNDCLOUD -> song.id
                }
                val intent = Intent(Intent.ACTION_SEND).apply {
                    type = "text/plain"
                    putExtra(Intent.EXTRA_TEXT, "${song.title} — ${song.artist}\n$link")
                }
                context.startActivity(Intent.createChooser(intent, "Share track"))
                onDismiss()
            }
            Spacer(Modifier.height(24.dp))
        }
    }
    if (showAddToPlaylist) {
        AddToPlaylistDialog(song = song, onDismiss = { showAddToPlaylist = false; onDismiss() })
    }
}

@Composable
fun ActionRow(icon: ImageVector, label: String, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable { onClick() }
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(icon, contentDescription = null, tint = NocturneColors.TextPrimary, modifier = Modifier.size(24.dp))
        Spacer(Modifier.width(18.dp))
        Text(label, style = MaterialTheme.typography.bodyLarge, color = NocturneColors.TextPrimary)
    }
}

@Composable
fun AddToPlaylistDialog(song: Song, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val playlists by Library.playlists.collectAsState()
    var showCreate by remember { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = Color(0xFF151B17),
        title = { Text("Add to playlist", color = NocturneColors.TextPrimary) },
        text = {
            Column {
                Row(
                    Modifier.fillMaxWidth().clickable { showCreate = true }
                        .padding(vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(
                        Modifier.size(48.dp).clip(RoundedCornerShape(10.dp))
                            .background(glassFillBrush())
                            .border(1.dp, glassBorderBrush(0.3f), RoundedCornerShape(10.dp)),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(Icons.Filled.Add, contentDescription = null, tint = LocalAccent.current)
                    }
                    Spacer(Modifier.width(14.dp))
                    Text("New playlist", color = NocturneColors.TextPrimary)
                }
                playlists.forEach { p ->
                    Row(
                        Modifier.fillMaxWidth().clickable {
                            val added = Library.addToPlaylist(p.id, song)
                            Toast.makeText(
                                context,
                                if (added) "Added to ${p.name}" else "Already in ${p.name}",
                                Toast.LENGTH_SHORT
                            ).show()
                            onDismiss()
                        }.padding(vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Artwork(p.songs.firstOrNull()?.thumbnail, Modifier.size(48.dp), RoundedCornerShape(10.dp))
                        Spacer(Modifier.width(14.dp))
                        Column(Modifier.weight(1f)) {
                            Text(p.name, color = NocturneColors.TextPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(
                                songCount(p.songs.size),
                                style = MaterialTheme.typography.bodySmall,
                                color = NocturneColors.TextSecondary
                            )
                        }
                        if (p.songs.any { it.key == song.key }) {
                            Icon(
                                Icons.Filled.CheckCircle, contentDescription = "Already added",
                                tint = LocalAccent.current, modifier = Modifier.size(22.dp)
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {},
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel", color = LocalAccent.current) }
        }
    )
    if (showCreate) {
        CreatePlaylistDialog(
            onDismiss = { showCreate = false },
            onCreate = { name ->
                val p = Library.createPlaylist(name)
                Library.addToPlaylist(p.id, song)
                Toast.makeText(context, "Added to ${p.name}", Toast.LENGTH_SHORT).show()
                showCreate = false
                onDismiss()
            }
        )
    }
}

@Composable
fun CreatePlaylistDialog(
    onDismiss: () -> Unit,
    onCreate: (String) -> Unit,
    initialName: String = "",
    title: String = "New playlist"
) {
    var name by remember { mutableStateOf(initialName) }
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = Color(0xFF151B17),
        title = { Text(title, color = NocturneColors.TextPrimary) },
        text = {
            OutlinedTextField(
                value = name,
                onValueChange = { name = it },
                placeholder = { Text("Playlist name", color = NocturneColors.TextTertiary) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
        },
        confirmButton = {
            TextButton(
                onClick = { if (name.isNotBlank()) onCreate(name.trim()) },
                enabled = name.isNotBlank()
            ) { Text("Create", color = LocalAccent.current) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel", color = NocturneColors.TextSecondary) }
        }
    )
}


/** "1 song" / "2 songs" — never "1 songs". */
fun songCount(count: Int): String =
    if (count == 1) "1 song" else "$count songs"
