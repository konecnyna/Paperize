package com.anthonyla.paperize.service.image

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import androidx.core.graphics.createBitmap
import androidx.test.core.app.ApplicationProvider
import com.anthonyla.paperize.domain.model.NIGHT_GLARE_MAX
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GlareInstrumentedTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val meter = AndroidGlareMeter(context)

    private fun filled(color: Int, width: Int = 120, height: Int = 160) =
        createBitmap(width, height).apply { eraseColor(color) }

    @Test fun whiteBitmapGlaresFully() {
        assertEquals(1f, glareOf(filled(Color.WHITE)), 1e-6f)
    }

    @Test fun nearBlackBitmapDoesNotGlare() {
        assertEquals(0f, glareOf(filled(Color.rgb(10, 10, 10))), 0f)
    }

    @Test fun softLightsOnDarkStayNightFriendly() {
        val tree = filled(Color.rgb(26, 18, 10))
        val bulb = Paint().apply { color = Color.rgb(255, 224, 160) }
        Canvas(tree).apply { for (i in 0 until 12) drawCircle(10f + i * 9f, 20f + (i % 5) * 28f, 3f, bulb) }
        assertTrue(glareOf(tree) <= NIGHT_GLARE_MAX)
    }

    @Test fun largeFileIsMeasuredFromAThumbnail() = runBlocking {
        val file = File(context.cacheDir, "glare-large.png")
        try {
            file.outputStream().use { filled(Color.WHITE, 2000, 3000).compress(Bitmap.CompressFormat.PNG, 100, it) }
            assertEquals(1f, meter.measure(file.toURI().toString().replaceFirst("file:/", "file:///"))!!, 1e-6f)
            assertEquals(106 to 160, thumbnailSize(2000, 3000))
        } finally {
            file.delete()
        }
    }

    @Test fun undecodableFileHasUnknownGlare() = runBlocking {
        val file = File(context.cacheDir, "glare-broken.jpg").apply { writeText("not an image") }
        try {
            assertNull(meter.measure(file.toURI().toString().replaceFirst("file:/", "file:///")))
        } finally {
            file.delete()
        }
    }
}
