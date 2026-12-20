package com.nocturne.app.data

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.Dispatcher
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder
import java.util.Base64
import java.util.concurrent.TimeUnit
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

data class LyricWord(
    val timeMs: Long,
    val endMs: Long,
    val text: String,
    val spaceAfter: Boolean = true
)

data class LyricLine(
    val timeMs: Long,
    val text: String,
    val endMs: Long = 0L,
    val words: List<LyricWord> = emptyList()
)

data class Lyrics(
    val plain: String?,
    val synced: List<LyricLine>,
    val source: String? = null,
    /** Higher wins when several providers answer: word-synced > line-synced > captions > plain. */
    val quality: Int = 0,
    val wordSynced: Boolean = false
) {
    val isSynced: Boolean get() = synced.isNotEmpty()

    /** Index of the line being sung at [positionMs], or -1 before the first line. */
    fun activeIndex(positionMs: Long): Int {
        if (synced.isEmpty()) return -1
        var lo = 0
        var hi = synced.lastIndex
        var ans = -1
        while (lo <= hi) {
            val mid = (lo + hi) ushr 1
            if (synced[mid].timeMs <= positionMs) {
                ans = mid
                lo = mid + 1
            } else {
                hi = mid - 1
            }
        }
        return ans
    }
}

sealed interface LyricsState {
    data object Loading : LyricsState
    data class Ready(val lyrics: Lyrics, val complete: Boolean) : LyricsState
    data class NotFound(val atMs: Long, val detail: String = "") : LyricsState
}

/**
 * Real-time multi-source lyrics, the way maintained clients (Metrolist) do it:
 * every provider is asked IN PARALLEL and the first good synced result is
 * published immediately, then upgraded in place if a better one lands
 * (word-synced BetterLyrics TTML > LRCLIB/KuGou line-synced > YouTube
 * captions > YouTube Music plain).
 *
 * v1.0.2 asked up to 8 LRCLIB URLs, then YouTube Music, then captions, all
 * sequentially with 20-30s timeouts, only after the lyrics screen opened —
 * and cached failures forever, so "Try again" could never retry. All three
 * are fixed here: parallel providers with short timeouts, prefetch the
 * moment a song starts (and the next song in queue), in-flight dedupe, and
 * failures are never cached as a final answer.
 */
object LyricsApi {

    // Lyrics must NEVER be able to crash playback: every entry point is
    // guarded and the scope swallows anything a provider throws.
    private val scope = CoroutineScope(
        SupervisorJob() + Dispatchers.IO + CoroutineExceptionHandler { _, _ -> }
    )
    private val jobs = HashMap<String, Job>()

    // One song's fetch at a time. v1.0.3 prefetched current + next together,
    // so two full provider waves raced stream extraction on song click.
    private val fetchMutex = Mutex()

    /** Per-request outcomes of the current fetch, shown if lyrics fail. */
    private val httpOutcomes: MutableList<String> =
        java.util.Collections.synchronizedList(mutableListOf<String>())

    private val _states = MutableStateFlow<Map<String, LyricsState>>(emptyMap())
    val states: StateFlow<Map<String, LyricsState>> = _states

    /**
     * Generous timeouts: lyrics share mobile-data bandwidth with the audio
     * stream itself, and provider payloads run 20-400KB. A 9s call timeout
     * (v1.0.4) killed downloads mid-flight on a ~1Mbps connection and every
     * provider reported "not available" for songs that plainly have lyrics.
     */
    private val http: OkHttpClient = Extractor.http.newBuilder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .callTimeout(25, TimeUnit.SECONDS)
        .dispatcher(Dispatcher().apply {
            maxRequests = 8
            maxRequestsPerHost = 4
        })
        .build()

    fun stateFor(song: Song): LyricsState? = _states.value[song.key]

    /**
     * Start fetching for [song] unless a fetch is already running or a
     * complete result is cached. [force] always refetches (Try again).
     * A previous NotFound older than 2 minutes also refetches on its own.
     */
    fun ensure(song: Song, force: Boolean = false, startDelayMs: Long = 0L) {
        if (song.title.isBlank()) return
        runCatching {
        synchronized(jobs) {
            val current = _states.value[song.key]
            if (!force) {
                when (current) {
                    is LyricsState.Loading -> return
                    is LyricsState.Ready -> if (current.complete) return
                    is LyricsState.NotFound ->
                        if (System.currentTimeMillis() - current.atMs < 120_000) return
                    null -> Unit
                }
                if (jobs[song.key]?.isActive == true) return
            }
            jobs[song.key]?.cancel()
            publish(song.key, LyricsState.Loading)
            jobs[song.key] = scope.launch {
                // Prefetch waits a beat so stream extraction and playback
                // start win the network/CPU on song click; a manual open or
                // refresh (startDelayMs = 0) still fetches immediately.
                if (startDelayMs > 0) delay(startDelayMs)
                fetchMutex.withLock { fetchProgressive(song) }
            }
        }
        }
    }

    /** Prefetch on song start / for the next queue item so lyrics are instant. */
    fun prefetch(song: Song?) {
        if (song != null) runCatching { ensure(song, startDelayMs = 2_000) }
    }

