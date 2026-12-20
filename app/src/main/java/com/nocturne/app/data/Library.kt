package com.nocturne.app.data

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID

data class LocalPlaylist(
    val id: String,
    val name: String,
    val songs: List<Song> = emptyList(),
    val createdAt: Long = System.currentTimeMillis()
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("id", id); put("name", name); put("createdAt", createdAt)
        put("songs", songs.toJsonArray())
    }

    companion object {
        fun fromJson(o: JSONObject): LocalPlaylist = LocalPlaylist(
            id = o.getString("id"),
            name = o.optString("name", "Playlist"),
            songs = o.optJSONArray("songs")?.toSongList() ?: emptyList(),
            createdAt = o.optLong("createdAt", System.currentTimeMillis())
        )
    }
}

data class HistoryEntry(val song: Song, val playedAt: Long, val playCount: Int)

/**
 * On-device library: liked songs, local playlists, history, follows,
 * recent searches, settings. Plain JSON files in filesDir — no account,
 * no cloud, nothing leaves the phone.
 */
object Library {

    private lateinit var dir: File

    private val _liked = MutableStateFlow<List<Song>>(emptyList())
    val liked: StateFlow<List<Song>> = _liked

    private val _playlists = MutableStateFlow<List<LocalPlaylist>>(emptyList())
    val playlists: StateFlow<List<LocalPlaylist>> = _playlists

    private val _history = MutableStateFlow<List<HistoryEntry>>(emptyList())
    val history: StateFlow<List<HistoryEntry>> = _history

    private val _follows = MutableStateFlow<List<ArtistItem>>(emptyList())
    val follows: StateFlow<List<ArtistItem>> = _follows

    private val _recentSearches = MutableStateFlow<List<String>>(emptyList())
    val recentSearches: StateFlow<List<String>> = _recentSearches

    private val _cachedSongs = MutableStateFlow<List<Song>>(emptyList())
    val cachedSongs: StateFlow<List<Song>> = _cachedSongs

    // Settings
    var audioQuality: String = "best"          // best | medium | low
    var downloadQuality: String = "best"
    var accentName: String = "emerald"         // emerald | coral | mint | gold | blue | pink
    var autoplayRadio: Boolean = true
    var crossfadeSec: Int = 0
    var skipSilence: Boolean = false
    /** Stream cache cap in MB; -1 = no limit. */
    var cacheSizeMb: Long = 256
    var wifiOnlyDownloads: Boolean = false
    var downloadLimitMb: Long = -1
    /** SAF tree URI for downloads; null = default Music/GlassTune. */
    var downloadFolderUri: String? = null
    var downloadFolderName: String? = null
    var fontName: String = "default"
    var lyricsFontName: String = "default"
    // Audio Lab (professional FX kit)
    var fxPreset: String = "Normal"
    var fxKeySemitones: Float = 0f
    var fxTempo: Float = 1f
    var fxEqEnabled: Boolean = false
    var fxEqBands: List<Int> = emptyList()
    var fxBass: Int = 0
    var fxVirtualizer: Int = 0
    var fxReverb: Int = -1
    var fxLoudnessMb: Int = 0
    var fxReverbAmount: Int = 100

