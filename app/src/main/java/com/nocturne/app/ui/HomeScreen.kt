package com.nocturne.app.ui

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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.nocturne.app.data.AlbumItem
import com.nocturne.app.data.ArtistItem
import com.nocturne.app.data.InnerTube
import com.nocturne.app.data.Library
import com.nocturne.app.data.PlaylistItem
import com.nocturne.app.data.Shelf
import com.nocturne.app.data.ShelfItem
import com.nocturne.app.data.Song
import com.nocturne.app.player.PlayerController
import dev.chrisbanes.haze.HazeState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Calendar

private object HomeCache {
    var shelves: List<Shelf>? = null
    var charts: List<Shelf>? = null
    var newReleases: List<Shelf>? = null
    var moods: List<Shelf>? = null
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(
    hazeState: HazeState,
    onAlbum: (AlbumItem) -> Unit,
    onArtist: (ArtistItem) -> Unit,
    onPlaylist: (PlaylistItem) -> Unit,
    onSettings: () -> Unit,
    onLiked: () -> Unit,
    bottomPadding: androidx.compose.ui.unit.Dp
) {
    var tab by remember { mutableStateOf("All") }
    var shelves by remember { mutableStateOf(HomeCache.shelves) }
    var loading by remember { mutableStateOf(shelves == null) }
    var refreshing by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var reloadKey by remember { mutableStateOf(0) }

    val history by Library.history.collectAsState()
    val liked by Library.liked.collectAsState()
    var personalShelves by remember { mutableStateOf<List<Shelf>>(emptyList()) }

    // Infinite feed: discovery shelves appended as the user scrolls, so the
    // feed never stops. Reset (with a fresh shuffle) on tab change/refresh.
    var extraShelves by remember { mutableStateOf<List<Shelf>>(emptyList()) }
    var feedPage by remember { mutableStateOf(0) }
    var feedSeed by remember { mutableStateOf(System.currentTimeMillis()) }
    var loadingMore by remember { mutableStateOf(false) }
    val listState = rememberLazyListState()
    val scope = rememberCoroutineScope()

    fun resetFeed() {
        extraShelves = emptyList()
        feedPage = 0
        feedSeed = System.currentTimeMillis()
        loadingMore = false
    }

    fun loadMore() {
        if (loadingMore || loading || shelves.isNullOrEmpty()) return
        loadingMore = true
        val page = feedPage
        val seed = feedSeed
        val seeds = (
            history.map { it.song } + liked +
                shelves.orEmpty().flatMap { shelf ->
                    shelf.items.filterIsInstance<ShelfItem.SongItem>().map { it.song }
                } +
                extraShelves.flatMap { shelf ->
                    shelf.items.filterIsInstance<ShelfItem.SongItem>().map { it.song }
                }
            ).filter { it.source == com.nocturne.app.data.Source.YOUTUBE }
            .distinctBy { it.key }
        scope.launch {
            val fresh = try {
                withContext(Dispatchers.IO) {
                    InnerTube.discoveryShelves(seed, page, seeds)
                }
            } catch (e: Exception) {
                emptyList()
            }
            // Only append if the feed was not reset while fetching.
            if (seed == feedSeed && page == feedPage) {
                val seenTitles = (shelves.orEmpty() + extraShelves)
                    .map { it.title.lowercase() }.toSet()
                val seenSongs = extraShelves.flatMap { shelf ->
                    shelf.items.filterIsInstance<ShelfItem.SongItem>().map { it.song.key }
                }.toSet()
                val novel = fresh.filter { shelf ->
                    if (shelf.title.lowercase() in seenTitles) return@filter false
                    val keys = shelf.items
                        .filterIsInstance<ShelfItem.SongItem>().map { it.song.key }
                    keys.isEmpty() || keys.count { it in seenSongs } < keys.size * 0.7
                }
                extraShelves = extraShelves + novel
                feedPage = page + 1
                loadingMore = false
                // A page that added nothing (all duplicates) immediately
                // tries the next page so scrolling never stalls.
                if (novel.isEmpty() && fresh.isNotEmpty()) loadMore()
            } else {
                loadingMore = false
            }
        }
    }

    // Prefetch the next page before the user reaches the end.
    LaunchedEffect(listState, shelves, extraShelves) {
        snapshotFlow {
            val info = listState.layoutInfo
            (info.visibleItemsInfo.lastOrNull()?.index ?: 0) to info.totalItemsCount
        }.collect { (last, total) ->
            if (total > 0 && last >= total - 4) loadMore()
        }
    }

    // Personalized shelves that adapt automatically from the taste profile:
    // "Because you listened to X" (radio), "More from <top artist>".
    LaunchedEffect(history.size, liked.size, reloadKey) {
        if (!Library.hasTaste) { personalShelves = emptyList(); return@LaunchedEffect }
        personalShelves = try {
            withContext(Dispatchers.IO) {
                val out = mutableListOf<Shelf>()
                val seed = history.firstOrNull { it.song.source == com.nocturne.app.data.Source.YOUTUBE }?.song
                    ?: liked.firstOrNull { it.source == com.nocturne.app.data.Source.YOUTUBE }
                if (seed != null) {
                    val radio = runCatching { InnerTube.radio(seed.id) }.getOrDefault(emptyList())
                    val ranked = Library.rankSongs(radio, setOf(seed.key))
                        .filter { Library.skipCount(it) < 2 }.take(15)
                    if (ranked.isNotEmpty()) {
                        out += Shelf(
                            "Because you listened to ${seed.title}",
                            ranked.map { ShelfItem.SongItem(it) }
                        )
                    }
                }
                for (artist in Library.topArtistNames(2)) {
                    val songs = runCatching {
                        InnerTube.search(artist, InnerTube.SearchFilter.SONGS).songs
                    }.getOrDefault(emptyList())
                    val ranked = Library.rankSongs(songs)
                        .filter { Library.skipCount(it) < 2 }.take(12)
                    if (ranked.size >= 4) {
                        out += Shelf("More from $artist", ranked.map { ShelfItem.SongItem(it) })
                    }
                }
                out
            }
        } catch (e: Exception) { emptyList() }
    }

    LaunchedEffect(tab, reloadKey) {
        val cached = when (tab) {
            "Charts" -> HomeCache.charts
            "New releases" -> HomeCache.newReleases
            "Moods" -> HomeCache.moods
            else -> HomeCache.shelves
        }
        if (cached != null && !refreshing) {
            shelves = cached
            loading = false
            return@LaunchedEffect
        }
        if (shelves == null) loading = true
        error = null
        try {
            val result = withContext(Dispatchers.IO) {
                when (tab) {
                    "Charts" -> InnerTube.charts()
                    "New releases" -> InnerTube.newReleases()
                    "Moods" -> InnerTube.moodsAndGenres()
                    else -> InnerTube.home()
                }
            }
            when (tab) {
                "Charts" -> HomeCache.charts = result
                "New releases" -> HomeCache.newReleases = result
                "Moods" -> HomeCache.moods = result
                else -> HomeCache.shelves = result
            }
            shelves = result
        } catch (e: Exception) {
            if (shelves.isNullOrEmpty()) {
                error = "Couldn't load. Check your connection."
            }
        }
        loading = false
        refreshing = false
    }

    PullToRefreshBox(
        isRefreshing = refreshing,
        onRefresh = {
            refreshing = true
            resetFeed()
            reloadKey++
        },
        state = rememberPullToRefreshState(),
        modifier = Modifier.fillMaxSize()
    ) {
    LazyColumn(
        Modifier.fillMaxSize(),
        state = listState,
        contentPadding = PaddingValues(top = 56.dp, bottom = bottomPadding)
    ) {
        item {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 20.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column {
                    Text(
                        greeting(),
                        style = MaterialTheme.typography.headlineMedium,
                        color = NocturneColors.TextPrimary
                    )
                    Text(
                        "GlassTune",
                        style = MaterialTheme.typography.bodySmall,
                        color = LocalAccent.current,
                        fontWeight = FontWeight.SemiBold
                    )
                }
                Box(
                    Modifier.size(44.dp).glass(hazeState, RoundedCornerShape(14.dp))
                        .clickable { onSettings() },
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        Icons.Filled.Settings, contentDescription = "Settings",
                        tint = NocturneColors.TextPrimary, modifier = Modifier.size(22.dp)
                    )
                }
            }
            Spacer(Modifier.height(18.dp))
            // Filter chips (Spotify-style)
            LazyRow(
                contentPadding = PaddingValues(horizontal = 20.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                items(listOf("All", "Charts", "New releases", "Moods")) { t ->
                    val selected = tab == t
                    Box(
                        Modifier
                            .clip(RoundedCornerShape(50))
                            .background(
                                if (selected) LocalAccent.current
                                else Color.White.copy(alpha = 0.08f)
                            )
                            .border(1.dp, glassBorderBrush(0.25f), RoundedCornerShape(50))
                            .clickable {
                                if (tab != t) {
                                    tab = t
                                    shelves = when (t) {
                                        "Charts" -> HomeCache.charts
                                        "New releases" -> HomeCache.newReleases
                                        "Moods" -> HomeCache.moods
                                        else -> HomeCache.shelves
                                    }
                                    resetFeed()
                                }
                            }
                            .padding(horizontal = 18.dp, vertical = 9.dp)
                    ) {
                        Text(
                            t,
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = if (selected) Color.White else NocturneColors.TextPrimary
                        )
                    }
                }
            }
            Spacer(Modifier.height(20.dp))
        }

        // Quick picks: Liked + recent songs as glass tiles (Spotify home grid)
        if (tab == "All" && (liked.isNotEmpty() || history.isNotEmpty())) {
            item {
                QuickPicks(
                    hazeState = hazeState,
                    likedCount = liked.size,
                    recent = history.take(5).map { it.song },
                    onLiked = onLiked,
                    onSong = { song ->
                        val queue = history.map { it.song }.distinctBy { it.key }
                        PlayerController.playSongs(queue, queue.indexOfFirst { it.key == song.key }.coerceAtLeast(0))
                    }
                )
                Spacer(Modifier.height(8.dp))
            }
        }

        if (tab == "All" && history.isNotEmpty()) {
            item {
                ShelfRow(
                    shelf = Shelf(
                        "Recently played",
                        history.take(15).map { ShelfItem.SongItem(it.song) }
                    ),
                    hazeState = hazeState,
                    onSong = { song, songs ->
                        PlayerController.playSongs(songs, songs.indexOfFirst { it.key == song.key }.coerceAtLeast(0))
                    },
                    onAlbum = onAlbum, onArtist = onArtist, onPlaylist = onPlaylist
                )
            }
        }

        if (tab == "All") {
            val top = Library.rankSongs(
                (Library.topSongs(20) + liked + history.take(20).map { it.song })
                    .distinctBy { it.key }
            ).take(15)
            if (top.size >= 4) {
                item {
                    ShelfRow(
                        shelf = Shelf("Made for you", top.map { ShelfItem.SongItem(it) }),
                        hazeState = hazeState,
                        onSong = { song, songs ->
                            PlayerController.playSongs(songs, songs.indexOfFirst { it.key == song.key }.coerceAtLeast(0))
                        },
                        onAlbum = onAlbum, onArtist = onArtist, onPlaylist = onPlaylist
                    )
                }
            }
        }

        if (tab == "All") {
            items(personalShelves.size) { i ->
                ShelfRow(
                    shelf = personalShelves[i],
                    hazeState = hazeState,
                    onSong = { song, songs ->
                        PlayerController.playSongs(
                            songs,
                            songs.indexOfFirst { it.key == song.key }.coerceAtLeast(0)
                        )
                    },
                    onAlbum = onAlbum, onArtist = onArtist, onPlaylist = onPlaylist
                )
            }
        }

        when {
            loading -> item { LoadingShimmer(rows = 8) }
            error != null -> item {
                ErrorState(error!!) { reloadKey++ }
            }
            shelves.isNullOrEmpty() -> item {
                EmptyState("Nothing here yet", "Pull up search and find something you love.")
            }
            else -> {
                items(shelves!!.size) { i ->
                    val shelf = shelves!![i]
                    ShelfRow(
                        shelf = shelf,
                        hazeState = hazeState,
                        onSong = { song, songs ->
                            PlayerController.playSongs(
                                songs,
                                songs.indexOfFirst { it.key == song.key }.coerceAtLeast(0)
                            )
                        },
                        onAlbum = onAlbum, onArtist = onArtist, onPlaylist = onPlaylist
                    )
                }
                items(extraShelves.size) { i ->
                    ShelfRow(
                        shelf = extraShelves[i],
                        hazeState = hazeState,
                        onSong = { song, songs ->
                            PlayerController.playSongs(
                                songs,
                                songs.indexOfFirst { it.key == song.key }.coerceAtLeast(0)
                            )
                        },
                        onAlbum = onAlbum, onArtist = onArtist, onPlaylist = onPlaylist
                    )
                }
                item {
                    Box(
                        Modifier.fillMaxWidth().padding(vertical = 24.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        CircularProgressIndicator(
                            color = LocalAccent.current,
                            modifier = Modifier.size(26.dp),
                            strokeWidth = 2.5.dp
                        )
                    }
                }
            }
        }
    }
    }
}

@Composable
private fun QuickPicks(
    hazeState: HazeState,
    likedCount: Int,
    recent: List<Song>,
    onLiked: () -> Unit,
    onSong: (Song) -> Unit
) {
    val accent = LocalAccent.current
    Column(Modifier.padding(horizontal = 20.dp)) {
        // Two-column grid of glass tiles
        val tiles = buildList {
            add(null) // liked tile marker
            addAll(recent.take(5))
        }
        tiles.chunked(2).forEach { rowTiles ->
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                rowTiles.forEach { song ->
                    Box(
                        Modifier.weight(1f).height(60.dp)
                            .glass(hazeState, RoundedCornerShape(16.dp))
                            .clickable { if (song == null) onLiked() else onSong(song) }
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            if (song == null) {
                                Box(
                                    Modifier.size(60.dp)
                                        .background(
                                            Brush.linearGradient(
                                                listOf(accent, accent.copy(alpha = 0.55f))
                                            )
                                        ),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Icon(
                                        Icons.Filled.Favorite, contentDescription = null,
                                        tint = Color.White, modifier = Modifier.size(26.dp)
                                    )
                                }
                                Spacer(Modifier.width(12.dp))
                                Column {
                                    Text(
                                        "Liked Songs",
                                        style = MaterialTheme.typography.bodyMedium,
                                        fontWeight = FontWeight.SemiBold,
                                        color = NocturneColors.TextPrimary,
                                        maxLines = 1, overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        songCount(likedCount),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = NocturneColors.TextSecondary
                                    )
                                }
                            } else {
                                Artwork(song.thumbnail, Modifier.size(60.dp), RoundedCornerShape(0.dp))
                                Spacer(Modifier.width(12.dp))
                                Text(
                                    song.title,
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    color = NocturneColors.TextPrimary,
                                    maxLines = 2, overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.padding(end = 8.dp)
                                )
                            }
                        }
                    }
                }
                if (rowTiles.size == 1) Spacer(Modifier.weight(1f))
            }
            Spacer(Modifier.height(12.dp))
        }
    }
}

private fun greeting(): String {
    val hour = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
    return when (hour) {
        in 5..11 -> "Good morning"
        in 12..16 -> "Good afternoon"
        in 17..21 -> "Good evening"
        else -> "Good night"
    }
}