    private fun publish(key: String, state: LyricsState) {
        synchronized(_states) {
            val next = LinkedHashMap(_states.value)
            next[key] = state
            // Keep the cache bounded; drop oldest finished entries first.
            while (next.size > 60) {
                val victim = next.entries.firstOrNull { it.key != key && it.value !is LyricsState.Loading }
                    ?: break
                next.remove(victim.key)
            }
            _states.value = next
        }
    }

    private suspend fun fetchProgressive(song: Song) {
        try {
            fetchProgressiveInner(song)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            // A lyrics failure is a NotFound, never a crash.
            runCatching {
                val frames = e.stackTrace
                    .filter { it.className.startsWith("com.nocturne") }
                    .take(6)
                    .joinToString("\n") {
                        "  at " + it.className.substringAfterLast('.') + "." +
                            it.methodName + ":" + it.lineNumber
                    }
                publish(
                    song.key,
                    LyricsState.NotFound(
                        System.currentTimeMillis(),
                        "error: " + e.javaClass.name + " " + (e.message ?: "") +
                            (if (frames.isNotEmpty()) "\n" + frames else "") +
                            (if (httpOutcomes.isNotEmpty()) {
                                "\nhttp: " + httpOutcomes.distinct().joinToString(" · ")
                            } else "")
                    )
                )
            }
        }
    }

    private suspend fun fetchProgressiveInner(song: Song) {
        httpOutcomes.clear()
        val title = cleanTitle(song.title, song.artist)
        val artist = primaryArtist(song.artist)
        var best: Lyrics? = null
        var plainFallback: Lyrics? = null

        fun consider(candidate: Lyrics?) {
            if (candidate == null) return
            if (!candidate.isSynced && candidate.plain.isNullOrBlank()) return
            if (candidate.isSynced) {
                if (best == null || candidate.quality > best!!.quality) {
                    best = candidate
                    publish(song.key, LyricsState.Ready(candidate, complete = false))
                }
            } else if (plainFallback == null) {
                plainFallback = candidate
                if (best == null) {
                    publish(song.key, LyricsState.Ready(candidate, complete = false))
                }
            }
        }

        // Wave 1: every real provider at once. Results stream in as they land.
        coroutineScope {
            val channel = Channel<Lyrics?>(Channel.UNLIMITED)
            val providers: List<suspend () -> Lyrics?> = listOf(
                { betterLyrics(song, title, artist) },
                { lrclib(song, title, artist) },
                { kugou(song, title, artist) }
            )
            val running = providers.map { provider ->
                async {
                    val result = withTimeoutOrNull(25_000) {
                        runCatching { provider() }.getOrNull()
                    }
                    channel.trySend(result)
                }
            }
            repeat(providers.size) { consider(channel.receive()) }
            running.forEach { it.await() }
            channel.close()
        }

        // Wave 2: YouTube Music plain text and captions (heavy extractor
        // round-trip) run only when nobody had synced lyrics, so they never
        // race stream extraction on song click.
        if (best == null && song.source == Source.YOUTUBE) {
            val plain = withTimeoutOrNull(20_000) {
                runCatching {
                    InnerTube.lyrics(song.id)?.let { (text, credit) ->
                        Lyrics(text, emptyList(), credit ?: "YouTube Music", quality = 30)
                    }
                }.getOrNull()
            }
            consider(plain)
        }
        if (best == null) {
            val caps = withTimeoutOrNull(25_000) {
                runCatching {
                    Extractor.captions(song)?.let { raw ->
                        val lines = parseCaptions(raw)
                        if (lines.size >= 4) Lyrics(
                            plain = lines.joinToString("\n") { it.text },
                            synced = lines,
                            source = "YouTube captions",
                            quality = 55
                        ) else null
                    }
                }.getOrNull()
            }
            consider(caps)
        }

        val winner = best
        when {
            winner != null -> {
                // Merge YouTube Music's plain text in when the synced source
                // did not carry its own, so the plain view is never empty.
                val merged = if (winner.plain.isNullOrBlank() && plainFallback != null) {
                    winner.copy(plain = plainFallback!!.plain)
                } else winner
                publish(song.key, LyricsState.Ready(merged, complete = true))
            }
            plainFallback != null ->
                publish(song.key, LyricsState.Ready(plainFallback!!, complete = true))
            else -> publish(
                song.key,
                LyricsState.NotFound(
                    System.currentTimeMillis(),
                    httpOutcomes.distinct().joinToString(" · ")
                )
            )
        }
    }

    // ---------------- BetterLyrics (word-synced TTML) ----------------

