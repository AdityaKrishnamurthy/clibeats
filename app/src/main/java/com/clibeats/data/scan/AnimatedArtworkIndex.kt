package com.clibeats.data.scan

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import com.clibeats.domain.provider.ProviderId
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONObject
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Animated covers for local songs: a GIF or animated WebP next to a song with the same name
 * (`Song.flac` + `Song.gif` or `Song.webp`) plays in place of its still cover on Now Playing.
 *
 * Found by the folder scan and kept in a small file (song id -> image URI), so nothing extra is stored per
 * song in the database.
 */
@Singleton
class AnimatedArtworkIndex
    @Inject
    constructor(
        @ApplicationContext context: Context,
    ) {
        private val file = File(context.filesDir, FILE_NAME)
        private val _covers = MutableStateFlow(load())

        /** Song id -> content URI of its animated cover. */
        val covers: StateFlow<Map<String, String>> = _covers.asStateFlow()

        /**
         * Records the covers found by a folder scan. A [complete] scan replaces the list; when some folders
         * couldn't be read, the covers found are added and the rest kept.
         */
        fun update(
            scans: List<CoverScan>,
            complete: Boolean,
        ) {
            val found = scans.fold(emptyMap<String, String>()) { acc, scan -> acc + scan.covers() }
            save(if (complete) found else _covers.value + found)
        }

        private fun save(covers: Map<String, String>) {
            if (covers == _covers.value) return
            _covers.value = covers
            runCatching { file.writeText(JSONObject(covers).toString()) }
        }

        private fun load(): Map<String, String> =
            runCatching {
                if (!file.isFile) return emptyMap()
                val json = JSONObject(file.readText())
                json.keys().asSequence().associateWith { json.getString(it) }
            }.getOrDefault(emptyMap())

        private companion object {
            const val FILE_NAME = "animated_artwork.json"
        }
    }

/** One music folder's listing: (path inside it, document id) for its songs and its GIF / WebP files. */
class CoverScan(
    private val tree: Uri,
    private val songs: List<Pair<String, String>>,
    private val images: List<Pair<String, String>>,
) {
    /** Song id -> animated cover URI. */
    fun covers(): Map<String, String> =
        matchAnimatedCovers(
            songs.associate { (path, docId) -> path to ProviderId.composite(LOCAL_PROVIDER, docId) },
            images.associate { (path, docId) ->
                path to DocumentsContract.buildDocumentUriUsingTree(tree, docId).toString()
            },
        )
}

private const val LOCAL_PROVIDER = "local"

/** Image extensions that can carry animation and that Android decodes natively. */
internal val ANIMATED_COVER_EXTENSIONS = setOf("gif", "webp")

/**
 * Pairs songs with animated covers in the same folder and with the same name (case ignored), e.g.
 * `rock/Song.flac` with `rock/song.GIF`. [songs] and [images] map a path inside the music folder to an id /
 * URI; the result maps song ids to image URIs.
 */
internal fun matchAnimatedCovers(
    songs: Map<String, String>,
    images: Map<String, String>,
): Map<String, String> {
    if (images.isEmpty()) return emptyMap()
    val byStem = images.entries.associate { (path, uri) -> stem(path) to uri }
    return songs.entries.mapNotNull { (path, id) -> byStem[stem(path)]?.let { id to it } }.toMap()
}

private fun stem(path: String): String = path.substringBeforeLast('.').lowercase()
