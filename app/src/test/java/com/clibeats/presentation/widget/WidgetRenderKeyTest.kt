package com.clibeats.presentation.widget

import android.appwidget.AppWidgetManager
import android.os.Bundle
import com.clibeats.domain.model.WidgetStyle
import com.clibeats.presentation.player.waveformFor
import com.clibeats.presentation.theme.CliBeatsThemeMode
import com.google.common.truth.Truth.assertThat
import org.junit.Test

class WidgetRenderKeyTest {
    @Test
    fun `500ms playback ticks within same 5s bucket keep identical render key`() {
        val base =
            WidgetStateSnapshot(
                trackId = "t1",
                title = "Song",
                isPlaying = true,
                positionMs = 10_000L,
                durationMs = 200_000L,
            )
        val tick1 = base.copy(positionMs = 10_500L)
        val tick2 = base.copy(positionMs = 14_500L)
        val nextBucket = base.copy(positionMs = 15_000L)

        assertThat(tick1.toRenderKey()).isEqualTo(base.toRenderKey())
        assertThat(tick2.toRenderKey()).isEqualTo(base.toRenderKey())
        assertThat(nextBucket.toRenderKey()).isNotEqualTo(base.toRenderKey())
    }

    @Test
    fun `metadata and visual changes produce distinct render keys`() {
        val base = WidgetStateSnapshot(trackId = "t1", title = "Song", isPlaying = true, isLiked = false)
        assertThat(base.copy(isPlaying = false).toRenderKey()).isNotEqualTo(base.toRenderKey())
        assertThat(base.copy(isLiked = true).toRenderKey()).isNotEqualTo(base.toRenderKey())
        assertThat(base.copy(outputLabel = "BUDS").toRenderKey()).isNotEqualTo(base.toRenderKey())
        assertThat(
            base.copy(widgetStyleName = WidgetStyle.SOLID_TUI.name).toRenderKey(),
        ).isNotEqualTo(base.toRenderKey())
    }

    @Test
    fun `resolveBucket maps 2x2 4x1 and 4x2 sizes properly`() {
        val small =
            Bundle().apply {
                putInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH, 110)
                putInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT, 110)
            }
        val compact =
            Bundle().apply {
                putInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH, 250)
                putInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT, 64)
            }
        val medium =
            Bundle().apply {
                putInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH, 250)
                putInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT, 130)
            }

        assertThat(CliBeatsWidgetRenderer.resolveBucket(small)).isEqualTo(WidgetSizeBucket.SMALL_SQUARE)
        assertThat(CliBeatsWidgetRenderer.resolveBucket(compact)).isEqualTo(WidgetSizeBucket.COMPACT_BAR)
        assertThat(CliBeatsWidgetRenderer.resolveBucket(medium)).isEqualTo(WidgetSizeBucket.MEDIUM_CARD)
        assertThat(CliBeatsWidgetRenderer.resolveBucket(null)).isEqualTo(WidgetSizeBucket.MEDIUM_CARD)
    }

    @Test
    fun `waveformFor generates deterministic normalized amplitudes for widgets`() {
        val first = waveformFor("track-123", 44)
        val second = waveformFor("track-123", 44)
        val other = waveformFor("track-999", 44)

        assertThat(first).hasSize(44)
        assertThat(first).isEqualTo(second)
        assertThat(first).isNotEqualTo(other)
        assertThat(first.all { it in 0.12f..1f }).isTrue()
    }

    @Test
    fun `ensureReadableAccent boosts dark accent on dark background and darkens bright accent on light`() {
        val veryDark = 0xFF101010.toInt()
        val boosted = WidgetBackdropRenderer.ensureReadableAccent(veryDark, isLight = false)
        assertThat(boosted).isNotEqualTo(veryDark)

        val veryBright = 0xFFFFFFFF.toInt()
        val darkened = WidgetBackdropRenderer.ensureReadableAccent(veryBright, isLight = true)
        assertThat(darkened).isNotEqualTo(veryBright)

        assertThat(WidgetStateSnapshot(themeModeName = CliBeatsThemeMode.AMOLED.name).themeMode)
            .isEqualTo(CliBeatsThemeMode.AMOLED)
    }
}