    /**
     * BetterLyrics serves Apple-style TTML with per-word timing for songs its
     * cache already holds; uncached songs answer 401 without an API key and
     * simply fall through to LRCLIB/KuGou. The cache key includes album and
     * duration, and a song may be cached with or without the album, so both
     * variants race in parallel (proven live 2026-12-20: "Kesariya" is
     * cached album-less, "Shape of You" both ways).
     */
    private suspend fun betterLyrics(song: Song, title: String, artist: String): Lyrics? {
        if (artist.isBlank() || title.isBlank()) return null
        val variants = mutableListOf<String>()
        val base = "https://api.betterlyrics.org/getLyrics?s=" + enc(title) +
            "&a=" + enc(artist) +
            (if (song.durationSec > 0) "&d=" + song.durationSec else "") +
            (if (song.source == Source.YOUTUBE) "&videoId=" + enc(song.id) else "")
        variants.add(base)
        song.album?.takeIf { it.isNotBlank() }?.let { album ->
            variants.add(
                "https://api.betterlyrics.org/getLyrics?s=" + enc(title) +
                    "&a=" + enc(artist) + "&al=" + enc(album) +
                    (if (song.durationSec > 0) "&d=" + song.durationSec else "") +
                    (if (song.source == Source.YOUTUBE) "&videoId=" + enc(song.id) else "")
            )
        }
        return coroutineScope {
            val attempts = variants.map { url ->
                async {
                    runCatching {
                        val body = get(url) ?: return@async null
                        val ttml = JSONObject(body).optString("ttml")
                        if (ttml.isBlank()) null else parseTtml(ttml, song)
                    }.getOrNull()
                }
            }
            var found: Lyrics? = null
            for (attempt in attempts) {
                val result = attempt.await()
                if (result != null && found == null) found = result
            }
            found
        }
    }

    /**
     * TTML <p begin end><span begin end>word</span> …</p> -> word-timed lines.
     * Parsed with indexOf, not regex: a DOT_MATCHES_ALL lazy regex over a
     * 64KB TTML document is exactly the kind of backtracking load Android's
     * ICU regex handles badly.
     */
    fun parseTtml(ttml: String, song: Song? = null): Lyrics? {
        fun attr(tag: String, name: String): String? {
            val marker = name + "=\""
            val from = tag.indexOf(marker)
            if (from < 0) return null
            val valueStart = from + marker.length
            val valueEnd = tag.indexOf('"', valueStart)
            return if (valueEnd < 0) null else tag.substring(valueStart, valueEnd)
        }
        fun stripTags(fragment: String): String {
            val out = StringBuilder()
            var i = 0
            while (i < fragment.length) {
                if (fragment[i] == '<') {
                    val close = fragment.indexOf('>', i)
                    if (close < 0) break
                    i = close + 1
                } else {
                    out.append(fragment[i])
                    i++
                }
            }
            return out.toString()
        }

        val lines = mutableListOf<LyricLine>()
        var cursor = 0
        while (true) {
            val pStart = ttml.indexOf("<p ", cursor)
            val pStartBare = ttml.indexOf("<p>", cursor)
            val start = when {
                pStart < 0 -> pStartBare
                pStartBare < 0 -> pStart
                else -> min(pStart, pStartBare)
            }
            if (start < 0) break
            val tagEnd = ttml.indexOf('>', start)
            if (tagEnd < 0) break
            val pTag = ttml.substring(start, tagEnd)
            val close = ttml.indexOf("</p>", tagEnd)
            if (close < 0) break
            val inner = ttml.substring(tagEnd + 1, close)
            cursor = close + 4
            val begin = attr(pTag, "begin")?.let { parseTtmlTime(it) } ?: continue
            val end = attr(pTag, "end")?.let { parseTtmlTime(it) } ?: 0L

            val words = mutableListOf<LyricWord>()
            var spanCursor = 0
            while (true) {
                val spanStart = inner.indexOf("<span", spanCursor)
                if (spanStart < 0) break
                val spanTagEnd = inner.indexOf('>', spanStart)
                if (spanTagEnd < 0) break
                val spanTag = inner.substring(spanStart, spanTagEnd)
                val spanClose = inner.indexOf("</span>", spanTagEnd)
                if (spanClose < 0) break
                val between = inner.substring(spanCursor, spanStart)
                val rawText = inner.substring(spanTagEnd + 1, spanClose)
                spanCursor = spanClose + 7
                val wordBegin = attr(spanTag, "begin")?.let { parseTtmlTime(it) } ?: continue
                val wordEnd = attr(spanTag, "end")?.let { parseTtmlTime(it) } ?: wordBegin
                val text = decodeEntities(stripTags(rawText))
                if (text.isEmpty()) continue
                // A space in the markup between spans is a real word break;
                // syllable spans of one word sit directly against each other.
                if (words.isNotEmpty()) {
                    val prev = words.last()
                    words[words.lastIndex] = prev.copy(spaceAfter = between.contains(' '))
                }
                words.add(LyricWord(wordBegin, max(wordEnd, wordBegin), text, spaceAfter = false))
            }
            val text = if (words.isNotEmpty()) {
                buildString {
                    words.forEach { w ->
                        append(w.text)
                        if (w.spaceAfter) append(' ')
                    }
                }.trim()
            } else {
                decodeEntities(stripTags(inner))
                    .replace(Regex("""\s+"""), " ").trim()
            }
            if (text.isNotEmpty()) lines.add(LyricLine(begin, text, end, words))
        }
        if (lines.size < 4) return null
        val sorted = lines.sortedBy { it.timeMs }
        // Wrong-version guard: lyrics running far past the track are another cut.
        if (song != null && song.durationSec > 0) {
            val lastMs = sorted.maxOf { max(it.endMs, it.timeMs) }
            if (lastMs > (song.durationSec + 45) * 1000L) return null
        }
        return Lyrics(
            plain = sorted.joinToString("\n") { it.text },
            synced = sorted,
            source = "BetterLyrics",
            quality = 100,
            wordSynced = sorted.any { it.words.isNotEmpty() }
        )
    }

