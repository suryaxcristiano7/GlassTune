package com.nocturne.app.ui

import android.content.Intent
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Equalizer
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.Lyrics
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.PlaylistAdd
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.QueueMusic
import androidx.compose.material.icons.filled.Repeat
import androidx.compose.material.icons.filled.RepeatOne
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.Timer
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.media3.common.Player
import coil.compose.AsyncImage
import com.nocturne.app.data.Library
import com.nocturne.app.data.LyricsApi
import com.nocturne.app.data.LyricsState
import com.nocturne.app.data.Source
import com.nocturne.app.data.formatDuration
import com.nocturne.app.player.Downloads
import com.nocturne.app.player.PlaybackService
import com.nocturne.app.player.PlayerController
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.hazeSource

@Composable
fun PlayerScreen(
    hazeState: HazeState,
    onClose: () -> Unit,
    onOpenQueue: () -> Unit,
    onOpenLyrics: () -> Unit,
    onOpenEqualizer: () -> Unit
) {
    val state by PlayerController.state.collectAsState()
    val song = state.current
    val context = LocalContext.current
    val liked by Library.liked.collectAsState()
    val downloadStates by Downloads.states.collectAsState()
    var showMenu by remember { mutableStateOf(false) }
    var showAddToPlaylist by remember { mutableStateOf(false) }
    var showSleep by remember { mutableStateOf(false) }
    var showSpeed by remember { mutableStateOf(false) }
    var seeking by remember { mutableStateOf<Float?>(null) }
    var swipeAccum by remember { mutableFloatStateOf(0f) }

    Box(Modifier.fillMaxSize().background(Color.Black)) {
        // Album art colours glowing through: blurred art backdrop
        if (!song?.thumbnail.isNullOrEmpty()) {
            AsyncImage(
                model = song!!.thumbnail,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize().blur(60.dp)
            )
            Box(
                Modifier.fillMaxSize().background(
                    Brush.verticalGradient(
                        listOf(
                            Color.Black.copy(alpha = 0.45f),
                            Color.Black.copy(alpha = 0.72f),
                            Color.Black.copy(alpha = 0.94f)
                        )
                    )
                )
            )
        } else {
            AmbientGlow(LocalAccent.current)
        }

        Column(
            Modifier.fillMaxSize()
                .hazeSource(state = hazeState)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 24.dp)
                .padding(top = 48.dp, bottom = 28.dp)
        ) {
            // Top bar
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Box(
                    Modifier.size(42.dp).glass(hazeState, CircleShape)
                        .clickable { onClose() },
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        Icons.Filled.KeyboardArrowDown, contentDescription = "Close player",
                        tint = Color.White, modifier = Modifier.size(28.dp)
                    )
                }
                Text(
                    "NOW PLAYING",
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = NocturneColors.TextSecondary
                )
                Box {
                    Box(
                        Modifier.size(42.dp).glass(hazeState, CircleShape)
                            .clickable { showMenu = true },
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            Icons.Filled.MoreVert, contentDescription = "More",
                            tint = Color.White, modifier = Modifier.size(22.dp)
                        )
                    }
                    DropdownMenu(
                        expanded = showMenu,
                        onDismissRequest = { showMenu = false },
                        containerColor = Color(0xFF1A211C)
                    ) {
                        DropdownMenuItem(
                            text = { Text("Add to playlist", color = NocturneColors.TextPrimary) },
                            leadingIcon = { Icon(Icons.Filled.PlaylistAdd, null, tint = NocturneColors.TextPrimary) },
                            onClick = { showMenu = false; if (song != null) showAddToPlaylist = true }
                        )
                        DropdownMenuItem(
                            text = { Text("Queue", color = NocturneColors.TextPrimary) },
                            leadingIcon = { Icon(Icons.Filled.QueueMusic, null, tint = NocturneColors.TextPrimary) },
                            onClick = { showMenu = false; onOpenQueue() }
                        )
                        DropdownMenuItem(
                            text = { Text("Share", color = NocturneColors.TextPrimary) },
                            leadingIcon = { Icon(Icons.Filled.Share, null, tint = NocturneColors.TextPrimary) },
                            onClick = {
                                showMenu = false
                                if (song != null) {
                                    val link = when (song.source) {
                                        Source.YOUTUBE -> "https://music.youtube.com/watch?v=${song.id}"
                                        Source.SOUNDCLOUD -> song.id
                                    }
                                    val intent = Intent(Intent.ACTION_SEND).apply {
                                        type = "text/plain"
                                        putExtra(Intent.EXTRA_TEXT, "${song.title} — ${song.artist}\n$link")
                                    }
                                    context.startActivity(Intent.createChooser(intent, "Share track"))
                                }
                            }
                        )
                        HorizontalDivider(color = Color.White.copy(alpha = 0.08f))
                        DropdownMenuItem(
                            text = { Text("Sleep timer", color = NocturneColors.TextPrimary) },
                            leadingIcon = { Icon(Icons.Filled.Timer, null, tint = NocturneColors.TextPrimary) },
                            onClick = { showMenu = false; showSleep = true }
                        )
                        DropdownMenuItem(
                            text = { Text("Playback speed", color = NocturneColors.TextPrimary) },
                            leadingIcon = { Icon(Icons.Filled.Speed, null, tint = NocturneColors.TextPrimary) },
                            onClick = { showMenu = false; showSpeed = true }
                        )
                        DropdownMenuItem(
                            text = { Text("Audio Lab — Equalizer & Effects", color = NocturneColors.TextPrimary) },
                            leadingIcon = { Icon(Icons.Filled.Equalizer, null, tint = NocturneColors.TextPrimary) },
                            onClick = { showMenu = false; onOpenEqualizer() }
                        )
                    }
                }
            }

            Spacer(Modifier.height(28.dp))

            // Artwork (swipe left/right for next/prev)
            Box(
                Modifier.fillMaxWidth()
                    .pointerInput(Unit) {
                        detectHorizontalDragGestures(
                            onDragEnd = {
                                when {
                                    swipeAccum < -120 -> PlayerController.next()
                                    swipeAccum > 120 -> PlayerController.previous()
                                }
                                swipeAccum = 0f
                            }
                        ) { _, dragAmount -> swipeAccum += dragAmount }
                    },
                contentAlignment = Alignment.Center
            ) {
                Artwork(
                    song?.thumbnail,
                    Modifier.size(300.dp),
                    shape = RoundedCornerShape(28.dp),
                    iconSize = 80.dp
                )
            }

            Spacer(Modifier.height(30.dp))

            // Title + like
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(
                        song?.title ?: "Nothing playing",
                        style = MaterialTheme.typography.titleLarge,
                        color = Color.White,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Spacer(Modifier.height(3.dp))
                    Text(
                        song?.artist ?: "",
                        style = MaterialTheme.typography.bodyLarge,
                        color = NocturneColors.TextSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                if (song != null) {
                    val dl = downloadStates[song.key]
                    var confirmRemoveDownload by remember(song.key) {
                        mutableStateOf(false)
                    }
                    if (confirmRemoveDownload) {
                        androidx.compose.material3.AlertDialog(
                            onDismissRequest = { confirmRemoveDownload = false },
                            containerColor = Color(0xFF141A16),
                            title = { Text("Remove download?") },
                            text = {
                                Text(
                                    "\"${song.title}\" will be removed " +
                                        "from downloads."
                                )
                            },
                            confirmButton = {
                                androidx.compose.material3.TextButton(
                                    onClick = {
                                        Downloads.remove(context, song)
                                        confirmRemoveDownload = false
                                        Toast.makeText(
                                            context, "Download removed",
                                            Toast.LENGTH_SHORT
                                        ).show()
                                    }
                                ) {
                                    Text("Remove", color = Color(0xFFE05252))
                                }
                            },
                            dismissButton = {
                                androidx.compose.material3.TextButton(
                                    onClick = { confirmRemoveDownload = false }
                                ) { Text("Cancel") }
                            }
                        )
                    }
                    IconButton(onClick = {
                        if (dl?.first == Downloads.State.DONE) {
                            confirmRemoveDownload = true
                        } else {
                            Downloads.download(context, song)
                            Toast.makeText(context, "Downloading…", Toast.LENGTH_SHORT).show()
                        }
                    }) {
                        when (dl?.first) {
                            Downloads.State.DONE -> Icon(
                                Icons.Filled.CheckCircle, contentDescription = "Downloaded",
                                tint = LocalAccent.current, modifier = Modifier.size(28.dp)
                            )
                            Downloads.State.DOWNLOADING, Downloads.State.QUEUED ->
                                CircularProgressIndicator(
                                    color = LocalAccent.current, strokeWidth = 2.5.dp,
                                    modifier = Modifier.size(24.dp)
                                )
                            else -> Icon(
                                Icons.Filled.Download, contentDescription = "Download",
                                tint = Color.White, modifier = Modifier.size(28.dp)
                            )
                        }
                    }
                    val isLiked = liked.any { it.key == song.key }
                    IconButton(onClick = { Library.toggleLike(song) }) {
                        Icon(
                            if (isLiked) Icons.Filled.Favorite else Icons.Filled.FavoriteBorder,
                            contentDescription = "Like",
                            tint = if (isLiked) LocalAccent.current else Color.White,
                            modifier = Modifier.size(28.dp)
                        )
                    }
                }
            }

            Spacer(Modifier.height(14.dp))

            // Seek bar
            val duration = state.durationMs.coerceAtLeast(1)
            val position = seeking ?: state.positionMs.toFloat()
            Slider(
                value = position.coerceIn(0f, duration.toFloat()),
                onValueChange = { seeking = it },
                onValueChangeFinished = {
                    seeking?.let { PlayerController.seekTo(it.toLong()) }
                    seeking = null
                },
                valueRange = 0f..duration.toFloat(),
                colors = SliderDefaults.colors(
                    thumbColor = Color.White,
                    activeTrackColor = LocalAccent.current,
                    inactiveTrackColor = Color.White.copy(alpha = 0.22f)
                ),
                modifier = Modifier.fillMaxWidth()
            )
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    formatDuration((position / 1000).toInt()),
                    style = MaterialTheme.typography.bodySmall,
                    color = NocturneColors.TextSecondary
                )
                Text(
                    formatDuration((state.durationMs / 1000).toInt()),
                    style = MaterialTheme.typography.bodySmall,
                    color = NocturneColors.TextSecondary
                )
            }

            Spacer(Modifier.height(12.dp))

            // Controls
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                IconButton(onClick = { PlayerController.toggleShuffle() }) {
                    Icon(
                        Icons.Filled.Shuffle, contentDescription = "Shuffle",
                        tint = if (state.shuffle) LocalAccent.current else NocturneColors.TextSecondary,
                        modifier = Modifier.size(24.dp)
                    )
                }
                IconButton(onClick = { PlayerController.previous() }) {
                    Icon(
                        Icons.Filled.SkipPrevious, contentDescription = "Previous",
                        tint = Color.White, modifier = Modifier.size(40.dp)
                    )
                }
                Box(
                    Modifier.size(74.dp).clip(CircleShape)
                        .background(
                            Brush.linearGradient(
                                listOf(LocalAccent.current, LocalAccent.current.copy(alpha = 0.7f))
                            )
                        )
                        .border(1.dp, glassBorderBrush(0.5f), CircleShape)
                        .clickable { PlayerController.togglePlay() },
                    contentAlignment = Alignment.Center
                ) {
                    if (state.isBuffering) {
                        CircularProgressIndicator(
                            color = Color.White, strokeWidth = 3.dp,
                            modifier = Modifier.size(34.dp)
                        )
                    } else {
                        Icon(
                            if (state.isPlaying) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                            contentDescription = if (state.isPlaying) "Pause" else "Play",
                            tint = Color.White, modifier = Modifier.size(40.dp)
                        )
                    }
                }
                IconButton(onClick = { PlayerController.next() }) {
                    Icon(
                        Icons.Filled.SkipNext, contentDescription = "Next",
                        tint = Color.White, modifier = Modifier.size(40.dp)
                    )
                }
                IconButton(onClick = { PlayerController.cycleRepeat() }) {
                    Icon(
                        if (state.repeatMode == Player.REPEAT_MODE_ONE)
                            Icons.Filled.RepeatOne else Icons.Filled.Repeat,
                        contentDescription = "Repeat",
                        tint = if (state.repeatMode != Player.REPEAT_MODE_OFF)
                            LocalAccent.current else NocturneColors.TextSecondary,
                        modifier = Modifier.size(24.dp)
                    )
                }
            }

            Spacer(Modifier.height(18.dp))

            // Lyrics downside, Spotify-style: preview card below the controls,
            // tap to expand into the full synced karaoke sheet.
            LyricsPreviewCard(
                hazeState = hazeState,
                onOpenLyrics = onOpenLyrics
            )

            if (state.error != null) {
                Spacer(Modifier.height(14.dp))
                Row(
                    Modifier.fillMaxWidth().glass(hazeState, RoundedCornerShape(16.dp))
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        state.error!!,
                        style = MaterialTheme.typography.bodySmall,
                        color = Color(0xFFFF9B9B),
                        modifier = Modifier.weight(1f)
                    )
                    TextButton(onClick = { PlayerController.clearError(); PlayerController.next() }) {
                        Text("Next", color = LocalAccent.current)
                    }
                }
            }
        }
    }

    if (showAddToPlaylist && song != null) {
        AddToPlaylistDialog(
            song = song,
            onDismiss = { showAddToPlaylist = false }
        )
    }
    if (showSleep) {
        SleepTimerDialog(onDismiss = { showSleep = false })
    }
    if (showSpeed) {
        SpeedDialog(current = state.speed, onDismiss = { showSpeed = false })
    }
}

