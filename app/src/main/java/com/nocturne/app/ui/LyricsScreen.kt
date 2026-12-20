package com.nocturne.app.ui

import android.os.SystemClock
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.DragInteraction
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
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.MyLocation
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.nocturne.app.data.LyricLine
import com.nocturne.app.data.Lyrics
import com.nocturne.app.data.LyricsApi
import com.nocturne.app.data.LyricsState
import com.nocturne.app.player.PlayerController
import dev.chrisbanes.haze.HazeState
import kotlinx.coroutines.delay
import kotlin.math.abs

/**
 * Spotify-style synced lyrics:
 *  - fetch starts when the song starts (prefetch), results stream in from
 *    parallel providers and upgrade in place (word-sync when available)
 *  - position is interpolated between player samples, so the active line
 *    flips on the beat, not up to half a second late
 *  - tap any line to seek there (and play); seeking/skipping while paused
 *    moves the highlight instantly
 *  - auto-scroll keeps the active line in the upper-middle; dragging the
 *    list pauses auto-scroll for a few seconds, with a jump-back pill
 */
@Composable
fun LyricsScreen(
    hazeState: HazeState,
    onBack: () -> Unit,
    bottomPadding: Dp
) {
    val state by PlayerController.state.collectAsState()
    val song = state.current
    val lyricsStates by LyricsApi.states.collectAsState()
    val lyricsState = song?.let { lyricsStates[it.key] }
    val lyrics = (lyricsState as? LyricsState.Ready)?.lyrics

    LaunchedEffect(song?.key) {
        if (song != null) LyricsApi.ensure(song)
    }

    // Interpolated position, refreshed at 20Hz. State only changes when the
    // value actually moved, so a paused song costs no recompositions.
    val latestState by rememberUpdatedState(state)
    var positionMs by remember(song?.key) { mutableLongStateOf(state.positionMs) }
    LaunchedEffect(song?.key) {
        while (true) {
            val pos = PlayerController.livePositionMs(
                latestState, SystemClock.elapsedRealtime()
            )
            if (pos != positionMs) positionMs = pos
            delay(50)
        }
    }

    val synced = lyrics?.synced ?: emptyList()
    val activeIndex = lyrics?.activeIndex(positionMs) ?: -1
    // A synthetic intro row keeps the first line from hugging the top during
    // a long instrumental opening, like Spotify's bouncing dots.
    val hasIntro = synced.isNotEmpty() && synced.first().timeMs > 3_000
    val listState = rememberLazyListState()
    var holdUntilMs by remember(song?.key) { mutableLongStateOf(0L) }
    var previousActive by remember(song?.key) { mutableIntStateOf(Int.MIN_VALUE) }
    var scrollNonce by remember { mutableIntStateOf(0) }

    // Dragging the list holds auto-scroll; it resumes a few seconds after
    // the finger lifts (or immediately via the jump-back pill).
    LaunchedEffect(listState, song?.key) {
        listState.interactionSource.interactions.collect { interaction ->
            when (interaction) {
                is DragInteraction.Start -> holdUntilMs = Long.MAX_VALUE
                is DragInteraction.Stop, is DragInteraction.Cancel ->
                    holdUntilMs = SystemClock.elapsedRealtime() + 3_500
            }
        }
    }

    LaunchedEffect(activeIndex, synced.size, holdUntilMs, scrollNonce) {
        if (synced.isEmpty()) return@LaunchedEffect
        val target = (if (activeIndex < 0) 0 else activeIndex) + if (hasIntro) 1 else 0
        val holdRemaining = holdUntilMs - SystemClock.elapsedRealtime()
        if (holdRemaining > 0) {
            if (holdRemaining < 60_000) {
                delay(holdRemaining)
            } else {
                return@LaunchedEffect
            }
        }
        val viewport = listState.layoutInfo.viewportSize.height
        // Active line sits in the upper-middle, with sung lines above it.
        val offset = if (viewport > 0) -(viewport * 0.36f).toInt() else -240
        val jumped = previousActive == Int.MIN_VALUE || abs(activeIndex - previousActive) > 3
        previousActive = activeIndex
        if (jumped) {
            listState.scrollToItem(target, offset)
        } else {
            listState.animateScrollToItem(target, offset)
        }
    }

    val accent = LocalAccent.current
    Box(Modifier.fillMaxSize().background(Color.Black)) {
        if (!song?.thumbnail.isNullOrEmpty()) {
            AsyncImage(
                model = song!!.thumbnail,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize().blur(70.dp)
            )
            Box(
                Modifier.fillMaxSize().background(
                    Brush.verticalGradient(
                        listOf(
                            Color.Black.copy(alpha = 0.55f),
                            Color.Black.copy(alpha = 0.85f),
                            Color.Black
                        )
                    )
                )
            )
        }

        Column(Modifier.fillMaxSize().padding(top = 48.dp)) {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    Modifier.size(42.dp).glass(hazeState, CircleShape)
                        .clickable { onBack() },
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back",
                        tint = Color.White, modifier = Modifier.size(22.dp)
                    )
                }
                Spacer(Modifier.width(16.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        song?.title ?: "Lyrics",
                        style = MaterialTheme.typography.titleMedium,
                        color = Color.White,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        song?.artist ?: "",
                        style = MaterialTheme.typography.bodySmall,
                        color = NocturneColors.TextSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                if (song != null) {
                    Box(
                        Modifier.size(42.dp).glass(hazeState, CircleShape)
                            .clickable { LyricsApi.ensure(song, force = true) },
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            Icons.Filled.Refresh, contentDescription = "Refetch lyrics",
                            tint = Color.White, modifier = Modifier.size(20.dp)
                        )
                    }
                }
            }

            Spacer(Modifier.height(10.dp))

            Box(Modifier.fillMaxSize()) {
                when {
                    song == null -> EmptyState(
                        "Nothing playing", "Play a song to see its lyrics."
                    )
                    lyricsState == null || lyricsState is LyricsState.Loading -> {
                        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            Text(
                                "Loading lyrics....",
                                style = MaterialTheme.typography.bodyLarge,
                                color = Color.White.copy(alpha = 0.7f)
                            )
                        }
                    }
                    lyricsState is LyricsState.NotFound -> {
                        EmptyState(
                            "Lyrics not available for this song",
                            "We checked BetterLyrics, LRCLIB, KuGou, " +
                                "YouTube Music and captions.",
                            actionText = "Try again",
                            onAction = { LyricsApi.ensure(song, force = true) }
                        )
                    }
                    synced.isNotEmpty() -> {
                        LazyColumn(
                            state = listState,
                            modifier = Modifier.fillMaxSize(),
                            contentPadding = PaddingValues(
                                start = 28.dp, end = 28.dp,
                                top = 24.dp, bottom = bottomPadding + 160.dp
                            )
                        ) {
                            if (hasIntro) {
                                item(key = "intro") {
                                    IntroDots(active = activeIndex < 0, accent = accent)
                                }
                            }
                            itemsIndexed(
                                synced,
                                key = { index, line -> "$index-${line.timeMs}" }
                            ) { index, line ->
                                LyricLineRow(
                                    line = line,
                                    active = index == activeIndex,
                                    sung = index < activeIndex,
                                    positionMs = positionMs,
                                    accent = accent,
                                    onTap = {
                                        PlayerController.seekTo(line.timeMs)
                                        if (!latestState.isPlaying) {
                                            PlayerController.togglePlay()
                                        }
                                        holdUntilMs = 0L
                                        scrollNonce++
                                    }
                                )
                            }
                        }

                        // Jump back to the line being sung after manual scrolling.
                        if (holdUntilMs > SystemClock.elapsedRealtime() && activeIndex >= 0) {
                            Row(
                                Modifier.align(Alignment.BottomCenter)
                                    .padding(bottom = bottomPadding + 24.dp)
                                    .clip(RoundedCornerShape(50))
                                    .background(accent)
                                    .clickable {
                                        holdUntilMs = 0L
                                        scrollNonce++
                                    }
                                    .padding(horizontal = 18.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(
                                    Icons.Filled.MyLocation,
                                    contentDescription = null,
                                    tint = Color.Black,
                                    modifier = Modifier.size(18.dp)
                                )
                                Spacer(Modifier.width(8.dp))
                                Text(
                                    "Jump to current line",
                                    style = MaterialTheme.typography.labelLarge,
                                    fontWeight = FontWeight.Bold,
                                    color = Color.Black
                                )
                            }
                        }
                    }
                    else -> {
                        Column(
                            Modifier.fillMaxSize().verticalScroll(rememberScrollState())
                                .padding(horizontal = 28.dp)
                                .padding(bottom = bottomPadding + 40.dp)
                        ) {
                            Text(
                                lyrics?.plain?.takeIf { !it.equals("null", true) } ?: "",
                                style = MaterialTheme.typography.titleLarge,
                                fontFamily = LocalLyricsFont.current,
                                fontWeight = FontWeight.SemiBold,
                                color = Color.White.copy(alpha = 0.88f),
                                lineHeight = MaterialTheme.typography.titleLarge.lineHeight * 1.5f
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun IntroDots(active: Boolean, accent: Color) {
    val alpha by animateFloatAsState(
        targetValue = if (active) 1f else 0.35f,
        animationSpec = tween(400),
        label = "introAlpha"
    )
    Text(
        "♪  ♪  ♪",
        style = MaterialTheme.typography.headlineMedium,
        fontWeight = FontWeight.Bold,
        color = accent.copy(alpha = alpha),
        modifier = Modifier.fillMaxWidth().padding(vertical = 12.dp)
    )
}

@Composable
private fun LyricLineRow(
    line: LyricLine,
    active: Boolean,
    sung: Boolean,
    positionMs: Long,
    accent: Color,
    onTap: () -> Unit
) {
    val alpha by animateFloatAsState(
        targetValue = when {
            active -> 1f
            sung -> 0.34f
            else -> 0.58f
        },
        animationSpec = tween(350),
        label = "lineAlpha"
    )
    val scale by animateFloatAsState(
        targetValue = if (active) 1f else 0.965f,
        animationSpec = tween(350, easing = FastOutSlowInEasing),
        label = "lineScale"
    )

    val text = when {
        line.text.isEmpty() -> buildAnnotatedString { append("♪") }
        active && line.words.isNotEmpty() -> buildAnnotatedString {
            // Word-by-word karaoke: sung words white, the word being sung in
            // accent, upcoming words dimmed — the Spotify/Apple treatment.
            for (word in line.words) {
                val color = when {
                    positionMs >= word.endMs -> Color.White
                    positionMs >= word.timeMs -> accent
                    else -> Color.White.copy(alpha = 0.45f)
                }
                withStyle(SpanStyle(color = color)) { append(word.text) }
                if (word.spaceAfter) append(' ')
            }
        }
        else -> buildAnnotatedString { append(line.text) }
    }

    Text(
        text,
        style = MaterialTheme.typography.headlineMedium,
        fontFamily = LocalLyricsFont.current,
        fontWeight = FontWeight.Bold,
        color = Color.White.copy(alpha = alpha),
        modifier = Modifier.fillMaxWidth()
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
                transformOrigin = TransformOrigin(0f, 0.5f)
            }
            .clip(RoundedCornerShape(12.dp))
            .clickable { onTap() }
            .padding(vertical = 10.dp, horizontal = 2.dp)
    )
}