    private fun parseTtmlTime(raw: String): Long? {
        val t = raw.trim().removeSuffix("s")
        if (t.isEmpty()) return null
        val parts = t.split(":")
        return try {
            when (parts.size) {
                1 -> (parts[0].toDouble() * 1000).toLong()
                2 -> (parts[0].toLong() * 60 + parts[1].toDouble().toLong()) * 1000 +
                    ((parts[1].toDouble() % 1) * 1000).toLong()
                3 -> (parts[0].toLong() * 3600 + parts[1].toLong() * 60) * 1000 +
                    (parts[2].toDouble() * 1000).toLong()
                else -> null
            }
        } catch (e: Exception) {
            null
        }
    }

    // ---------------- LRCLIB (line-synced) ----------------

    /**
     * Exact lookup and structured search race in parallel (each ~0.8s live);
     * candidates from both are scored together on cleaned title, artist and
     * duration. Only if neither yields synced lyrics do looser title-only
     * searches run — the v1.0.2 chain ran all of these one after another.
     */
    private suspend fun lrclib(song: Song, title: String, artist: String): Lyrics? {
        val titles = titleVariants(song)
        val candidates = mutableListOf<JSONObject>()

        suspend fun fetchAll(urls: List<String>) {
            coroutineScope {
                val requests = urls.map { url -> async { get(url) } }
                for (request in requests) {
                    request.await()?.let { body ->
                        runCatching {
                            if (body.trimStart().startsWith("[")) {
                                val arr = JSONArray(body)
                                for (i in 0 until arr.length()) {
                                    candidates.add(arr.getJSONObject(i))
                                }
                            } else {
                                candidates.add(JSONObject(body))
                            }
                        }
                    }
                }
            }
        }

        fun searchUrl(track: String): String =
            "https://lrclib.net/api/search?track_name=" + enc(track) +
                (if (artist.isNotBlank()) "&artist_name=" + enc(artist) else "")

        // Wave A: exact lookup alone first — it is ~18KB, while a search
        // page is 100-400KB and shares bandwidth with the playing stream.
        // Search waves only run if the exact lookup has no synced result.
        if (artist.isNotBlank()) {
            fetchAll(
                listOf(
                    "https://lrclib.net/api/get?artist_name=" + enc(artist) +
                        "&track_name=" + enc(title) +
                        (if (song.durationSec > 0) "&duration=" + song.durationSec else "")
                )
            )
            pickBest(candidates, song, titles, artist)?.let { best ->
                if (best.isSynced) return best
            }
        }
        fetchAll(listOf(searchUrl(title)))
        pickBest(candidates, song, titles, artist)?.let { best ->
            if (best.isSynced) return best
        }

        // Wave B: the other readings of an ambiguous "A - B" upload title.
        val variantUrls = titles.filter { it != title }.map { searchUrl(it) }
        if (variantUrls.isNotEmpty()) {
            fetchAll(variantUrls)
            pickBest(candidates, song, titles, artist)?.let { best ->
                if (best.isSynced) return best
            }
        }

        // Wave C: looser queries — title alone, and full (uncleaned) metadata.
        val looseQueries = listOf(
            title,
            cleanTitle(song.title, song.artist) + " " + song.artist,
            song.title
        ).map { it.trim() }.filter { it.isNotEmpty() }.distinct()
        fetchAll(looseQueries.map { "https://lrclib.net/api/search?q=" + enc(it) })
        return pickBest(candidates, song, titles, artist)
    }

    /** Score candidates; reject instrumental/null entries and bad matches. */
    private fun pickBest(
        candidates: List<JSONObject>, song: Song, titles: List<String>, artist: String
    ): Lyrics? {
        // Score on metadata first and parse the LRC payload only for the top
        // few: a search page carries ~20 full lyric sheets, and parsing all
        // of them on every fetch is pure waste.
        val scored = mutableListOf<Pair<Double, JSONObject>>()
        for (o in candidates) {
            val hasSynced = !jsonString(o, "syncedLyrics").isNullOrBlank()
            val hasPlain = !jsonString(o, "plainLyrics").isNullOrBlank()
            if (!hasSynced && !hasPlain) continue
            val cTitle = cleanTitle(
                o.optString("trackName").ifEmpty { o.optString("name") },
                o.optString("artistName")
            )
            val cArtist = o.optString("artistName")
            val titleSim = titles.maxOfOrNull { similarity(it, cTitle) } ?: 0.0
            val artistSim = max(
                similarity(artist, primaryArtist(cArtist)),
                similarity(song.artist, cArtist)
            )
            val dur = o.optDouble("duration", 0.0)
            val durDiff = if (song.durationSec > 0 && dur > 0) abs(dur - song.durationSec) else -1.0
            val acceptable = titleSim >= 0.6 ||
                (titleSim >= 0.45 && artistSim >= 0.6) ||
                (titleSim >= 0.45 && durDiff in 0.0..8.0)
            if (!acceptable) continue
            val durScore = when {
                durDiff < 0 -> 0.3
                durDiff <= 3 -> 1.0
                durDiff <= 8 -> 0.8
                durDiff <= 20 -> 0.45
                durDiff <= 45 -> 0.15
                else -> -0.5
            }
            var score = titleSim * 3.0 + artistSim * 2.0 + durScore * 1.5
            if (hasSynced) score += 2.5
            if (o.optBoolean("instrumental")) score -= 5.0
            scored.add(score to o)
        }
        scored.sortByDescending { it.first }
        for ((score, o) in scored.take(5)) {
            if (score <= 1.2) break
            val parsed = parseLrclib(o) ?: continue
            return parsed.copy(
                quality = if (parsed.isSynced) {
                    80 + (score * 2).toInt().coerceIn(0, 15)
                } else 35
            )
        }
        return null
    }

