package com.hatsyrei.maidnative.domain

import androidx.compose.runtime.Immutable

/**
 * Tri-state on purpose: "the endpoint never said" is not the same answer as
 * "no". Only llama.cpp-style servers advertise modalities at all, so treating
 * silence as a denial would permanently grey out attachments against every
 * plain OpenAI-compatible endpoint. A rejected request is the better failure.
 */
enum class Support {
    YES,
    NO,
    UNKNOWN,
    ;

    /** Offer the option unless the server positively denied it. */
    val permitted: Boolean get() = this != NO
}

/** What a model accepts as *input*, beyond text. */
@Immutable
data class Modalities(
    val vision: Support = Support.UNKNOWN,
    val audio: Support = Support.UNKNOWN,
) {
    /** False only when the endpoint positively denied one of [kinds]. */
    fun permits(kinds: Collection<Attachment.Kind>): Boolean = kinds.all {
        when (it) {
            Attachment.Kind.IMAGE -> vision.permitted
            Attachment.Kind.AUDIO -> audio.permitted
            Attachment.Kind.TEXT -> true
        }
    }

    /** These where they say anything, [reported] where they are UNKNOWN. */
    fun over(reported: Modalities): Modalities = Modalities(
        vision = if (vision == Support.UNKNOWN) reported.vision else vision,
        audio = if (audio == Support.UNKNOWN) reported.audio else audio,
    )

    companion object {
        val UNKNOWN = Modalities()
    }
}
