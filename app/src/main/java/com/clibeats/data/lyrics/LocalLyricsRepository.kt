@file:Suppress("ReturnCount")

package com.clibeats.data.lyrics

import android.content.Context
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.util.LruCache
import com.clibeats.domain.model.Lyrics
import com.clibeats.domain.model.Track
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileInputStream
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Lyrics for local songs, read from their embedded tags and cached until the next scan.
 */
@Singleton
class LocalLyricsRepository
    @Inject
    constructor(
        @ApplicationContext private val context: Context,
    ) {
        private val cache = LruCache<Pair<Long, String>, CachedLyrics>(CACHE_SIZE)
        private val _revision = MutableStateFlow(0L)
        val revision = _revision.asStateFlow()

        private class CachedLyrics(
            val lyrics: Lyrics?,
        )

        fun onScanCompleted() {
            _revision.update { it + 1 }
        }

        /** Null when [track] isn't a local file or has no lyrics. */
        suspend fun lyricsFor(track: Track): Lyrics? {
            if (track.providerId != LOCAL_PROVIDER) return null
            val location = track.streamUrl?.takeIf { it.isNotBlank() } ?: return null
            val key = revision.value to location
            cache.get(key)?.let { return it.lyrics }
            val lyrics =
                withContext(Dispatchers.IO) {
                    val candidates = runCatching { tagTexts(location) }.getOrDefault(emptyList())
                    pickBest(candidates.mapNotNull(LrcParser::parse))
                }
            cache.put(key, CachedLyrics(lyrics))
            return lyrics
        }

        private fun tagTexts(location: String): List<String> {
            if (location.startsWith("content:")) {
                val descriptor =
                    context.contentResolver.openFileDescriptor(Uri.parse(location), "r") ?: return emptyList()
                return ParcelFileDescriptor.AutoCloseInputStream(descriptor).use { input ->
                    TagLyricsReader.read(ChannelSource(input.channel))
                }
            }
            val file = fileOf(location) ?: return emptyList()
            return FileInputStream(file).use { input -> TagLyricsReader.read(ChannelSource(input.channel)) }
        }

        private fun fileOf(location: String): File? {
            val path = if (location.startsWith("file://")) Uri.parse(location).path else location
            return path?.let(::File)?.takeIf { it.isFile }
        }

        private companion object {
            const val LOCAL_PROVIDER = "local"
            const val CACHE_SIZE = 64
        }
    }

/**
 * The version to show when a song carries several: syllable-synced, then line-synced, then plain text; among
 * equals, the one with more lines (some taggers keep an older, shorter copy in a second field).
 */
internal fun pickBest(candidates: List<Lyrics>): Lyrics? =
    candidates.maxWithOrNull(
        compareBy<Lyrics> {
            when {
                it is Lyrics.Synced && it.hasWordTiming -> 2
                it is Lyrics.Synced -> 1
                else -> 0
            }
        }.thenBy {
            when (it) {
                is Lyrics.Synced -> it.lines.count { line -> line.text.isNotBlank() }
                is Lyrics.Plain -> it.text.lines().count { line -> line.isNotBlank() }
            }
        },
    )
