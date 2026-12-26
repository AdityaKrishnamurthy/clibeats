@file:Suppress("FunctionNaming", "ktlint:standard:function-naming")

package com.clibeats.presentation.component

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalViewConfiguration
import androidx.compose.ui.platform.ViewConfiguration

private const val FAST_LONG_PRESS_MS = 220L

/**
 * Halves the long-press hold timeout (from Android's ~400–500ms default down to 220ms) for song
 * rows and cards so the action popup responds immediately while preserving normal tap and scroll
 * touch-slop thresholds.
 */
@Composable
fun FastLongPress(content: @Composable () -> Unit) {
    val base = LocalViewConfiguration.current
    val fast =
        remember(base) {
            object : ViewConfiguration by base {
                override val longPressTimeoutMillis: Long = FAST_LONG_PRESS_MS
            }
        }
    CompositionLocalProvider(LocalViewConfiguration provides fast, content = content)
}
