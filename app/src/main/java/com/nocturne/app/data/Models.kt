package com.nocturne.app.data

import org.json.JSONArray
import org.json.JSONObject

enum class Source { YOUTUBE, SOUNDCLOUD }

data class Song(
    val id: String,                 // videoId (YT) or track URL (SoundCloud)
    val title: String,
    val artist: String,
    val artistId: String? = null,   // channel/browse id (YT)
    val album: String? = null,
    val albumId: String? = null,    // browse id (YT)
    val durationSec: Int = 0,
    val thumbnail: String? = null,
    val source: Source = Source.YOUTUBE,
    val explicit: Boolean = false
) {
    val key: String get() = source.name + ":" + id

    fun toJson(): JSONObject = JSONObject().apply {
        put("id", id); put("title", title); put("artist", artist)
        put("artistId", artistId ?: JSONObject.NULL)
        put("album", album ?: JSONObject.NULL)
        put("albumId", albumId ?: JSONObject.NULL)
        put("durationSec", durationSec)
        put("thumbnail", thumbnail ?: JSONObject.NULL)
        put("source", source.name)
        put("explicit", explicit)
    }

    companion object {
        fun fromJson(o: JSONObject): Song = Song(
            id = o.getString("id"),
            title = o.optString("title"),
            artist = o.optString("artist"),
            artistId = o.optString("artistId").ifEmpty { null },
            album = o.optString("album").ifEmpty { null },
            albumId = o.optString("albumId").ifEmpty { null },
            durationSec = o.optInt("durationSec"),
            thumbnail = o.optString("thumbnail").ifEmpty { null },
            source = try { Source.valueOf(o.optString("source", "YOUTUBE")) } catch (e: Exception) { Source.YOUTUBE },
            explicit = o.optBoolean("explicit")
        )
    }
}

data class AlbumItem(
    val browseId: String,
    val title: String,
    val artist: String,
    val year: String? = null,
    val thumbnail: String? = null,
    val isSingle: Boolean = false
)

data class ArtistItem(
    val browseId: String,
    val name: String,
    val thumbnail: String? = null,
    val subscribers: String? = null
)

data class PlaylistItem(
    val browseId: String,           // VL... or PL...
    val title: String,
    val author: String? = null,
    val thumbnail: String? = null,
    val trackCount: String? = null
)

sealed interface ShelfItem {
    data class SongItem(val song: Song) : ShelfItem
    data class AlbumShelfItem(val album: AlbumItem) : ShelfItem
    data class ArtistShelfItem(val artist: ArtistItem) : ShelfItem
    data class PlaylistShelfItem(val playlist: PlaylistItem) : ShelfItem
}

data class Shelf(
    val title: String,
    val items: List<ShelfItem>,
    val moreBrowseId: String? = null
)

data class ArtistPage(
    val browseId: String,
    val name: String,
    val thumbnail: String?,
    val subscribers: String?,
    val description: String?,
    val topSongs: List<Song>,
    val shelves: List<Shelf>
)

data class AlbumPage(
    val browseId: String,
    val title: String,
    val artist: String,
    val artistId: String?,
    val year: String?,
    val thumbnail: String?,
    val songs: List<Song>
)

data class PlaylistPage(
    val browseId: String,
    val title: String,
    val author: String?,
    val thumbnail: String?,
    val description: String?,
    val songs: List<Song>
)

fun List<Song>.toJsonArray(): JSONArray = JSONArray().also { arr -> forEach { arr.put(it.toJson()) } }

fun JSONArray.toSongList(): List<Song> = (0 until length()).map { Song.fromJson(getJSONObject(it)) }

fun formatDuration(sec: Int): String {
    if (sec <= 0) return "--:--"
    val h = sec / 3600; val m = (sec % 3600) / 60; val s = sec % 60
    return if (h > 0) "%d:%02d:%02d".format(h, m, s) else "%d:%02d".format(m, s)
}

fun parseDurationText(text: String): Int {
    val parts = text.trim().split(":").mapNotNull { it.toIntOrNull() }
    return when (parts.size) {
        2 -> parts[0] * 60 + parts[1]
        3 -> parts[0] * 3600 + parts[1] * 60 + parts[2]
        else -> 0
    }
}
