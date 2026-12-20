package com.nocturne.app.player

import android.net.Uri
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.cache.Cache
import androidx.media3.datasource.cache.CacheDataSink
import com.nocturne.app.data.Extractor
import com.nocturne.app.data.Song
import okhttp3.Request
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

/**
 * Fast full-song fetching — the playback/download backend.
 *
 * googlevideo throttles one long progressive GET to roughly the song's
 * bitrate (~50 KB/s). The proven fix (NewPipe's model) is segmented
 * downloading: small Range requests in parallel, each unthrottled.
 *
 * Chunks land in a plain file via RandomAccessFile (parallel writes at
 * exact offsets — no concurrent SimpleCache writers, which is fragile).
 * A sidecar bitmap records finished chunks, so an interrupted fetch
 * resumes instead of restarting, and ranges already in the stream
 * cache seed the file so a played song is never downloaded again.
 */
object SegmentedFetch {

    private const val CHUNK = 512 * 1024L
    private const val PARALLEL = 6
    private const val UA =
        "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 Chrome/131.0 Mobile Safari/537.36"

    class Job {
        val cancelled = AtomicBoolean(false)
        fun cancel() = cancelled.set(true)
    }

    /**
     * Fetch [song] fully into [dest] (via dest.part + bitmap, renamed on
     * completion). [seedCache]/[seedKey] optionally pre-fill ranges the
     * stream cache already holds. Blocking; background thread only.
     * Returns total bytes, or -1 for HLS (caller falls back).
     */
    fun fetchToFile(
        song: Song,
        quality: String,
        dest: File,
        job: Job,
        seedCache: Cache? = null,
        seedKey: String? = null,
        onProgress: (Float) -> Unit = {}
    ): Long {
        if (dest.exists() && dest.length() > 0) {
            onProgress(1f)
            return dest.length()
        }
        val resolved = Extractor.resolve(song, quality)
        if (resolved.isHls) return -1
        val total = probeLength(resolved.url)
            ?: throw IOException("Could not read stream length (HTTP probe failed)")
        if (total <= 0) throw IOException("Empty stream")

        dest.parentFile?.mkdirs()
        val part = File(dest.parentFile, dest.name + ".part")
        val bitmapFile = File(dest.parentFile, dest.name + ".bitmap")
        val chunkCount = ((total + CHUNK - 1) / CHUNK).toInt()
        val done = BooleanArray(chunkCount)

        // Resume: trust the bitmap only if the part file matches size.
        if (part.exists() && part.length() == total && bitmapFile.exists()) {
            val saved = bitmapFile.readText().trim()
            if (saved.length == chunkCount) {
                for (i in 0 until chunkCount) done[i] = saved[i] == '1'
            }
        }

        val raf = RandomAccessFile(part, "rw")
        try {
            if (raf.length() != total) raf.setLength(total)

            // Seed from stream cache: copy held spans in, mark covered
            // chunks done. Played ranges are never fetched again.
            if (seedCache != null && seedKey != null) {
                try {
                    val spans = seedCache.getCachedSpans(seedKey)
                    for (span in spans) {
                        val file = span.file ?: continue
                        if (!file.exists()) continue
                        file.inputStream().use { input ->
                            raf.seek(span.position)
                            val buf = ByteArray(128 * 1024)
                            var remaining = span.length
                            while (remaining > 0) {
                                val read = input.read(
                                    buf, 0, minOf(buf.size.toLong(), remaining).toInt()
                                )
                                if (read <= 0) break
                                raf.write(buf, 0, read)
                                remaining -= read
                            }
                        }
                    }
                    for (i in 0 until chunkCount) {
                        if (done[i]) continue
                        val start = i * CHUNK
                        val len = minOf(CHUNK, total - start)
                        if (seedCache.isCached(seedKey, start, len)) done[i] = true
                    }
                } catch (e: Exception) {
                    // Seeding is an optimisation; fetching still works.
                }
            }
            saveBitmap(bitmapFile, done)

            val doneBytes = AtomicLong(
                (0 until chunkCount).filter { done[it] }
                    .sumOf { minOf(CHUNK, total - it * CHUNK) }
            )
            onProgress(doneBytes.get().toFloat() / total)

            val missing = (0 until chunkCount).filter { !done[it] }
            if (missing.isNotEmpty()) {
                val pool = Executors.newFixedThreadPool(PARALLEL)
                val failure = arrayOfNulls<Exception>(1)
                val writeLock = Any()
                try {
                    val futures = missing.map { index ->
                        pool.submit<Unit> {
                            if (job.cancelled.get()) return@submit
                            val start = index * CHUNK
                            val end = minOf(start + CHUNK, total)
                            try {
                                val bytes = downloadChunk(
                                    resolved.url, start, end, job
                                )
                                synchronized(writeLock) {
                                    raf.seek(start)
                                    raf.write(bytes)
                                    done[index] = true
                                    saveBitmap(bitmapFile, done)
                                }
                                val d = doneBytes.addAndGet(end - start)
                                onProgress(d.toFloat() / total)
                            } catch (e: Exception) {
                                if (!job.cancelled.get()) {
                                    synchronized(failure) {
                                        if (failure[0] == null) failure[0] = e
                                    }
                                }
                            }
                        }
                    }
                    futures.forEach { it.get() }
                } finally {
                    pool.shutdownNow()
                }
                if (job.cancelled.get()) throw IOException("Cancelled")
                failure[0]?.let { throw it }
            }
        } finally {
            raf.close()
        }

        if (!part.renameTo(dest)) {
            part.copyTo(dest, overwrite = true)
            part.delete()
        }
        bitmapFile.delete()
        onProgress(1f)
        return total
    }

