package com.nocturne.app.player

import android.content.Context
import android.net.Uri
import androidx.media3.database.StandaloneDatabaseProvider
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.ResolvingDataSource
import androidx.media3.datasource.cache.CacheDataSink
import androidx.media3.datasource.cache.CacheWriter
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.cache.LeastRecentlyUsedCacheEvictor
import androidx.media3.datasource.cache.NoOpCacheEvictor
import androidx.media3.datasource.cache.SimpleCache
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.offline.DownloadManager
import com.nocturne.app.data.Extractor
import com.nocturne.app.data.Library
import com.nocturne.app.data.Song
import com.nocturne.app.data.Source
import java.io.File
import java.net.URLDecoder
import java.net.URLEncoder
import java.util.concurrent.Executors

/**
 * URI scheme for unresolved songs:
 *   nocturne://youtube/<videoId>          (streaming quality)
 *   nocturne://soundcloud/<urlencoded>    (streaming quality)
 *   nocturnedl://youtube/<videoId>        (download quality)
 * ResolvingDataSource turns these into real stream URLs at load time
 * (blocking on the loader thread, cached in Extractor).
 */
object MediaSources {

    fun uriFor(song: Song, download: Boolean = false): Uri {
        val scheme = if (download) "nocturnedl" else "nocturne"
        return when (song.source) {
            Source.YOUTUBE -> Uri.parse("$scheme://youtube/${song.id}")
            Source.SOUNDCLOUD -> Uri.parse("$scheme://soundcloud/" + URLEncoder.encode(song.id, "UTF-8"))
        }
    }

    fun songStubFromUri(uri: Uri): Pair<Song, Boolean>? {
        val download = uri.scheme == "nocturnedl"
        if (uri.scheme != "nocturne" && !download) return null
        val host = uri.host ?: return null
        val path = uri.path?.removePrefix("/") ?: return null
        val song = when (host) {
            "youtube" -> Song(id = path, title = "", artist = "", source = Source.YOUTUBE)
            "soundcloud" -> Song(
                id = URLDecoder.decode(path, "UTF-8"), title = "", artist = "",
                source = Source.SOUNDCLOUD
            )
            else -> return null
        }
        return song to download
    }

    @Volatile private var streamCache: SimpleCache? = null
    @Volatile private var downloadCache: SimpleCache? = null
    @Volatile private var downloadManager: DownloadManager? = null

    fun streamCache(context: Context): SimpleCache =
        streamCache ?: synchronized(this) {
            streamCache ?: SimpleCache(
                File(context.cacheDir, "media-stream"),
                if (Library.cacheSizeMb < 0) NoOpCacheEvictor()
                else LeastRecentlyUsedCacheEvictor(Library.cacheSizeMb * 1024 * 1024),
                StandaloneDatabaseProvider(context)
            ).also { streamCache = it }
        }

    fun downloadCache(context: Context): SimpleCache =
        downloadCache ?: synchronized(this) {
            downloadCache ?: SimpleCache(
                File(context.filesDir, "media-downloads"),
                NoOpCacheEvictor(),
                StandaloneDatabaseProvider(context)
            ).also { downloadCache = it }
        }

    private fun resolvingFactory(context: Context): DataSource.Factory {
        val upstream = DefaultDataSource.Factory(
            context,
            OkHttpDataSource.Factory(Extractor.http)
                .setUserAgent("Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 Chrome/131.0 Mobile Safari/537.36")
        )
        return ResolvingDataSource.Factory(upstream) { dataSpec: DataSpec ->
            val stub = songStubFromUri(dataSpec.uri)
            if (stub == null) {
                dataSpec
            } else {
                val (song, download) = stub
                // Downloaded songs play straight from their file: no
                // network, no cache lookup mismatch, instant start.
                val downloaded = Downloads.downloadedFile(context, song)
                if (!download && downloaded.exists() && downloaded.length() > 0) {
                    return@Factory dataSpec.withUri(Uri.fromFile(downloaded))
                }
                val quality = if (download) Library.downloadQuality else Library.audioQuality
                val resolved = try {
                    Extractor.resolve(song, quality)
                } catch (e: Exception) {
                    Extractor.invalidate(song)
                    Extractor.resolve(song, quality) // one retry with fresh extraction
                }
                dataSpec.withUri(Uri.parse(resolved.url))
            }
        }
    }

    /** DataSource for playback: downloaded file -> stream cache -> network.
     * Downloaded songs bypass the stream cache completely, so they never
     * re-enter cache memory while playing. */
    fun playbackFactory(context: Context): DataSource.Factory {
        val cacheChain = cacheChainFactory(context)
        return DataSource.Factory {
            object : androidx.media3.datasource.BaseDataSource(true) {
                private var delegate: DataSource? = null
                override fun open(dataSpec: DataSpec): Long {
                    val stub = songStubFromUri(dataSpec.uri)
                    val file = stub?.let { (song, download) ->
                        if (download) null
                        else Downloads.downloadedFile(context, song)
                    }
                    val source = if (file != null && file.exists() &&
                        file.length() > 0
                    ) {
                        androidx.media3.datasource.FileDataSource()
                    } else {
                        cacheChain.createDataSource()
                    }
                    delegate = source
                    transferInitializing(dataSpec)
                    val length = source.open(
                        if (source is androidx.media3.datasource.FileDataSource)
                            dataSpec.withUri(Uri.fromFile(file!!))
                        else dataSpec
                    )
                    transferStarted(dataSpec)
                    return length
                }
                override fun read(
                    buffer: ByteArray, offset: Int, length: Int
                ): Int {
                    val read = delegate?.read(buffer, offset, length)
                        ?: androidx.media3.common.C.RESULT_END_OF_INPUT
                    if (read > 0) bytesTransferred(read)
                    return read
                }
                override fun getUri(): Uri? = delegate?.uri
                override fun close() {
                    delegate?.close()
                    delegate = null
                    transferEnded()
                }
            }
        }
    }

