package com.nocturne.app.data

import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.search.SearchInfo
import org.schabi.newpipe.extractor.stream.StreamInfoItem
import java.io.IOException

/**
 * YouTube Music metadata via InnerTube WEB_REMIX in guest mode (no login).
 * Proven live 2026-12-17: search, FEmusic_home shelves, next/radio queue.
 * SoundCloud search via NewPipeExtractor.
 * All functions block — call on IO dispatcher.
 */
object InnerTube {

    private const val API_KEY = "AIzaSyC9XL3ZjWddXya6X74dJoCTL-WEYFDNX30"
    private const val BASE = "https://music.youtube.com/youtubei/v1/"

    private fun post(endpoint: String, body: JSONObject): JSONObject {
        val req = Request.Builder()
            .url(BASE + endpoint + "?key=" + API_KEY + "&prettyPrint=false")
            .header("Content-Type", "application/json")
            .header("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 Chrome/131.0 Safari/537.36")
            .header("Origin", "https://music.youtube.com")
            .header("Referer", "https://music.youtube.com/")
            .post(body.toString().toRequestBody("application/json".toMediaType()))
            .build()
        Extractor.http.newCall(req).execute().use { r ->
            val text = r.body?.string() ?: throw IOException("Empty response")
            if (!r.isSuccessful) throw IOException("InnerTube HTTP ${r.code}")
            return JSONObject(text)
        }
    }

    private fun context(): JSONObject = JSONObject().apply {
        put("context", JSONObject().apply {
            put("client", JSONObject().apply {
                put("clientName", "WEB_REMIX")
                put("clientVersion", "1.20241202.01.00")
                put("hl", "en")
                put("gl", "IN")
            })
        })
    }

    // ---------------- Search ----------------

    enum class SearchFilter(val params: String?) {
        ALL(null),
        SONGS("EgWKAQIIAWoMEA4QChADEAQQCRAF"),
        ALBUMS("EgWKAQIYAWoMEA4QChADEAQQCRAF"),
        ARTISTS("EgWKAQIgAWoMEA4QChADEAQQCRAF"),
        PLAYLISTS("EgWKAQIoAWoMEA4QChADEAQQCRAF")
    }

    data class SearchResult(
        val songs: List<Song>,
        val albums: List<AlbumItem>,
        val artists: List<ArtistItem>,
        val playlists: List<PlaylistItem>,
        val shelves: List<Shelf>
    )

    fun search(query: String, filter: SearchFilter = SearchFilter.ALL): SearchResult {
        // Unfiltered guest search returns a top-result card plus a degrading tail of
        // unrelated items (no proper Songs/Artists shelves) — proven live 2026-12-17.
        // Compose "All" from the four filtered searches, which return proper shelves.
        if (filter == SearchFilter.ALL) return searchAll(query)
        val body = context().apply {
            put("query", query)
            filter.params?.let { put("params", it) }
        }
        val json = post("search", body)
        val items = collectItems(json)
        return SearchResult(
            songs = items.filterIsInstance<ShelfItem.SongItem>().map { it.song }.distinctBy { it.key },
            albums = items.filterIsInstance<ShelfItem.AlbumShelfItem>().map { it.album }.distinctBy { it.browseId },
            artists = items.filterIsInstance<ShelfItem.ArtistShelfItem>().map { it.artist }.distinctBy { it.browseId },
            playlists = items.filterIsInstance<ShelfItem.PlaylistShelfItem>().map { it.playlist }.distinctBy { it.browseId },
            shelves = collectShelves(json)
        )
    }

    private fun searchAll(query: String): SearchResult {
        val filters = listOf(
            SearchFilter.SONGS, SearchFilter.ARTISTS,
            SearchFilter.ALBUMS, SearchFilter.PLAYLISTS
        )
        val results = arrayOfNulls<SearchResult>(filters.size)
        val threads = filters.mapIndexed { i, f ->
            Thread { results[i] = runCatching { search(query, f) }.getOrNull() }
                .apply { start() }
        }
        threads.forEach { it.join() }
        return SearchResult(
            songs = results[0]?.songs?.take(10) ?: emptyList(),
            artists = results[1]?.artists?.take(12) ?: emptyList(),
            albums = results[2]?.albums?.take(12) ?: emptyList(),
            playlists = results[3]?.playlists?.take(12) ?: emptyList(),
            shelves = emptyList()
        )
    }