    fun init(context: Context) {
        dir = File(context.filesDir, "library").apply { mkdirs() }
        _liked.value = readSongs("liked.json")
        _playlists.value = readArray("playlists.json") { LocalPlaylist.fromJson(it) }
        _history.value = readArray("history.json") {
            HistoryEntry(Song.fromJson(it.getJSONObject("song")), it.optLong("playedAt"), it.optInt("playCount", 1))
        }
        _follows.value = readArray("follows.json") {
            ArtistItem(it.getString("browseId"), it.optString("name"),
                it.optString("thumbnail").ifEmpty { null }, it.optString("subscribers").ifEmpty { null })
        }
        _recentSearches.value = readArray("searches.json") { it.optString("q") }.filter { it.isNotEmpty() }
        _cachedSongs.value = readSongs("cached.json")
        readObject("taste.json")?.let { o ->
            fun loadMap(key: String, into: MutableMap<String, Int>) {
                val m = o.optJSONObject(key) ?: return
                val keys = m.keys()
                while (keys.hasNext()) { val k = keys.next(); into[k] = m.optInt(k) }
            }
            loadMap("songSkips", songSkips)
            loadMap("songCompletions", songCompletions)
            loadMap("artistSkips", artistSkips)
        }
        readObject("settings.json")?.let { o ->
            audioQuality = o.optString("audioQuality", "best")
            downloadQuality = o.optString("downloadQuality", "best")
            accentName = o.optString("accentName", "emerald").let { if (it == "violet") "emerald" else it }
            autoplayRadio = o.optBoolean("autoplayRadio", true)
            crossfadeSec = o.optInt("crossfadeSec", 0)
            skipSilence = o.optBoolean("skipSilence", false)
            cacheSizeMb = o.optLong("cacheSizeMb", 256)
            wifiOnlyDownloads = o.optBoolean("wifiOnlyDownloads", false)
            downloadLimitMb = o.optLong("downloadLimitMb", -1)
            downloadFolderUri = o.optString("downloadFolderUri").ifEmpty { null }
            downloadFolderName = o.optString("downloadFolderName").ifEmpty { null }
            fontName = o.optString("fontName", "default")
            lyricsFontName = o.optString("lyricsFontName", "default")
            fxPreset = o.optString("fxPreset", "Normal")
            fxKeySemitones = o.optDouble("fxKeySemitones", 0.0).toFloat()
            fxTempo = o.optDouble("fxTempo", 1.0).toFloat()
            fxEqEnabled = o.optBoolean("fxEqEnabled", false)
            fxEqBands = o.optJSONArray("fxEqBands")?.let { arr ->
                (0 until arr.length()).map { arr.optInt(it) }
            } ?: emptyList()
            fxBass = o.optInt("fxBass", 0)
            fxVirtualizer = o.optInt("fxVirtualizer", 0)
            fxReverb = o.optInt("fxReverb", -1)
            fxLoudnessMb = o.optInt("fxLoudnessMb", 0)
            fxReverbAmount = o.optInt("fxReverbAmount", 100)
        }
    }

    private fun saveSettings() {
        writeObject("settings.json", JSONObject().apply {
            put("audioQuality", audioQuality)
            put("downloadQuality", downloadQuality)
            put("accentName", accentName)
            put("autoplayRadio", autoplayRadio)
            put("crossfadeSec", crossfadeSec)
            put("skipSilence", skipSilence)
            put("cacheSizeMb", cacheSizeMb)
            put("wifiOnlyDownloads", wifiOnlyDownloads)
            put("downloadLimitMb", downloadLimitMb)
            put("downloadFolderUri", downloadFolderUri ?: "")
            put("downloadFolderName", downloadFolderName ?: "")
            put("fontName", fontName)
            put("lyricsFontName", lyricsFontName)
            put("fxPreset", fxPreset)
            put("fxKeySemitones", fxKeySemitones.toDouble())
            put("fxTempo", fxTempo.toDouble())
            put("fxEqEnabled", fxEqEnabled)
            put("fxEqBands", JSONArray(fxEqBands))
            put("fxBass", fxBass)
            put("fxVirtualizer", fxVirtualizer)
            put("fxReverb", fxReverb)
            put("fxLoudnessMb", fxLoudnessMb)
            put("fxReverbAmount", fxReverbAmount)
        })
    }

