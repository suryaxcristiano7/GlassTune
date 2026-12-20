package com.nocturne.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.DragHandle
import androidx.compose.material.icons.filled.SwapVert
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SwipeToDismissBox
import androidx.compose.material3.SwipeToDismissBoxValue
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberSwipeToDismissBoxState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.nocturne.app.data.AlbumItem
import com.nocturne.app.data.AlbumPage
import com.nocturne.app.data.ArtistItem
import com.nocturne.app.data.ArtistPage
import com.nocturne.app.data.InnerTube
import com.nocturne.app.data.Library
import com.nocturne.app.data.PlaylistItem
import com.nocturne.app.data.PlaylistPage
import com.nocturne.app.data.Song
import com.nocturne.app.player.Downloads
import com.nocturne.app.player.PlayerController
import dev.chrisbanes.haze.HazeState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
fun DetailHeader(
    hazeState: HazeState,
    title: String,
    subtitle: String,
    thumbnail: String?,
    onBack: () -> Unit,
    circle: Boolean = false,
    actions: @Composable () -> Unit = {}
) {
    Column(Modifier.fillMaxWidth()) {
        Box(Modifier.fillMaxWidth()) {
            if (!thumbnail.isNullOrEmpty() && !circle) {
                // Metrolist-style: cover art in a smaller rounded box,
                // centred on a soft gradient — never stretched full-bleed
                // behind the title and buttons.
                Box(
                    Modifier.fillMaxWidth().height(288.dp).background(
                        Brush.verticalGradient(
                            listOf(
                                LocalAccent.current.copy(alpha = 0.28f),
                                LocalAccent.current.copy(alpha = 0.08f),
                                Color.Transparent
                            )
                        )
                    ),
                    contentAlignment = Alignment.Center
                ) {
                    Artwork(
                        thumbnail,
                        Modifier.size(216.dp),
                        RoundedCornerShape(18.dp),
                        64.dp
                    )
                }
            } else {
                Box(
                    Modifier.fillMaxWidth().height(if (circle) 240.dp else 200.dp)
                        .background(
                            Brush.verticalGradient(
                                listOf(
                                    LocalAccent.current.copy(alpha = 0.28f),
                                    Color.Transparent
                                )
                            )
                        ),
                    contentAlignment = Alignment.Center
                ) {
                    if (circle && !thumbnail.isNullOrEmpty()) {
                        Artwork(thumbnail, Modifier.size(150.dp), CircleShape, 56.dp)
                    }
                }
            }
            Box(
                Modifier.padding(start = 16.dp, top = 48.dp).size(42.dp)
                    .glass(hazeState, CircleShape)
                    .clickable { onBack() },
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back",
                    tint = Color.White, modifier = Modifier.size(22.dp)
                )
            }
        }
        Column(
            Modifier.fillMaxWidth().padding(horizontal = 20.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text(
                title,
                style = MaterialTheme.typography.displaySmall,
                color = Color.White,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.Center
            )
            if (subtitle.isNotBlank()) {
                Spacer(Modifier.height(4.dp))
                Text(
                    subtitle,
                    style = MaterialTheme.typography.bodyMedium,
                    color = NocturneColors.TextSecondary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    textAlign = TextAlign.Center
                )
            }
            Spacer(Modifier.height(16.dp))
            actions()
        }
    }
}

@Composable
fun PlayShuffleButtons(
    hazeState: HazeState,
    songs: List<Song>,
    extra: @Composable () -> Unit = {}
) {
    // No songs, no play/shuffle — an empty list must not show dead
    // controls. Extra actions (rename/delete a playlist) still show.
    if (songs.isEmpty()) {
        Row(verticalAlignment = Alignment.CenterVertically) { extra() }
        return
    }
    val accent = LocalAccent.current
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(
            Modifier.size(48.dp).clip(CircleShape)
                .background(Brush.linearGradient(listOf(accent, accent.copy(alpha = 0.7f))))
                .border(1.dp, glassBorderBrush(0.45f), CircleShape)
                .clickable(enabled = songs.isNotEmpty()) { PlayerController.playSongs(songs) },
            contentAlignment = Alignment.Center
        ) {
            Icon(
                Icons.Filled.PlayArrow, contentDescription = "Play",
                tint = Color.White, modifier = Modifier.size(26.dp)
            )
        }
        Spacer(Modifier.width(12.dp))
        Box(
            Modifier.size(40.dp).glass(hazeState, CircleShape)
                .clickable(enabled = songs.isNotEmpty()) {
                    PlayerController.playSongs(songs, shuffle = true)
                },
            contentAlignment = Alignment.Center
        ) {
            Icon(
                Icons.Filled.Shuffle, contentDescription = "Shuffle play",
                tint = Color.White, modifier = Modifier.size(22.dp)
            )
        }
        Spacer(Modifier.width(10.dp))
        extra()
    }
}

