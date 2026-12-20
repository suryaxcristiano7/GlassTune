package com.nocturne.app.player

import android.app.Notification
import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import android.provider.DocumentsContract
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.offline.Download
import androidx.media3.exoplayer.offline.DownloadManager
import androidx.media3.exoplayer.offline.DownloadNotificationHelper
import androidx.media3.exoplayer.offline.DownloadRequest
import androidx.media3.exoplayer.offline.DownloadService as Media3DownloadService
import com.nocturne.app.R
import com.nocturne.app.data.Extractor
import com.nocturne.app.data.Library
import com.nocturne.app.data.Song
import com.nocturne.app.data.Source
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONArray
import java.io.File

@UnstableApi
class DownloadService : Media3DownloadService(
    NOTIFICATION_ID,
    DEFAULT_FOREGROUND_NOTIFICATION_UPDATE_INTERVAL,
    CHANNEL_ID,
    R.string.download_channel_name,
    0
) {
    private lateinit var helper: DownloadNotificationHelper

    override fun getDownloadManager(): DownloadManager = MediaSources.downloadManager(this)

    override fun getScheduler(): androidx.media3.exoplayer.scheduler.Scheduler? = null

    override fun getForegroundNotification(
        downloads: MutableList<Download>,
        notMetRequirements: Int
    ): Notification {
        if (!::helper.isInitialized) helper = DownloadNotificationHelper(this, CHANNEL_ID)
        return helper.buildProgressNotification(
            this,
            android.R.drawable.stat_sys_download,
            null,
            null,
            downloads,
            notMetRequirements
        )
    }

    companion object {
        private const val NOTIFICATION_ID = 2001
        private const val CHANNEL_ID = "nocturne_downloads"
    }
}

/**
 * Download bookkeeping: which songs are downloaded (metadata JSON on disk)
 * plus live state from DownloadManager.
 */
object Downloads {

    enum class State { NONE, QUEUED, DOWNLOADING, DONE, FAILED }

    private val _states = MutableStateFlow<Map<String, Pair<State, Float>>>(emptyMap())
    val states: StateFlow<Map<String, Pair<State, Float>>> = _states

    private val _downloadedSongs = MutableStateFlow<List<Song>>(emptyList())
    val downloadedSongs: StateFlow<List<Song>> = _downloadedSongs

    private var indexFile: File? = null
    private var listenerAdded = false

    fun init(context: Context) {
        if (indexFile == null) {
            indexFile = File(context.filesDir, "library/downloads.json").apply {
                parentFile?.mkdirs()
            }
            _downloadedSongs.value = readIndex()
        }
        if (!listenerAdded) {
            listenerAdded = true
            val manager = MediaSources.downloadManager(context)
            manager.addListener(object : DownloadManager.Listener {
                override fun onDownloadChanged(
                    downloadManager: DownloadManager,
                    download: Download,
                    finalException: Exception?
                ) {
                    refresh(context)
                    if (download.state == Download.STATE_COMPLETED) {
                        exportToFolder(context, download.request.id)
                    }
                }

                override fun onDownloadRemoved(downloadManager: DownloadManager, download: Download) {
                    refresh(context)
                }
            })
            refresh(context)
        }
        applyRequirements(context)
        purgeDownloadedFromCache(context)
    }

    /** Downloaded songs must not sit in cache memory — including ones
     * downloaded before this rule existed. */
    private fun purgeDownloadedFromCache(context: Context) {
        Thread {
            for (song in _downloadedSongs.value) {
                val file = downloadedFile(context, song)
                if (file.exists() && file.length() > 0) {
                    try {
                        MediaSources.streamCache(context).removeResource(
                            MediaSources.uriFor(song).toString()
                        )
                    } catch (e: Exception) { /* best effort */ }
                    Library.removeCached(song)
                }
            }
        }.start()
    }

    fun applyRequirements(context: Context) {
        try {
            MediaSources.downloadManager(context).requirements =
                androidx.media3.exoplayer.scheduler.Requirements(
                    if (Library.wifiOnlyDownloads)
                        androidx.media3.exoplayer.scheduler.Requirements.NETWORK_UNMETERED
                    else androidx.media3.exoplayer.scheduler.Requirements.NETWORK
                )
        } catch (e: Exception) { /* best effort */ }
    }

    fun removeAll(context: Context) {
        init(context)
        synchronized(customJobs) {
            customJobs.values.forEach { it.cancel() }
            customJobs.clear()
        }
        synchronized(customStates) { customStates.clear() }
        try {
            val cache = MediaSources.downloadCache(context)
            cache.keys.toList().forEach { cache.removeResource(it) }
        } catch (e: Exception) { /* best effort */ }
        try {
            File(context.filesDir, "downloads").listFiles()
                ?.forEach { it.delete() }
        } catch (e: Exception) { /* best effort */ }
        Media3DownloadService.sendRemoveAllDownloads(
            context, DownloadService::class.java, false
        )
        _downloadedSongs.value = emptyList()
        writeIndex()
        refresh(context)
    }

