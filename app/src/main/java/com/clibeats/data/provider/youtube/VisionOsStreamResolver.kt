@file:Suppress("ForbiddenImport", "ReturnCount", "TooGenericExceptionCaught", "MagicNumber")

package com.clibeats.data.provider.youtube

import com.clibeats.data.network.awaitText
import com.clibeats.data.provider.dto.UserLocale
import com.clibeats.di.NetworkModule
import com.clibeats.domain.model.StreamTier
import com.clibeats.util.DiagnosticLogger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.security.SecureRandom
import javax.inject.Inject
import javax.inject.Named
import javax.inject.Singleton

/**
 * Direct YouTube InnerTube `VISIONOS` stream resolver (same client used by NewPipeExtractor v0.27.1),
 * skipping NewPipe's extra metadata/thumbnail/next requests and caching the `visitorData` token in RAM.
 *
 * Resolves full-song HTTP 200 audio URLs in a single ~160-220 ms POST (zero 403s on unbounded Range).
 */
@Singleton
class VisionOsStreamResolver
    @Inject
    constructor(
        @Named(NetworkModule.STREAM_RESOLVE_QUALIFIER) private val okHttpClient: OkHttpClient,
        private val json: Json,
    ) {
        private val warmScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        private val visitorMutex = Mutex()
        private val random = SecureRandom()

        @Volatile
        private var cachedVisitorData: String? = null

        @Volatile
        private var visitorExpiresAtMs: Long = 0L

        init {
            // Pre-warm visitorData + TLS 1.3 / HTTP/2 connection to www.youtube.com at app start
            // so even the very first cold song tap skips visitor_id and TCP/TLS handshakes.
            warmScope.launch { runCatching { ensureVisitorData(forceRefresh = false) } }
        }

        fun invalidateVisitorData() {
            cachedVisitorData = null
            visitorExpiresAtMs = 0L
        }

        suspend fun resolveStream(
            rawId: String,
            traceId: String,
            tier: StreamTier = StreamTier.HIGH,
            preferMp4Container: Boolean = false,
        ): ExtractedStreamInfo? =
            withContext(Dispatchers.IO) {
                val first =
                    fetchPlayerStream(
                        rawId = rawId,
                        traceId = traceId,
                        tier = tier,
                        preferMp4Container = preferMp4Container,
                        forceFreshVisitor = false,
                    )
                if (first.stream != null || !first.retryWithFreshVisitor) {
                    return@withContext first.stream
                }
                invalidateVisitorData()
                fetchPlayerStream(
                    rawId = rawId,
                    traceId = traceId,
                    tier = tier,
                    preferMp4Container = preferMp4Container,
                    forceFreshVisitor = true,
                ).stream
            }

        private suspend fun fetchPlayerStream(
            rawId: String,
            traceId: String,
            tier: StreamTier,
            preferMp4Container: Boolean,
            forceFreshVisitor: Boolean,
        ): VisionOsAttempt {
            val visitorData = ensureVisitorData(forceRefresh = forceFreshVisitor) ?: return VisionOsAttempt(null, false)
            val ua = currentUserAgent()
            val cpn = randomToken(CPN_LENGTH)
            val tParam = randomToken(T_PARAM_LENGTH)
            val bodyJson = buildPlayerBody(rawId, cpn, visitorData)

            DiagnosticLogger.logPlayerRequest(traceId, CLIENT_NAME, rawId)
            val responseText =
                runCatching {
                    val req =
                        Request.Builder()
                            .url("$PLAYER_BASE_URL?t=$tParam&id=$rawId&prettyPrint=false")
                            .header("User-Agent", ua)
                            .header("X-Goog-Api-Format-Version", "2")
                            .post(bodyJson.toRequestBody(JSON_MEDIA_TYPE))
                            .build()
                    okHttpClient.newCall(req).awaitText()
                }.onFailure { if (it is CancellationException) throw it }.getOrNull()

            if (responseText.isNullOrBlank()) {
                DiagnosticLogger.logPlayerResponse(traceId, CLIENT_NAME, "HTTP_ERROR")
                return VisionOsAttempt(null, false)
            }

            val root =
                runCatching { json.parseToJsonElement(responseText).jsonObject }.getOrNull()
                    ?: return VisionOsAttempt(null, false)
            val playability = root["playabilityStatus"]?.jsonObject
            val status = playability?.get("status")?.jsonPrimitive?.contentOrNull ?: "OK"
            DiagnosticLogger.logPlayerResponse(traceId, CLIENT_NAME, status)
            if (status == "LOGIN_REQUIRED") {
                return VisionOsAttempt(null, retryWithFreshVisitor = !forceFreshVisitor)
            }
            if (status == "UNPLAYABLE" || status == "ERROR") {
                return VisionOsAttempt(null, false)
            }

            val streamingData = root["streamingData"] ?: return VisionOsAttempt(null, false)
            val extracted =
                StreamUrlDeobfuscator.extractAudioStream(
                    streamingData = streamingData,
                    traceId = traceId,
                    tier = tier,
                    preferMp4Container = preferMp4Container,
                )
            return VisionOsAttempt(extracted?.copy(userAgent = ua), false)
        }

        private suspend fun ensureVisitorData(forceRefresh: Boolean): String? {
            val now = System.currentTimeMillis()
            val existing = cachedVisitorData
            if (!forceRefresh && !existing.isNullOrBlank() && now < visitorExpiresAtMs) {
                return existing
            }
            return visitorMutex.withLock {
                val again = cachedVisitorData
                if (!forceRefresh && !again.isNullOrBlank() && System.currentTimeMillis() < visitorExpiresAtMs) {
                    return@withLock again
                }
                val fetched = fetchVisitorData()
                if (!fetched.isNullOrBlank()) {
                    cachedVisitorData = fetched
                    visitorExpiresAtMs = System.currentTimeMillis() + VISITOR_TTL_MS
                }
                fetched
            }
        }

        private suspend fun fetchVisitorData(): String? =
            runCatching {
                val bodyJson =
                    buildJsonObject {
                        putJsonObject("context") {
                            put("client", buildClientObject(visitorData = null))
                        }
                    }.toString()
                val req =
                    Request.Builder()
                        .url(VISITOR_ID_URL)
                        .header("User-Agent", currentUserAgent())
                        .header("X-Goog-Api-Format-Version", "2")
                        .post(bodyJson.toRequestBody(JSON_MEDIA_TYPE))
                        .build()
                val raw = okHttpClient.newCall(req).awaitText() ?: return@runCatching null
                val root = json.parseToJsonElement(raw).jsonObject
                root["responseContext"]?.jsonObject?.get("visitorData")?.jsonPrimitive?.contentOrNull
            }.onFailure { if (it is CancellationException) throw it }.getOrNull()

        private fun buildPlayerBody(
            videoId: String,
            cpn: String,
            visitorData: String,
        ): String =
            buildJsonObject {
                putJsonObject("context") {
                    put("client", buildClientObject(visitorData))
                }
                put("videoId", videoId)
                put("cpn", cpn)
                put("contentCheckOk", true)
                put("racyCheckOk", true)
            }.toString()

        private fun buildClientObject(visitorData: String?): JsonObject =
            buildJsonObject {
                put("clientName", CLIENT_NAME)
                put("clientVersion", CLIENT_VERSION)
                put("clientScreen", CLIENT_SCREEN)
                put("platform", CLIENT_PLATFORM)
                put("deviceMake", DEVICE_MAKE)
                put("deviceModel", DEVICE_MODEL)
                put("osName", OS_NAME)
                put("osVersion", OS_VERSION)
                put("hl", UserLocale.hl)
                put("gl", UserLocale.gl)
                if (!visitorData.isNullOrBlank()) {
                    put("visitorData", JsonPrimitive(visitorData))
                }
            }

        private fun randomToken(length: Int): String =
            buildString(length) {
                repeat(length) {
                    append(TOKEN_ALPHABET[random.nextInt(TOKEN_ALPHABET.length)])
                }
            }

        private data class VisionOsAttempt(
            val stream: ExtractedStreamInfo?,
            val retryWithFreshVisitor: Boolean,
        )

        companion object {
            const val CLIENT_NAME = "VISIONOS"
            private const val CLIENT_VERSION = "1.04"
            private const val CLIENT_SCREEN = "WATCH"
            private const val CLIENT_PLATFORM = "MOBILE"
            private const val DEVICE_MAKE = "Apple"
            private const val DEVICE_MODEL = "RealityDevice17,1"
            private const val OS_NAME = "visionOS"
            private const val OS_VERSION = "26.6.0.23O770"
            private const val UA_OS_VERSION = "26_6_0"
            private const val VISITOR_ID_URL = "https://www.youtube.com/youtubei/v1/visitor_id?prettyPrint=false"
            private const val PLAYER_BASE_URL = "https://www.youtube.com/youtubei/v1/player"
            private const val VISITOR_TTL_MS = 25 * 60 * 1000L
            private const val CPN_LENGTH = 16
            private const val T_PARAM_LENGTH = 12
            private const val TOKEN_ALPHABET = "abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789-_"
            private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()

            fun currentUserAgent(): String =
                "com.google.ios.youtube/$CLIENT_VERSION " +
                    "($DEVICE_MODEL; U; CPU OS $UA_OS_VERSION like Mac OS X; ${UserLocale.hl}_${UserLocale.gl})"
        }
    }
