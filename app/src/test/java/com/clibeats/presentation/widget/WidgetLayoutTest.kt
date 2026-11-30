@file:Suppress("MagicNumber")

package com.clibeats.presentation.widget

import android.graphics.Color
import android.view.View
import android.widget.ImageView
import android.widget.LinearLayout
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
}
