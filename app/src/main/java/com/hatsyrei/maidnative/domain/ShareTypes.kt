package com.hatsyrei.maidnative.domain

/** What another app's shared file is attached as. */
object ShareTypes {

    // llama.cpp decodes only wav and mp3, so offering anything else guarantees a
    // rejected request. Providers disagree on the wav spelling, hence both.
    val AUDIO_MIME: Array<String> = arrayOf("audio/wav", "audio/x-wav", "audio/mpeg")

    /** Null for a file the app cannot attach. Mirrored by the share filters in the manifest. */
    fun kindOf(name: String, mime: String?): Attachment.Kind? {
        val type = mime?.substringBefore(';')?.trim()?.lowercase().orEmpty()
        return when {
            type in AUDIO_MIME -> Attachment.Kind.AUDIO
            // Ahead of images: an SVG is XML to read, not a bitmap to decode.
            TextFiles.isText(name, mime) -> Attachment.Kind.TEXT
            type.startsWith("image/") -> Attachment.Kind.IMAGE
            else -> null
        }
    }
}