@Composable
fun ArtistScreen(
    artist: ArtistItem,
    hazeState: HazeState,
    onBack: () -> Unit,
    onAlbum: (AlbumItem) -> Unit,
    onArtist: (ArtistItem) -> Unit,
    onPlaylist: (PlaylistItem) -> Unit,
    bottomPadding: Dp
) {
    var page by remember { mutableStateOf<ArtistPage?>(null) }
    var loading by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf<String?>(null) }
    var reloadKey by remember { mutableStateOf(0) }
    val follows by Library.follows.collectAsState()
    val following = follows.any { it.browseId == artist.browseId }

    LaunchedEffect(artist.browseId, reloadKey) {
        loading = true; error = null
        try {
            page = withContext(Dispatchers.IO) { InnerTube.artist(artist.browseId) }
        } catch (e: Exception) {
            error = "Couldn't load this artist."
        }
        loading = false
    }

    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = bottomPadding)) {
        item {
            DetailHeader(
                hazeState = hazeState,
                title = page?.name ?: artist.name,
                subtitle = page?.subscribers ?: "Artist",
                thumbnail = page?.thumbnail ?: artist.thumbnail,
                onBack = onBack,
                circle = true
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    PlayShuffleButtons(hazeState, page?.topSongs ?: emptyList())
                    Spacer(Modifier.width(14.dp))
                    Box(
                        Modifier.clip(RoundedCornerShape(50))
                            .background(
                                if (following) LocalAccent.current
                                else Color.White.copy(alpha = 0.1f)
                            )
                            .border(1.dp, glassBorderBrush(0.35f), RoundedCornerShape(50))
                            .clickable {
                                Library.toggleFollow(
                                    ArtistItem(
                                        artist.browseId,
                                        page?.name ?: artist.name,
                                        page?.thumbnail ?: artist.thumbnail,
                                        page?.subscribers
                                    )
                                )
                            }
                            .padding(horizontal = 20.dp, vertical = 10.dp)
                    ) {
                        Text(
                            if (following) "Following" else "Follow",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = Color.White
                        )
                    }
                }
            }
            Spacer(Modifier.height(10.dp))
        }
        when {
            loading -> item { LoadingShimmer(rows = 6) }
            error != null -> item { ErrorState(error!!) { reloadKey++ } }
            page != null -> {
                val p = page!!
                if (p.topSongs.isNotEmpty()) {
                    item { SectionHeader("Popular") }
                    itemsIndexed(p.topSongs.take(10)) { i, song ->
                        SongRow(song, index = i, onClick = {
                            PlayerController.playSongs(p.topSongs, i)
                        })
                    }
                    item { Spacer(Modifier.height(14.dp)) }
                }
                items(p.shelves.filter { !it.title.contains("song", true) }) { shelf ->
                    ShelfRow(
                        shelf = shelf, hazeState = hazeState,
                        onSong = { song, songs ->
                            PlayerController.playSongs(
                                songs, songs.indexOfFirst { it.key == song.key }.coerceAtLeast(0)
                            )
                        },
                        onAlbum = onAlbum, onArtist = onArtist, onPlaylist = onPlaylist
                    )
                }
                if (!p.description.isNullOrBlank()) {
                    item {
                        SectionHeader("About")
                        Text(
                            p.description,
                            style = MaterialTheme.typography.bodyMedium,
                            color = NocturneColors.TextSecondary,
                            modifier = Modifier.padding(horizontal = 20.dp)
                        )
                        Spacer(Modifier.height(24.dp))
                    }
                }
            }
        }
    }
}

