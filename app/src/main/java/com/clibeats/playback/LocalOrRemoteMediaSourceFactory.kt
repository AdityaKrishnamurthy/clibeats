@file:Suppress("ForbiddenImport")

package com.clibeats.playback

import androidx.annotation.OptIn
import androidx.media3.common.MediaItem
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.drm.DrmSessionManagerProvider
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.upstream.LoadErrorHandlingPolicy

/** Local files and recovery streams bypass the normal remote byte cache. */
@OptIn(UnstableApi::class)
class LocalOrRemoteMediaSourceFactory(
    private val local: MediaSource.Factory,
    private val remote: MediaSource.Factory,
    private val recovery: MediaSource.Factory,
) : MediaSource.Factory {
    override fun setDrmSessionManagerProvider(provider: DrmSessionManagerProvider): MediaSource.Factory =
        apply {
            local.setDrmSessionManagerProvider(provider)
            remote.setDrmSessionManagerProvider(provider)
            recovery.setDrmSessionManagerProvider(provider)
        }

    override fun setLoadErrorHandlingPolicy(policy: LoadErrorHandlingPolicy): MediaSource.Factory =
        apply {
            local.setLoadErrorHandlingPolicy(policy)
            remote.setLoadErrorHandlingPolicy(policy)
            recovery.setLoadErrorHandlingPolicy(policy)
        }

    override fun getSupportedTypes(): IntArray = remote.supportedTypes

    override fun createMediaSource(mediaItem: MediaItem): MediaSource {
        val uri = mediaItem.localConfiguration?.uri
        return when {
            uri?.scheme == "content" || uri?.scheme == "file" -> local.createMediaSource(mediaItem)
            TrackUriResolver.isRecovery(uri) -> recovery.createMediaSource(mediaItem)
            else -> remote.createMediaSource(mediaItem)
        }
    }
}
