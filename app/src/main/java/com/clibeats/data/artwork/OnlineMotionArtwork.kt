package com.clibeats.data.artwork

import android.util.LruCache
import com.clibeats.domain.model.Track
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.runInterruptible
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.abs

/** Matches online tracks to Apple Music releases and reads their public square motion covers. */
@Singleton
class OnlineMotionArtwork
    @Inject
    constructor(client: OkHttpClient) {
        private val http = client.newBuilder().callTimeout(5, TimeUnit.SECONDS).build()
        private val tracks = LruCache<String, String>(128)
        private val albums = LruCache<Long, String>(64)

        suspend fun find(track: Track): String? {
            // The lookup starts only after playback. Retry a transient connection failure
            // once while this track is still observed. Missing covers stay cached.
            repeat(2) { attempt ->
                try {
                    return lookup(track)
                } catch (_: IOException) {
                    if (attempt == 0) delay(RETRY_DELAY_MS)
                }
            }
            return null
        }

        private suspend fun lookup(track: Track): String? {
            if (track.title.isBlank() || track.artist.isBlank()) return null
            val cached = tracks.get(track.id)
            return if (cached != null) {
                cached.ifEmpty { null }
            } else {
                try {
                    runInterruptible(Dispatchers.IO) {
                        val url = findCover(track)
                        tracks.put(track.id, url.orEmpty())
                        url
                    }
                } catch (_: org.json.JSONException) {
                    null
                }
            }
        }

        private fun findCover(track: Track): String? {
            val search =
                SEARCH_URL.newBuilder()
                    .addQueryParameter("term", "${track.title} ${track.artist}")
                    .addQueryParameter("country", "US")
                    .addQueryParameter("entity", "song")
                    .addQueryParameter("limit", "20")
                    .build()
            val results = JSONObject(read(search)).optJSONArray("results") ?: return null
            val title = track.title.normalized()
            val artist = track.artist.normalized()
            val album = track.album.normalized()
            val matches =
                (0 until results.length()).mapNotNull(results::optJSONObject)
                    .filter {
                        val sameTitle = it.optString("trackName").normalized() == title
                        sameTitle && it.optString("artistName").normalized() == artist
                    }
                    .sortedWith(
                        compareByDescending<JSONObject> {
                            album.isNotEmpty() && it.optString("collectionName").normalized() == album
                        }.thenBy {
                            abs(it.optLong("trackTimeMillis", track.durationMs) - track.durationMs)
                        },
                    )
                    .map { it.optLong("collectionId") }
                    .filter { it > 0 }
                    .distinct()
            return matches.take(MAX_RELEASE_MATCHES).firstNotNullOfOrNull { id ->
                val motion = albums.get(id) ?: albumMotion(id).orEmpty().also { albums.put(id, it) }
                motion.ifEmpty { null }
            }
        }

        private fun albumMotion(id: Long): String? {
            val html = read("https://music.apple.com/us/album/$id".toHttpUrl())
            val json = SERVER_DATA.find(html)?.groupValues?.get(1) ?: return null
            val page = JSONObject(json).optJSONArray("data")?.optJSONObject(0)?.optJSONObject("data")
            val url =
                page?.optJSONArray("sections")?.optJSONObject(0)?.optJSONArray("items")?.optJSONObject(0)
                    ?.optJSONObject("videoArtwork")?.optJSONObject("dictionary")?.optJSONObject("motionDetailSquare")
                    ?.optString("video")?.toHttpUrlOrNull()
            return url?.takeIf {
                it.isHttps && it.host == "mvod.itunes.apple.com" && it.encodedPath.endsWith(".m3u8")
            }?.toString()
        }

        private fun read(url: HttpUrl): String =
            http.newCall(Request.Builder().url(url).build()).execute().use { response ->
                if (!response.isSuccessful) throw IOException("Artwork lookup returned HTTP ${response.code}")
                response.body?.string() ?: throw IOException("Artwork lookup returned an empty response")
            }

        private fun String.normalized(): String = lowercase().trim().replace(WHITESPACE, " ")

        private companion object {
            const val RETRY_DELAY_MS = 2_000L
            const val MAX_RELEASE_MATCHES = 3
            val SEARCH_URL = "https://itunes.apple.com/search".toHttpUrl()
            val WHITESPACE = Regex("\\s+")
            val SERVER_DATA =
                Regex(
                    """<script[^>]*id="serialized-server-data"[^>]*>(.*?)</script>""",
                    RegexOption.DOT_MATCHES_ALL,
                )
        }
    }