@Composable
fun SleepTimerDialog(onDismiss: () -> Unit) {
    val options = listOf(0 to "Off", 5 to "5 minutes", 10 to "10 minutes",
        15 to "15 minutes", 30 to "30 minutes", 45 to "45 minutes", 60 to "1 hour")
    val remaining = PlaybackService.sleepTimerEndMs - System.currentTimeMillis()
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = Color(0xFF151B17),
        title = { Text("Sleep timer", color = NocturneColors.TextPrimary) },
        text = {
            Column {
                if (remaining > 0) {
                    Text(
                        "Music will pause in ${remaining / 60000 + 1} min",
                        style = MaterialTheme.typography.bodyMedium,
                        color = LocalAccent.current,
                        modifier = Modifier.padding(bottom = 10.dp)
                    )
                }
                options.forEach { (mins, label) ->
                    Text(
                        label,
                        style = MaterialTheme.typography.bodyLarge,
                        color = NocturneColors.TextPrimary,
                        modifier = Modifier.fillMaxWidth()
                            .clickable {
                                PlaybackService.instance?.setSleepTimer(mins)
                                onDismiss()
                            }
                            .padding(vertical = 12.dp)
                    )
                }
            }
        },
        confirmButton = {},
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel", color = NocturneColors.TextSecondary) }
        }
    )
}

