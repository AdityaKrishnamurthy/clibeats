@file:Suppress("MagicNumber")

package com.clibeats.presentation.widget

import android.graphics.Color
import android.graphics.RectF
import android.view.View
import android.view.animation.AnimationUtils
import android.view.animation.Transformation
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
    fun `incoming and outgoing palettes meet across the full card height`() {
        fun bounds(animationId: Int): RectF {
            val animation = AnimationUtils.loadAnimation(paparazzi.context, animationId)
            animation.initialize(360, 180, 360, 180)
            animation.startTime = 0
            val transform = Transformation()
            animation.getTransformation(animation.duration / 2, transform)
            return RectF(0f, 0f, 360f, 180f).also { transform.matrix.mapRect(it) }
        }

        val incoming = bounds(R.anim.widget_fill)
        val outgoing = bounds(R.anim.widget_drain)
        assertThat(incoming.right).isWithin(0.1f).of(outgoing.left)
        assertThat(incoming.width()).isGreaterThan(0f)
        assertThat(outgoing.width()).isGreaterThan(0f)
        assertThat(incoming.height()).isEqualTo(180f)
        assertThat(outgoing.height()).isEqualTo(180f)
    }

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
        val layouts = widgetSizes()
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
            val title = view.findViewById<TextView>(R.id.widget_title)
            val artist = view.findViewById<TextView>(R.id.widget_artist)
            assertThat(title.width).isGreaterThan(0)
            assertThat(title.layout.height).isAtMost(title.height)
            assertThat(artist.width).isGreaterThan(0)
            assertThat(artist.layout.height).isAtMost(artist.height)
            assertThat(artist.bottom).isAtMost((artist.parent as View).height)
            if (wave != null && targets != null && bitmap != null) {
                assertThat(bitmap.width).isWithin(4).of(wave.width)
                assertThat(bitmap.height).isEqualTo(wave.height.coerceAtMost(44))
                assertThat(targets.width).isEqualTo(wave.width)
                for (index in 0 until targets.childCount) {
                    assertThat(targets.getChildAt(index).width).isGreaterThan(0)
                }
            }
        }
    }

    private fun widgetSizes() =
        listOf(
            Triple(R.layout.widget_clibeats_mini, 110, 56),
            Triple(R.layout.widget_clibeats_small, 110, 112),
            Triple(R.layout.widget_clibeats_compact, 250, 64),
            Triple(R.layout.widget_clibeats_medium, 250, 112),
            Triple(R.layout.widget_clibeats_large, 310, 190),
        )

    @Test
    fun `wide lyrics layout reserves a square cover and fits its lines in the cell`() {
        val density = paparazzi.context.resources.displayMetrics.density
        // A four-by-two cell is too short for a second line, so lyrics mode drops it there and keeps
        // the sung line legible; the taller cells show both.
        val cells =
            listOf(
                Triple(250, 112, false),
                Triple(365, 136, true),
                Triple(310, 190, true),
            )
        for ((width, height, roomy) in cells) {
            val view = paparazzi.inflate<View>(R.layout.widget_clibeats_lyrics)
            val cover = view.findViewById<ImageView>(R.id.widget_artwork)
            val current = view.findViewById<TextView>(R.id.widget_lyric_current)
            val next = view.findViewById<TextView>(R.id.widget_lyric_next)
            view.findViewById<TextView>(R.id.widget_title).text = "A song with a long title"
            // A real lyric line, long enough to force the autosize floor: it must still fit whole on
            // the four-by-two card instead of truncating mid-word.
            current.text = "You can turn me on with just a touch, baby"
            next.text = "I can feel it running out on me"
            next.visibility = if (roomy) View.VISIBLE else View.GONE
            val widthPx = (width * density).roundToInt()
            val heightPx = (height * density).roundToInt()
            view.measure(
                View.MeasureSpec.makeMeasureSpec(widthPx, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(heightPx, View.MeasureSpec.EXACTLY),
            )
            view.layout(0, 0, widthPx, heightPx)
            assertThat(cover.height).isEqualTo(cover.width)
            assertThat(cover.height).isAtLeast((32 * density).roundToInt())
            val lyricPanel = current.parent as View
            val transport = view.findViewById<View>(R.id.widget_btn_prev).parent as View
            assertThat(lyricPanel.bottom).isAtMost(transport.top)
            assertThat(view.findViewById<View>(R.id.widget_waveform_row)).isNull()
            for (line in listOf(current) + if (roomy) listOf(next) else emptyList()) {
                assertThat(line.layout.height).isAtMost(line.height)
                // Narrow cards may truncate a long line; the four-by-two card must fit it whole.
                if (width >= 365) {
                    assertThat(line.layout.getEllipsisCount(line.lineCount - 1)).isEqualTo(0)
                }
            }
        }
        for (layout in listOf(R.layout.widget_clibeats_medium, R.layout.widget_clibeats_large)) {
            val view = paparazzi.inflate<View>(layout)
            assertThat(view.findViewById<View>(R.id.widget_lyric_current)).isNull()
        }
    }

    @Test
    fun `four by two preview stays between the header and the transport`() {
        val density = paparazzi.context.resources.displayMetrics.density
        val view = paparazzi.inflate<View>(R.layout.widget_clibeats_medium)
        val preview = view.findViewById<TextView>(R.id.widget_lyric_preview)
        val lyrics = view.findViewById<ImageView>(R.id.widget_btn_lyrics)
        val output = view.findViewById<View>(R.id.widget_output_icon)
        val favorite = view.findViewById<View>(R.id.widget_btn_like)
        preview.visibility = View.VISIBLE
        preview.text = "The line being sung"
        val width = (365 * density).roundToInt()
        val height = (136 * density).roundToInt()
        view.measure(
            View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY),
        )
        view.layout(0, 0, width, height)
        assertThat(preview.layout.height).isAtMost(preview.height)
        assertThat((lyrics.parent as View).bottom).isAtMost(preview.top)
        assertThat(lyrics.right).isAtMost(output.left)
        assertThat(preview.bottom).isAtMost((favorite.parent as View).top)
        val artist = view.findViewById<TextView>(R.id.widget_artist)
        assertThat(artist.layout.height).isAtMost(artist.height)
        assertThat(artist.bottom).isAtMost((artist.parent as View).height)
    }

    @Test
    fun `medium card keeps title and artist unclipped on shorter four by two cells`() {
        val density = paparazzi.context.resources.displayMetrics.density
        val view = paparazzi.inflate<View>(R.layout.widget_clibeats_medium)
        val title = view.findViewById<TextView>(R.id.widget_title)
        val artist = view.findViewById<TextView>(R.id.widget_artist)
        val waveformRow = view.findViewById<View>(R.id.widget_waveform_row)
        val preview = view.findViewById<TextView>(R.id.widget_lyric_preview)
        preview.text = "The line being sung"
        preview.visibility = View.VISIBLE
        waveformRow.visibility = View.GONE
        title.text = "We'll Meet Again"
        artist.text = "TheFatRat & Laura Brehm"
        val width = (320 * density).roundToInt()
        val height = (128 * density).roundToInt()
        view.measure(
            View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY),
        )
        view.layout(0, 0, width, height)
        assertThat(title.layout.height).isAtMost(title.height)
        assertThat(artist.layout.height).isAtMost(artist.height)
        assertThat(artist.bottom).isAtMost((artist.parent as View).height)
        assertThat((lyricsParent(title)).bottom).isAtMost(preview.top)
        assertThat(preview.layout.height).isAtMost(preview.height)
        val transport = view.findViewById<View>(R.id.widget_btn_like).parent as View
        assertThat(transport.bottom).isAtMost(height)
    }

    private fun lyricsParent(view: View): View = (view.parent as View).parent as View

    @Test
    fun `backdrop cover and maximum waveform fit the widget bitmap budget`() {
        val snapshot = WidgetStateSnapshot(trackId = "track", title = "Song")
        val artwork = android.graphics.Bitmap.createBitmap(200, 200, android.graphics.Bitmap.Config.ARGB_8888)
        val assets = WidgetBackdropRenderer.render(artwork, snapshot)
        val waveform = WidgetWaveformRenderer.render(snapshot, 2_000, 100, 64)
        val cover = checkNotNull(assets.framedArtwork)
        assertThat(Color.alpha(cover.getPixel(0, 0))).isEqualTo(0)
        assertThat(assets.backdrop.allocationByteCount + cover.allocationByteCount + waveform.allocationByteCount)
            .isLessThan(300_000)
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
