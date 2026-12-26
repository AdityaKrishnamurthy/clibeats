package com.clibeats.presentation.widget

import android.util.SizeF
import com.clibeats.domain.model.WidgetStyle
import com.clibeats.presentation.player.waveformFor
import com.clibeats.presentation.theme.CliBeatsThemeMode
import com.google.common.truth.Truth.assertThat
import org.junit.Test

class WidgetRenderKeyTest {
    @Test
    fun `only song and focus changes start motion on an active widget`() {
        val card = WidgetRenderSpec(10, WidgetSizeBucket.MEDIUM_CARD, false, false, 250120)
        val shot = AppliedWidgetShot("one", 1, 0, card, 0, 120)
        assertThat(shot.shouldAnimate("one", card)).isFalse()
        assertThat(shot.shouldAnimate("two", card)).isTrue()
        assertThat(shot.shouldAnimate("one", card.copy(layoutId = 11, lyricsOnly = true))).isTrue()
        assertThat(shot.shouldAnimate("one", card.copy(layoutId = 12, sizeKey = 250190))).isFalse()
        assertThat(shot.shouldAnimate(null, card.copy(idle = true))).isFalse()
    }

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
        assertThat(base.copy(outputIconName = WidgetOutputIcon.BLUETOOTH.name).toRenderKey())
            .isNotEqualTo(base.toRenderKey())
        assertThat(base.copy(outputLabel = "Bluetooth speaker").toRenderKey()).isNotEqualTo(base.toRenderKey())
        assertThat(base.copy(upNextLabel = "Next Song · Artist").toRenderKey()).isNotEqualTo(base.toRenderKey())
        assertThat(
            base.copy(widgetStyleName = WidgetStyle.SOLID_TUI.name).toRenderKey(),
        ).isNotEqualTo(base.toRenderKey())
    }

    @Test
    fun `AudioOutput maps to crisp WidgetOutputIcon`() {
        assertThat(com.clibeats.domain.model.AudioOutput.PHONE_SPEAKER.toWidgetOutputIcon())
            .isEqualTo(WidgetOutputIcon.SPEAKER)
        assertThat(
            com.clibeats.domain.model.AudioOutput(
                name = "Sony WH-1000XM5",
                kind = com.clibeats.domain.model.AudioOutput.Kind.BLUETOOTH,
            ).toWidgetOutputIcon(),
        ).isEqualTo(WidgetOutputIcon.BLUETOOTH)
        assertThat(
            com.clibeats.domain.model.AudioOutput("USB-C DAC", com.clibeats.domain.model.AudioOutput.Kind.WIRED)
                .toWidgetOutputIcon(),
        ).isEqualTo(WidgetOutputIcon.HEADPHONES)
    }

    @Test
    fun `wallpaper palette changes refresh the frosted glass assets`() {
        val base = WidgetStateSnapshot(trackId = "t1", title = "Song")
        val tinted = base.copy(wallpaperPrimaryArgb = 0xFF336699.toInt())

        assertThat(tinted.toRenderKey()).isNotEqualTo(base.toRenderKey())
        assertThat(tinted.toVisualAssetKey(tinted.accentArgb)).isNotEqualTo(base.toVisualAssetKey(base.accentArgb))
    }

    @Test
    fun `resolveBucket maps 2x1 2x2 4x1 4x2 and 4x3 sizes properly`() {
        assertThat(CliBeatsWidgetRenderer.resolveBucket(110, 56)).isEqualTo(WidgetSizeBucket.MINI_PILL)
        assertThat(CliBeatsWidgetRenderer.resolveBucket(110, 110)).isEqualTo(WidgetSizeBucket.SMALL_SQUARE)
        assertThat(CliBeatsWidgetRenderer.resolveBucket(250, 64)).isEqualTo(WidgetSizeBucket.COMPACT_BAR)
        assertThat(CliBeatsWidgetRenderer.resolveBucket(250, 130)).isEqualTo(WidgetSizeBucket.MEDIUM_CARD)
        assertThat(CliBeatsWidgetRenderer.resolveBucket(250, 190)).isEqualTo(WidgetSizeBucket.LARGE_CARD)
    }

    @Test
    fun `adjustSizeForHost subtracts Kvaesitso 8dp padding only for Kvaesitso widgets`() {
        val outer = SizeF(396f, 204f)
        val standard = adjustSizeForHost(outer, kvaesitso = false)
        assertThat(standard.width).isEqualTo(396f)
        assertThat(standard.height).isEqualTo(204f)

        val kvaesitsoLarge = adjustSizeForHost(outer, kvaesitso = true)
        assertThat(kvaesitsoLarge.width).isEqualTo(380f)
        assertThat(kvaesitsoLarge.height).isEqualTo(188f)
        assertThat(CliBeatsWidgetRenderer.resolveBucket(380, 188)).isEqualTo(WidgetSizeBucket.LARGE_CARD)

        val kvaesitsoMedium = adjustSizeForHost(SizeF(396f, 140f), kvaesitso = true)
        assertThat(kvaesitsoMedium.width).isEqualTo(380f)
        assertThat(kvaesitsoMedium.height).isEqualTo(124f)
        assertThat(CliBeatsWidgetRenderer.resolveBucket(380, 124)).isEqualTo(WidgetSizeBucket.MEDIUM_CARD)

        val kvaesitsoCompact = adjustSizeForHost(SizeF(396f, 68f), kvaesitso = true)
        assertThat(kvaesitsoCompact.width).isEqualTo(380f)
        assertThat(kvaesitsoCompact.height).isEqualTo(52f)
        assertThat(CliBeatsWidgetRenderer.resolveBucket(380, 52)).isEqualTo(WidgetSizeBucket.COMPACT_BAR)
    }

    @Test
    fun `waveform width bar counts and seeking follow the space in the card`() {
        assertThat(WidgetWaveformRenderer.contentWidthDp(250)).isEqualTo(130)
        assertThat(WidgetWaveformRenderer.barCount(68, large = false)).isEqualTo(17)
        assertThat(WidgetWaveformRenderer.barCount(200, large = false)).isEqualTo(50)
        assertThat(WidgetWaveformRenderer.barCount(200, large = true)).isEqualTo(66)
        assertThat(widgetSeekTargets(68)).containsExactly(0, 48, 95).inOrder()
        assertThat(widgetSeekTargets(260)).containsExactly(0, 14, 27, 41, 54, 68, 81, 95).inOrder()
    }

    @Test
    fun `clear glass is the default and previously selected styles are preserved`() {
        assertThat(WidgetStyle.fromName(null)).isEqualTo(WidgetStyle.LIQUID_GLASS)
        assertThat(WidgetStyle.fromName("LIQUID_GLASS").displayName).isEqualTo("Clear glass")
        assertThat(WidgetStyle.fromName("COLORED_GLASS")).isEqualTo(WidgetStyle.COLORED_GLASS)
        assertThat(WidgetStyle.fromName("COLORED_GLASS").displayName).isEqualTo("Coloured glass")
        assertThat(WidgetStyle.fromName("FROSTED_GLASS")).isEqualTo(WidgetStyle.FROSTED_GLASS)
        assertThat(WidgetStyle.fromName("BORDERLESS")).isEqualTo(WidgetStyle.BORDERLESS)
        assertThat(WidgetStyle.fromName("BORDERLESS").defaultOpacityPercent).isEqualTo(0)
        assertThat(WidgetStateSnapshot(widgetStyleName = "SOLID_TUI").widgetStyle).isEqualTo(WidgetStyle.SOLID_TUI)
    }

    @Test
    fun `play pause does not regenerate the cached glass and cover`() {
        val paused = WidgetStateSnapshot(trackId = "t1", title = "Song")
        val playing = paused.copy(isPlaying = true)
        assertThat(playing.toVisualAssetKey(playing.accentArgb)).isEqualTo(paused.toVisualAssetKey(paused.accentArgb))
    }

    @Test
    fun `widget background opacity changes invalidate both render caches`() {
        val base = WidgetStateSnapshot(widgetStyleName = WidgetStyle.TRANSLUCENT.name)
        val adjusted = base.copy(widgetOpacityPercent = 25)
        assertThat(base.backdropOpacityPercent).isEqualTo(WidgetStyle.TRANSLUCENT.defaultOpacityPercent)
        assertThat(adjusted.toRenderKey()).isNotEqualTo(base.toRenderKey())
        assertThat(adjusted.toVisualAssetKey(base.accentArgb)).isNotEqualTo(base.toVisualAssetKey(base.accentArgb))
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

    @Test
    fun `eco static key ignores position and lyric changes for zero-poll battery saving`() {
        val base =
            WidgetStateSnapshot(
                trackId = "t1",
                title = "Song",
                artist = "Artist",
                isPlaying = true,
                positionMs = 10_000L,
                lyricLine = "Line one",
                lyricSungChars = 3,
            )
        val later = base.copy(positionMs = 95_000L, lyricLine = "Line ten", lyricSungChars = 8)
        assertThat(later.toStaticKey()).isEqualTo(base.toStaticKey())
        assertThat(base.copy(isPlaying = false).toStaticKey()).isNotEqualTo(base.toStaticKey())
        assertThat(base.copy(trackId = "t2", title = "Next").toStaticKey()).isNotEqualTo(base.toStaticKey())
    }
}