    fun updateAudioQuality(v: String) { audioQuality = v; saveSettings() }
    fun updateDownloadQuality(v: String) { downloadQuality = v; saveSettings() }
    fun updateAccent(v: String) { accentName = v; saveSettings() }
    fun updateAutoplayRadio(v: Boolean) { autoplayRadio = v; saveSettings() }
    fun updateCrossfade(v: Int) { crossfadeSec = v; saveSettings() }
    fun updateSkipSilence(v: Boolean) { skipSilence = v; saveSettings() }
    fun updateFont(name: String) { fontName = name; saveSettings() }
    fun updateLyricsFont(name: String) { lyricsFontName = name; saveSettings() }
    fun saveFx() { saveSettings() }
    fun updateCacheSizeMb(v: Long) { cacheSizeMb = v; saveSettings() }
    fun updateWifiOnlyDownloads(v: Boolean) { wifiOnlyDownloads = v; saveSettings() }
    fun updateDownloadLimitMb(v: Long) { downloadLimitMb = v; saveSettings() }
    fun updateDownloadFolder(uri: String?, name: String?) {
        downloadFolderUri = uri
        downloadFolderName = name
        saveSettings()
    }

    // ---- Cached songs (streamed into the on-device cache) ----
    fun recordCached(song: Song) {
        val cur = _cachedSongs.value.filter { it.key != song.key }
        _cachedSongs.value = listOf(song) + cur
        writeSongs("cached.json", _cachedSongs.value.take(500))
    }

    // Exact byte length of fully-cached songs, so a download can copy
    // from cache with zero network (no resolve, no probe).
    private val cachedLengths = HashMap<String, Long>()

    fun recordCachedLength(song: Song, bytes: Long) {
        if (bytes <= 0) return
        cachedLengths[song.key] = bytes
        writeObject("cached-lengths.json", JSONObject().apply {
            for ((k, v) in cachedLengths) put(k, v)
        })
    }

    fun cachedLength(song: Song): Long {
        if (cachedLengths.isEmpty()) {
            readObject("cached-lengths.json")?.let { o ->
                for (k in o.keys()) cachedLengths[k] = o.optLong(k)
            }
        }
        return cachedLengths[song.key] ?: 0L
    }

    fun removeCached(song: Song) {
        _cachedSongs.value = _cachedSongs.value.filter { it.key != song.key }
        writeSongs("cached.json", _cachedSongs.value.take(500))
    }

    fun clearCachedIndex() {
        _cachedSongs.value = emptyList()
        writeSongs("cached.json", emptyList())
    }

    // ---- Liked ----
    fun isLiked(song: Song): Boolean = _liked.value.any { it.key == song.key }

    fun toggleLike(song: Song): Boolean {
        val cur = _liked.value.toMutableList()
        val idx = cur.indexOfFirst { it.key == song.key }
        val nowLiked = if (idx >= 0) { cur.removeAt(idx); false } else { cur.add(0, song); true }
        _liked.value = cur
        writeSongs("liked.json", cur)
        return nowLiked
    }

    // ---- Playlists ----
    fun createPlaylist(name: String): LocalPlaylist {
        val p = LocalPlaylist(UUID.randomUUID().toString(), name)
        _playlists.value = _playlists.value + p
        savePlaylists()
        return p
    }

    fun renamePlaylist(id: String, name: String) {
        _playlists.value = _playlists.value.map { if (it.id == id) it.copy(name = name) else it }
        savePlaylists()
    }

    fun deletePlaylist(id: String) {
        _playlists.value = _playlists.value.filter { it.id != id }
        savePlaylists()
    }

    fun addToPlaylist(id: String, song: Song): Boolean {
        val p = _playlists.value.firstOrNull { it.id == id } ?: return false
        if (p.songs.any { it.key == song.key }) return false
        _playlists.value = _playlists.value.map {
            if (it.id == id) it.copy(songs = it.songs + song) else it
        }
        savePlaylists()
        return true
    }

    fun removeFromPlaylist(id: String, songKey: String) {
        _playlists.value = _playlists.value.map {
            if (it.id == id) it.copy(songs = it.songs.filter { s -> s.key != songKey })
            else it
        }
        savePlaylists()
    }

