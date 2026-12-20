package com.nocturne.app.player

import android.content.ComponentName
import android.content.Context
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.google.common.util.concurrent.ListenableFuture
import com.google.common.util.concurrent.MoreExecutors
import com.nocturne.app.data.InnerTube
import com.nocturne.app.data.LyricsApi
import com.nocturne.app.data.Library
import com.nocturne.app.data.Song
import com.nocturne.app.data.Source
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * UI-facing playback state + actions over MediaController.
 * Queue, shuffle, repeat, radio autoplay, history recording, error retry.
 */
object PlayerController {

    private var controllerFuture: ListenableFuture<MediaController>? = null
    private var controller: MediaController? = null
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var positionJob: Job? = null
    private var radioJob: Job? = null
    private var lastRecordedKey: String? = null
    private var lastSong: Song? = null
    private var lastPositionMs: Long = 0
    private var lastDurationMs: Long = 0
    private var errorRetries = 0

    data class State(
        val current: Song? = null,
        val queue: List<Song> = emptyList(),
        val currentIndex: Int = -1,
        val isPlaying: Boolean = false,
        val isBuffering: Boolean = false,
        val positionMs: Long = 0,
        val durationMs: Long = 0,
        val shuffle: Boolean = false,
        val repeatMode: Int = Player.REPEAT_MODE_OFF,
        val speed: Float = 1f,
        val error: String? = null,
        /** elapsedRealtime when [positionMs] was sampled; lets the lyrics UI
         *  interpolate a frame-accurate position between ticker updates. */
        val positionSampledAtMs: Long = 0L
    )

    /**
     * Frame-accurate playback position: the last sampled position advanced by
     * wall-clock time while playing. This is what makes lyric lines flip on
     * the exact beat instead of up to a ticker interval late.
     */
    fun livePositionMs(state: State, nowElapsedMs: Long): Long {
        if (!state.isPlaying || state.positionSampledAtMs <= 0L) return state.positionMs
        val advanced = ((nowElapsedMs - state.positionSampledAtMs) * state.speed).toLong()
        val pos = state.positionMs + advanced.coerceAtLeast(0L)
        return if (state.durationMs > 0) pos.coerceAtMost(state.durationMs) else pos
    }

    private val _state = MutableStateFlow(State())
    val state: StateFlow<State> = _state

    /**
     * Narrow flows for list/root UI. Collecting the full [state] in the root
     * and in every song row recomposed the whole home list on every position
     * tick while a song played (v1.0.3 crash/jank on song click).
     */
    private val _hasCurrent = MutableStateFlow(false)
    val hasCurrent: StateFlow<Boolean> = _hasCurrent
    private val _currentKey = MutableStateFlow<String?>(null)
    val currentKey: StateFlow<String?> = _currentKey

    private var appContext: Context? = null

    fun connect(context: Context) {
        appContext = context.applicationContext
        if (controller != null || controllerFuture != null) return
        val token = SessionToken(context, ComponentName(context, PlaybackService::class.java))
        controllerFuture = MediaController.Builder(context, token).buildAsync().also { future ->
            future.addListener({
                try {
                    controller = future.get().also { c ->
                        c.addListener(playerListener)
                        syncFromController()
                        startPositionTicker()
                    }
                } catch (e: Exception) {
                    _state.value = _state.value.copy(error = "Player failed to start")
                }
            }, MoreExecutors.directExecutor())
        }
    }