    private fun parseLrclib(o: JSONObject): Lyrics? {
        val plain = jsonString(o, "plainLyrics")
        val syncedRaw = jsonString(o, "syncedLyrics")
        val synced = if (syncedRaw.isNullOrBlank()) emptyList() else parseLrc(syncedRaw)
        val cleanPlain = plain?.trim()?.takeIf { it.isNotEmpty() && !it.equals("null", true) }
            ?: synced.takeIf { it.isNotEmpty() }?.joinToString("\n") { it.text }
        if (cleanPlain.isNullOrEmpty() && synced.isEmpty()) return null
        return Lyrics(cleanPlain, synced, "LRCLIB")
    }

    /** org.json optString() returns the literal "null" for JSON null — guard it. */
    private fun jsonString(o: JSONObject, key: String): String? {
        if (!o.has(key) || o.isNull(key)) return null
        val v = o.optString(key)
        return if (v.isEmpty() || v.equals("null", true)) null else v
    }

    // ---------------- KuGou (line-synced) ----------------

    /**
     * KuGou's public lyrics search, as Metrolist uses it. Strong on Asian
     * catalogues where LRCLIB is thin. Candidates are scored on title,
     * artist and duration before the LRC payload is downloaded.
     */
    private fun kugou(song: Song, title: String, artist: String): Lyrics? {
        if (title.isBlank()) return null
        val keyword = if (artist.isNotBlank()) "$artist - $title" else title
        val searchUrl = "https://lyrics.kugou.com/search?ver=1&man=yes&client=mobi&keyword=" +
            enc(keyword) +
            (if (song.durationSec > 0) "&duration=" + (song.durationSec * 1000L) else "")
        val body = get(searchUrl) ?: return null
        val candidates = JSONObject(body).optJSONArray("candidates") ?: return null
        var best: JSONObject? = null
        var bestScore = Double.NEGATIVE_INFINITY
        for (i in 0 until candidates.length()) {
            val c = candidates.getJSONObject(i)
            val titleSim = titleVariants(song).maxOfOrNull {
                similarity(it, cleanTitle(c.optString("song"), c.optString("singer")))
            } ?: 0.0
            if (titleSim < 0.5) continue
            val artistSim = similarity(artist, primaryArtist(c.optString("singer")))
            val durMs = c.optLong("duration", 0L)
            val durDiffSec = if (song.durationSec > 0 && durMs > 0) {
                abs(durMs / 1000.0 - song.durationSec)
            } else -1.0
            val durScore = when {
                durDiffSec < 0 -> 0.3
                durDiffSec <= 3 -> 1.0
                durDiffSec <= 8 -> 0.8
                durDiffSec <= 20 -> 0.4
                else -> -0.5
            }
            val score = titleSim * 3.0 + artistSim * 2.0 + durScore * 1.5
            if (score > bestScore) {
                bestScore = score
                best = c
            }
        }
        val chosen = best ?: return null
        if (bestScore < 1.8) return null
        val id = chosen.optLong("id", 0L)
        val accessKey = chosen.optString("accesskey")
        if (id == 0L || accessKey.isBlank()) return null
        val downloadUrl = "https://lyrics.kugou.com/download?ver=1&client=pc&id=" + id +
            "&accesskey=" + enc(accessKey) + "&fmt=lrc&charset=utf8"
        val downloadBody = get(downloadUrl) ?: return null
        val content = JSONObject(downloadBody).optString("content")
        if (content.isBlank()) return null
        val lrc = try {
            String(Base64.getDecoder().decode(content), Charsets.UTF_8)
        } catch (e: Exception) {
            content
        }
        val lines = parseLrc(lrc)
        if (lines.size < 4) return null
        return Lyrics(
            plain = lines.joinToString("\n") { it.text },
            synced = lines,
            source = "KuGou",
            quality = 78 + (bestScore * 2).toInt().coerceIn(0, 14)
        )
    }

    // ---------------- Cleaning / similarity ----------------

