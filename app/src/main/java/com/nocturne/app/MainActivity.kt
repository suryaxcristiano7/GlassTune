package com.nocturne.app

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Button
import androidx.compose.foundation.border
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.Spring
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.LibraryMusic
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SwipeToDismissBox
import androidx.compose.material3.SwipeToDismissBoxValue
import androidx.compose.material3.rememberSwipeToDismissBoxState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.nocturne.app.data.Library
import com.nocturne.app.player.Downloads
import com.nocturne.app.player.PlayerController
import com.nocturne.app.ui.AmbientGlow
import com.nocturne.app.ui.ArtistScreen
import com.nocturne.app.ui.AlbumScreen
import com.nocturne.app.ui.AudioLabScreen
import com.nocturne.app.ui.HomeScreen
import com.nocturne.app.ui.LibraryScreen
import com.nocturne.app.ui.LocalAccent
import com.nocturne.app.ui.LocalPlaylistScreen
import com.nocturne.app.ui.LyricsScreen
import com.nocturne.app.ui.NocturneColors
import com.nocturne.app.ui.NocturneTheme
import com.nocturne.app.ui.PlaylistScreen
import com.nocturne.app.ui.PlayerScreen
import com.nocturne.app.ui.QueueScreen
import com.nocturne.app.ui.Route
import com.nocturne.app.ui.SearchScreen
import com.nocturne.app.ui.SettingsScreen
import com.nocturne.app.ui.SongListScreen
import com.nocturne.app.ui.Artwork
import com.nocturne.app.ui.glass
import com.nocturne.app.ui.rememberHaze
import dev.chrisbanes.haze.hazeSource

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS)
            != PackageManager.PERMISSION_GRANTED
        ) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1001)
        }
        Downloads.init(this)
        PlayerController.connect(this)
        setContent { NocturneRoot() }
    }
}