@Composable
fun AlbumScreen(
    album: AlbumItem,
    hazeState: HazeState,
    onBack: () -> Unit,
    onArtist: (ArtistItem) -> Unit,
    bottomPadding: Dp
) {
    var page by remember { mutableStateOf<AlbumPage?>(null) }
    var loading by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf<String?>(null) }
    var reloadKey by remember { mutableStateOf(0) }
    val context = LocalContext.current

    LaunchedEffect(album.browseId, reloadKey) {
        loading = true; error = null
        try {
            page = withContext(Dispatchers.IO) { InnerTube.album(album.browseId) }
        } catch (e: Exception) {
            error = "Couldn't load this album."
        }
        loading = false
    }

    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = bottomPadding)) {
        item {
            val p = page
            DetailHeader(
                hazeState = hazeState,
                title = p?.title ?: album.title,
                subtitle = listOfNotNull(
                    if (album.isSingle) "Single" else "Album",
                    p?.year ?: album.year,
                    (p?.artist ?: album.artist).ifEmpty { null }
                ).joinToString(" · "),
                thumbnail = p?.thumbnail ?: album.thumbnail,
                onBack = onBack
            ) {
                PlayShuffleButtons(hazeState, p?.songs ?: emptyList()) {
                    if (p != null && p.songs.isNotEmpty()) {
                        Box(
                            Modifier.size(40.dp).glass(hazeState, CircleShape)
                                .clickable { Downloads.downloadAll(context, p.songs) },
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                Icons.Filled.Download, contentDescription = "Download album",
                                tint = Color.White, modifier = Modifier.size(22.dp)
                            )
                        }
                    }
                }
            }
            if (p?.artistId != null) {
                Row(
                    Modifier.fillMaxWidth().clickable {
                        onArtist(ArtistItem(p.artistId, p.artist, null))
                    }.padding(horizontal = 20.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        p.artist,
                        style = MaterialTheme.typography.titleMedium,
                        color = LocalAccent.current
                    )
                }
            }
            Spacer(Modifier.height(6.dp))
        }
        when {
            loading -> item { LoadingShimmer(rows = 6) }
            error != null -> item { ErrorState(error!!) { reloadKey++ } }
            page != null -> {
                val songs = page!!.songs
                if (songs.isEmpty()) {
                    item { EmptyState("No tracks", "This album has no playable tracks.") }
                } else {
                    itemsIndexed(songs) { i, song ->
                        SongRow(song, index = i, showArtwork = false, onClick = {
                            PlayerController.playSongs(songs, i)
                        })
                    }
                }
            }
        }
    }
}

@Composable
fun PlaylistScreen(
    playlist: PlaylistItem,
    hazeState: HazeState,
    onBack: () -> Unit,
    bottomPadding: Dp
) {
    var page by remember { mutableStateOf<PlaylistPage?>(null) }
    var loading by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf<String?>(null) }
    var reloadKey by remember { mutableStateOf(0) }
    val context = LocalContext.current

    LaunchedEffect(playlist.browseId, reloadKey) {
        loading = true; error = null
        try {
            page = withContext(Dispatchers.IO) { InnerTube.playlist(playlist.browseId) }
        } catch (e: Exception) {
            error = "Couldn't load this playlist."
        }
        loading = false
    }

    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = bottomPadding)) {
        item {
            val p = page
            DetailHeader(
                hazeState = hazeState,
                title = p?.title ?: playlist.title,
                subtitle = listOfNotNull(
                    p?.author ?: playlist.author,
                    p?.songs?.size?.let { songCount(it) }
                ).joinToString(" · "),
                thumbnail = p?.thumbnail ?: playlist.thumbnail,
                onBack = onBack
            ) {
                PlayShuffleButtons(hazeState, p?.songs ?: emptyList()) {
                    if (p != null && p.songs.isNotEmpty()) {
                        Box(
                            Modifier.size(40.dp).glass(hazeState, CircleShape)
                                .clickable { Downloads.downloadAll(context, p.songs) },
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                Icons.Filled.Download, contentDescription = "Download playlist",
                                tint = Color.White, modifier = Modifier.size(22.dp)
                            )
                        }
                    }
                }
            }
            if (!p?.description.isNullOrBlank()) {
                Text(
                    p!!.description!!,
                    style = MaterialTheme.typography.bodyMedium,
                    color = NocturneColors.TextSecondary,
                    modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp),
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Spacer(Modifier.height(6.dp))
        }
        when {
            loading -> item { LoadingShimmer(rows = 8) }
            error != null -> item { ErrorState(error!!) { reloadKey++ } }
            page != null -> {
                val songs = page!!.songs
                if (songs.isEmpty()) {
                    item { EmptyState("No tracks", "This playlist has no playable tracks.") }
                } else {
                    itemsIndexed(songs) { i, song ->
                        SongRow(song, onClick = { PlayerController.playSongs(songs, i) })
                    }
                }
            }
        }
    }
}