    fun reorderPlaylist(id: String, from: Int, to: Int) {
        val p = _playlists.value.firstOrNull { it.id == id } ?: return
        if (from !in p.songs.indices || to !in p.songs.indices || from == to) return
        val songs = p.songs.toMutableList()
        val item = songs.removeAt(from)
        songs.add(to, item)
        _playlists.value = _playlists.value.map {
            if (it.id == id) it.copy(songs = songs) else it
        }
        savePlaylists()
    }

    fun playlist(id: String): LocalPlaylist? = _playlists.value.firstOrNull { it.id == id }

    private fun savePlaylists() {
        writeArray("playlists.json", JSONArray().also { arr -> _playlists.value.forEach { arr.put(it.toJson()) } })
    }

    // ---- History ----
    fun recordPlay(song: Song) {
        val cur = _history.value.toMutableList()
        val idx = cur.indexOfFirst { it.song.key == song.key }
        val count = if (idx >= 0) cur.removeAt(idx).playCount + 1 else 1
        cur.add(0, HistoryEntry(song, System.currentTimeMillis(), count))
        _history.value = cur.take(300)
        writeArray("history.json", JSONArray().also { arr ->
            _history.value.forEach { e ->
                arr.put(JSONObject().apply {
                    put("song", e.song.toJson()); put("playedAt", e.playedAt); put("playCount", e.playCount)
                })
            }
        })
    }

    fun clearHistory() {
        _history.value = emptyList()
        writeArray("history.json", JSONArray())
    }

    fun topSongs(limit: Int = 20): List<Song> =
        _history.value.sortedByDescending { it.playCount }.take(limit).map { it.song }

    fun topArtists(limit: Int = 10): List<Pair<String, Int>> =
        _history.value.groupBy { it.song.artist }
            .mapValues { (_, v) -> v.sumOf { it.playCount } }
            .entries.sortedByDescending { it.value }.take(limit)
            .map { it.key to it.value }

    // ---- Follows ----
    fun isFollowing(artistId: String): Boolean = _follows.value.any { it.browseId == artistId }

    fun toggleFollow(artist: ArtistItem): Boolean {
        val cur = _follows.value.toMutableList()
        val idx = cur.indexOfFirst { it.browseId == artist.browseId }
        val now = if (idx >= 0) { cur.removeAt(idx); false } else { cur.add(0, artist); true }
        _follows.value = cur
        writeArray("follows.json", JSONArray().also { arr ->
            cur.forEach { a ->
                arr.put(JSONObject().apply {
                    put("browseId", a.browseId); put("name", a.name)
                    put("thumbnail", a.thumbnail ?: JSONObject.NULL)
                    put("subscribers", a.subscribers ?: JSONObject.NULL)
                })
            }
        })
        return now
    }

    // ---- Recent searches ----
    fun addRecentSearch(q: String) {
        val query = q.trim()
        if (query.isEmpty()) return
        val cur = (listOf(query) + _recentSearches.value.filter { !it.equals(query, true) }).take(20)
        _recentSearches.value = cur
        writeArray("searches.json", JSONArray().also { arr -> cur.forEach { arr.put(JSONObject().put("q", it)) } })
    }

    fun removeRecentSearch(q: String) {
        val cur = _recentSearches.value.filter { it != q }
        _recentSearches.value = cur
        writeArray("searches.json", JSONArray().also { arr -> cur.forEach { arr.put(JSONObject().put("q", it)) } })
    }

    fun clearRecentSearches() {
        _recentSearches.value = emptyList()
        writeArray("searches.json", JSONArray())
    }

    // ---- Taste profile (on-device learning) ----
    // Learns from plays, completions, skips, likes and follows. No account,
    // nothing leaves the phone. Cold start = no signal = default behaviour.
    private val songSkips = mutableMapOf<String, Int>()
    private val songCompletions = mutableMapOf<String, Int>()
    private val artistSkips = mutableMapOf<String, Int>()

