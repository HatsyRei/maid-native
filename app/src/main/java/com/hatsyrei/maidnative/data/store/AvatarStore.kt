package com.hatsyrei.maidnative.data.store

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Build
import java.io.File
import kotlin.math.min

/**
 * Copies a user-picked image into app storage as a role's profile picture.
 *
 * Same reasoning as [NameplateStore]: a picked photo can be tens of megapixels,
 * which would dwarf the app's heap behind a 28dp circle, and the photo picker's
 * read grant does not survive a reboot. The source is sub-sampled, turned
 * upright, centre-cropped square and copied in.
 */
class AvatarStore(private val context: Context) {

    enum class Role(internal val fileName: String) {
        USER("avatar-user.webp"),
        ASSISTANT("avatar-assistant.webp"),
    }

    private fun file(role: Role): File = File(context.filesDir, role.fileName)

    /** Returns false if the image could not be decoded. */
    fun import(role: Role, uri: Uri): Boolean {
        val resolver = context.contentResolver
        val bounds = resolver.imageBounds(uri) ?: return false
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return false

        // BitmapFactory ignores the EXIF orientation flag, so a portrait phone
        // photo would be cropped — and shown — sideways.
        val rotation = resolver.exifRotation(uri)
        val source = resolver.decodeSampled(uri, sampleSize(min(bounds.outWidth, bounds.outHeight)))
            ?: return false

        val oriented = source.rotated(rotation)
        val square = crop(oriented)
        val written = square.writeAtomically(file(role), format(), QUALITY)
        if (square !== oriented) square.recycle()
        if (oriented !== source) oriented.recycle()
        source.recycle()
        return written
    }

    fun delete(role: Role) {
        file(role).delete()
    }

    fun decode(role: Role): Bitmap? =
        file(role).takeIf { it.exists() }?.let { BitmapFactory.decodeFile(it.path) }

    /** Largest centred square, scaled down to [TARGET_PX]. */
    private fun crop(source: Bitmap): Bitmap {
        val side = min(source.width, source.height)
        val cropped = Bitmap.createBitmap(
            source,
            (source.width - side) / 2,
            (source.height - side) / 2,
            side,
            side,
        )
        if (cropped.width <= TARGET_PX) return cropped
        val scaled = Bitmap.createScaledBitmap(cropped, TARGET_PX, TARGET_PX, true)
        if (scaled !== cropped && cropped !== source) cropped.recycle()
        return scaled
    }

    /** Largest power-of-two shrink that still leaves the square above [TARGET_PX]. */
    private fun sampleSize(side: Int): Int {
        var sample = 1
        while (side / (sample * 2) >= TARGET_PX) sample *= 2
        return sample
    }

    private fun format(): Bitmap.CompressFormat =
        // Lossy WebP would flatten a transparent PNG's alpha onto a background.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            Bitmap.CompressFormat.WEBP_LOSSLESS
        } else {
            Bitmap.CompressFormat.PNG
        }

    private companion object {
        const val TARGET_PX = 256
        const val QUALITY = 88
    }
}
