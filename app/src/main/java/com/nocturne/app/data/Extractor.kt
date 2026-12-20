package com.nocturne.app.data

import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.RequestBody.Companion.toRequestBody
import org.schabi.newpipe.extractor.NewPipe
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.downloader.Downloader
import org.schabi.newpipe.extractor.downloader.Request
import org.schabi.newpipe.extractor.downloader.Response
import org.schabi.newpipe.extractor.exceptions.ReCaptchaException
import org.schabi.newpipe.extractor.stream.AudioStream
import org.schabi.newpipe.extractor.stream.StreamInfo
import java.io.IOException
import java.util.concurrent.TimeUnit

/**
 * Stream extraction via NewPipeExtractor (YouTube + SoundCloud).
 * Proven live 2026-12-17: YT itag 251 opus 160k -> HTTP 206 audio/webm;
 * SoundCloud M4A HLS -> HTTP 200.
 */
object Extractor {

    val http: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .build()

    @Volatile
    private var initialized = false

    fun init() {
        if (initialized) return
        synchronized(this) {
            if (initialized) return
            NewPipe.init(object : Downloader() {
                @Throws(IOException::class, ReCaptchaException::class)
                override fun execute(request: Request): Response {
                    val body = request.dataToSend()?.toRequestBody("application/json".toMediaType())
                    val builder = okhttp3.Request.Builder()
                        .url(request.url())
                        .method(request.httpMethod(), body)
                    for ((name, values) in request.headers()) {
                        for (v in values) builder.addHeader(name, v)
                    }
                    http.newCall(builder.build()).execute().use { r ->
                        val respBody = r.body?.string() ?: ""
                        val headers = HashMap<String, List<String>>()
                        for (name in r.headers.names()) headers[name] = r.headers(name)
                        return Response(r.code, r.message, headers, respBody, r.request.url.toString())
                    }
                }
            })
            initialized = true
        }
    }

    data class ResolvedStream(
        val url: String,
        val isHls: Boolean,
        val bitrate: Int,
        val codec: String?
    )

    private val cache = HashMap<String, Pair<Long, ResolvedStream>>()
    private const val CACHE_MS = 5 * 60 * 60 * 1000L // stream URLs live ~6h

    /**
     * Resolve a playable audio stream. Blocking — call on IO dispatcher.
     * @param qualityPref "best" | "medium" | "low"
     */
    fun resolve(song: Song, qualityPref: String): ResolvedStream {
        init()
        val key = song.source.name + ":" + song.id + ":" + qualityPref
        synchronized(cache) {
            cache[key]?.let { (ts, stream) ->
                if (System.currentTimeMillis() - ts < CACHE_MS) return stream
            }
        }
        val info: StreamInfo = when (song.source) {
            Source.YOUTUBE -> StreamInfo.getInfo(
                ServiceList.YouTube,
                "https://www.youtube.com/watch?v=${song.id}"
            )
            Source.SOUNDCLOUD -> StreamInfo.getInfo(ServiceList.SoundCloud, song.id)
        }
        val audios = info.audioStreams.filter { !it.content.isNullOrEmpty() }
        if (audios.isEmpty()) throw IOException("No audio streams for ${song.title}")
        val picked = pick(audios, qualityPref)
        val url = picked.content
        val resolved = ResolvedStream(
            url = url,
            isHls = url.contains(".m3u8") || picked.format?.name?.contains("HLS") == true,
            bitrate = picked.averageBitrate,
            codec = picked.codec
        )
        synchronized(cache) { cache[key] = System.currentTimeMillis() to resolved }
        return resolved
    }

    private fun pick(audios: List<AudioStream>, qualityPref: String): AudioStream {
        val sorted = audios.sortedBy { it.averageBitrate }
        return when (qualityPref) {
            "low" -> sorted.first()
            "medium" -> sorted.firstOrNull { it.averageBitrate in 90..140 } ?: sorted[sorted.size / 2]
            else -> sorted.last() // best
        }
    }

    /** Caption/subtitle track content (VTT or TTML-ish) as last-resort lyrics. */
    fun captions(song: Song): String? {
        if (song.source != Source.YOUTUBE) return null
        init()
        val info = StreamInfo.getInfo(ServiceList.YouTube, "https://www.youtube.com/watch?v=${song.id}")
        val subs = info.subtitles ?: return null
        if (subs.isEmpty()) return null
        // Prefer Hindi/English, non-auto-generated first.
        fun score(lang: String?, auto: Boolean): Int {
            val l = (lang ?: "").lowercase()
            var sc = when {
                l.startsWith("hi") -> 0
                l.startsWith("en") -> 1
                else -> 3
            }
            if (auto) sc += 2
            return sc
        }
        val picked = subs.filter { !it.content.isNullOrEmpty() }
            .minByOrNull { score(it.languageTag, it.isAutoGenerated) } ?: return null
        val req = okhttp3.Request.Builder().url(picked.content)
            .header("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 Chrome/131.0 Safari/537.36")
            .build()
        return http.newCall(req).execute().use { r ->
            if (!r.isSuccessful) null else r.body?.string()?.ifBlank { null }
        }
    }

    fun invalidate(song: Song) {
        synchronized(cache) { cache.keys.removeAll { it.contains(song.id) } }
    }
}
