@file:Suppress(
    "ForbiddenImport",
    "ReturnCount",
    "TooGenericExceptionCaught",
    "SwallowedException",
    "MagicNumber",
    "MaxLineLength",
)

package com.clibeats.data.provider.youtube

import com.clibeats.domain.model.MEDIUM_MAX_BPS
import com.clibeats.domain.model.StreamTier
import com.clibeats.util.DiagnosticLogger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.RequestBody.Companion.toRequestBody
import org.schabi.newpipe.extractor.NewPipe
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.downloader.Downloader
import org.schabi.newpipe.extractor.services.youtube.extractors.YoutubeStreamExtractor
import org.schabi.newpipe.extractor.stream.AudioStream
import java.util.concurrent.atomic.AtomicBoolean
import javax.inject.Inject
import javax.inject.Singleton
import okhttp3.Request as OkHttpRequest
import org.schabi.newpipe.extractor.downloader.Request as NPRequest
import org.schabi.newpipe.extractor.downloader.Response as NPResponse

@Singleton
class NewPipeExtractorResolver
    @Inject
    constructor(
        private val okHttpClient: OkHttpClient,
    ) {
        private val isInitialized = AtomicBoolean(false)

        private fun ensureInitialized() {
            if (isInitialized.compareAndSet(false, true)) {
                NewPipe.init(
                    object : Downloader() {
                        override fun execute(request: NPRequest): NPResponse {
                            val reqBuilder = OkHttpRequest.Builder().url(request.url())
                            reqBuilder.header(
                                "User-Agent",
                                "Mozilla/5.0 (Windows NT 10.0; Win64; x64) " +
                                    "AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Safari/537.36",
                            )
                            reqBuilder.header("Accept-Language", "en-US,en;q=0.9")

                            request.headers().forEach { (k, values) ->
                                values.forEach { v -> reqBuilder.addHeader(k, v) }
                            }

                            val dataToSend = request.dataToSend()
                            if (dataToSend != null) {
                                val body = dataToSend.toRequestBody("application/json".toMediaType())
                                reqBuilder.post(body)
                            }

                            val response = okHttpClient.newCall(reqBuilder.build()).execute()
                            val responseBodyStr = response.body?.string() ?: ""
                            return NPResponse(
                                response.code,
                                response.message,
                                response.headers.toMultimap(),
                                responseBodyStr,
                                request.url(),
                            )
                        }
                    },
                )
            }
        }

        suspend fun resolveStream(
            rawId: String,
            traceId: String,
            /** Downloads: the best stream even when Data saver is on. */
            tier: StreamTier = StreamTier.HIGH,
        ): ExtractedStreamInfo? =
            withContext(Dispatchers.IO) {
                ensureInitialized()
                try {
                    DiagnosticLogger.logPlayerRequest(traceId, "NEWPIPE_EXTRACTOR", rawId)
                    val watchUrl = "https://www.youtube.com/watch?v=$rawId"
                    val extractor = ServiceList.YouTube.getStreamExtractor(watchUrl) as YoutubeStreamExtractor
                    extractor.fetchPage()

                    val audioStreams = extractor.audioStreams
                    if (audioStreams.isEmpty()) {
                        DiagnosticLogger.logPlayerResponse(traceId, "NEWPIPE_EXTRACTOR", "NO_AUDIO_STREAMS")
                        return@withContext null
                    }

                    val selectedStream = selectAudioStream(audioStreams, tier)
                    val streamUrl = selectedStream.content
                    if (streamUrl.isBlank()) {
                        DiagnosticLogger.logPlayerResponse(traceId, "NEWPIPE_EXTRACTOR", "EMPTY_STREAM_URL")
                        return@withContext null
                    }

                    DiagnosticLogger.logPlayerResponse(traceId, "NEWPIPE_EXTRACTOR", "OK")

                    // The format's own MIME type ("audio/webm" for Opus, "audio/mp4" for AAC).
                    val mimeType = selectedStream.format?.mimeType ?: "audio/mp4"

                    val uriHost = runCatching { java.net.URI(streamUrl).host }.getOrNull() ?: "googlevideo.com"
                    val expiresAtMs = parseExpiryFromUrl(streamUrl)

                    ExtractedStreamInfo(
                        url = streamUrl,
                        mimeType = mimeType,
                        bitrate = streamAverageBitrate(selectedStream),
                        itag = selectedStream.itag,
                        host = uriHost,
                        expiresAtMs = expiresAtMs,
                    )
                } catch (e: Exception) {
                    DiagnosticLogger.logPlayerResponse(traceId, "NEWPIPE_EXTRACTOR", "ERROR: ${e.message}")
                    null
                }
            }

        private fun streamAverageBitrate(stream: AudioStream): Int =
            stream.itagItem?.let { averageAudioBitrate(it.contentLength, it.approxDurationMs) } ?: 0

        private fun selectAudioStream(
            streams: List<AudioStream>,
            tier: StreamTier,
        ): AudioStream {
            // A nominal bitrate helps rank streams whose average could not be measured.
            fun rank(stream: AudioStream): Int {
                val average = streamAverageBitrate(stream)
                return average.takeIf { it > 0 } ?: stream.averageBitrate * 1000
            }
            val known = streams.filter { rank(it) > 0 }.ifEmpty { streams }
            return when (tier) {
                StreamTier.HIGH -> known.maxByOrNull(::rank)
                StreamTier.LOW -> known.minByOrNull(::rank)
                StreamTier.MEDIUM ->
                    known.filter { rank(it) in 1..MEDIUM_MAX_BPS }.maxByOrNull(::rank) ?: known.minByOrNull(::rank)
            } ?: streams.first()
        }

        private fun parseExpiryFromUrl(url: String): Long {
            val now = System.currentTimeMillis()
            val defaultExpiry = now + 5 * 60 * 60 * 1000L // 5 hours default
            return try {
                val expireParam = url.substringAfter("expire=", "").substringBefore("&")
                if (expireParam.isNotBlank()) {
                    val expireSeconds = expireParam.toLong()
                    expireSeconds * 1000L
                } else {
                    defaultExpiry
                }
            } catch (e: Exception) {
                defaultExpiry
            }
        }
    }