    private fun saveTaste() {
        fun mapJson(m: Map<String, Int>) = JSONObject().also { o -> m.forEach { (k, v) -> o.put(k, v) } }
        writeObject("taste.json", JSONObject().apply {
            put("songSkips", mapJson(songSkips))
            put("songCompletions", mapJson(songCompletions))
            put("artistSkips", mapJson(artistSkips))
        })
    }

    fun recordSkip(song: Song) {
        songSkips[song.key] = (songSkips[song.key] ?: 0) + 1
        val a = LyricsApi.primaryArtist(song.artist).lowercase()
        if (a.isNotEmpty()) artistSkips[a] = (artistSkips[a] ?: 0) + 1
        saveTaste()
    }

    fun recordCompletion(song: Song) {
        songCompletions[song.key] = (songCompletions[song.key] ?: 0) + 1
        saveTaste()
    }

    fun skipCount(song: Song): Int = songSkips[song.key] ?: 0

    val hasTaste: Boolean get() = _history.value.size >= 3 || _liked.value.isNotEmpty()

    /** Weighted artist affinity: plays (recency-decayed) + likes + follows
     *  + completions - skips. */
    fun artistScore(artist: String): Double {
        val name = LyricsApi.primaryArtist(artist).lowercase()
        if (name.isEmpty()) return 0.0
        val now = System.currentTimeMillis()
        var score = 0.0
        for (e in _history.value) {
            if (LyricsApi.primaryArtist(e.song.artist).lowercase() == name) {
                val ageDays = (now - e.playedAt) / 86_400_000.0
                val decay = 1.0 / (1.0 + ageDays / 14.0)
                score += e.playCount * decay
            }
        }
        score += _liked.value.count {
            LyricsApi.primaryArtist(it.artist).lowercase() == name
        } * 3.0
        if (_follows.value.any { it.name.equals(artist, true) }) score += 4.0
        score -= (artistSkips[name] ?: 0) * 1.5
        return score
    }

    fun topArtistNames(limit: Int = 5): List<String> =
        _history.value.map { LyricsApi.primaryArtist(it.song.artist) }
            .filter { it.isNotEmpty() }
            .distinct()
            .sortedByDescending { artistScore(it) }
            .take(limit)

    /** Rough language signal from script + common Roman-Hindi words. */
    fun languageOf(song: Song): String {
        val text = song.title + " " + song.artist
        if (text.any { it in '\u0900'..'\u097F' }) return "Hindi"
        val words = text.lowercase().split(Regex("[^a-z]+")).toSet()
        val hindiRoman = setOf(
            "tum", "mera", "meri", "dil", "hai", "nahi", "kya", "tere", "teri",
            "mujhe", "tujhe", "pyaar", "pyar", "ishq", "mohabbat", "zindagi",
            "raat", "chand", "sajna", "yaara", "bina", "kabhi", "aaja", "jana",
            "jaane", "na", "se", "ki", "ka", "ho", "bhi", "aur", "mein", "main"
        )
        if (words.intersect(hindiRoman).size >= 2) return "Hindi"
        if (text.any { it in '\u0A00'..'\u0A7F' }) return "Punjabi"
        if (text.any { it in '\u0980'..'\u09FF' }) return "Bengali"
        if (text.any { it in '\u0B80'..'\u0BFF' }) return "Tamil"
        if (text.any { it in '\u0C00'..'\u0C7F' }) return "Telugu"
        return "English"
    }

    fun preferredLanguages(): List<String> {
        val counts = mutableMapOf<String, Double>()
        val now = System.currentTimeMillis()
        for (e in _history.value) {
            val ageDays = (now - e.playedAt) / 86_400_000.0
            val w = e.playCount / (1.0 + ageDays / 14.0)
            val lang = languageOf(e.song)
            counts[lang] = (counts[lang] ?: 0.0) + w
        }
        for (s in _liked.value) {
            val lang = languageOf(s)
            counts[lang] = (counts[lang] ?: 0.0) + 2.0
        }
        return counts.entries.sortedByDescending { it.value }.map { it.key }
    }