    private val playerListener = object : Player.Listener {
        override fun onEvents(player: Player, events: Player.Events) {
            syncFromController()
        }

        override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
            errorRetries = 0
            // Learn from how the previous song ended: skipped early or finished.
            val prev = lastSong
            if (prev != null && lastDurationMs > 20_000) {
                val ratio = lastPositionMs.toDouble() / lastDurationMs
                when {
                    reason == Player.MEDIA_ITEM_TRANSITION_REASON_AUTO && ratio > 0.8 ->
                        Library.recordCompletion(prev)
                    ratio < 0.35 && lastPositionMs < 60_000 ->
                        Library.recordSkip(prev)
                    ratio > 0.85 -> Library.recordCompletion(prev)
                }
            }
            val song = MediaItems.songFrom(mediaItem)
            lastSong = song
            lastPositionMs = 0
            lastDurationMs = if (song != null && song.durationSec > 0) song.durationSec * 1000L else 0
            if (song != null && song.key != lastRecordedKey) {
                lastRecordedKey = song.key
                Library.recordPlay(song)
                Library.recordCached(song)
            }
            // Lyrics fetch starts the moment the song does (and for the next
            // song in queue), so opening lyrics is instant, Spotify-style.
            LyricsApi.prefetch(song)
            val c = controller
            if (c != null && c.currentMediaItemIndex + 1 < c.mediaItemCount) {
                LyricsApi.prefetch(MediaItems.songFrom(c.getMediaItemAt(c.currentMediaItemIndex + 1)))
            }
            appContext?.let { ctx ->
                val next = if (c != null && c.currentMediaItemIndex + 1 < c.mediaItemCount)
                    MediaItems.songFrom(c.getMediaItemAt(c.currentMediaItemIndex + 1))
                else null
                MediaSources.prefetchSongs(ctx, listOfNotNull(song, next))
            }
            maybeExtendRadio()
        }

        override fun onPlayerError(error: PlaybackException) {
            val c = controller ?: return
            val song = MediaItems.songFrom(c.currentMediaItem)
            if (song != null && errorRetries < 2) {
                errorRetries++
                com.nocturne.app.data.Extractor.invalidate(song)
                // Re-prepare current item with fresh extraction.
                val pos = c.currentPosition
                c.setMediaItem(MediaItems.fromSong(song), pos)
                c.prepare()
                c.play()
            } else {
                _state.value = _state.value.copy(
                    error = "Couldn't play ${song?.title ?: "this track"}. Tap next or try again."
                )
            }
        }

        override fun onPositionDiscontinuity(
            oldPosition: Player.PositionInfo,
            newPosition: Player.PositionInfo,
            reason: Int
        ) {
            // Seek / skip / repeat: lyrics must jump with the audio at once,
            // including while paused (the ticker alone never fires then).
            syncFromController()
        }