@Composable
fun SpeedDialog(current: Float, onDismiss: () -> Unit) {
    val options = listOf(0.5f, 0.75f, 1f, 1.25f, 1.5f, 1.75f, 2f)
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = Color(0xFF151B17),
        title = { Text("Playback speed", color = NocturneColors.TextPrimary) },
        text = {
            Column {
                options.forEach { speed ->
                    Row(
                        Modifier.fillMaxWidth()
                            .clickable {
                                PlayerController.setSpeed(speed)
                                onDismiss()
                            }
                            .padding(vertical = 12.dp),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            if (speed == 1f) "Normal" else "${speed}×",
                            style = MaterialTheme.typography.bodyLarge,
                            color = if (speed == current) LocalAccent.current
                            else NocturneColors.TextPrimary
                        )
                        if (speed == current) {
                            Icon(
                                Icons.Filled.CheckCircle, contentDescription = null,
                                tint = LocalAccent.current, modifier = Modifier.size(20.dp)
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {},
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel", color = NocturneColors.TextSecondary) }
        }
    )
}


@Composable
private fun LyricsPreviewCard(
    hazeState: HazeState,
    onOpenLyrics: () -> Unit
) {
    val state by PlayerController.state.collectAsState()
    val song = state.current
    val lyricsStates by LyricsApi.states.collectAsState()
    val lyricsState = song?.let { lyricsStates[it.key] }
    val lyrics = (lyricsState as? LyricsState.Ready)?.lyrics

    // Prefetch already started when the song did; this just makes sure.
    LaunchedEffect(song?.key) {
        if (song != null) LyricsApi.ensure(song)
    }

    // Interpolated position so the preview line flips on the beat too.
    // Only the active line index is state, so the card recomposes when the
    // line changes — not 20x a second with the raw position.
    val latestState by androidx.compose.runtime.rememberUpdatedState(state)
    val latestLyrics by androidx.compose.runtime.rememberUpdatedState(lyrics)
    var activeLine by remember(song?.key) {
        androidx.compose.runtime.mutableIntStateOf(-1)
    }
    var previewPositionMs by remember(song?.key) {
        androidx.compose.runtime.mutableLongStateOf(0L)
    }
    LaunchedEffect(song?.key) {
        while (true) {
            val pos = PlayerController.livePositionMs(
                latestState, android.os.SystemClock.elapsedRealtime()
            )
            previewPositionMs = pos
            val idx = latestLyrics?.activeIndex(pos) ?: -1
            if (idx != activeLine) activeLine = idx
            kotlinx.coroutines.delay(100)
        }
    }

    val accent = LocalAccent.current
    Column(
        Modifier.fillMaxWidth()
            .glass(hazeState, RoundedCornerShape(24.dp), tint = accent.copy(alpha = 0.55f))
            .clickable { onOpenLyrics() }
            .padding(horizontal = 20.dp, vertical = 16.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(
                Icons.Filled.Lyrics, contentDescription = null,
                tint = Color.White, modifier = Modifier.size(20.dp)
            )
            Spacer(Modifier.width(10.dp))
            Text(
                "Lyrics",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                color = Color.White,
                modifier = Modifier.weight(1f)
            )
            Text(
                "Tap to expand",
                style = MaterialTheme.typography.labelMedium,
                color = Color.White.copy(alpha = 0.65f)
            )
        }
        Spacer(Modifier.height(12.dp))
        when {
            lyricsState == null || lyricsState is LyricsState.Loading -> Text(
                "Loading lyrics....",
                style = MaterialTheme.typography.bodyLarge,
                color = Color.White.copy(alpha = 0.7f)
            )
            lyricsState is LyricsState.NotFound || lyrics == null -> Text(
                "Lyrics not available for this song",
                style = MaterialTheme.typography.bodyLarge,
                color = Color.White.copy(alpha = 0.7f)
            )
            lyrics.isSynced -> {
                val lines = lyrics.synced
                val active = activeLine.coerceAtLeast(0)
                for (i in active until minOf(active + 3, lines.size)) {
                    val line = lines[i]
                    // Full line always — wraps, never dots.
                    // Active line gets word-by-word karaoke like the
                    // expanded lyrics: sung white, current word accent,
                    // upcoming dimmed. Lines without word timings split
                    // their duration evenly across words.
                    val annotated = if (i == active && line.text.isNotEmpty()) {
                        androidx.compose.ui.text.buildAnnotatedString {
                            val words = if (line.words.isNotEmpty()) {
                                line.words
                            } else {
                                val lineEnd = when {
                                    line.endMs > line.timeMs -> line.endMs
                                    i + 1 < lines.size -> lines[i + 1].timeMs
                                    else -> line.timeMs + 4000
                                }
                                val parts = line.text.split(" ")
                                    .filter { it.isNotEmpty() }
                                val span = (lineEnd - line.timeMs)
                                    .coerceAtLeast(1)
                                parts.mapIndexed { wi, part ->
                                    com.nocturne.app.data.LyricWord(
                                        timeMs = line.timeMs +
                                            span * wi / parts.size,
                                        endMs = line.timeMs +
                                            span * (wi + 1) / parts.size,
                                        text = part,
                                        spaceAfter = wi < parts.lastIndex
                                    )
                                }
                            }
                            for (word in words) {
                                val color = when {
                                    previewPositionMs >= word.endMs ->
                                        Color.White
                                    previewPositionMs >= word.timeMs -> accent
                                    else -> Color.White.copy(alpha = 0.45f)
                                }
                                withStyle(
                                    androidx.compose.ui.text.SpanStyle(
                                        color = color
                                    )
                                ) { append(word.text) }
                                if (word.spaceAfter) append(' ')
                            }
                        }
                    } else {
                        androidx.compose.ui.text.AnnotatedString(
                            line.text.ifEmpty { "♪" }
                        )
                    }
                    Text(
                        annotated,
                        style = MaterialTheme.typography.titleLarge,
                        fontFamily = LocalLyricsFont.current,
                        fontWeight = FontWeight.Bold,
                        color = if (i == active) Color.White
                        else Color.White.copy(alpha = 0.55f),
                        modifier = Modifier.padding(vertical = 3.dp)
                    )
                }
            }
            else -> {
                val preview = lyrics.plain.orEmpty().lines()
                    .filter { it.isNotBlank() }.take(3)
                preview.forEach { line ->
                    Text(
                        line,
                        style = MaterialTheme.typography.titleLarge,
                        fontFamily = LocalLyricsFont.current,
                        fontWeight = FontWeight.Bold,
                        color = Color.White.copy(alpha = 0.9f),
                        modifier = Modifier.padding(vertical = 3.dp)
                    )
                }
            }
        }
    }
}