    /** Score a candidate song against the taste profile. Higher = better fit. */
    fun songScore(song: Song): Double {
        var score = artistScore(song.artist) * 1.2
        if (_liked.value.any { it.key == song.key }) score += 6.0
        score += (songCompletions[song.key] ?: 0) * 2.0
        score -= (songSkips[song.key] ?: 0) * 4.0
        val langs = preferredLanguages()
        val lang = languageOf(song)
        score += when {
            langs.firstOrNull() == lang -> 2.0
            langs.getOrNull(1) == lang -> 1.0
            else -> 0.0
        }
        val title = song.title.lowercase()
        if ("lofi" in title || "slowed" in title || "sped up" in title) {
            // Only boost variants if the user actually plays them.
            val playsVariants = _history.value.any {
                val t = it.song.title.lowercase()
                "lofi" in t || "slowed" in t || "sped up" in t
            }
            score += if (playsVariants) 0.5 else -1.5
        }
        return score
    }

    /** Rank candidates by taste, keeping some original order (freshness). */
    fun rankSongs(songs: List<Song>, excludeKeys: Set<String> = emptySet()): List<Song> {
        if (!hasTaste) return songs.filter { it.key !in excludeKeys }
        return songs.filter { it.key !in excludeKeys }
            .mapIndexed { i, song -> song to (songScore(song) - i * 0.08) }
            .sortedByDescending { it.second }
            .map { it.first }
    }

    /** Personalized search suggestions: taste artists/recent queries first. */
    fun rankSuggestions(query: String, remote: List<String>): List<String> {
        if (!hasTaste) return remote
        val q = query.trim().lowercase()
        val local = mutableListOf<String>()
        for (artist in topArtistNames(8)) {
            if (artist.lowercase().contains(q) || q.split(" ").any { it.length > 2 && artist.lowercase().contains(it) }) {
                local.add(artist)
                local.add("$artist songs")
            }
        }
        for (recent in _recentSearches.value) {
            if (recent.lowercase().contains(q) && recent.lowercase() != q) local.add(recent)
        }
        val rankedRemote = remote.sortedByDescending { s ->
            topArtistNames(8).sumOf { a -> if (s.contains(a, true)) artistScore(a) else 0.0 }
        }
        return (local + rankedRemote).distinctBy { it.lowercase() }.take(10)
    }

    // ---- IO helpers ----
    private fun readSongs(name: String): List<Song> =
        try {
            val f = File(dir, name)
            if (!f.exists()) emptyList() else JSONArray(f.readText()).toSongList()
        } catch (e: Exception) { emptyList() }

    private fun writeSongs(name: String, songs: List<Song>) = writeArray(name, songs.toJsonArray())

    private fun <T> readArray(name: String, map: (JSONObject) -> T): List<T> =
        try {
            val f = File(dir, name)
            if (!f.exists()) emptyList()
            else JSONArray(f.readText()).let { arr -> (0 until arr.length()).map { map(arr.getJSONObject(it)) } }
        } catch (e: Exception) { emptyList() }

    private fun readObject(name: String): JSONObject? =
        try {
            val f = File(dir, name)
            if (!f.exists()) null else JSONObject(f.readText())
        } catch (e: Exception) { null }

    private fun writeArray(name: String, arr: JSONArray) {
        try { File(dir, name).writeText(arr.toString()) } catch (e: Exception) { /* best effort */ }
    }

    private fun writeObject(name: String, obj: JSONObject) {
        try { File(dir, name).writeText(obj.toString()) } catch (e: Exception) { /* best effort */ }
    }
}