    private val junkWords = listOf(
        "official video", "official audio", "official music video", "lyric video",
        "lyrics video", "full video", "full song", "audio song", "video song",
        "slowed", "reverb", "sped up", "speed up", "lofi", "lo-fi", "remix",
        "cover", "karaoke", "instrumental", "8d audio", "bass boosted",
        "whatsapp status", "status video", "hd", "4k", "remastered"
    )

    /** Remove every [open]…[close] segment, replacing it with a space. */
    private fun stripBracketed(text: String, open: Char, close: Char): String {
        val out = StringBuilder()
        var depth = 0
        for (ch in text) {
            when {
                ch == open -> {
                    if (depth == 0) out.append(' ')
                    depth++
                }
                ch == close && depth > 0 -> depth--
                depth == 0 -> out.append(ch)
            }
        }
        return out.toString()
    }

    /** Remove a junk phrase on word boundaries, case-insensitively. */
    private fun removePhrase(text: String, phrase: String): String {
        var result = text
        while (true) {
            val index = result.indexOf(phrase, ignoreCase = true)
            if (index < 0) return result
            val beforeOk = index == 0 || !result[index - 1].isLetterOrDigit()
            val afterIndex = index + phrase.length
            val afterOk = afterIndex >= result.length ||
                !result[afterIndex].isLetterOrDigit()
            if (!beforeOk || !afterOk) return result
            result = result.substring(0, index) + " " + result.substring(afterIndex)
        }
    }

    fun cleanTitle(raw: String, artist: String = ""): String {
        var t = raw
        // Drop bracketed segments: (LOFI), [Slowed+Reverb], (From "Jab We Met")…
        // Manual, not regex: Android's ICU regex engine rejected the brace
        // pattern the JVM accepts, which killed every fetch on-device.
        t = stripBracketed(t, '(', ')')
        t = stripBracketed(t, '[', ']')
        t = stripBracketed(t, '{', '}')
        // Everything after a pipe is upload junk: "Tum Se Hi | Jab We Met | …"
        t = t.substringBefore("|")
        // "Artist - Title" uploads: keep the part after the dash if long enough,
        // unless that tail is junk, in which case the head is the title.
        if (t.contains(" - ")) {
            val parts = t.split(" - ").map { it.trim() }.filter { it.isNotEmpty() }
            if (parts.size >= 2 && parts.last().length >= 3) {
                val head = parts.first()
                val tail = parts.drop(1).joinToString(" - ")
                t = when {
                    artist.isNotBlank() && similarity(head, primaryArtist(artist)) >= 0.7 -> tail
                    artist.isNotBlank() && similarity(tail, primaryArtist(artist)) >= 0.7 -> head
                    junkWords.any { tail.contains(it, true) } -> head
                    junkWords.any { head.contains(it, true) } -> tail
                    // Ambiguous dash ("Kesariya - Brahmastra" is title-movie,
                    // "Atif Aslam - Tu Jaane Na" is artist-title): keep the
                    // head as primary and let titleVariants() cover the tail
                    // in provider searches and match scoring.
                    else -> head
                }
            }
        }
        for (junk in junkWords) {
            t = removePhrase(t, junk)
        }
        t = t.replace(Regex("""(?i)\b(feat\.?|ft\.?|featuring)\b.*$"""), " ")
        t = t.replace(Regex("""[\"'“”‘’]"""), " ")
        t = t.replace(Regex("""\s+"""), " ").trim().trim('-', '–', '—', ':', ' ')
        // A leading artist name glued to the title ("Arijit Singh Kesariya").
        val primary = primaryArtist(artist)
        if (primary.isNotBlank() && t.length > primary.length + 2 &&
            t.startsWith(primary, ignoreCase = true)
        ) {
            t = t.substring(primary.length).trim().trim('-', '–', '—', ':', ' ')
        }
        return t.ifEmpty { raw.trim() }
    }

    /**
     * Every plausible title reading of a messy upload name: the cleaned
     * primary plus both sides of an ambiguous "A - B" dash. Providers search
     * and score against all of them, so title-movie and artist-title uploads
     * both match.
     */
    fun titleVariants(song: Song): List<String> {
        val primary = cleanTitle(song.title, song.artist)
        val variants = mutableListOf(primary)
        val beforePipe = stripBracketed(
            stripBracketed(song.title.substringBefore("|"), '(', ')'), '[', ']'
        )
        if (beforePipe.contains(" - ")) {
            for (part in beforePipe.split(" - ")) {
                val cleaned = cleanTitle(part.trim(), song.artist)
                if (cleaned.length >= 3) variants.add(cleaned)
            }
        }
        return variants.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
    }

    fun primaryArtist(raw: String): String {
        var a = raw.trim()
        a = a.replace(Regex("""(?i)\s*-\s*topic$"""), "")
        a = a.replace(Regex("""(?i)vevo$"""), "").trim()
        a = a.split(Regex("""(?i)\s*(,|&|\bx\b|\bfeat\.?\b|\bft\.?\b|\bwith\b)\s*"""))
            .firstOrNull()?.trim() ?: a
        return a.ifEmpty { raw.trim() }
    }