    // ---- Export finished downloads as real files in the chosen folder ----
    private val exportedKeys = HashSet<String>()
    private var exportedLoaded = false

    private fun exportedFile(context: Context) =
        File(context.filesDir, "library/exported.json")

    private fun loadExported(context: Context) {
        if (exportedLoaded) return
        exportedLoaded = true
        try {
            val f = exportedFile(context)
            if (f.exists()) {
                val arr = JSONArray(f.readText())
                for (i in 0 until arr.length()) exportedKeys.add(arr.getString(i))
            }
        } catch (e: Exception) { /* start fresh */ }
    }

    private fun saveExported(context: Context) {
        try {
            exportedFile(context).writeText(JSONArray(exportedKeys.toList()).toString())
        } catch (e: Exception) { /* best effort */ }
    }

    /**
     * Copy a finished download out of the Media3 cache into the user's
     * folder (default Music/GlassTune) as a normal audio file.
     * YouTube audio is one file; SoundCloud downloads are HLS segments,
     * which cannot be saved as a single playable file, so they stay
     * in-app offline only.
     */
    private fun exportToFolder(context: Context, songKey: String) {
        loadExported(context)
        if (songKey in exportedKeys) return
        val song = _downloadedSongs.value.firstOrNull { it.key == songKey } ?: return
        if (song.source != Source.YOUTUBE) return
        Thread {
            try {
                val codec = try {
                    Extractor.resolve(song, Library.downloadQuality).codec ?: ""
                } catch (e: Exception) { "" }
                val (ext, mime) = when {
                    codec.contains("opus", true) -> "webm" to "audio/webm"
                    codec.contains("mp4a", true) || codec.contains("aac", true) ->
                        "m4a" to "audio/mp4"
                    else -> "m4a" to "audio/mp4"
                }
                val base = (song.title + " - " + song.artist)
                    .filter { it.isLetterOrDigit() || it in " _-()" }
                    .trim().ifEmpty { "GlassTune song" }
                val fileName = "$base.$ext"
                val downloaded = downloadedFile(context, song)
                val out = openDestination(context, fileName, mime) ?: return@Thread
                out.use { stream ->
                    if (downloaded.exists() && downloaded.length() > 0) {
                        downloaded.inputStream().use { it.copyTo(stream) }
                    } else {
                        val spans = MediaSources.downloadCache(context)
                            .getCachedSpans(songKey).sortedBy { it.position }
                        if (spans.isEmpty()) return@Thread
                        var expected = 0L
                        for (span in spans) {
                            if (span.position != expected) return@Thread
                            expected += span.length
                        }
                        val buf = ByteArray(64 * 1024)
                        for (span in spans) {
                            span.file?.inputStream()?.use { input ->
                                var remaining = span.length
                                while (remaining > 0) {
                                    val read = input.read(
                                        buf, 0,
                                        minOf(buf.size.toLong(), remaining).toInt()
                                    )
                                    if (read <= 0) break
                                    stream.write(buf, 0, read)
                                    remaining -= read
                                }
                            }
                        }
                    }
                }
                synchronized(exportedKeys) {
                    exportedKeys.add(songKey)
                    saveExported(context)
                }
            } catch (e: Exception) { /* export is best-effort; in-app offline still works */ }
        }.start()
    }

    private fun openDestination(
        context: Context,
        fileName: String,
        mime: String
    ): java.io.OutputStream? {
        val folderUri = Library.downloadFolderUri
        if (!folderUri.isNullOrEmpty()) {
            try {
                val treeUri = Uri.parse(folderUri)
                val parentDocUri = DocumentsContract.buildDocumentUriUsingTree(
                    treeUri, DocumentsContract.getTreeDocumentId(treeUri)
                )
                val fileUri = DocumentsContract.createDocument(
                    context.contentResolver, parentDocUri, mime, fileName
                )
                if (fileUri != null) {
                    return context.contentResolver.openOutputStream(fileUri)
                }
            } catch (e: Exception) { /* fall through to default folder */ }
        }
        // Default: Music/GlassTune in shared storage (no permission needed).
        if (Build.VERSION.SDK_INT >= 29) {
            val values = ContentValues().apply {
                put(MediaStore.Audio.Media.DISPLAY_NAME, fileName)
                put(MediaStore.Audio.Media.MIME_TYPE, mime)
                put(MediaStore.Audio.Media.RELATIVE_PATH, "Music/GlassTune")
                put(MediaStore.Audio.Media.IS_PENDING, 1)
            }
            val uri = context.contentResolver.insert(
                MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, values
            ) ?: return null
            val stream = context.contentResolver.openOutputStream(uri)
            return object : java.io.FilterOutputStream(stream) {
                override fun close() {
                    super.close()
                    val done = ContentValues().apply {
                        put(MediaStore.Audio.Media.IS_PENDING, 0)
                    }
                    try {
                        context.contentResolver.update(uri, done, null, null)
                    } catch (e: Exception) { /* ignore */ }
                }
            }
        }
        return null
    }

