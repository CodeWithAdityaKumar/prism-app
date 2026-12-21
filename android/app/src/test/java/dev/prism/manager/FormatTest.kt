package dev.prism.manager

import dev.prism.manager.ui.Format
import org.junit.Assert.assertEquals
import org.junit.Test

class FormatTest {
    @Test
    fun formatsBytesAndSpeeds() {
        assertEquals("—", Format.bytes(-1))
        assertEquals("512 B", Format.bytes(512))
        assertEquals("1.5 KB", Format.bytes(1536))
        assertEquals("2.0 MB", Format.bytes(2L * 1024 * 1024))
        assertEquals("1.50 GB", Format.bytes((1.5 * 1024 * 1024 * 1024).toLong()))
        assertEquals("", Format.speed(0))
        assertEquals("2.0 MB/s", Format.speed(2L * 1024 * 1024))
        assertEquals("2m 5s", Format.eta(125))
        assertEquals("1:05", Format.duration(65.0))
    }
}
