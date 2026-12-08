package app.pervio.data

import android.content.ContentResolver
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.provider.OpenableColumns
import java.io.ByteArrayOutputStream

/** What is done to a picked photo or file before it is sent to the computer. */
object Photos {
    private val IMAGES = setOf("png", "jpg", "jpeg", "gif", "heic", "webp")

    fun looksLikeImage(name: String): Boolean = name.substringAfterLast('.', "").lowercase() in IMAGES

    /**
     * [raw] as a JPEG no larger than [maxSide] on its longer side — the iOS
     * app's own numbers (2048, quality 0.72). Null when it is not a picture
     * this phone can read.
     */
    fun shrunk(raw: ByteArray, maxSide: Int = 2048, quality: Int = 72): ByteArray? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(raw, 0, raw.size, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        // Decoded at a power-of-two fraction first, so a very large photo is never held whole in memory.
        var sample = 1
        while (maxOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= maxSide) sample *= 2
        val bitmap = BitmapFactory.decodeByteArray(raw, 0, raw.size, BitmapFactory.Options().apply { inSampleSize = sample }) ?: return null
        val side = maxOf(bitmap.width, bitmap.height)
        val scaled = if (side > maxSide) Bitmap.createScaledBitmap(bitmap, bitmap.width * maxSide / side, bitmap.height * maxSide / side, true) else bitmap
        return ByteArrayOutputStream().also { scaled.compress(Bitmap.CompressFormat.JPEG, quality, it) }.toByteArray()
    }

    /** A picture small enough to sit on a chip (the iOS app's 200 at its longer side), or null when [jpeg] cannot be read. */
    fun thumb(jpeg: ByteArray, maxSide: Int = 200): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        var sample = 1
        while (maxOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= maxSide) sample *= 2
        val bitmap = BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size, BitmapFactory.Options().apply { inSampleSize = sample }) ?: return null
        val side = maxOf(bitmap.width, bitmap.height)
        return if (side > maxSide) Bitmap.createScaledBitmap(bitmap, (bitmap.width * maxSide / side).coerceAtLeast(1), (bitmap.height * maxSide / side).coerceAtLeast(1), true) else bitmap
    }

    /** The name the phone shows a picked file by. */
    fun nameOf(resolver: ContentResolver, uri: Uri): String? =
        resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) c.getString(0)?.takeIf { it.isNotBlank() } else null
        }
}