    // Segmented (YouTube) download jobs + their states, merged over the
    // DownloadManager states in refresh().
    private val customJobs = HashMap<String, SegmentedFetch.Job>()
    private val customStates = HashMap<String, Pair<State, Float>>()
    private val lastErrors = HashMap<String, String>()

    fun errorOf(song: Song): String? = synchronized(lastErrors) { lastErrors[song.key] }

    /** Downloaded YouTube songs are real files here; playback reads them. */
    fun downloadedFile(context: Context, song: Song): File {
        val safe = song.key.map { if (it.isLetterOrDigit()) it else '_' }
            .joinToString("")
        return File(File(context.filesDir, "downloads"), "$safe.audio")
    }

    private fun setCustomState(context: Context, key: String, state: State, progress: Float) {
        synchronized(customStates) { customStates[key] = state to progress }
        refresh(context)
    }

    fun download(context: Context, song: Song) {
        init(context)
        // Download size limit: refuse new downloads at/over the limit.
        val limitMb = Library.downloadLimitMb
        if (limitMb > 0 && !isDownloaded(song) &&
            totalDownloadedBytes(context) >= limitMb * 1024 * 1024
        ) {
            android.os.Handler(android.os.Looper.getMainLooper()).post {
                android.widget.Toast.makeText(
                    context,
                    "Download limit reached ($limitMb MB). " +
                        "Delete some downloads or raise the limit in " +
                        "Download Settings.",
                    android.widget.Toast.LENGTH_LONG
                ).show()
            }
            return
        }
        if (_downloadedSongs.value.none { it.key == song.key }) {
            _downloadedSongs.value = _downloadedSongs.value + song
            writeIndex()
        }
        if (song.source == Source.SOUNDCLOUD) {
            // HLS segments: Media3 DownloadManager handles these.
            val request = DownloadRequest.Builder(
                song.key,
                MediaSources.uriFor(song, download = true)
            )
                .setMimeType(androidx.media3.common.MimeTypes.APPLICATION_M3U8)
                .setData(song.toJson().toString().toByteArray())
                .build()
            Media3DownloadService.sendAddDownload(
                context, DownloadService::class.java, request, false
            )
            refresh(context)
            return
        }
        // YouTube: segmented parallel download at full speed. Ranges the
        // song already has in the stream cache (from playing it) are
        // copied over first, so nothing is ever downloaded twice.
        synchronized(customJobs) {
            if (customJobs.containsKey(song.key)) return
        }
        val job = SegmentedFetch.Job()
        synchronized(customJobs) { customJobs[song.key] = job }
        setCustomState(context, song.key, State.QUEUED, 0f)
        Thread {
            try {
                // Wi-Fi only: wait for an unmetered network.
                while (Library.wifiOnlyDownloads && isMetered(context) &&
                    !job.cancelled.get()
                ) {
                    Thread.sleep(3000)
                }
                if (job.cancelled.get()) throw java.io.IOException("Cancelled")
                setCustomState(context, song.key, State.DOWNLOADING, 0f)
                val sameQuality =
                    Library.audioQuality == Library.downloadQuality
                // Already fully cached from playing? Copy it straight
                // out of cache — zero network, works fully offline.
                val copiedOffline = sameQuality && SegmentedFetch.copyFromCache(
                    MediaSources.streamCache(context),
                    MediaSources.uriFor(song).toString(),
                    Library.cachedLength(song),
                    downloadedFile(context, song)
                )
                val total = if (copiedOffline) {
                    setCustomState(context, song.key, State.DOWNLOADING, 1f)
                    Library.cachedLength(song)
                } else SegmentedFetch.fetchToFile(
                    song, Library.downloadQuality,
                    downloadedFile(context, song), job,
                    seedCache = if (sameQuality)
                        MediaSources.streamCache(context) else null,
                    seedKey = if (sameQuality)
                        MediaSources.uriFor(song).toString() else null
                ) { progress ->
                    setCustomState(context, song.key, State.DOWNLOADING, progress)
                }
                if (total < 0) throw java.io.IOException("HLS stream")
                Library.recordCachedLength(song, total)
                synchronized(lastErrors) { lastErrors.remove(song.key) }
                // Downloaded = lives in download memory only. Remove the
                // cache copy so clearing cache can never touch it and
                // sizes stay honest.
                try {
                    MediaSources.streamCache(context)
                        .removeResource(MediaSources.uriFor(song).toString())
                } catch (e: Exception) { /* best effort */ }
                Library.removeCached(song)
                setCustomState(context, song.key, State.DONE, 1f)
                exportToFolder(context, song.key)
            } catch (e: Exception) {
                if (!job.cancelled.get()) {
                    synchronized(lastErrors) {
                        lastErrors[song.key] =
                            e.message ?: e.javaClass.simpleName
                    }
                    setCustomState(context, song.key, State.FAILED, 0f)
                }
            } finally {
                synchronized(customJobs) { customJobs.remove(song.key) }
            }
        }.start()
    }