@Composable
fun LocalPlaylistScreen(
    playlistId: String,
    hazeState: HazeState,
    onBack: () -> Unit,
    bottomPadding: Dp
) {
    val playlists by Library.playlists.collectAsState()
    val playlist = playlists.firstOrNull { it.id == playlistId }
    var showRename by remember { mutableStateOf(false) }
    var showMenu by remember { mutableStateOf(false) }
    var reorderMode by remember { mutableStateOf(false) }
    var pendingRemove by remember { mutableStateOf<Song?>(null) }
    var confirmDeletePlaylist by remember { mutableStateOf(false) }
    val context = LocalContext.current

    if (playlist == null) {
        Column(Modifier.fillMaxSize()) {
            DetailHeader(hazeState, "Playlist", "", null, onBack)
            EmptyState("Playlist not found", "It may have been deleted.")
        }
        return
    }

    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = bottomPadding)) {
        item {
            DetailHeader(
                hazeState = hazeState,
                title = playlist.name,
                subtitle = songCount(playlist.songs.size),
                thumbnail = playlist.songs.firstOrNull()?.thumbnail,
                onBack = onBack
            ) {
                PlayShuffleButtons(hazeState, playlist.songs) {
                    if (playlist.songs.isNotEmpty()) {
                        Box(
                            Modifier.size(40.dp).glass(hazeState, CircleShape)
                                .clickable { Downloads.downloadAll(context, playlist.songs) },
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                Icons.Filled.Download, contentDescription = "Download playlist",
                                tint = Color.White, modifier = Modifier.size(22.dp)
                            )
                        }
                        Spacer(Modifier.width(10.dp))
                    }
                    Box {
                        Box(
                            Modifier.size(40.dp).glass(hazeState, CircleShape)
                                .clickable { showMenu = true },
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                Icons.Filled.MoreVert, contentDescription = "Playlist options",
                                tint = Color.White, modifier = Modifier.size(22.dp)
                            )
                        }
                        DropdownMenu(
                            expanded = showMenu,
                            onDismissRequest = { showMenu = false },
                            containerColor = Color(0xFF1A211C)
                        ) {
                            if (playlist.songs.size > 1) {
                                DropdownMenuItem(
                                    text = {
                                        Text(
                                            if (reorderMode) "Done reordering"
                                            else "Reorder songs",
                                            color = NocturneColors.TextPrimary
                                        )
                                    },
                                    leadingIcon = {
                                        Icon(
                                            Icons.Filled.SwapVert, contentDescription = null,
                                            tint = NocturneColors.TextPrimary
                                        )
                                    },
                                    onClick = {
                                        showMenu = false
                                        reorderMode = !reorderMode
                                    }
                                )
                            }
                            DropdownMenuItem(
                                text = { Text("Rename", color = NocturneColors.TextPrimary) },
                                leadingIcon = {
                                    Icon(Icons.Filled.Edit, contentDescription = null, tint = NocturneColors.TextPrimary)
                                },
                                onClick = { showMenu = false; showRename = true }
                            )
                            DropdownMenuItem(
                                text = { Text("Delete playlist", color = Color(0xFFFF6B6B)) },
                                leadingIcon = {
                                    Icon(Icons.Filled.Delete, contentDescription = null, tint = Color(0xFFFF6B6B))
                                },
                                onClick = {
                                    showMenu = false
                                    confirmDeletePlaylist = true
                                }
                            )
                        }
                    }
                }
                if (reorderMode) {
                    Spacer(Modifier.height(12.dp))
                    Row(
                        Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            "Drag the handle to change positions",
                            style = MaterialTheme.typography.bodySmall,
                            color = NocturneColors.TextSecondary
                        )
                        Text(
                            "Done",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = LocalAccent.current,
                            modifier = Modifier.clickable { reorderMode = false }
                                .padding(8.dp)
                        )
                    }
                }
            }
            Spacer(Modifier.height(10.dp))
        }
        if (playlist.songs.isEmpty()) {
            item {
                EmptyState(
                    "Nothing here yet",
                    "Find songs you love and add them with the ⋯ menu."
                )
            }
        } else {
            itemsIndexed(playlist.songs, key = { _, s -> s.key }) { i, song ->
                if (reorderMode) {
                    val indexNow by rememberUpdatedState(i)
                    val lastIndex by rememberUpdatedState(playlist.songs.lastIndex)
                    val rowPx = with(LocalDensity.current) { 68.dp.toPx() }
                    SongRow(song, onClick = {}) {
                        Box(
                            Modifier.size(44.dp).pointerInput(song.key) {
                                var acc = 0f
                                detectDragGestures(
                                    onDragEnd = { acc = 0f },
                                    onDragCancel = { acc = 0f }
                                ) { change, drag ->
                                    change.consume()
                                    acc += drag.y
                                    while (acc > rowPx && indexNow < lastIndex) {
                                        Library.reorderPlaylist(
                                            playlistId, indexNow, indexNow + 1
                                        )
                                        acc -= rowPx
                                    }
                                    while (acc < -rowPx && indexNow > 0) {
                                        Library.reorderPlaylist(
                                            playlistId, indexNow, indexNow - 1
                                        )
                                        acc += rowPx
                                    }
                                }
                            },
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                Icons.Filled.DragHandle,
                                contentDescription = "Drag to reorder",
                                tint = NocturneColors.TextSecondary,
                                modifier = Modifier.size(24.dp)
                            )
                        }
                    }
                } else {
                    SwipeRemoveRow(onRemove = { pendingRemove = song }) {
                        SongRow(
                            song,
                            onClick = { PlayerController.playSongs(playlist.songs, i) }
                        ) {
                            IconButton(onClick = { pendingRemove = song }) {
                                Icon(
                                    Icons.Filled.Delete, contentDescription = "Remove",
                                    tint = NocturneColors.TextSecondary,
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    if (pendingRemove != null) {
        val song = pendingRemove!!
        AlertDialog(
            onDismissRequest = { pendingRemove = null },
            containerColor = Color(0xFF141A16),
            title = { Text("Remove song?", color = NocturneColors.TextPrimary) },
            text = {
                Text(
                    "\"${song.title}\" will be removed from ${playlist.name}.",
                    color = NocturneColors.TextSecondary
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    Library.removeFromPlaylist(playlistId, song.key)
                    pendingRemove = null
                }) { Text("Remove", color = Color(0xFFFF6B6B)) }
            },
            dismissButton = {
                TextButton(onClick = { pendingRemove = null }) {
                    Text("Cancel", color = NocturneColors.TextSecondary)
                }
            }
        )
    }
    if (confirmDeletePlaylist) {
        AlertDialog(
            onDismissRequest = { confirmDeletePlaylist = false },
            containerColor = Color(0xFF141A16),
            title = { Text("Delete playlist?", color = NocturneColors.TextPrimary) },
            text = {
                Text(
                    "\"${playlist.name}\" and its ${playlist.songs.size} songs " +
                        "will be deleted. The songs themselves stay in GlassTune.",
                    color = NocturneColors.TextSecondary
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    confirmDeletePlaylist = false
                    Library.deletePlaylist(playlistId)
                    onBack()
                }) { Text("Delete", color = Color(0xFFFF6B6B)) }
            },
            dismissButton = {
                TextButton(onClick = { confirmDeletePlaylist = false }) {
                    Text("Cancel", color = NocturneColors.TextSecondary)
                }
            }
        )
    }
    if (showRename) {
        CreatePlaylistDialog(
            onDismiss = { showRename = false },
            onCreate = { name ->
                Library.renamePlaylist(playlistId, name)
                showRename = false
            },
            initialName = playlist.name,
            title = "Rename playlist"
        )
    }
}

@Composable
fun SongListScreen(
    title: String,
    songs: List<Song>,
    hazeState: HazeState,
    onBack: () -> Unit,
    bottomPadding: Dp,
    emptyTitle: String,
    emptySubtitle: String,
    headerIcon: @Composable () -> Unit = {},
    onClear: (() -> Unit)? = null,
    songTrailing: @Composable ((Song) -> Unit)? = null
) {
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = bottomPadding)) {
        item {
            DetailHeader(
                hazeState = hazeState,
                title = title,
                subtitle = songCount(songs.size),
                thumbnail = songs.firstOrNull()?.thumbnail,
                onBack = onBack
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    PlayShuffleButtons(hazeState, songs)
                    Spacer(Modifier.width(12.dp))
                    headerIcon()
                    if (onClear != null && songs.isNotEmpty()) {
                        Spacer(Modifier.width(10.dp))
                        Box(
                            Modifier.clip(RoundedCornerShape(50))
                                .background(Color.White.copy(alpha = 0.1f))
                                .border(1.dp, glassBorderBrush(0.3f), RoundedCornerShape(50))
                                .clickable { onClear() }
                                .padding(horizontal = 16.dp, vertical = 9.dp)
                        ) {
                            Text(
                                "Clear",
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = Color.White
                            )
                        }
                    }
                }
            }
            Spacer(Modifier.height(10.dp))
        }
        if (songs.isEmpty()) {
            item { EmptyState(emptyTitle, emptySubtitle) }
        } else {
            itemsIndexed(songs, key = { _, s -> s.key }) { i, song ->
                SongRow(
                    song,
                    onClick = { PlayerController.playSongs(songs, i) },
                    trailing = songTrailing?.let { { it(song) } }
                )
            }
        }
    }
}
