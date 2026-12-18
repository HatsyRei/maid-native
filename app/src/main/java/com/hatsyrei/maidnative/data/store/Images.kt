package com.hatsyrei.maidnative.data.store

import android.content.ContentResolver
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.ExifInterface
import android.net.Uri
import java.io.File

/**
 * [uri]'s header read for its size alone (`outWidth`/`outHeight`, at most 0 when
 * it is not an image), or null when it cannot be opened.
 */
internal fun ContentResolver.imageBounds(uri: Uri): BitmapFactory.Options? {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    // decodeStream returns null in bounds mode, so only the stream is null-checked.
    val stream = openInputStream(uri) ?: return null
    stream.use { BitmapFactory.decodeStream(it, null, bounds) }
    return bounds
}

/** [uri] decoded at 1/[sample] of its size, or null when it cannot be. */
internal fun ContentResolver.decodeSampled(uri: Uri, sample: Int): Bitmap? {
    val options = BitmapFactory.Options().apply { inSampleSize = sample }
    return openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, options) }
}

/** Writes this bitmap to [target] through a temporary file, so a failed write leaves the old one intact. */
internal fun Bitmap.writeAtomically(target: File, format: Bitmap.CompressFormat, quality: Int): Boolean {
    val temp = File(target.path + ".tmp")
    val written = runCatching { temp.outputStream().use { compress(format, quality, it) } }.getOrDefault(false)
    if (!written) {
        temp.delete()
        return false
    }
    target.delete()
    return temp.renameTo(target)
}

/**
 * Clockwise rotation [uri]'s EXIF orientation asks for, or 0. BitmapFactory
 * ignores the flag, so a portrait phone photo decodes sideways without it.
 */
internal fun ContentResolver.exifRotation(uri: Uri): Int =
    runCatching {
        openInputStream(uri)?.use { stream ->
            when (ExifInterface(stream).getAttributeInt(ExifInterface.TAG_ORIENTATION, 0)) {
                ExifInterface.ORIENTATION_ROTATE_90 -> 90
                ExifInterface.ORIENTATION_ROTATE_180 -> 180
                ExifInterface.ORIENTATION_ROTATE_270 -> 270
                else -> 0
            }
        }
    }.getOrNull() ?: 0

/** This bitmap turned by [degrees], or the receiver itself when there is nothing to do. */
internal fun Bitmap.rotated(degrees: Int): Bitmap {
    if (degrees == 0) return this
    val matrix = Matrix().apply { postRotate(degrees.toFloat()) }
    return Bitmap.createBitmap(this, 0, 0, width, height, matrix, true)
}
