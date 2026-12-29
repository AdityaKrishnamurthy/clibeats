@file:Suppress("ForbiddenImport")

package com.clibeats.playback

import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.ResolvingDataSource
import com.clibeats.data.local.dao.DownloadedTrackDao
import com.clibeats.domain.model.Track
import kotlinx.coroutines.runBlocking
import java.io.File
import java.io.IOException

/**
 * Lazily turns `clibeats://track?p=<providerId>&id=<trackId>` placeholder URIs into real
 * stream URLs when ExoPlayer opens the item. Runs on ExoPlayer's loader thread, so
 * blocking here never touches the main thread.
 *
 * Priority order:
 * 1. Durable offline downloads ([DownloadedTrackDao])
 * 2. Fresh remote resolution via [StreamResolver] (buffered through Media3's SimpleCache)
 */
@OptIn(UnstableApi::class)
class TrackUriResolver(
    private val streamResolver: dagger.Lazy<StreamResolver>,
    private val downloadedTrackDao: dagger.Lazy<DownloadedTrackDao>? = null,
) : ResolvingDataSource.Resolver {
    override fun resolveDataSpec(dataSpec: DataSpec): DataSpec {
        val uri = dataSpec.uri
        if (uri.scheme != SCHEME) return dataSpec
        val providerId = uri.getQueryParameter("p").orEmpty()
        val trackId = uri.getQueryParameter("id") ?: throw IOException("Missing track id in $uri")
        val title = uri.getQueryParameter("t").orEmpty()
        val artist = uri.getQueryParameter("a").orEmpty()

        val resolved =
            runBlocking {
                // 1. Check durable offline downloads
                val downloads = downloadedTrackDao.takeUnless { isRecovery(uri) }
                downloads?.get()?.getById(trackId)?.let { entity ->
                    val file = File(entity.filePath)
                    if (file.isFile && file.canRead() && file.length() > 0L) {
                        return@runBlocking Uri.fromFile(file) to null
                    }
                }

                // 2. Resolve stream URL + matching client User-Agent (eliminates CDN 403s)
                runCatching {
                    val startMs = System.currentTimeMillis()
                    val track = placeholderTrack(trackId, providerId, title, artist)
                    val resolver = streamResolver.get()
                    resolver.cancelPrebuffer(trackId)
                    resolver.resolve(track).streamUrl?.let { url ->
                        val elapsed = (System.currentTimeMillis() - startMs).coerceAtLeast(0L)
                        com.clibeats.util.DiagnosticLogger.logResolveLatency(trackId, providerId, elapsed)
                        resolver.rememberPlaybackBitrate(track, url)
                        Uri.parse(url) to resolver.userAgentFor(track, url)
                    }
                }.getOrElse { error ->
                    if (error is kotlinx.coroutines.CancellationException) throw error
                    throw IOException("Stream resolution failed for $trackId", error)
                }
            } ?: throw IOException("No stream URL for $trackId")
        val (resolvedUri, userAgent) = resolved
        return if (userAgent != null && resolvedUri.scheme?.startsWith("http") == true) {
            dataSpec.buildUpon()
                .setUri(resolvedUri)
                .setHttpRequestHeaders(dataSpec.httpRequestHeaders + ("User-Agent" to userAgent))
                .build()
        } else {
            dataSpec.withUri(resolvedUri)
        }
    }

    companion object {
        const val SCHEME = "clibeats"

        fun isRecovery(uri: Uri?): Boolean = uri?.scheme == SCHEME && uri.getQueryParameter("recovery") == "1"

        fun placeholderUri(
            track: Track,
            recovery: Boolean = false,
        ): Uri =
            Uri.Builder()
                .scheme(SCHEME)
                .authority("track")
                .appendQueryParameter("p", track.providerId)
                .appendQueryParameter("id", track.id)
                .apply {
                    if (recovery) appendQueryParameter("recovery", "1")
                    if (track.title.isNotBlank()) appendQueryParameter("t", track.title)
                    if (track.artist.isNotBlank()) appendQueryParameter("a", track.artist)
                }
                .build()

        private fun placeholderTrack(
            id: String,
            providerId: String,
            title: String = "",
            artist: String = "",
        ) = Track(
            id = id,
            title = title,
            artist = artist,
            album = "",
            durationMs = 0L,
            artworkUrl = null,
            streamUrl = null,
            providerId = providerId,
        )
    }
}
