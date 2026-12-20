package com.nocturne.app.ui

import com.nocturne.app.data.AlbumItem
import com.nocturne.app.data.ArtistItem
import com.nocturne.app.data.PlaylistItem

sealed interface Route {
    data object Home : Route
    data object Search : Route
    data object Library : Route
    data object Settings : Route
    data object LikedSongs : Route
    data object DownloadsPage : Route
    data object CachedPage : Route
    data object History : Route
    data class Artist(val artist: ArtistItem) : Route
    data class Album(val album: AlbumItem) : Route
    data class Playlist(val playlist: PlaylistItem) : Route
    data class LocalPlaylist(val playlistId: String) : Route
    data class ShelfMore(val title: String, val browseId: String) : Route
}

class Navigator {
    var stack: List<Route> = listOf(Route.Home)
        private set

    fun push(route: Route): List<Route> {
        stack = stack + route
        return stack
    }

    fun pop(): List<Route> {
        if (stack.size > 1) stack = stack.dropLast(1)
        return stack
    }

    fun goTab(route: Route): List<Route> {
        stack = listOf(route)
        return stack
    }

    val current: Route get() = stack.last()
    val canPop: Boolean get() = stack.size > 1
}
