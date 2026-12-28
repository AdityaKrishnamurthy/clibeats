package com.clibeats.data.network

import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.Call
import okhttp3.Callback
import okhttp3.Response
import java.io.IOException
import kotlin.coroutines.resumeWithException

/** Keep the call cancellable through the body read so a timed-out lookup releases its socket. */
internal suspend fun Call.awaitText(): String? =
    suspendCancellableCoroutine { continuation ->
        continuation.invokeOnCancellation { cancel() }
        enqueue(
            object : Callback {
                override fun onFailure(
                    call: Call,
                    e: IOException,
                ) {
                    continuation.resumeWithException(e)
                }

                override fun onResponse(
                    call: Call,
                    response: Response,
                ) {
                    continuation.resumeWith(
                        runCatching { response.use { if (it.isSuccessful) it.body?.string() else null } },
                    )
                }
            },
        )
    }
