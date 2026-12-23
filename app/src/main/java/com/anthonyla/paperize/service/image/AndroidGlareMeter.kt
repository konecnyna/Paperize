package com.anthonyla.paperize.service.image

import android.content.Context
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.util.Log
import androidx.core.net.toUri
import com.anthonyla.paperize.domain.model.GLARE_THUMBNAIL_MAX_SIDE
import com.anthonyla.paperize.domain.model.Glare
import com.anthonyla.paperize.domain.source.GlareMeter
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

class AndroidGlareMeter @Inject constructor(
    @param:ApplicationContext private val context: Context
) : GlareMeter {
    override suspend fun measure(uri: String): Float? = withContext(Dispatchers.IO) {
        val thumbnail = decodeThumbnail(uri) ?: return@withContext null
        try {
            glareOf(thumbnail)
        } finally {
            thumbnail.recycle()
        }
    }

    private fun decodeThumbnail(uri: String): Bitmap? = try {
        ImageDecoder.decodeBitmap(ImageDecoder.createSource(context.contentResolver, uri.toUri())) { decoder, info, _ ->
            val (width, height) = thumbnailSize(info.size.width, info.size.height)
            decoder.setTargetSize(width, height)
            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
        }
    } catch (e: Exception) {
        Log.w(TAG, "Could not measure glare of $uri", e)
        null
    } catch (e: OutOfMemoryError) {
        Log.w(TAG, "OOM measuring glare of $uri", e)
        null
    }

    private companion object {
        const val TAG = "GlareMeter"
    }
}

fun glareOf(bitmap: Bitmap): Float {
    val pixels = IntArray(bitmap.width * bitmap.height)
    bitmap.getPixels(pixels, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
    return Glare.of(pixels)
}

internal fun thumbnailSize(width: Int, height: Int): Pair<Int, Int> {
    val longest = maxOf(width, height)
    if (longest <= GLARE_THUMBNAIL_MAX_SIDE) return width to height
    val scale = GLARE_THUMBNAIL_MAX_SIDE.toDouble() / longest
    return maxOf(1, (width * scale).toInt()) to maxOf(1, (height * scale).toInt())
}
