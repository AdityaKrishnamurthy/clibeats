package com.clibeats.data.download

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import app.cash.paparazzi.Paparazzi
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.io.ByteArrayOutputStream
import kotlin.random.Random

class ExportCoverTest {
    @get:Rule
    val paparazzi = Paparazzi()

    @Test
    fun cropsAndBoundsAnOversizedPngAsBaselineJpeg() {
        val source = Bitmap.createBitmap(1_100, 650, Bitmap.Config.ARGB_8888)
        val random = Random(31)
        val pixels = IntArray(source.width * source.height) { random.nextInt() or 0xFF000000.toInt() }
        source.setPixels(pixels, 0, source.width, 0, 0, source.width, source.height)
        val png = ByteArrayOutputStream().apply { source.compress(Bitmap.CompressFormat.PNG, 100, this) }
        source.recycle()

        val jpeg = requireNotNull(DownloadCovers.transcodeToBaselineJpeg(png.toByteArray(), maxBytes = 300_000))
        val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size, options)
        assertEquals("image/jpeg", options.outMimeType)
        assertEquals(600, options.outWidth)
        assertEquals(600, options.outHeight)
        assertTrue(jpeg.size <= 300_000)
        val header = String(jpeg, 0, minOf(4_096, jpeg.size), Charsets.ISO_8859_1)
        assertTrue(header.contains("\u00ff\u00c0"))
        assertFalse(header.substringBefore("\u00ff\u00c0").contains("\u00ff\u00c2"))
    }
}
