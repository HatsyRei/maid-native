package com.hatsyrei.maidnative.domain

import com.hatsyrei.maidnative.domain.Attachment.Kind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ShareTypesTest {

    @Test
    fun `media is told apart by its MIME type`() {
        assertEquals(Kind.IMAGE, ShareTypes.kindOf("photo.heic", "image/heic"))
        assertEquals(Kind.AUDIO, ShareTypes.kindOf("voice", "audio/mpeg"))
        assertEquals(Kind.TEXT, ShareTypes.kindOf("notes", "text/plain; charset=utf-8"))
    }

    @Test
    fun `an svg is read as text, since it cannot be decoded as a bitmap`() {
        assertEquals(Kind.TEXT, ShareTypes.kindOf("logo.svg", "image/svg+xml"))
    }

    @Test
    fun `an untyped file goes by its extension`() {
        assertEquals(Kind.TEXT, ShareTypes.kindOf("app.log", "application/octet-stream"))
        assertNull(ShareTypes.kindOf("blob.bin", "application/octet-stream"))
        assertNull(ShareTypes.kindOf("blob", null))
    }

    @Test
    fun `formats no endpoint is sent are refused`() {
        assertNull(ShareTypes.kindOf("song.m4a", "audio/mp4"))
        assertNull(ShareTypes.kindOf("paper.pdf", "application/pdf"))
        assertNull(ShareTypes.kindOf("clip.mp4", "video/mp4"))
    }

    @Test
    fun `a model is ruled out only by what it denies`() {
        val visionOnly = Modalities(vision = Support.YES, audio = Support.NO)
        assertTrue(visionOnly.permits(listOf(Kind.IMAGE, Kind.TEXT)))
        assertFalse(visionOnly.permits(listOf(Kind.IMAGE, Kind.AUDIO)))
        assertTrue(Modalities.UNKNOWN.permits(Kind.entries))
        assertTrue(Modalities(Support.NO, Support.NO).permits(listOf(Kind.TEXT)))
    }
}