        override fun onPlaybackStateChanged(playbackState: Int) {
            if (playbackState == Player.STATE_ENDED) maybeExtendRadio(force = true)
        }
    }

    private fun syncFromController() {
        val c = controller ?: return
        val queue = (0 until c.mediaItemCount).mapNotNull { MediaItems.songFrom(c.getMediaItemAt(it)) }
        val current = MediaItems.songFrom(c.currentMediaItem)
        _hasCurrent.value = current != null
        _currentKey.value = current?.key
        _state.value = _state.value.copy(
            current = current,
            queue = queue,
            currentIndex = c.currentMediaItemIndex,
            isPlaying = c.isPlaying,
            isBuffering = c.playbackState == Player.STATE_BUFFERING,
            positionMs = c.currentPosition.coerceAtLeast(0),
            durationMs = if (c.duration > 0) c.duration else 0,
            shuffle = c.shuffleModeEnabled,
            repeatMode = c.repeatMode,
            speed = c.playbackParameters.speed,
            positionSampledAtMs = android.os.SystemClock.elapsedRealtime()
        )
    }

    private fun startPositionTicker() {
        positionJob?.cancel()
        positionJob = scope.launch {
            while (true) {
                // 250ms ticker: the lyrics UI interpolates position between
                // samples (livePositionMs), so line flips stay frame-accurate
                // without recomposing the player UI 10x a second. When paused
                // nothing is copied, so there is no recompose at all.
                delay(250)
                val c = controller ?: continue
                lastPositionMs = c.currentPosition.coerceAtLeast(0)
                if (c.duration > 0) lastDurationMs = c.duration
                val current = _state.value
                val pos = c.currentPosition.coerceAtLeast(0)
                val dur = if (c.duration > 0) c.duration else current.durationMs
                // Skip the copy when nothing moved (paused): the sampled-at
                // timestamp alone would otherwise recompose the UI 4x a second.
                if (pos != current.positionMs || dur != current.durationMs ||
                    c.isPlaying != current.isPlaying ||
                    (c.playbackState == Player.STATE_BUFFERING) != current.isBuffering
                ) {
                    _state.value = current.copy(
                        positionMs = pos,
                        durationMs = dur,
                        isPlaying = c.isPlaying,
                        isBuffering = c.playbackState == Player.STATE_BUFFERING,
                        positionSampledAtMs = android.os.SystemClock.elapsedRealtime()
                    )
                }
            }
        }
    }

    // ---- Actions ----

    fun playSongs(songs: List<Song>, startIndex: Int = 0, shuffle: Boolean = false) {
        val c = controller ?: return
        if (songs.isEmpty()) return
        _state.value = _state.value.copy(error = null)
        val items = songs.map { MediaItems.fromSong(it) }
        c.shuffleModeEnabled = shuffle
        c.setMediaItems(items, startIndex.coerceIn(0, songs.lastIndex), 0)
        c.prepare()
        c.play()
        lastRecordedKey = null
        val start = startIndex.coerceIn(0, songs.lastIndex)
        LyricsApi.prefetch(songs.getOrNull(start))
        appContext?.let { ctx ->
            MediaSources.prefetchSongs(
                ctx,
                listOfNotNull(songs.getOrNull(start), songs.getOrNull(start + 1))
            )
        }
        syncFromController()
    }

    fun playSong(song: Song) = playSongs(listOf(song))

    fun playNext(song: Song) {
        val c = controller ?: return
        if (c.mediaItemCount == 0) { playSong(song); return }
        c.addMediaItem(c.currentMediaItemIndex + 1, MediaItems.fromSong(song))
        syncFromController()
    }

    fun addToQueue(song: Song) {
        val c = controller ?: return
        if (c.mediaItemCount == 0) { playSong(song); return }
        c.addMediaItem(MediaItems.fromSong(song))
        syncFromController()
    }

    fun addAllToQueue(songs: List<Song>) {
        val c = controller ?: return
        if (c.mediaItemCount == 0) { playSongs(songs); return }
        c.addMediaItems(songs.map { MediaItems.fromSong(it) })
        syncFromController()
    }

    fun togglePlay() {
        val c = controller ?: return
        if (c.isPlaying) c.pause() else {
            if (c.playbackState == Player.STATE_IDLE) c.prepare()
            if (c.playbackState == Player.STATE_ENDED) c.seekTo(0)
            c.play()
        }
        syncFromController()
    }

    fun next() {
        val c = controller
        val cur = _state.value.current
        if (c != null && cur != null && c.duration > 20_000 &&
            c.currentPosition < c.duration * 0.35 && c.currentPosition < 60_000
        ) Library.recordSkip(cur)
        controller?.seekToNextMediaItem(); syncFromController()
    }
    fun previous() {
        val c = controller ?: return
        if (c.currentPosition > 3000) c.seekTo(0) else c.seekToPreviousMediaItem()
        syncFromController()
    }

    fun seekTo(ms: Long) {
        val target = ms.coerceAtLeast(0L)
        controller?.seekTo(target)
        // Optimistic position: MediaController.currentPosition still reports
        // the pre-seek value for a beat, which left the active lyric line
        // behind after tapping a line or skipping. Publish the target now;
        // the ticker/discontinuity sync confirms it from the player.
        _state.value = _state.value.copy(
            positionMs = target,
            positionSampledAtMs = android.os.SystemClock.elapsedRealtime()
        )
    }

    fun playQueueIndex(index: Int) {
        val c = controller ?: return
        if (index in 0 until c.mediaItemCount) {
            c.seekTo(index, 0)
            c.play()
        }
        syncFromController()
    }

    fun removeQueueItem(index: Int) {
        val c = controller ?: return
        if (index in 0 until c.mediaItemCount) c.removeMediaItem(index)
        syncFromController()
    }

    fun moveQueueItem(from: Int, to: Int) {
        val c = controller ?: return
        if (from in 0 until c.mediaItemCount && to in 0 until c.mediaItemCount) {
            c.moveMediaItem(from, to)
        }
        syncFromController()
    }

    /** Slide-to-remove on the miniplayer: stop and clear everything. */
    fun stopAndClear() {
        appContext?.let { MediaSources.prefetchSongs(it, emptyList()) }
        val c = controller ?: return
        c.stop()
        c.clearMediaItems()
        lastSong = null
        lastRecordedKey = null
        syncFromController()
    }

    fun clearQueueKeepingCurrent() {
        val c = controller ?: return
        val idx = c.currentMediaItemIndex
        // Remove after current, then before current.
        while (c.mediaItemCount > idx + 1) c.removeMediaItem(c.mediaItemCount - 1)
        while (c.currentMediaItemIndex > 0) c.removeMediaItem(0)
        syncFromController()
    }

    fun toggleShuffle() {
        val c = controller ?: return
        c.shuffleModeEnabled = !c.shuffleModeEnabled
        syncFromController()
    }

    fun cycleRepeat() {
        val c = controller ?: return
        c.repeatMode = when (c.repeatMode) {
            Player.REPEAT_MODE_OFF -> Player.REPEAT_MODE_ALL
            Player.REPEAT_MODE_ALL -> Player.REPEAT_MODE_ONE
            else -> Player.REPEAT_MODE_OFF
        }
        syncFromController()
    }

    fun setSpeed(speed: Float) {
        Library.fxTempo = speed
        AudioFx.changed()
        syncFromController()
    }

    fun clearError() {
        _state.value = _state.value.copy(error = null)
    }

    /** Radio autoplay: when near queue end, append related songs. */
    private fun maybeExtendRadio(force: Boolean = false) {
        if (!Library.autoplayRadio) return
        val c = controller ?: return
        val remaining = c.mediaItemCount - c.currentMediaItemIndex - 1
        if (!force && remaining > 2) return
        if (c.repeatMode == Player.REPEAT_MODE_ONE) return
        val seed = MediaItems.songFrom(c.currentMediaItem) ?: return
        if (radioJob?.isActive == true) return
        radioJob = scope.launch {
            try {
                val existing = _state.value.queue.map { it.key }.toSet() + seed.key
                val related = withContext(Dispatchers.IO) {
                    val pool = mutableListOf<Song>()
                    if (seed.source == Source.YOUTUBE) {
                        pool += runCatching { InnerTube.radio(seed.id) }.getOrDefault(emptyList())
                    } else {
                        // SoundCloud seed: similar tracks by artist/title search.
                        pool += runCatching {
                            InnerTube.searchSoundCloud(seed.artist)
                        }.getOrDefault(emptyList())
                        pool += runCatching {
                            InnerTube.search(seed.title, InnerTube.SearchFilter.SONGS).songs
                        }.getOrDefault(emptyList())
                    }
                    // Blend in the user's taste: radio from a loved/top song and
                    // more from a top artist, so autoplay drifts toward their
                    // interests instead of only the seed's neighbourhood.
                    if (Library.hasTaste) {
                        val tasteSeed = (Library.liked.value + Library.topSongs(10))
                            .firstOrNull { it.source == Source.YOUTUBE && it.key != seed.key }
                        if (tasteSeed != null) {
                            pool += runCatching { InnerTube.radio(tasteSeed.id) }
                                .getOrDefault(emptyList()).take(15)
                        }
                        val topArtist = Library.topArtistNames(3)
                            .firstOrNull { !it.equals(seed.artist, true) }
                        if (topArtist != null) {
                            pool += runCatching {
                                InnerTube.search(topArtist, InnerTube.SearchFilter.SONGS).songs
                            }.getOrDefault(emptyList()).take(8)
                        }
                    }
                    pool.distinctBy { it.key }
                }
                // Rank by taste, drop repeatedly-skipped songs, keep fresh.
                val fresh = Library.rankSongs(related, existing)
                    .filter { Library.skipCount(it) < 2 }
                    .take(20)
                if (fresh.isNotEmpty()) {
                    controller?.addMediaItems(fresh.map { MediaItems.fromSong(it) })
                    syncFromController()
                    if (force && controller?.playbackState == Player.STATE_ENDED) {
                        controller?.seekToNextMediaItem()
                        controller?.play()
                    }
                }
            } catch (e: Exception) {
                // Radio is best-effort; queue simply ends.
            }
        }
    }

    /** Start radio from a song (replaces queue with song + related). */
    fun startRadio(song: Song) {
        playSongs(listOf(song))
        radioJob?.cancel()
        radioJob = scope.launch {
            try {
                val related = withContext(Dispatchers.IO) { InnerTube.radio(song.id) }
                val fresh = Library.rankSongs(related, setOf(song.key))
                    .filter { Library.skipCount(it) < 2 }
                    .take(30)
                if (fresh.isNotEmpty()) {
                    controller?.addMediaItems(fresh.map { MediaItems.fromSong(it) })
                    syncFromController()
                }
            } catch (e: Exception) { /* best effort */ }
        }
    }
}