@Composable
fun NocturneRoot() {
    var accentName by remember { mutableStateOf(Library.accentName) }
    var fontName by remember { mutableStateOf(Library.fontName) }
    var lyricsFontName by remember { mutableStateOf(Library.lyricsFontName) }
    NocturneTheme(accentName, fontName, lyricsFontName) {
        val hazeState = rememberHaze()
        var stack by remember { mutableStateOf<List<Route>>(listOf(Route.Home)) }
        var showPlayer by remember { mutableStateOf(false) }
        var showQueue by remember { mutableStateOf(false) }
        var showLyrics by remember { mutableStateOf(false) }
        var showEqualizer by remember { mutableStateOf(false) }
        // Only "is something playing" — collecting the full player state here
        // recomposed the whole root (home list, haze, tab bar) on every
        // position tick while a song played. MiniPlayer collects its own.
        val hasCurrent by PlayerController.hasCurrent.collectAsState()
        val context = LocalContext.current

        // Pastebin version check on every launch.
        var updateInfo by remember {
            mutableStateOf<com.nocturne.app.data.UpdateChecker.UpdateInfo?>(null)
        }
        LaunchedEffect(Unit) {
            val current = try {
                context.packageManager
                    .getPackageInfo(context.packageName, 0).versionName ?: ""
            } catch (e: Exception) { "" }
            updateInfo = com.nocturne.app.data.UpdateChecker.check(current)
        }

        fun push(route: Route) { stack = stack + route }
        fun pop() { if (stack.size > 1) stack = stack.dropLast(1) }
        fun goTab(route: Route) { stack = listOf(route) }

        // One back hierarchy for the whole app: overlays first, then the
        // navigation stack, then back to the Home tab — the app only
        // closes from Home with nothing open. (Settings pages register
        // their own handler on top of this one.)
        BackHandler {
            when {
                showEqualizer -> showEqualizer = false
                showLyrics -> showLyrics = false
                showQueue -> showQueue = false
                showPlayer -> showPlayer = false
                stack.size > 1 -> pop()
                stack.first() != Route.Home -> goTab(Route.Home)
                else -> (context as? android.app.Activity)?.finish()
            }
        }

        val bottomPadding = if (hasCurrent) 168.dp else 104.dp

        Box(Modifier.fillMaxSize().background(Color.Black)) {
            AmbientGlow(LocalAccent.current)

            Box(Modifier.fillMaxSize().hazeSource(state = hazeState)) {
                when (val route = stack.last()) {
                    Route.Home -> HomeScreen(
                        hazeState = hazeState,
                        onAlbum = { push(Route.Album(it)) },
                        onArtist = { push(Route.Artist(it)) },
                        onPlaylist = { push(Route.Playlist(it)) },
                        onSettings = { push(Route.Settings) },
                        onLiked = { push(Route.LikedSongs) },
                        bottomPadding = bottomPadding
                    )
                    Route.Search -> SearchScreen(
                        hazeState = hazeState,
                        onAlbum = { push(Route.Album(it)) },
                        onArtist = { push(Route.Artist(it)) },
                        onPlaylist = { push(Route.Playlist(it)) },
                        bottomPadding = bottomPadding
                    )
                    Route.Library -> LibraryScreen(
                        hazeState = hazeState,
                        onLiked = { push(Route.LikedSongs) },
                        onDownloads = { push(Route.DownloadsPage) },
                        onCached = { push(Route.CachedPage) },
                        onHistory = { push(Route.History) },
                        onLocalPlaylist = { push(Route.LocalPlaylist(it)) },
                        onArtist = { push(Route.Artist(it)) },
                        bottomPadding = bottomPadding
                    )
                    Route.Settings -> SettingsScreen(
                        hazeState = hazeState,
                        onBack = { pop() },
                        onAccentChanged = { accentName = it },
                        onFontChanged = { fontName = it },
                        onLyricsFontChanged = { lyricsFontName = it },
                        bottomPadding = bottomPadding
                    )
                    Route.LikedSongs -> {
                        val liked by Library.liked.collectAsState()
                        SongListScreen(
                            title = "Liked Songs",
                            songs = liked,
                            hazeState = hazeState,
                            onBack = { pop() },
                            bottomPadding = bottomPadding,
                            emptyTitle = "Songs you like will live here",
                            emptySubtitle = "Tap the heart on any song to add it."
                        )
                    }
                    Route.DownloadsPage -> {
                        var confirmRemoveDownload by remember {
                            mutableStateOf<com.nocturne.app.data.Song?>(null)
                        }
                        val downloaded by Downloads.downloadedSongs.collectAsState()
                        val states by Downloads.states.collectAsState()
                        val done = downloaded.filter {
                            states[it.key]?.first == Downloads.State.DONE
                        }
                        val pending = downloaded.filter {
                            states[it.key]?.first != Downloads.State.DONE
                        }
                        SongListScreen(
                            title = "Downloads",
                            songs = done + pending,
                            hazeState = hazeState,
                            onBack = { pop() },
                            bottomPadding = bottomPadding,
                            emptyTitle = "No downloads yet",
                            emptySubtitle = "Download songs to listen offline, anywhere.",
                            songTrailing = { song ->
                                val st = states[song.key]
                                when (st?.first) {
                                    Downloads.State.DONE -> IconButton(
                                        onClick = { confirmRemoveDownload = song }
                                    ) {
                                        Icon(
                                            Icons.Filled.Delete,
                                            contentDescription = "Remove download",
                                            tint = NocturneColors.TextSecondary,
                                            modifier = Modifier.size(22.dp)
                                        )
                                    }
                                    Downloads.State.DOWNLOADING, Downloads.State.QUEUED ->
                                        CircularProgressIndicator(
                                            progress = { st.second.coerceIn(0f, 1f) },
                                            color = LocalAccent.current,
                                            strokeWidth = 2.5.dp,
                                            modifier = Modifier.size(22.dp)
                                        )
                                    Downloads.State.FAILED -> Column(
                                        horizontalAlignment = Alignment.End
                                    ) {
                                        Text(
                                            "Retry",
                                            color = LocalAccent.current,
                                            style = MaterialTheme.typography.labelMedium,
                                            modifier = Modifier.clickable {
                                                Downloads.download(context, song)
                                            }.padding(8.dp)
                                        )
                                        Downloads.errorOf(song)?.let { err ->
                                            Text(
                                                err,
                                                color = NocturneColors.TextTertiary,
                                                style = MaterialTheme.typography.labelSmall,
                                                maxLines = 2
                                            )
                                        }
                                    }
                                    else -> {}
                                }
                            }
                        )
                        confirmRemoveDownload?.let { song ->
                            androidx.compose.material3.AlertDialog(
                                onDismissRequest = { confirmRemoveDownload = null },
                                containerColor = Color(0xFF141A16),
                                title = { Text("Remove download?") },
                                text = {
                                    Text(
                                        "\"${song.title}\" will be removed " +
                                            "from downloads."
                                    )
                                },
                                confirmButton = {
                                    TextButton(onClick = {
                                        Downloads.remove(context, song)
                                        confirmRemoveDownload = null
                                    }) {
                                        Text(
                                            "Remove",
                                            color = Color(0xFFE05252)
                                        )
                                    }
                                },
                                dismissButton = {
                                    TextButton(onClick = {
                                        confirmRemoveDownload = null
                                    }) { Text("Cancel") }
                                }
                            )
                        }
                    }
                    Route.CachedPage -> {
                        val cached by Library.cachedSongs.collectAsState()
                        SongListScreen(
                            title = "Cached songs",
                            songs = cached,
                            hazeState = hazeState,
                            onBack = { pop() },
                            bottomPadding = bottomPadding,
                            emptyTitle = "No cached songs yet",
                            emptySubtitle = "Songs you play are cached on your phone " +
                                "and will appear here."
                        )
                    }
                    Route.History -> {
                        val history by Library.history.collectAsState()
                        SongListScreen(
                            title = "Listening history",
                            songs = history.map { it.song },
                            hazeState = hazeState,
                            onBack = { pop() },
                            bottomPadding = bottomPadding,
                            emptyTitle = "Nothing played yet",
                            emptySubtitle = "Your recently played songs will appear here.",
                            onClear = { Library.clearHistory() }
                        )
                    }
                    is Route.Artist -> ArtistScreen(
                        artist = route.artist,
                        hazeState = hazeState,
                        onBack = { pop() },
                        onAlbum = { push(Route.Album(it)) },
                        onArtist = { push(Route.Artist(it)) },
                        onPlaylist = { push(Route.Playlist(it)) },
                        bottomPadding = bottomPadding
                    )
                    is Route.Album -> AlbumScreen(
                        album = route.album,
                        hazeState = hazeState,
                        onBack = { pop() },
                        onArtist = { push(Route.Artist(it)) },
                        bottomPadding = bottomPadding
                    )
                    is Route.Playlist -> PlaylistScreen(
                        playlist = route.playlist,
                        hazeState = hazeState,
                        onBack = { pop() },
                        bottomPadding = bottomPadding
                    )
                    is Route.LocalPlaylist -> LocalPlaylistScreen(
                        playlistId = route.playlistId,
                        hazeState = hazeState,
                        onBack = { pop() },
                        bottomPadding = bottomPadding
                    )
                    is Route.ShelfMore -> HomeScreen(
                        hazeState = hazeState,
                        onAlbum = { push(Route.Album(it)) },
                        onArtist = { push(Route.Artist(it)) },
                        onPlaylist = { push(Route.Playlist(it)) },
                        onSettings = { push(Route.Settings) },
                        onLiked = { push(Route.LikedSongs) },
                        bottomPadding = bottomPadding
                    )
                }
            }

            // Mini player + glass tab bar
            Column(
                Modifier.align(Alignment.BottomCenter)
                    .navigationBarsPadding()
                    .padding(horizontal = 14.dp)
                    .padding(bottom = 12.dp)
            ) {
                AnimatedVisibility(
                    visible = hasCurrent && !showPlayer,
                    enter = slideInVertically(
                        animationSpec = spring(
                            dampingRatio = Spring.DampingRatioNoBouncy,
                            stiffness = Spring.StiffnessMediumLow
                        )
                    ) { it } + fadeIn(),
                    exit = slideOutVertically(
                        animationSpec = spring(
                            dampingRatio = Spring.DampingRatioNoBouncy,
                            stiffness = Spring.StiffnessMedium
                        )
                    ) { it } + fadeOut()
                ) {
                    MiniPlayer(
                        hazeState = hazeState,
                        onOpen = { showPlayer = true }
                    )
                    Spacer(Modifier.height(10.dp))
                }
                GlassTabBar(
                    hazeState = hazeState,
                    current = stack.first(),
                    onTab = { goTab(it) }
                )
            }

            // Full player overlay
            AnimatedVisibility(
                visible = showPlayer,
                enter = slideInVertically(
                    animationSpec = spring(
                        dampingRatio = Spring.DampingRatioLowBouncy,
                        stiffness = Spring.StiffnessMediumLow
                    )
                ) { it } + fadeIn(),
                exit = slideOutVertically(
                    animationSpec = spring(
                        dampingRatio = Spring.DampingRatioNoBouncy,
                        stiffness = Spring.StiffnessMedium
                    )
                ) { it } + fadeOut()
            ) {
                PlayerScreen(
                    hazeState = hazeState,
                    onClose = { showPlayer = false },
                    onOpenQueue = { showQueue = true },
                    onOpenLyrics = { showLyrics = true },
                    onOpenEqualizer = { showEqualizer = true }
                )
            }
            AnimatedVisibility(
                visible = showQueue,
                enter = slideInVertically(
                    animationSpec = spring(
                        dampingRatio = Spring.DampingRatioLowBouncy,
                        stiffness = Spring.StiffnessMediumLow
                    )
                ) { it } + fadeIn(),
                exit = slideOutVertically(
                    animationSpec = spring(
                        dampingRatio = Spring.DampingRatioNoBouncy,
                        stiffness = Spring.StiffnessMedium
                    )
                ) { it } + fadeOut()
            ) {
                Box(Modifier.fillMaxSize().background(Color.Black)) {
                    AmbientGlow(LocalAccent.current)
                    Box(Modifier.fillMaxSize().hazeSource(state = hazeState)) {
                        QueueScreen(
                            hazeState = hazeState,
                            onBack = { showQueue = false },
                            bottomPadding = 40.dp
                        )
                    }
                }
            }
            AnimatedVisibility(
                visible = showLyrics,
                enter = slideInVertically(
                    animationSpec = spring(
                        dampingRatio = Spring.DampingRatioLowBouncy,
                        stiffness = Spring.StiffnessMediumLow
                    )
                ) { it } + fadeIn(),
                exit = slideOutVertically(
                    animationSpec = spring(
                        dampingRatio = Spring.DampingRatioNoBouncy,
                        stiffness = Spring.StiffnessMedium
                    )
                ) { it } + fadeOut()
            ) {
                LyricsScreen(
                    hazeState = hazeState,
                    onBack = { showLyrics = false },
                    bottomPadding = 40.dp
                )
            }
            // Glass update screen (Pastebin version control)
            updateInfo?.let { info ->
                Box(
                    Modifier.fillMaxSize()
                        .background(Color.Black.copy(alpha = 0.72f))
                        .clickable(enabled = false) {},
                    contentAlignment = Alignment.Center
                ) {
                    Column(
                        Modifier.padding(28.dp)
                            .clip(androidx.compose.foundation.shape.RoundedCornerShape(28.dp))
                            .background(Color.White.copy(alpha = 0.08f))
                            .border(
                                1.dp, Color.White.copy(alpha = 0.16f),
                                androidx.compose.foundation.shape.RoundedCornerShape(28.dp)
                            )
                            .padding(24.dp)
                    ) {
                        Text(
                            "Update available",
                            style = MaterialTheme.typography.headlineSmall,
                            color = Color.White
                        )
                        Spacer(Modifier.height(6.dp))
                        Text(
                            "GlassTune ${info.version}",
                            style = MaterialTheme.typography.titleMedium,
                            color = LocalAccent.current
                        )
                        if (info.logs.isNotBlank()) {
                            Spacer(Modifier.height(12.dp))
                            Text(
                                info.logs,
                                style = MaterialTheme.typography.bodyMedium,
                                color = Color.White.copy(alpha = 0.82f)
                            )
                        }
                        Spacer(Modifier.height(22.dp))
                        Row(
                            Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.End,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            if (!info.necessary) {
                                TextButton(onClick = { updateInfo = null }) {
                                    Text(
                                        "Skip",
                                        color = Color.White.copy(alpha = 0.75f)
                                    )
                                }
                                Spacer(Modifier.width(8.dp))
                            }
                            Button(
                                onClick = {
                                    runCatching {
                                        context.startActivity(
                                            android.content.Intent(
                                                android.content.Intent.ACTION_VIEW,
                                                android.net.Uri.parse(
                                                    com.nocturne.app.data
                                                        .UpdateChecker.RELEASES_URL
                                                )
                                            )
                                        )
                                    }
                                },
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = LocalAccent.current
                                )
                            ) { Text("Update", color = Color.Black) }
                        }
                        if (info.necessary) {
                            Spacer(Modifier.height(10.dp))
                            Text(
                                "This update is required to continue using GlassTune.",
                                style = MaterialTheme.typography.bodySmall,
                                color = Color.White.copy(alpha = 0.6f)
                            )
                        }
                    }
                }
            }
            AnimatedVisibility(
                visible = showEqualizer,
                enter = slideInVertically(
                    animationSpec = spring(
                        dampingRatio = Spring.DampingRatioLowBouncy,
                        stiffness = Spring.StiffnessMediumLow
                    )
                ) { it } + fadeIn(),
                exit = slideOutVertically(
                    animationSpec = spring(
                        dampingRatio = Spring.DampingRatioNoBouncy,
                        stiffness = Spring.StiffnessMedium
                    )
                ) { it } + fadeOut()
            ) {
                Box(Modifier.fillMaxSize().background(Color.Black)) {
                    AmbientGlow(LocalAccent.current)
                    Box(Modifier.fillMaxSize().hazeSource(state = hazeState)) {
                        AudioLabScreen(
                            hazeState = hazeState,
                            onBack = { showEqualizer = false },
                            bottomPadding = 40.dp
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun MiniPlayer(
    hazeState: dev.chrisbanes.haze.HazeState,
    onOpen: () -> Unit
) {
    val state by PlayerController.state.collectAsState()
    val song = state.current ?: return
    // Slide the selected-song panel sideways to remove it: playback
    // stops and the queue clears, like Spotify/YouTube Music.
    com.nocturne.app.ui.SwipeRemoveRow(
        onRemove = { PlayerController.stopAndClear() }
    ) {
    Column(
        Modifier.fillMaxWidth()
            .glass(hazeState, RoundedCornerShape(22.dp))
            .clickable { onOpen() }
            .padding(horizontal = 12.dp, vertical = 10.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Artwork(song.thumbnail, Modifier.size(48.dp), RoundedCornerShape(12.dp))
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    song.title,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = Color.White,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    song.artist,
                    style = MaterialTheme.typography.bodySmall,
                    color = NocturneColors.TextSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            IconButton(onClick = { PlayerController.togglePlay() }) {
                if (state.isBuffering) {
                    CircularProgressIndicator(
                        color = Color.White, strokeWidth = 2.5.dp,
                        modifier = Modifier.size(24.dp)
                    )
                } else {
                    Icon(
                        if (state.isPlaying) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                        contentDescription = if (state.isPlaying) "Pause" else "Play",
                        tint = Color.White, modifier = Modifier.size(30.dp)
                    )
                }
            }
            IconButton(onClick = { PlayerController.next() }) {
                Icon(
                    Icons.Filled.SkipNext, contentDescription = "Next",
                    tint = Color.White, modifier = Modifier.size(28.dp)
                )
            }
        }
        if (state.durationMs > 0) {
            Spacer(Modifier.height(8.dp))
            LinearProgressIndicator(
                progress = {
                    (state.positionMs.toFloat() / state.durationMs.toFloat()).coerceIn(0f, 1f)
                },
                color = LocalAccent.current,
                trackColor = Color.White.copy(alpha = 0.15f),
                modifier = Modifier.fillMaxWidth().height(3.dp).clip(RoundedCornerShape(2.dp))
            )
        }
    }
    }
}
@Composable
fun GlassTabBar(
    hazeState: dev.chrisbanes.haze.HazeState,
    current: Route,
    onTab: (Route) -> Unit
) {
    Row(
        Modifier.fillMaxWidth()
            .glass(hazeState, RoundedCornerShape(28.dp))
            .padding(horizontal = 10.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.SpaceEvenly,
        verticalAlignment = Alignment.CenterVertically
    ) {
        TabItem(Icons.Filled.Home, "Home", current == Route.Home) { onTab(Route.Home) }
        TabItem(Icons.Filled.Search, "Search", current == Route.Search) { onTab(Route.Search) }
        TabItem(Icons.Filled.LibraryMusic, "Library", current == Route.Library) {
            onTab(Route.Library)
        }
    }
}

@Composable
fun TabItem(icon: ImageVector, label: String, selected: Boolean, onClick: () -> Unit) {
    Column(
        Modifier.clip(RoundedCornerShape(20.dp))
            .background(
                if (selected) LocalAccent.current.copy(alpha = 0.22f) else Color.Transparent
            )
            .clickable { onClick() }
            .padding(horizontal = 26.dp, vertical = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Icon(
            icon, contentDescription = label,
            tint = if (selected) LocalAccent.current else NocturneColors.TextSecondary,
            modifier = Modifier.size(25.dp)
        )
        Spacer(Modifier.height(2.dp))
        Text(
            label,
            style = MaterialTheme.typography.labelMedium,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            color = if (selected) Color.White else NocturneColors.TextSecondary
        )
    }
}
