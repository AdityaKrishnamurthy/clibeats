@file:Suppress("ForbiddenImport")

package com.clibeats.presentation.component

import com.clibeats.domain.model.Track
import com.clibeats.domain.repository.LibraryRepository
import com.clibeats.domain.repository.PlaylistRepository
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

private val favoriteLock = Mutex()

internal suspend fun Notices.favorites(
    library: LibraryRepository,
    tracks: List<Track>,
    toggle: Boolean = false,
    remove: Boolean = false,
) {
    val changed = mutableListOf<Track>()
    var failures = 0
    var removing = remove
    favoriteLock.withLock {
        tracks.distinctBy { it.id }.forEach { track ->
            attempt {
                val liked = library.isLiked(track.id).first()
                if (toggle) removing = liked
                if (liked == removing) {
                    if (removing) library.toggleLike(track) else library.addToFavorites(track)
                    changed += track
                }
            }.onFailure { failures++ }
        }
    }
    if (changed.isEmpty()) {
        if (failures > 0) error("Couldn't update Favorites") else show("Already in Favorites")
        return
    }
    val count = if (tracks.size == 1) "" else " ${changed.size}"
    val result = if (removing) "Removed$count from Favorites" else "Added$count to Favorites"
    undo(if (failures == 0) result else "$result · $failures failed") {
        favoriteLock.withLock {
            changed.forEach {
                if (library.isLiked(it.id).first() != removing) library.toggleLike(it)
            }
        }
    }
}

internal suspend fun Notices.addSongs(
    repo: PlaylistRepository,
    tracks: List<Track>,
    playlistId: String? = null,
    newName: String? = null,
) {
    attempt {
        val id = playlistId ?: repo.createAppPlaylist(requireNotNull(newName).trim(), emptyList())
        val name = newName?.trim() ?: requireNotNull(repo.getPlaylistById(id)).name
        val failed = mutableListOf<Track>()
        val inserted = mutableListOf<String>()
        tracks.forEach { song ->
            attempt { repo.addTrackToPlaylist(id, song) }
                .onSuccess { if (it) inserted += song.id }
                .onFailure { failed += song }
        }
        val added = inserted.size
        val duplicates = tracks.size - failed.size - added
        val result = summary(name, added, duplicates, failed.size, newName != null)
        val notice =
            when {
                failed.isNotEmpty() -> {
                    val text = if (added == 0) result else "$result · ${failed.size} failed"
                    Notice(text, Tone.ERROR, "Retry") { addSongs(repo, failed, id) }
                }
                added == 0 -> Notice(result)
                else -> Notice(result, label = "View", playlistId = id)
            }
        if (inserted.isEmpty()) {
            post(notice)
        } else {
            post(notice.copy(undoAddition = { inserted.forEach { repo.removeSongFromPlaylist(id, it) } }))
        }
    }.onFailure { error("Couldn't save playlist") }
}

private fun summary(
    name: String,
    added: Int,
    duplicates: Int,
    failures: Int,
    created: Boolean,
): String =
    when {
        added == 0 && failures > 0 -> "Couldn't add to $name"
        added == 0 -> "Already in $name"
        duplicates > 0 -> "Added $added to $name · $duplicates already added"
        created -> "Created $name · $added added"
        added == 1 -> "Added to $name"
        else -> "Added $added songs to $name"
    }