    private fun cacheChainFactory(context: Context): DataSource.Factory {
        val resolving = resolvingFactory(context)
        val withStreamCache = CacheDataSource.Factory()
            .setCache(streamCache(context))
            .setUpstreamDataSourceFactory(resolving)
            .setCacheWriteDataSinkFactory(
                CacheDataSink.Factory().setCache(streamCache(context))
            )
            .setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR)
        return CacheDataSource.Factory()
            .setCache(downloadCache(context))
            .setUpstreamDataSourceFactory(withStreamCache)
            .setCacheWriteDataSinkFactory(null) // playback never writes download cache
            .setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR)
    }

    fun downloadManager(context: Context): DownloadManager =
        downloadManager ?: synchronized(this) {
            downloadManager ?: DownloadManager(
                context.applicationContext,
                StandaloneDatabaseProvider(context),
                downloadCache(context),
                resolvingFactory(context),
                Executors.newFixedThreadPool(3)
            ).apply {
                maxParallelDownloads = 3
            }.also { downloadManager = it }
        }

    // ---- Full-song prefetch: the selected song is downloaded into the
    // stream cache in the background while it plays, so playback reads
    // from disk and never buffers mid-song. Current + next song only;
    // older prefetches are cancelled when the user moves on.
    private val prefetchJobs = HashMap<String, SegmentedFetch.Job>()
    private val prefetchPool = Executors.newFixedThreadPool(2)

    fun prefetchSongs(context: Context, songs: List<Song>) {
        val wanted = songs.map { it.key }.toSet()
        synchronized(prefetchJobs) {
            val stale = prefetchJobs.keys.filter { it !in wanted }
            stale.forEach { prefetchJobs.remove(it)?.cancel() }
        }
        for (song in songs) {
            // Downloaded songs live in download memory only: never
            // prefetch them back into the stream cache.
            val downloaded = Downloads.downloadedFile(context, song)
            if (downloaded.exists() && downloaded.length() > 0) continue
            val already = synchronized(prefetchJobs) {
                prefetchJobs.containsKey(song.key)
            }
            if (already) continue
            val job = SegmentedFetch.Job()
            synchronized(prefetchJobs) { prefetchJobs[song.key] = job }
            prefetchPool.execute {
                try {
                    val safe = song.key.map {
                        if (it.isLetterOrDigit()) it else '_'
                    }.joinToString("")
                    val temp = File(
                        File(context.cacheDir, "prefetch"), "$safe.audio"
                    )
                    val total = SegmentedFetch.fetchToFile(
                        song, Library.audioQuality, temp, job,
                        seedCache = streamCache(context),
                        seedKey = uriFor(song).toString()
                    )
                    if (total < 0) {
                        // HLS (SoundCloud): fall back to CacheWriter.
                        cacheWriterFallback(context, song, job)
                    } else if (!job.cancelled.get()) {
                        // Single-writer import into the stream cache:
                        // playback then reads the whole song from disk.
                        SegmentedFetch.importIntoCache(
                            temp, streamCache(context), uriFor(song).toString()
                        )
                        temp.delete()
                        Library.recordCachedLength(song, total)
                    }
                    if (!job.cancelled.get()) Library.recordCached(song)
                } catch (e: Exception) {
                    // Cancelled or network failed: playback still streams
                    // normally; a later play retries the prefetch.
                } finally {
                    synchronized(prefetchJobs) {
                        if (prefetchJobs[song.key] === job) {
                            prefetchJobs.remove(song.key)
                        }
                    }
                }
            }
        }
    }

    private fun cacheWriterFallback(context: Context, song: Song, job: SegmentedFetch.Job) {
        val dataSource = CacheDataSource.Factory()
            .setCache(streamCache(context))
            .setUpstreamDataSourceFactory(resolvingFactory(context))
            .setCacheWriteDataSinkFactory(
                CacheDataSink.Factory().setCache(streamCache(context))
            )
            .setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR)
            .createDataSource()
        val writer = CacheWriter(
            dataSource,
            DataSpec.Builder().setUri(uriFor(song)).build(),
            ByteArray(256 * 1024),
            null
        )
        Thread {
            while (!job.cancelled.get()) {
                Thread.sleep(500)
            }
            writer.cancel()
        }.apply { isDaemon = true }.start()
        writer.cache()
    }

    fun clearStreamCache(context: Context) {
        try {
            val cache = streamCache(context)
            cache.keys.toList().forEach { cache.removeResource(it) }
        } catch (e: Exception) { /* best effort */ }
        Library.clearCachedIndex()
    }

    fun streamCacheSize(context: Context): Long =
        try { streamCache(context).cacheSpace } catch (e: Exception) { 0L }
}