    private fun isMetered(context: Context): Boolean = try {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE)
            as android.net.ConnectivityManager
        cm.isActiveNetworkMetered
    } catch (e: Exception) {
        false
    }

    fun downloadAll(context: Context, songs: List<Song>) {
        songs.forEach { download(context, it) }
    }

    fun remove(context: Context, song: Song) {
        init(context)
        synchronized(customJobs) { customJobs.remove(song.key)?.cancel() }
        synchronized(customStates) { customStates.remove(song.key) }
        try {
            MediaSources.downloadCache(context).removeResource(song.key)
        } catch (e: Exception) { /* best effort */ }
        try {
            val f = downloadedFile(context, song)
            f.delete()
            File(f.parentFile, f.name + ".part").delete()
            File(f.parentFile, f.name + ".bitmap").delete()
        } catch (e: Exception) { /* best effort */ }
        synchronized(lastErrors) { lastErrors.remove(song.key) }
        Media3DownloadService.sendRemoveDownload(
            context, DownloadService::class.java, song.key, false
        )
        _downloadedSongs.value = _downloadedSongs.value.filter { it.key != song.key }
        writeIndex()
        refresh(context)
    }

    fun stateOf(song: Song): Pair<State, Float> = _states.value[song.key] ?: (State.NONE to 0f)

    fun isDownloaded(song: Song): Boolean = stateOf(song).first == State.DONE

    private fun refresh(context: Context) {
        val manager = MediaSources.downloadManager(context)
        val map = HashMap<String, Pair<State, Float>>()
        try {
            manager.downloadIndex.getDownloads().use { cursor ->
                while (cursor.moveToNext()) {
                    val d = cursor.download
                    val state = when (d.state) {
                        Download.STATE_COMPLETED -> State.DONE
                        Download.STATE_DOWNLOADING, Download.STATE_RESTARTING -> State.DOWNLOADING
                        Download.STATE_QUEUED, Download.STATE_STOPPED -> State.QUEUED
                        Download.STATE_FAILED -> State.FAILED
                        else -> State.NONE
                    }
                    val progress = if (d.percentDownloaded < 0) 0f else d.percentDownloaded / 100f
                    map[d.request.id] = state to progress
                }
            }
        } catch (e: Exception) { /* index not ready */ }
        // Segmented-download states win over the manager's.
        synchronized(customStates) { map.putAll(customStates) }
        // Songs in our index with bytes in the download cache but no live
        // state (e.g. after an app restart) are downloaded.
        for (song in _downloadedSongs.value) {
            if (song.key !in map) {
                try {
                    val file = downloadedFile(context, song)
                    if (file.exists() && file.length() > 0) {
                        map[song.key] = State.DONE to 1f
                    }
                } catch (e: Exception) { /* ignore */ }
            }
        }
        _states.value = map
    }

    private fun readIndex(): List<Song> = try {
        val f = indexFile
        if (f == null || !f.exists()) emptyList()
        else JSONArray(f.readText()).let { arr ->
            (0 until arr.length()).map { Song.fromJson(arr.getJSONObject(it)) }
        }
    } catch (e: Exception) {
        emptyList()
    }

    private fun writeIndex() {
        try {
            indexFile?.writeText(
                JSONArray().also { arr -> _downloadedSongs.value.forEach { arr.put(it.toJson()) } }.toString()
            )
        } catch (e: Exception) { /* best effort */ }
    }

    fun totalDownloadedBytes(context: Context): Long {
        var total = 0L
        try {
            File(context.filesDir, "downloads").listFiles()?.forEach {
                if (it.name.endsWith(".audio")) total += it.length()
            }
        } catch (e: Exception) { /* ignore */ }
        try {
            total += MediaSources.downloadCache(context).cacheSpace
        } catch (e: Exception) { /* ignore */ }
        return total
    }
}
