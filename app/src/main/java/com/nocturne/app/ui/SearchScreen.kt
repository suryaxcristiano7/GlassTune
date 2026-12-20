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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.nocturne.app.data.AlbumItem
import com.nocturne.app.data.ArtistItem
import com.nocturne.app.data.InnerTube
import com.nocturne.app.data.Library
import com.nocturne.app.data.PlaylistItem
import com.nocturne.app.data.Song
import com.nocturne.app.player.PlayerController
import dev.chrisbanes.haze.HazeState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

private enum class Filter(val label: String) {
    ALL("All"), SONGS("Songs"), ALBUMS("Albums"),
    ARTISTS("Artists"), PLAYLISTS("Playlists"), SOUNDCLOUD("SoundCloud")
}

@Composable
fun SearchScreen(
    hazeState: HazeState,
    onAlbum: (AlbumItem) -> Unit,
    onArtist: (ArtistItem) -> Unit,
    onPlaylist: (PlaylistItem) -> Unit,
    bottomPadding: Dp
) {
    var query by remember { mutableStateOf("") }
    var submitted by remember { mutableStateOf("") }
    var filter by remember { mutableStateOf(Filter.ALL) }
    var suggestions by remember { mutableStateOf<List<String>>(emptyList()) }
    var focused by remember { mutableStateOf(false) }
    var result by remember { mutableStateOf<InnerTube.SearchResult?>(null) }
    var scResults by remember { mutableStateOf<List<Song>>(emptyList()) }
    var loading by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var reloadKey by remember { mutableStateOf(0) }
    val recentSearches by Library.recentSearches.collectAsState()
    val keyboard = LocalSoftwareKeyboardController.current

    // Suggestions (debounced)
    LaunchedEffect(query, focused) {
        if (!focused || query.isBlank() || query == submitted) {
            suggestions = emptyList()
            return@LaunchedEffect
        }
        delay(250)
        try {
            val remote = withContext(Dispatchers.IO) { InnerTube.searchSuggestions(query) }
            suggestions = Library.rankSuggestions(query, remote)
        } catch (e: Exception) {
            suggestions = emptyList()
        }
    }

    LaunchedEffect(submitted, filter, reloadKey) {
        if (submitted.isBlank()) {
            result = null
            scResults = emptyList()
            return@LaunchedEffect
        }
        loading = true
        error = null
        try {
            if (filter == Filter.SOUNDCLOUD) {
                scResults = withContext(Dispatchers.IO) { InnerTube.searchSoundCloud(submitted) }
                result = null
            } else {
                val f = when (filter) {
                    Filter.SONGS -> InnerTube.SearchFilter.SONGS
                    Filter.ALBUMS -> InnerTube.SearchFilter.ALBUMS
                    Filter.ARTISTS -> InnerTube.SearchFilter.ARTISTS
                    Filter.PLAYLISTS -> InnerTube.SearchFilter.PLAYLISTS
                    else -> InnerTube.SearchFilter.ALL
                }
                result = withContext(Dispatchers.IO) { InnerTube.search(submitted, f) }
                if (filter == Filter.ALL) {
                    // SoundCloud results ride along on All, best-effort.
                    scResults = try {
                        withContext(Dispatchers.IO) { InnerTube.searchSoundCloud(submitted) }
                    } catch (e: Exception) { emptyList() }
                } else scResults = emptyList()
            }
        } catch (e: Exception) {
            error = "Search failed. Check your connection."
        }
        loading = false
    }

    fun submit(q: String) {
        val trimmed = q.trim()
        if (trimmed.isEmpty()) return
        query = trimmed
        submitted = trimmed
        suggestions = emptyList()
        Library.addRecentSearch(trimmed)
        keyboard?.hide()
    }

    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(top = 56.dp, bottom = bottomPadding)
    ) {
        item {
            Text(
                "Search",
                style = MaterialTheme.typography.headlineMedium,
                color = NocturneColors.TextPrimary,
                modifier = Modifier.padding(horizontal = 20.dp)
            )
            Spacer(Modifier.height(16.dp))
            // Glass search field
            Row(
                Modifier.padding(horizontal = 20.dp).fillMaxWidth().height(54.dp)
                    .glass(hazeState, RoundedCornerShape(16.dp))
                    .padding(horizontal = 16.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    Icons.Filled.Search, contentDescription = null,
                    tint = NocturneColors.TextSecondary, modifier = Modifier.size(22.dp)
                )
                Spacer(Modifier.width(12.dp))
                Box(Modifier.weight(1f)) {
                    if (query.isEmpty()) {
                        Text(
                            "Songs, artists, albums…",
                            style = MaterialTheme.typography.bodyLarge,
                            color = NocturneColors.TextTertiary
                        )
                    }
                    BasicTextField(
                        value = query,
                        onValueChange = { query = it },
                        singleLine = true,
                        textStyle = MaterialTheme.typography.bodyLarge.copy(
                            color = NocturneColors.TextPrimary
                        ),
                        cursorBrush = SolidColor(LocalAccent.current),
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                        keyboardActions = KeyboardActions(onSearch = { submit(query) }),
                        modifier = Modifier.fillMaxWidth()
                            .onFocusChanged { focused = it.isFocused }
                    )
                }
                if (query.isNotEmpty()) {
                    IconButton(onClick = { query = ""; submitted = "" }) {
                        Icon(
                            Icons.Filled.Close, contentDescription = "Clear",
                            tint = NocturneColors.TextSecondary, modifier = Modifier.size(20.dp)
                        )
                    }
                }
            }
            Spacer(Modifier.height(14.dp))
            LazyRow(
                contentPadding = PaddingValues(horizontal = 20.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                items(Filter.entries.toList()) { f ->
                    val selected = filter == f
                    Box(
                        Modifier.clip(RoundedCornerShape(50))
                            .background(
                                if (selected) LocalAccent.current
                                else Color.White.copy(alpha = 0.08f)
                            )
                            .border(1.dp, glassBorderBrush(0.25f), RoundedCornerShape(50))
                            .clickable { filter = f }
                            .padding(horizontal = 16.dp, vertical = 8.dp)
                    ) {
                        Text(
                            f.label,
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = if (selected) Color.White else NocturneColors.TextPrimary
                        )
                    }
                }
            }
            Spacer(Modifier.height(10.dp))
        }

        // Suggestions
        if (suggestions.isNotEmpty()) {
            items(suggestions) { s ->
                Row(
                    Modifier.fillMaxWidth().clickable { submit(s) }
                        .padding(horizontal = 20.dp, vertical = 13.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        Icons.Filled.Search, contentDescription = null,
                        tint = NocturneColors.TextTertiary, modifier = Modifier.size(20.dp)
                    )
                    Spacer(Modifier.width(16.dp))
                    Text(
                        s, style = MaterialTheme.typography.bodyLarge,
                        color = NocturneColors.TextPrimary,
                        maxLines = 1, overflow = TextOverflow.Ellipsis
                    )
                }
            }
        } else if (submitted.isBlank()) {
            // Recent searches
            if (recentSearches.isNotEmpty()) {
                item {
                    SectionHeader(
                        "Recent searches",
                        actionText = "Clear all",
                        onAction = { Library.clearRecentSearches() }
                    )
                }
                items(recentSearches) { q ->
                    Row(
                        Modifier.fillMaxWidth().clickable { submit(q) }
                            .padding(horizontal = 20.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            Icons.Filled.History, contentDescription = null,
                            tint = NocturneColors.TextTertiary, modifier = Modifier.size(20.dp)
                        )
                        Spacer(Modifier.width(16.dp))
                        Text(
                            q, style = MaterialTheme.typography.bodyLarge,
                            color = NocturneColors.TextPrimary,
                            modifier = Modifier.weight(1f),
                            maxLines = 1, overflow = TextOverflow.Ellipsis
                        )
                        IconButton(onClick = { Library.removeRecentSearch(q) }) {
                            Icon(
                                Icons.Filled.Close, contentDescription = "Remove",
                                tint = NocturneColors.TextTertiary, modifier = Modifier.size(18.dp)
                            )
                        }
                    }
                }
            } else {
                item {
                    EmptyState(
                        "Find your sound",
                        "Search millions of songs on YouTube Music and SoundCloud — free, no account."
                    )
                }
            }
        } else {
            when {
                loading -> item { LoadingShimmer(rows = 8) }
                error != null -> item { ErrorState(error!!) { reloadKey++ } }
                else -> {
                    val r = result
                    val hasAny = (r != null && (r.songs.isNotEmpty() || r.albums.isNotEmpty() ||
                        r.artists.isNotEmpty() || r.playlists.isNotEmpty())) || scResults.isNotEmpty()
                    if (!hasAny) {
                        item {
                            EmptyState(
                                "No results for \"$submitted\"",
                                "Check the spelling, or try a different search."
                            )
                        }
                    } else {
                        if (r != null && r.songs.isNotEmpty() &&
                            (filter == Filter.ALL || filter == Filter.SONGS)) {
                            item { SectionHeader("Songs") }
                            items(Library.rankSongs(r.songs)) { song ->
                                SongRow(song, onClick = {
                                    PlayerController.playSongs(
                                        r.songs,
                                        r.songs.indexOfFirst { it.key == song.key }.coerceAtLeast(0)
                                    )
                                })
                            }
                        }
                        if (r != null && r.artists.isNotEmpty() &&
                            (filter == Filter.ALL || filter == Filter.ARTISTS)) {
                            item { SectionHeader("Artists") }
                            item {
                                LazyRow(
                                    contentPadding = PaddingValues(horizontal = 20.dp),
                                    horizontalArrangement = Arrangement.spacedBy(16.dp)
                                ) {
                                    items(r.artists) { artist ->
                                        CardItem(
                                            title = artist.name,
                                            subtitle = "Artist",
                                            thumbnail = artist.thumbnail,
                                            circle = true,
                                            onClick = { onArtist(artist) }
                                        )
                                    }
                                }
                                Spacer(Modifier.height(12.dp))
                            }
                        }
                        if (r != null && r.albums.isNotEmpty() &&
                            (filter == Filter.ALL || filter == Filter.ALBUMS)) {
                            item { SectionHeader("Albums") }
                            items(r.albums) { album ->
                                MediaRow(
                                    title = album.title,
                                    subtitle = listOfNotNull(
                                        if (album.isSingle) "Single" else "Album",
                                        album.year, album.artist.ifEmpty { null }
                                    ).joinToString(" · "),
                                    thumbnail = album.thumbnail,
                                    onClick = { onAlbum(album) }
                                )
                            }
                        }
                        if (r != null && r.playlists.isNotEmpty() &&
                            (filter == Filter.ALL || filter == Filter.PLAYLISTS)) {
                            item { SectionHeader("Playlists") }
                            items(r.playlists) { playlist ->
                                MediaRow(
                                    title = playlist.title,
                                    subtitle = playlist.author ?: "Playlist",
                                    thumbnail = playlist.thumbnail,
                                    onClick = { onPlaylist(playlist) }
                                )
                            }
                        }
                        if (scResults.isNotEmpty() &&
                            (filter == Filter.ALL || filter == Filter.SOUNDCLOUD)) {
                            item { SectionHeader("SoundCloud") }
                            items(scResults) { song ->
                                SongRow(song, onClick = {
                                    PlayerController.playSongs(
                                        scResults,
                                        scResults.indexOfFirst { it.key == song.key }.coerceAtLeast(0)
                                    )
                                })
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun MediaRow(
    title: String,
    subtitle: String,
    thumbnail: String?,
    onClick: () -> Unit,
    circle: Boolean = false
) {
    Row(
        Modifier.fillMaxWidth().clickable { onClick() }
            .padding(horizontal = 20.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Artwork(
            thumbnail, Modifier.size(52.dp),
            shape = if (circle) CircleShape else RoundedCornerShape(10.dp)
        )
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(
                title, style = MaterialTheme.typography.bodyLarge,
                color = NocturneColors.TextPrimary,
                maxLines = 1, overflow = TextOverflow.Ellipsis
            )
            Spacer(Modifier.height(2.dp))
            Text(
                subtitle, style = MaterialTheme.typography.bodySmall,
                color = NocturneColors.TextSecondary,
                maxLines = 1, overflow = TextOverflow.Ellipsis
            )
        }
    }
}
