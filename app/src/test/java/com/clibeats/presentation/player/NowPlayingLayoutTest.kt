package com.clibeats.presentation.player

import androidx.compose.ui.unit.dp
import com.google.common.truth.Truth.assertThat
import org.junit.Test

class NowPlayingLayoutTest {
    private fun estimatedArtworkWidthFill(
        widthDp: Float,
        heightDp: Float,
        fontScale: Float = 1f,
    ): Float {
        val layout = nowPlayingLayout(widthDp.dp, heightDp.dp, fontScale)
        val contentWidth = widthDp - layout.horizontalPadding.value * 2
        val header =
            layout.headerVerticalPadding.value * 2 + 4f + layout.playingFromTopPadding.value + (16f + 22f) * fontScale
        val titleBlock =
            (60f * layout.titleScaleFactor + 22f) * fontScale + layout.qualityPillTopGap.value + 24f
        val bottomActions = 48f + layout.bottomRowBottomPadding.value
        val chrome =
            header +
                layout.afterHeaderGap.value +
                layout.afterArtworkGap.value +
                titleBlock +
                layout.afterInfoGap.value +
                layout.waveformFullHeight.value +
                layout.afterWaveformGap.value +
                layout.volumeRowHeight.value +
                bottomActions
        val artworkSide = (heightDp - chrome).coerceAtMost(layout.artworkLimit.value).coerceAtLeast(0f)
        return artworkSide / contentWidth
    }

    @Test
    fun `cover and waveform scale with safe height across navigation modes`() {
        for ((width, height) in listOf(360 to 698, 360 to 726, 411 to 852, 432 to 920)) {
            val layout = nowPlayingLayout(width.dp, height.dp)
            assertThat(layout.artworkLimit.value).isWithin(0.1f).of(height * 0.4f)
            assertThat(layout.waveformFullHeight.value).isWithin(0.1f).of(height * 0.22f)
            assertThat(estimatedArtworkWidthFill(width.toFloat(), height.toFloat())).isAtLeast(0.78f)
            assertThat(layout.playButtonSize.value).isAtLeast(64f)
        }
    }

    @Test
    fun `limits artwork on narrow phones and keeps controls usable with large type`() {
        assertThat(nowPlayingLayout(320.dp, 900.dp).artworkLimit).isEqualTo(280.dp)
        assertThat(estimatedArtworkWidthFill(360f, 698f, fontScale = 1.15f)).isAtLeast(0.70f)
        assertThat(nowPlayingLayout(360.dp, 640.dp).waveformFullHeight.value).isAtLeast(140f)
    }
}
