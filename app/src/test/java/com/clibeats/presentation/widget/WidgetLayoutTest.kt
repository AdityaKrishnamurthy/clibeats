@file:Suppress("MagicNumber")

package com.clibeats.presentation.widget

import android.graphics.Color
import android.view.View
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import app.cash.paparazzi.Paparazzi
import com.clibeats.R
import com.clibeats.domain.model.WidgetStyle
import com.google.common.truth.Truth.assertThat
import org.junit.Rule
import org.junit.Test
import kotlin.math.roundToInt

class WidgetLayoutTest {
    @get:Rule
    val paparazzi = Paparazzi()

    @Test
    fun `opacity applies to all widget background styles`() {
        for (style in WidgetStyle.entries) {
            val preference = WidgetStateSnapshot(widgetStyleName = style.name, widgetOpacityPercent = 25)
            val backdrop = WidgetBackdropRenderer.render(null, preference).backdrop
            try {
                assertThat(Color.alpha(backdrop.getPixel(0, 0))).isEqualTo(64)
                assertThat(Color.alpha(backdrop.getPixel(backdrop.width / 2, backdrop.height / 2))).isEqualTo(64)
            } finally {
                backdrop.recycle()
            }
        }
    }

    @Test
    fun `all five layouts leave room for the title and wide cards fit the waveform and seek zones`() {
        val snapshot =
            WidgetStateSnapshot(
                trackId = "track",
                title = "A song with a long title",
                artist = "Artist",
                durationMs = 180_000,
                positionMs = 60_000,
            )
        val density = paparazzi.context.resources.displayMetrics.density
        val layouts =
            listOf(
                Triple(R.layout.widget_clibeats_mini, 110, 56),
                Triple(R.layout.widget_clibeats_small, 110, 112),
                Triple(R.layout.widget_clibeats_compact, 250, 64),
                Triple(R.layout.widget_clibeats_medium, 250, 112),
                Triple(R.layout.widget_clibeats_large, 310, 190),
            )
        for ((layout, width, height) in layouts) {
            val view = paparazzi.inflate<View>(layout)
            if (layout == R.layout.widget_clibeats_mini) {
                view.findViewById<View>(R.id.widget_artwork).visibility = View.GONE
            }
            val wave = view.findViewById<ImageView>(R.id.widget_waveform)
            val targets = view.findViewById<LinearLayout>(R.id.widget_waveform_seek_targets)
            val contentWidth = WidgetWaveformRenderer.contentWidthDp(width)
            val bitmap =
                wave?.let {
                    val large = layout == R.layout.widget_clibeats_large
                    WidgetWaveformRenderer.render(
                        snapshot,
                        (contentWidth * density).roundToInt(),
                        ((if (large) 30 else 20) * density).roundToInt(),
                        WidgetWaveformRenderer.barCount(contentWidth, large),
                    ).also(wave::setImageBitmap)
                }
            targets?.let { row ->
                repeat(widgetSeekTargets(contentWidth).size) {
                    paparazzi.layoutInflater.inflate(R.layout.widget_waveform_seek_target, row)
                }
            }
            val widthPx = (width * density).roundToInt()
            val heightPx = (height * density).roundToInt()
            view.measure(
                View.MeasureSpec.makeMeasureSpec(widthPx, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(heightPx, View.MeasureSpec.EXACTLY),
            )
            view.layout(0, 0, widthPx, heightPx)
            assertThat(view.findViewById<View>(R.id.widget_title).width).isGreaterThan(0)
            if (wave != null && targets != null && bitmap != null) {
                assertThat(bitmap.width).isWithin(4).of(wave.width)
                assertThat(bitmap.height).isEqualTo(wave.height)
                assertThat(targets.width).isEqualTo(wave.width)
                for (index in 0 until targets.childCount) {
                    assertThat(targets.getChildAt(index).width).isGreaterThan(0)
                }
            }
        }
    }

    @Test
    fun `wide lyrics layout reserves a square cover and fits both lines at four by two`() {
        val density = paparazzi.context.resources.displayMetrics.density
        for ((width, height) in listOf(250 to 112, 365 to 136, 310 to 190)) {
            val view = paparazzi.inflate<View>(R.layout.widget_clibeats_lyrics)
            val cover = view.findViewById<ImageView>(R.id.widget_artwork)
            val current = view.findViewById<TextView>(R.id.widget_lyric_current)
            val next = view.findViewById<TextView>(R.id.widget_lyric_next)
            view.findViewById<TextView>(R.id.widget_title).text = "A song with a long title"
            current.text = "Time slows down when it can get no worse"
            next.text = "I can feel it running out on me"
            val widthPx = (width * density).roundToInt()
            val heightPx = (height * density).roundToInt()
            view.measure(
                View.MeasureSpec.makeMeasureSpec(widthPx, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(heightPx, View.MeasureSpec.EXACTLY),
            )
            view.layout(0, 0, widthPx, heightPx)
            assertThat(cover.height).isEqualTo(cover.width)
            assertThat(cover.height).isAtLeast((34 * density).roundToInt())
            for (line in listOf(current, next)) {
                assertThat(line.layout.height).isAtMost(line.height)
                assertThat(line.layout.getEllipsisCount(line.lineCount - 1)).isEqualTo(0)
            }
        }
        for (layout in listOf(R.layout.widget_clibeats_medium, R.layout.widget_clibeats_large)) {
            val view = paparazzi.inflate<View>(layout)
            assertThat(view.findViewById<View>(R.id.widget_lyric_current)).isNull()
        }
    }

    @Test
    fun `four by two preview and lyrics icon fit alongside playback controls`() {
        val density = paparazzi.context.resources.displayMetrics.density
        for ((width, height) in listOf(250 to 112, 365 to 136)) {
            val view = paparazzi.inflate<View>(R.layout.widget_clibeats_medium)
            val preview = view.findViewById<TextView>(R.id.widget_lyric_preview)
            val lyrics = view.findViewById<ImageView>(R.id.widget_btn_lyrics)
            val favorite = view.findViewById<View>(R.id.widget_btn_like)
            preview.visibility = View.VISIBLE
            preview.text = "The line being sung"
            if (height < 132) view.findViewById<View>(R.id.widget_waveform_row).visibility = View.GONE
            val widthPx = (width * density).roundToInt()
            val heightPx = (height * density).roundToInt()
            view.measure(
                View.MeasureSpec.makeMeasureSpec(widthPx, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(heightPx, View.MeasureSpec.EXACTLY),
            )
            view.layout(0, 0, widthPx, heightPx)
            assertThat(preview.layout.height).isAtMost(preview.height)
            assertThat(preview.bottom).isAtMost((lyrics.parent as View).top)
            assertThat(favorite.right).isAtMost(lyrics.left)
            assertThat(lyrics.height).isEqualTo(favorite.height)
        }
    }

    @Test
    fun `battery saver eco widget fits title artist badge and transport controls at four by two`() {
        val density = paparazzi.context.resources.displayMetrics.density
        val view = paparazzi.inflate<View>(R.layout.widget_clibeats_eco)
        val widthPx = (260 * density).roundToInt()
        val heightPx = (116 * density).roundToInt()
        view.measure(
            View.MeasureSpec.makeMeasureSpec(widthPx, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(heightPx, View.MeasureSpec.EXACTLY),
        )
        view.layout(0, 0, widthPx, heightPx)
        assertThat(view.findViewById<View>(R.id.widget_eco_badge).width).isGreaterThan(0)
        assertThat(view.findViewById<View>(R.id.widget_title).width).isGreaterThan(0)
        assertThat(view.findViewById<View>(R.id.widget_btn_play_pause).width).isGreaterThan(0)
        assertThat(view.findViewById<View>(R.id.widget_btn_like).width).isGreaterThan(0)
    }
}
