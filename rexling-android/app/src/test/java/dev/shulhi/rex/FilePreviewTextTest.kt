package dev.shulhi.rex

import org.junit.Assert.*
import org.junit.Test

class FilePreviewTextTest {
    @Test fun validatesContentAndAcceptsAnIncompleteFinalCharacterOnlyAtThePreviewLimit() {
        assertEquals("λ summer", previewText("λ summer".toByteArray(), false))
        assertNull(previewText(byteArrayOf(65,0,66), false))
        assertNull(previewText(byteArrayOf(-1), false))
        val cut = "a夏".toByteArray().dropLast(1).toByteArray()
        assertNull(previewText(cut, false))
        assertEquals("a", previewText(cut, true))
    }
}
