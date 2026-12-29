@file:Suppress("ForbiddenImport")

package com.clibeats.data.network

import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.Call
import org.junit.Test
import org.mockito.kotlin.any
import org.mockito.kotlin.mock
import org.mockito.kotlin.verify

class HttpTextTest {
    @Test
    fun `a stalled request is cancelled at its coroutine deadline`() =
        runTest {
            val call = mock<Call>()
            assertThat(withTimeoutOrNull(3500L) { call.awaitText() }).isNull()
            verify(call).enqueue(any())
            verify(call).cancel()
        }
}