    private fun normalize(s: String): String {
        // Manual fold, no Normalizer/unicode-regex: those are Android ICU
        // surface area this does not need. Combining marks are dropped by
        // codepoint range; precomposed letters stay letters.
        val out = StringBuilder()
        for (ch in s.lowercase()) {
            when {
                ch == '&' -> out.append(" and ")
                ch.code in 0x300..0x36F -> Unit
                ch.isLetterOrDigit() -> out.append(ch)
                else -> out.append(' ')
            }
        }
        return out.toString().replace(Regex("""\s+"""), " ").trim()
    }

    private fun similarity(a: String, b: String): Double {
        val na = normalize(a)
        val nb = normalize(b)
        if (na.isEmpty() || nb.isEmpty()) return 0.0
        if (na == nb) return 1.0
        if (na.contains(nb) || nb.contains(na)) return 0.9
        val ta = na.split(" ").toSet()
        val tb = nb.split(" ").toSet()
        val inter = ta.intersect(tb).size.toDouble()
        val union = ta.union(tb).size.toDouble()
        val jaccard = if (union == 0.0) 0.0 else inter / union
        // Prefix agreement helps transliteration variants ("kesariyaa" etc.).
        var prefix = 0
        while (prefix < min(na.length, nb.length) && na[prefix] == nb[prefix]) prefix++
        val prefixScore = prefix.toDouble() / max(na.length, nb.length)
        return max(jaccard, prefixScore * 0.85)
    }

    // ---------------- Parsers ----------------

    private val lrcRegex = Regex("""\[(\d+):(\d+)(?:[.:](\d+))?\]""")
    private val lrcWordRegex = Regex("""<(\d+):(\d+)(?:[.:](\d+))?>""")
    private val lrcOffsetRegex = Regex("""(?i)\[offset:\s*([+-]?\d+)\s*\]""")

    fun parseLrc(raw: String): List<LyricLine> {
        // [offset:+500] shifts every line 500ms earlier (LRC convention).
        val offsetMs = lrcOffsetRegex.find(raw)?.groupValues?.get(1)?.toLongOrNull() ?: 0L
        val lines = mutableListOf<LyricLine>()
        for (line in raw.lines()) {
            val matches = lrcRegex.findAll(line).toList()
            if (matches.isEmpty()) continue
            val rawText = line.replace(lrcRegex, "").trim()
            // Enhanced LRC word tags: <mm:ss.xx>word <mm:ss.xx>word …
            val wordMatches = lrcWordRegex.findAll(rawText).toList()
            val words = mutableListOf<LyricWord>()
            if (wordMatches.isNotEmpty()) {
                for ((index, wm) in wordMatches.withIndex()) {
                    val start = lrcTimeMs(wm) - offsetMs
                    val textStart = wm.range.last + 1
                    val textEnd = if (index + 1 < wordMatches.size) {
                        wordMatches[index + 1].range.first
                    } else rawText.length
                    val segment = rawText.substring(textStart, textEnd)
                    val text = segment.trim()
                    if (text.isEmpty()) continue
                    words.add(
                        LyricWord(
                            timeMs = max(0L, start),
                            endMs = 0L,
                            text = text,
                            spaceAfter = segment.endsWith(' ') || index == wordMatches.lastIndex
                        )
                    )
                }
                for (i in words.indices) {
                    val end = if (i + 1 < words.size) words[i + 1].timeMs else words[i].timeMs + 800
                    words[i] = words[i].copy(endMs = max(end, words[i].timeMs))
                }
            }
            val text = rawText.replace(lrcWordRegex, "")
                .replace(Regex("""\s+"""), " ").trim()
            for (m in matches) {
                val timeMs = max(0L, lrcTimeMs(m) - offsetMs)
                // Word timings only belong to the first timestamp of a line.
                val lineWords = if (m == matches.first()) words else emptyList()
                lines.add(LyricLine(timeMs, text, words = lineWords))
            }
        }
        val sorted = lines.sortedBy { it.timeMs }
        // Fill line end times from the next line so the UI can animate progress.
        return sorted.mapIndexed { index, line ->
            if (line.endMs > line.timeMs) line
            else line.copy(
                endMs = if (index + 1 < sorted.size) sorted[index + 1].timeMs
                else line.timeMs + 4000
            )
        }
    }

    private fun lrcTimeMs(m: MatchResult): Long {
        val min = m.groupValues[1].toLong()
        val sec = m.groupValues[2].toLong()
        val fracRaw = m.groupValues[3]
        val fracMs = when (fracRaw.length) {
            0 -> 0L
            1 -> fracRaw.toLong() * 100
            2 -> fracRaw.toLong() * 10
            else -> fracRaw.take(3).toLong()
        }
        return min * 60_000 + sec * 1000 + fracMs
    }