    /**
     * Copy a fully-cached song straight out of the stream cache into
     * [dest]. Zero network: no resolve, no probe. Returns true when
     * the cache held every byte.
     */
    fun copyFromCache(
        cache: Cache, cacheKey: String, total: Long, dest: File
    ): Boolean {
        if (total <= 0) return false
        if (!cache.isCached(cacheKey, 0, total)) return false
        return try {
            dest.parentFile?.mkdirs()
            val spans = cache.getCachedSpans(cacheKey)
                .sortedBy { it.position }
            RandomAccessFile(dest, "rw").use { raf ->
                raf.setLength(total)
                for (span in spans) {
                    val file = span.file ?: continue
                    if (!file.exists()) continue
                    file.inputStream().use { input ->
                        raf.seek(span.position)
                        val buf = ByteArray(128 * 1024)
                        var remaining = span.length
                        while (remaining > 0) {
                            val read = input.read(
                                buf, 0,
                                minOf(buf.size.toLong(), remaining).toInt()
                            )
                            if (read <= 0) break
                            raf.write(buf, 0, read)
                            remaining -= read
                        }
                    }
                }
            }
            if (dest.length() == total) {
                true
            } else {
                dest.delete()
                false
            }
        } catch (e: Exception) {
            dest.delete()
            false
        }
    }

    private fun saveBitmap(file: File, done: BooleanArray) {
        try {
            file.writeText(done.joinToString("") { if (it) "1" else "0" })
        } catch (e: Exception) { /* resume is best-effort */ }
    }

    /** Import a completed file into a Media3 cache, single writer. */
    fun importIntoCache(file: File, cache: Cache, cacheKey: String) {
        val sink = CacheDataSink.Factory().setCache(cache).createDataSink()
        sink.open(
            DataSpec.Builder()
                .setUri(Uri.parse("nocturne://import"))
                .setKey(cacheKey)
                .setPosition(0)
                .setLength(file.length())
                .build()
        )
        try {
            file.inputStream().use { input ->
                val buf = ByteArray(256 * 1024)
                while (true) {
                    val read = input.read(buf)
                    if (read <= 0) break
                    sink.write(buf, 0, read)
                }
            }
        } finally {
            sink.close()
        }
    }

    private fun probeLength(url: String): Long? {
        val request = Request.Builder()
            .url(url)
            .header("Range", "bytes=0-0")
            .header("User-Agent", UA)
            .build()
        Extractor.http.newCall(request).execute().use { response ->
            if (!response.isSuccessful) return null
            val contentRange = response.header("Content-Range")
            if (contentRange != null) {
                val total = contentRange.substringAfterLast('/').toLongOrNull()
                if (total != null && total > 0) return total
            }
            val length = response.body?.contentLength() ?: -1
            return if (length > 1) length else null
        }
    }

    private fun downloadChunk(
        url: String,
        start: Long,
        endExclusive: Long,
        job: Job
    ): ByteArray {
        var attempt = 0
        var lastError: Exception? = null
        while (attempt < 3) {
            try {
                val request = Request.Builder()
                    .url(url)
                    .header("Range", "bytes=$start-${endExclusive - 1}")
                    .header("User-Agent", UA)
                    .build()
                Extractor.http.newCall(request).execute().use { response ->
                    if (!response.isSuccessful) {
                        throw IOException("Chunk HTTP ${response.code}")
                    }
                    val body = response.body ?: throw IOException("Empty chunk")
                    val bytes = body.bytes()
                    val expected = (endExclusive - start).toInt()
                    if (bytes.size != expected) {
                        throw IOException(
                            "Short chunk: got ${bytes.size} of $expected bytes"
                        )
                    }
                    return bytes
                }
            } catch (e: Exception) {
                if (job.cancelled.get()) throw e
                lastError = e
                attempt++
                if (attempt < 3) Thread.sleep(500L * attempt)
            }
        }
        throw lastError ?: IOException("Chunk failed")
    }
}