    fun searchSuggestions(query: String): List<String> {
        if (query.isBlank()) return emptyList()
        val body = context().apply { put("input", query) }
        val json = post("music/get_search_suggestions", body)
        val out = mutableListOf<String>()
        json.findAll("searchSuggestionRenderer").forEach { r ->
            val text = r.optJSONObject("suggestion")?.runsText()
            if (!text.isNullOrBlank()) out.add(cleanSuggestion(text))
        }
        return out.distinct()
    }

    // YouTube's suggestion index literally contains dotted forms ("tu.jane.na",
    // proven live 2026-12-17) — show them as the spaced words people mean.
    private fun cleanSuggestion(text: String): String =
        text.replace(Regex("(?<=\\p{L})\\.(?=\\p{L})"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()

    fun searchSoundCloud(query: String): List<Song> {
        Extractor.init()
        val info = SearchInfo.getInfo(
            ServiceList.SoundCloud,
            ServiceList.SoundCloud.getSearchQHFactory().fromQuery(query, emptyList(), "")
        )
        return info.relatedItems.filterIsInstance<StreamInfoItem>().map { item ->
            Song(
                id = item.url,
                title = item.name ?: "Unknown",
                artist = item.uploaderName ?: "SoundCloud",
                durationSec = item.duration.toInt(),
                thumbnail = item.thumbnails.maxByOrNull { it.width }?.url,
                source = Source.SOUNDCLOUD
            )
        }
    }

    // ---------------- Browse shelves ----------------

    fun home(): List<Shelf> = browseShelves("FEmusic_home")
    fun charts(): List<Shelf> = browseShelves("FEmusic_charts")
    fun newReleases(): List<Shelf> = browseShelves("FEmusic_new_releases_albums")
    fun moodsAndGenres(): List<Shelf> = browseShelves("FEmusic_moods_and_genres")

    // ---------------- Infinite discovery feed ----------------
    //
    // Guest FEmusic_home is only ~2 shelves and its continuation returns an
    // empty shell (probed live 2026-12-20, both query-param and body forms),
    // so an endless feed cannot come from that endpoint. Instead the feed
    // pages through a large rotating pool of mood/genre/artist searches
    // (each verified to return 20-30 songs), radio shelves seeded from
    // songs already in the feed, and playlist searches. The pool reshuffles
    // per refresh seed and cycles with new query variants, so scrolling
    // never hits a wall and pull-to-refresh visibly changes the feed.

    private val discoveryPool: List<Pair<String, String>> = listOf(
        "Bollywood Hits" to "bollywood hits",
        "Punjabi Party" to "punjabi party songs",
        "Hindi Lofi" to "hindi lofi",
        "Romantic Hindi" to "romantic hindi songs",
        "Arijit Singh Essentials" to "arijit singh best songs",
        "90s Bollywood" to "90s bollywood hits",
        "2000s Bollywood" to "2000s bollywood songs",
        "Old Hindi Classics" to "old hindi songs kishore kumar",
        "Sad Hindi" to "sad hindi songs",
        "Workout Beats" to "workout songs hindi english",
        "Phonk Energy" to "phonk music",
        "English Pop Hits" to "english pop hits",
        "Ed Sheeran & Friends" to "ed sheeran best songs",
        "Atif Aslam Essentials" to "atif aslam best songs",
        "Shreya Ghoshal Essentials" to "shreya ghoshal best songs",
        "Sonu Nigam Classics" to "sonu nigam best songs",
        "Kumar Sanu Classics" to "kumar sanu hits",
        "Bhojpuri Hits" to "bhojpuri hits",
        "Haryanvi Hits" to "haryanvi songs hits",
        "Bengali Hits" to "bengali songs hits",
        "Tamil Hits" to "tamil songs hits",
        "Telugu Hits" to "telugu songs hits",
        "Marathi Hits" to "marathi songs hits",
        "Gujarati Hits" to "gujarati songs",
        "Rajasthani Folk" to "rajasthani songs",
        "Sufi & Qawwali" to "sufi songs nusrat fateh ali khan",
        "Devotional Morning" to "bhajan devotional songs",
        "Ghazal Evenings" to "ghazal jagjit singh",
        "Chill Acoustic" to "acoustic covers hindi",
        "Unplugged Sessions" to "mtv unplugged hindi",
        "Party Anthems" to "bollywood party songs dj",
        "Wedding Sangeet" to "sangeet dance songs bollywood",
        "Road Trip Hindi" to "road trip songs hindi",
        "Rainy Day Hindi" to "baarish romantic songs hindi",
        "Heartbreak Hindi" to "heartbreak songs hindi",
        "Love Duets" to "bollywood love duets",
        "Item Numbers" to "bollywood item songs",
        "Pritam Hits" to "pritam best songs",
        "A R Rahman Essentials" to "a r rahman best songs",
        "Anirudh Hits" to "anirudh ravichander hits",
        "Diljit Dosanjh Essentials" to "diljit dosanjh best songs",
        "AP Dhillon & Punjabi Wave" to "ap dhillon songs",
        "Badshah Party" to "badshah party songs",
        "Yo Yo Honey Singh" to "honey singh hits",
        "K-Pop Wave" to "kpop hits bts blackpink",
        "Latin Heat" to "latin pop hits reggaeton",
        "Hip Hop India" to "indian hip hop divine raftaar",
        "English Rap" to "english rap hits eminem",
        "EDM Drops" to "edm hits alan walker marshmello",
        "Chill English" to "chill english songs acoustic",
        "One Direction & Boy Bands" to "one direction best songs",
        "Taylor Swift Essentials" to "taylor swift best songs",
        "The Weeknd & R&B" to "the weeknd best songs rnb",
        "Indie India" to "indie hindi songs anuv jain",
        "Coke Studio" to "coke studio best songs",
        "Live Performances" to "live concert hindi songs",
        "Instrumental Focus" to "instrumental piano relaxing",
        "Sleep & Calm" to "sleep music relaxing piano",
        "Morning Ragas" to "morning raga indian classical",
        "Qawwali Nights" to "qawwali hits",
        "Folk Fusion" to "indian folk fusion songs",
        "Retro Remix" to "old hindi remix songs",
        "Slowed + Reverb" to "slowed reverb hindi songs",
        "8D Audio" to "8d audio hindi songs",
        "Bass Boosted" to "bass boosted hindi songs",
        "Trending Reels" to "trending reels songs hindi",
        "Viral Hits" to "viral songs india",
        "New Hindi Releases" to "new hindi songs latest",
        "New Punjabi Releases" to "new punjabi songs latest",
        "Monsoon Melodies" to "monsoon songs bollywood",
        "Winter Warmth" to "winter cozy songs hindi english",
        "Study Focus" to "study music lofi beats",
        "Gym Motivation" to "gym motivation songs",
        "Dance Floor Hindi" to "dance songs bollywood dj remix"
    )

    /**
     * One page of discovery shelves. [page] 0,1,2… walks the shuffled pool;
     * when the pool cycles, query variants change so shelves stay fresh.
     * Blocking — call on IO dispatcher.
     */
    fun discoveryShelves(
        seed: Long,
        page: Int,
        radioSeeds: List<Song>
    ): List<Shelf> {
        val shuffled = discoveryPool.shuffled(kotlin.random.Random(seed))
        val cycle = page / (shuffled.size / 2)
        val start = (page * 2) % shuffled.size
        val picks = listOf(
            shuffled[start],
            shuffled[(start + 1) % shuffled.size]
        )
        val variant = listOf("", " 2026", " mix", " playlist songs")[cycle % 4]
        val jobs = mutableListOf<() -> Shelf?>()
        for ((title, query) in picks) {
            jobs += {
                val songs = runCatching {
                    search(query + variant, SearchFilter.SONGS).songs
                }.getOrDefault(emptyList())
                if (songs.size >= 4) {
                    Shelf(title, songs.take(15).map { ShelfItem.SongItem(it) })
                } else null
            }
        }
        // Third shelf alternates: radio from a feed song, playlist search.
        if (page % 2 == 0 && radioSeeds.isNotEmpty()) {
            val seedSong = radioSeeds[(page / 2) % radioSeeds.size]
            jobs += {
                val songs = runCatching { radio(seedSong.id) }
                    .getOrDefault(emptyList())
                    .filter { it.key != seedSong.key }
                if (songs.size >= 4) {
                    Shelf(
                        "More like ${seedSong.title}",
                        songs.take(15).map { ShelfItem.SongItem(it) }
                    )
                } else null
            }
        } else {
            val (title, query) = shuffled[(start + 2) % shuffled.size]
            jobs += {
                val playlists = runCatching {
                    search(query + variant, SearchFilter.PLAYLISTS).playlists
                }.getOrDefault(emptyList())
                if (playlists.size >= 4) {
                    Shelf(
                        "$title Playlists",
                        playlists.take(12).map { ShelfItem.PlaylistShelfItem(it) }
                    )
                } else null
            }
        }
        val results = arrayOfNulls<Shelf>(jobs.size)
        val threads = jobs.mapIndexed { i, job ->
            Thread { results[i] = runCatching { job() }.getOrNull() }
                .apply { start() }
        }
        threads.forEach { it.join() }
        return results.filterNotNull()
    }

    fun browseShelves(browseId: String): List<Shelf> {
        val body = context().apply { put("browseId", browseId) }
        val json = post("browse", body)
        val shelves = collectShelves(json)
        if (shelves.isNotEmpty()) return shelves
        // Fallback: flat item list as one shelf
        val items = collectItems(json)
        return if (items.isEmpty()) emptyList() else listOf(Shelf("", items))
    }

    // ---------------- Artist / Album / Playlist ----------------

    fun artist(browseId: String): ArtistPage {
        val body = context().apply { put("browseId", browseId) }
        val json = post("browse", body)
        val header = json.findAll("musicImmersiveHeaderRenderer").firstOrNull()
            ?: json.findAll("musicVisualHeaderRenderer").firstOrNull()
            ?: json.findAll("musicDetailHeaderRenderer").firstOrNull()
        val name = header?.optJSONObject("title")?.runsText() ?: "Artist"
        val thumb = header?.let { thumbnailOf(it) }
        val subs = header?.optJSONObject("subscriptionButton")
            ?.optJSONObject("subscribeButtonRenderer")
            ?.optString("subscriberCountText")?.ifEmpty { null }
            ?: header?.optJSONObject("subtitle")?.runsText()
        val desc = json.findAll("musicDescriptionShelfRenderer").firstOrNull()
            ?.optJSONObject("description")?.runsText()
        val shelves = collectShelves(json)
        val topSongs = shelves.firstOrNull { it.title.contains("song", true) }
            ?.items?.filterIsInstance<ShelfItem.SongItem>()?.map { it.song }
            ?: collectItems(json).filterIsInstance<ShelfItem.SongItem>().map { it.song }
        return ArtistPage(browseId, name, thumb, subs, desc, topSongs.distinctBy { it.key }, shelves)
    }

    fun album(browseId: String): AlbumPage {
        val body = context().apply { put("browseId", browseId) }
        val json = post("browse", body)
        val header = json.findAll("musicResponsiveHeaderRenderer").firstOrNull()
            ?: json.findAll("musicDetailHeaderRenderer").firstOrNull()
        val title = header?.optJSONObject("title")?.runsText() ?: "Album"
        val subtitleRuns = header?.optJSONObject("subtitle")?.optJSONArray("runs")
        var artist = ""
        var artistId: String? = null
        var year: String? = null
        if (subtitleRuns != null) {
            for (i in 0 until subtitleRuns.length()) {
                val run = subtitleRuns.getJSONObject(i)
                val text = run.optString("text")
                val nav = run.optJSONObject("navigationEndpoint")?.optJSONObject("browseEndpoint")
                if (nav != null && artist.isEmpty()) {
                    artist = text
                    artistId = nav.optString("browseId").ifEmpty { null }
                }
                if (text.matches(Regex("\\d{4}"))) year = text
            }
        }
        val thumb = header?.let { thumbnailOf(it) }
        val songs = collectItems(json).filterIsInstance<ShelfItem.SongItem>().map { it.song }
            .map { it.copy(album = it.album ?: title, albumId = it.albumId ?: browseId, thumbnail = it.thumbnail ?: thumb) }
            .distinctBy { it.key }
        return AlbumPage(browseId, title, artist, artistId, year, thumb, songs)
    }

    fun playlist(browseId: String): PlaylistPage {
        val id = if (browseId.startsWith("VL")) browseId else "VL$browseId"
        val body = context().apply { put("browseId", id) }
        val json = post("browse", body)
        val header = json.findAll("musicResponsiveHeaderRenderer").firstOrNull()
            ?: json.findAll("musicDetailHeaderRenderer").firstOrNull()
            ?: json.findAll("musicEditablePlaylistDetailHeaderRenderer").firstOrNull()
                ?.optJSONObject("header")?.optJSONObject("musicResponsiveHeaderRenderer")
        val title = header?.optJSONObject("title")?.runsText() ?: "Playlist"
        val author = header?.optJSONObject("subtitle")?.runsText()
            ?.split("•")?.firstOrNull()?.trim()
        val desc = header?.optJSONObject("description")?.runsText()
        val thumb = header?.let { thumbnailOf(it) }
        val songs = collectItems(json).filterIsInstance<ShelfItem.SongItem>().map { it.song }
            .distinctBy { it.key }
        return PlaylistPage(browseId, title, author, thumb, desc, songs)
    }

    // ---------------- Lyrics (YouTube Music's own) ----------------

    /** Returns plain lyrics + source credit, or null. Blocking — IO dispatcher. */
    fun lyrics(videoId: String): Pair<String, String?>? {
        val nextBody = context().apply {
            put("videoId", videoId)
            put("playlistId", "RDAMVM$videoId")
            put("isAudioOnly", true)
        }
        val next = post("next", nextBody)
        var browseId: String? = null
        for (tab in next.findAll("tabRenderer")) {
            if (tab.optString("title").equals("Lyrics", true)) {
                browseId = tab.optJSONObject("endpoint")
                    ?.optJSONObject("browseEndpoint")?.optString("browseId")?.ifEmpty { null }
                if (browseId != null) break
            }
        }
        val id = browseId ?: return null
        val json = post("browse", context().apply { put("browseId", id) })
        val shelf = json.findAll("musicDescriptionShelfRenderer").firstOrNull() ?: return null
        val text = shelf.optJSONObject("description")?.runsText()?.trim()
        if (text.isNullOrBlank() || text.equals("null", true)) return null
        val footer = shelf.optJSONObject("footer")?.runsText()?.trim()?.ifEmpty { null }
        return text to footer
    }

    // ---------------- Radio / related ----------------

    fun radio(videoId: String): List<Song> {
        val body = context().apply {
            put("videoId", videoId)
            put("playlistId", "RDAMVM$videoId")
            put("isAudioOnly", true)
        }
        val json = post("next", body)
        val songs = mutableListOf<Song>()
        json.findAll("playlistPanelVideoRenderer").forEach { r ->
            val vid = r.optString("videoId").ifEmpty { null } ?: return@forEach
            val title = r.optJSONObject("title")?.runsText() ?: return@forEach
            val byline = r.optJSONObject("longBylineText")?.runsText()
                ?: r.optJSONObject("shortBylineText")?.runsText() ?: ""
            val artist = byline.split("•").firstOrNull()?.trim() ?: ""
            val dur = r.optJSONObject("lengthText")?.runsText()?.let { parseDurationText(it) } ?: 0
            songs.add(
                Song(
                    id = vid, title = title, artist = artist,
                    durationSec = dur, thumbnail = thumbnailOf(r)
                )
            )
        }
        return songs.distinctBy { it.key }
    }

    // ---------------- Parsing helpers ----------------

    private fun collectShelves(json: JSONObject): List<Shelf> {
        val shelves = mutableListOf<Shelf>()
        json.findAll("musicCarouselShelfRenderer").forEach { shelf ->
            val header = shelf.optJSONObject("header")
                ?.optJSONObject("musicCarouselShelfBasicHeaderRenderer")
            val title = header?.optJSONObject("title")?.runsText() ?: ""
            val moreId = header?.optJSONObject("moreContentButton")
                ?.optJSONObject("buttonRenderer")?.optJSONObject("navigationEndpoint")
                ?.optJSONObject("browseEndpoint")?.optString("browseId")?.ifEmpty { null }
            val items = shelf.optJSONArray("contents")?.let { collectItems(it) } ?: emptyList()
            if (items.isNotEmpty()) shelves.add(Shelf(title, items, moreId))
        }
        json.findAll("musicShelfRenderer").forEach { shelf ->
            val title = shelf.optJSONObject("title")?.runsText() ?: ""
            val items = shelf.optJSONArray("contents")?.let { collectItems(it) } ?: emptyList()
            if (items.isNotEmpty()) shelves.add(Shelf(title, items))
        }
        json.findAll("gridRenderer").forEach { grid ->
            val items = grid.optJSONArray("items")?.let { collectItems(it) } ?: emptyList()
            if (items.isNotEmpty()) shelves.add(Shelf("", items))
        }
        return shelves
    }

    private fun collectItems(node: Any): List<ShelfItem> {
        val out = mutableListOf<ShelfItem>()
        fun walk(n: Any) {
            when (n) {
                is JSONObject -> {
                    n.optJSONObject("musicResponsiveListItemRenderer")?.let { parseListItem(it)?.let(out::add) }
                    n.optJSONObject("musicTwoRowItemRenderer")?.let { parseTwoRowItem(it)?.let(out::add) }
                    val keys = n.keys()
                    while (keys.hasNext()) walk(n.get(keys.next()))
                }
                is JSONArray -> for (i in 0 until n.length()) walk(n.get(i))
            }
        }
        walk(node)
        return out
    }

    private fun parseListItem(r: JSONObject): ShelfItem? {
        val flex = r.optJSONArray("flexColumns") ?: return null
        fun colText(i: Int): String? =
            flex.optJSONObject(i)?.optJSONObject("musicResponsiveListItemFlexColumnRenderer")
                ?.optJSONObject("text")?.runsText()
        fun colRuns(i: Int): JSONArray? =
            flex.optJSONObject(i)?.optJSONObject("musicResponsiveListItemFlexColumnRenderer")
                ?.optJSONObject("text")?.optJSONArray("runs")

        val title = colText(0)?.ifBlank { null } ?: return null
        val thumb = thumbnailOf(r)

        // Navigation endpoint of the item itself
        val nav = r.optJSONObject("navigationEndpoint")
        val browse = nav?.optJSONObject("browseEndpoint")
        val watch = nav?.optJSONObject("watchEndpoint")
        val pageType = browse?.optJSONObject("browseEndpointContextSupportedConfigs")
            ?.optJSONObject("browseEndpointContextMusicConfig")?.optString("pageType") ?: ""
        val browseId = browse?.optString("browseId")?.ifEmpty { null }

        // Secondary column: artist • album • duration / type info
        val runs1 = colRuns(1)
        var artist = ""
        var artistId: String? = null
        var album: String? = null
        var albumId: String? = null
        var duration = 0
        var year: String? = null
        var typeHint = ""
        if (runs1 != null) {
            for (i in 0 until runs1.length()) {
                val run = runs1.getJSONObject(i)
                val text = run.optString("text").trim()
                if (text == "•" || text.isEmpty()) continue
                val runBrowse = run.optJSONObject("navigationEndpoint")?.optJSONObject("browseEndpoint")
                val runPageType = runBrowse?.optJSONObject("browseEndpointContextSupportedConfigs")
                    ?.optJSONObject("browseEndpointContextMusicConfig")?.optString("pageType") ?: ""
                when {
                    runBrowse != null && runPageType.contains("ARTIST") -> {
                        if (artist.isEmpty()) { artist = text; artistId = runBrowse.optString("browseId").ifEmpty { null } }
                    }
                    runBrowse != null && runPageType.contains("ALBUM") -> {
                        album = text; albumId = runBrowse.optString("browseId").ifEmpty { null }
                    }
                    text.matches(Regex("\\d+:\\d{2}(:\\d{2})?")) -> duration = parseDurationText(text)
                    text.matches(Regex("\\d{4}")) -> year = text
                    text in setOf("Song", "Video", "Album", "Single", "EP", "Artist", "Playlist", "Profile") ->
                        typeHint = text
                    artist.isEmpty() -> artist = text
                }
            }
        }
        // Fixed columns (duration often here on album/playlist pages)
        r.optJSONArray("fixedColumns")?.let { fixed ->
            for (i in 0 until fixed.length()) {
                val t = fixed.optJSONObject(i)
                    ?.optJSONObject("musicResponsiveListItemFixedColumnRenderer")
                    ?.optJSONObject("text")?.runsText() ?: continue
                if (t.matches(Regex("\\d+:\\d{2}(:\\d{2})?"))) duration = parseDurationText(t)
            }
        }
        val explicit = r.optJSONArray("badges")?.toString()?.contains("MUSIC_EXPLICIT_BADGE") == true

        // Playlist item overlay play button carries videoId for songs in lists
        val overlayVideoId = r.optJSONObject("overlay")
            ?.optJSONObject("musicItemThumbnailOverlayRenderer")
            ?.optJSONObject("content")?.optJSONObject("musicPlayButtonRenderer")
            ?.optJSONObject("playNavigationEndpoint")?.optJSONObject("watchEndpoint")
            ?.optString("videoId")?.ifEmpty { null }
        val videoId = watch?.optString("videoId")?.ifEmpty { null } ?: overlayVideoId

        return when {
            pageType.contains("ARTIST") && browseId != null ->
                ShelfItem.ArtistShelfItem(ArtistItem(browseId, title, thumb, colText(1)))
            pageType.contains("ALBUM") && browseId != null ->
                ShelfItem.AlbumShelfItem(
                    AlbumItem(browseId, title, artist, year, thumb,
                        isSingle = typeHint == "Single" || typeHint == "EP")
                )
            pageType.contains("PLAYLIST") && browseId != null ->
                ShelfItem.PlaylistShelfItem(PlaylistItem(browseId, title, artist.ifEmpty { null }, thumb))
            videoId != null -> ShelfItem.SongItem(
                Song(videoId, title, artist, artistId, album, albumId, duration, thumb, Source.YOUTUBE, explicit)
            )
            browseId != null && (browseId.startsWith("VL") || browseId.startsWith("PL")) ->
                ShelfItem.PlaylistShelfItem(PlaylistItem(browseId, title, artist.ifEmpty { null }, thumb))
            browseId != null && browseId.startsWith("MPRE") ->
                ShelfItem.AlbumShelfItem(AlbumItem(browseId, title, artist, year, thumb))
            browseId != null && browseId.startsWith("UC") ->
                ShelfItem.ArtistShelfItem(ArtistItem(browseId, title, thumb, colText(1)))
            else -> null
        }
    }

    private fun parseTwoRowItem(r: JSONObject): ShelfItem? {
        val title = r.optJSONObject("title")?.runsText()?.ifBlank { null } ?: return null
        val subtitle = r.optJSONObject("subtitle")?.runsText() ?: ""
        val thumb = thumbnailOf(r)
        val nav = r.optJSONObject("navigationEndpoint")
        val browse = nav?.optJSONObject("browseEndpoint")
        val watch = nav?.optJSONObject("watchEndpoint")
        val pageType = browse?.optJSONObject("browseEndpointContextSupportedConfigs")
            ?.optJSONObject("browseEndpointContextMusicConfig")?.optString("pageType") ?: ""
        val browseId = browse?.optString("browseId")?.ifEmpty { null }
        val videoId = watch?.optString("videoId")?.ifEmpty { null }
            ?: r.optJSONObject("thumbnailOverlay")?.optJSONObject("musicItemThumbnailOverlayRenderer")
                ?.optJSONObject("content")?.optJSONObject("musicPlayButtonRenderer")
                ?.optJSONObject("playNavigationEndpoint")?.optJSONObject("watchEndpoint")
                ?.optString("videoId")?.ifEmpty { null }

        val parts = subtitle.split("•").map { it.trim() }.filter { it.isNotEmpty() }
        val typeHint = parts.firstOrNull { it in setOf("Song", "Video", "Album", "Single", "EP", "Artist", "Playlist") } ?: ""
        val year = parts.firstOrNull { it.matches(Regex("\\d{4}")) }
        val artist = parts.firstOrNull {
            it != typeHint && it != year && !it.matches(Regex("\\d+:\\d{2}(:\\d{2})?"))
        } ?: ""
        val duration = parts.firstOrNull { it.matches(Regex("\\d+:\\d{2}(:\\d{2})?")) }
            ?.let { parseDurationText(it) } ?: 0

        return when {
            pageType.contains("ARTIST") && browseId != null ->
                ShelfItem.ArtistShelfItem(ArtistItem(browseId, title, thumb, subtitle.ifEmpty { null }))
            pageType.contains("ALBUM") && browseId != null ->
                ShelfItem.AlbumShelfItem(AlbumItem(browseId, title, artist, year, thumb, typeHint == "Single" || typeHint == "EP"))
            pageType.contains("PLAYLIST") && browseId != null ->
                ShelfItem.PlaylistShelfItem(PlaylistItem(browseId, title, artist.ifEmpty { null }, thumb))
            videoId != null ->
                ShelfItem.SongItem(Song(videoId, title, artist, null, null, null, duration, thumb))
            browseId != null && (browseId.startsWith("VL") || browseId.startsWith("PL") || browseId.startsWith("RD")) ->
                ShelfItem.PlaylistShelfItem(PlaylistItem(browseId, title, artist.ifEmpty { null }, thumb))
            browseId != null && browseId.startsWith("MPRE") ->
                ShelfItem.AlbumShelfItem(AlbumItem(browseId, title, artist, year, thumb))
            browseId != null && browseId.startsWith("UC") ->
                ShelfItem.ArtistShelfItem(ArtistItem(browseId, title, thumb, subtitle.ifEmpty { null }))
            else -> null
        }
    }

    private fun thumbnailOf(r: JSONObject): String? {
        val thumbs = mutableListOf<Pair<Int, String>>()
        r.findAll("thumbnails").forEach { arr ->
            // findAll returns JSONObject wrappers; handled below via raw walk
        }
        fun walk(n: Any) {
            when (n) {
                is JSONObject -> {
                    val url = n.optString("url")
                    if (url.startsWith("http") && (url.contains("googleusercontent") || url.contains("ytimg"))) {
                        thumbs.add(n.optInt("width", 0) to url)
                    }
                    val keys = n.keys()
                    while (keys.hasNext()) walk(n.get(keys.next()))
                }
                is JSONArray -> for (i in 0 until n.length()) walk(n.get(i))
            }
        }
        walk(r)
        val best = thumbs.maxByOrNull { it.first }?.second ?: return null
        // Upgrade googleusercontent size for crisp cards
        return best.replace(Regex("=w\\d+-h\\d+"), "=w544-h544")
            .replace(Regex("=s\\d+"), "=s544")
    }
}

// ---- JSON walk helpers ----

fun JSONObject.findAll(key: String): List<JSONObject> {
    val out = mutableListOf<JSONObject>()
    fun walk(n: Any) {
        when (n) {
            is JSONObject -> {
                n.optJSONObject(key)?.let { out.add(it) }
                val keys = n.keys()
                while (keys.hasNext()) walk(n.get(keys.next()))
            }
            is JSONArray -> for (i in 0 until n.length()) walk(n.get(i))
        }
    }
    walk(this)
    return out
}

fun JSONObject.runsText(): String {
    optString("simpleText").ifEmpty { null }?.let { return it }
    val runs = optJSONArray("runs") ?: return ""
    val sb = StringBuilder()
    for (i in 0 until runs.length()) sb.append(runs.getJSONObject(i).optString("text"))
    return sb.toString()
}