    /** WebVTT / TTML / srv3 captions -> timed lines, deduped. */
    fun parseCaptions(raw: String): List<LyricLine> {
        val out = mutableListOf<LyricLine>()
        val vttTime = Regex("""(\d+):(\d+):(\d+)[.,](\d+)\s*-->\s*(\d+):(\d+):(\d+)[.,](\d+)""")
        val vttShort = Regex("""(\d+):(\d+)[.,](\d+)\s*-->\s*(\d+):(\d+)[.,](\d+)""")
        val lines = raw.lines()
        var i = 0
        while (i < lines.size) {
            val line = lines[i].trim()
            val mLong = vttTime.find(line)
            val mShort = if (mLong == null) vttShort.find(line) else null
            val m = mLong ?: mShort
            if (m != null) {
                val g = m.groupValues
                val (ms, endMs) = if (mLong != null) {
                    val start = (g[1].toLong() * 3600 + g[2].toLong() * 60 + g[3].toLong()) * 1000 +
                        g[4].padEnd(3, '0').take(3).toLong()
                    val end = (g[5].toLong() * 3600 + g[6].toLong() * 60 + g[7].toLong()) * 1000 +
                        g[8].padEnd(3, '0').take(3).toLong()
                    start to end
                } else {
                    val start = (g[1].toLong() * 60 + g[2].toLong()) * 1000 +
                        g[3].padEnd(3, '0').take(3).toLong()
                    val end = (g[4].toLong() * 60 + g[5].toLong()) * 1000 +
                        g[6].padEnd(3, '0').take(3).toLong()
                    start to end
                }
                val text = StringBuilder()
                i++
                while (i < lines.size && lines[i].isNotBlank()) {
                    text.append(lines[i].replace(Regex("""<[^>]+>"""), "").trim()).append(' ')
                    i++
                }
                val clean = decodeEntities(text.toString())
                    .replace(Regex("""\s+"""), " ").trim()
                if (clean.isNotEmpty() && out.lastOrNull()?.text != clean) {
                    out.add(LyricLine(ms, clean, endMs))
                }
                continue
            }
            i++
        }
        if (out.isNotEmpty()) return out.sortedBy { it.timeMs }
        // srv3/TTML XML: <text start="12.3" dur="..">line</text>
        val xmlText = Regex(
            """<text[^>]*start="([\d.]+)"(?:[^>]*dur="([\d.]+)")?[^>]*>(.*?)</text>""",
            RegexOption.DOT_MATCHES_ALL
        )
        for (m in xmlText.findAll(raw)) {
            val ms = (m.groupValues[1].toDoubleOrNull()?.times(1000))?.toLong() ?: continue
            val durMs = (m.groupValues[2].toDoubleOrNull()?.times(1000))?.toLong() ?: 0L
            val text = decodeEntities(m.groupValues[3].replace(Regex("""<[^>]+>"""), ""))
                .replace(Regex("""\s+"""), " ").trim()
            if (text.isNotEmpty() && out.lastOrNull()?.text != text) {
                out.add(LyricLine(ms, text, ms + durMs))
            }
        }
        return out.sortedBy { it.timeMs }
    }

    private fun decodeEntities(s: String): String = s
        .replace("&amp;", "&").replace("&lt;", "<").replace("&gt;", ">")
        .replace("&quot;", "\"").replace("&#39;", "'").replace("&apos;", "'")
        .replace("&nbsp;", " ")

    private fun get(url: String): String? {
        val host = runCatching { java.net.URI(url).host ?: "?" }.getOrDefault("?")
        fun attempt(client: OkHttpClient): Pair<String?, String> {
            return try {
                val req = Request.Builder().url(url)
                    .header("User-Agent", "GlassTune/1.9.7 (Android music player)")
                    .header("Lrclib-Client", "GlassTune v1.9.7")
                    .build()
                client.newCall(req).execute().use { r ->
                    val body = if (r.isSuccessful) r.body?.string() else null
                    body to ("$host:" + r.code)
                }
            } catch (e: Exception) {
                null to ("$host:" + e.javaClass.simpleName)
            }
        }
        val (body, outcome) = attempt(http)
        httpOutcomes.add(outcome)
        if (body != null) return body
        // Expected misses (401 uncached, 404 exact) are not transport
        // failures; anything else gets a second chance on the shared
        // client that already works for search/playback, then on
        // HttpURLConnection as a last resort.
        val code = outcome.substringAfterLast(':').toIntOrNull()
        if (code == 401 || code == 404) return null
        val (body2, outcome2) = attempt(Extractor.http)
        httpOutcomes.add("$outcome2(shared)")
        if (body2 != null) return body2
        return try {
            val conn = java.net.URL(url).openConnection() as java.net.HttpURLConnection
            conn.connectTimeout = 10_000
            conn.readTimeout = 20_000
            conn.setRequestProperty("User-Agent", "GlassTune/1.9.7 (Android music player)")
            conn.setRequestProperty("Lrclib-Client", "GlassTune v1.9.7")
            val text = if (conn.responseCode in 200..299) {
                conn.inputStream.bufferedReader().readText()
            } else null
            httpOutcomes.add("$host:" + conn.responseCode + "(urlconn)")
            text
        } catch (e: Exception) {
            httpOutcomes.add("$host:" + e.javaClass.simpleName + "(urlconn)")
            null
        }
    }

    private fun enc(s: String): String = URLEncoder.encode(s, "UTF-8")
}
