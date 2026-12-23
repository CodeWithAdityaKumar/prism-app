package dev.prism.manager.ui.player

import org.junit.Assert.assertEquals
import org.junit.Test

class MediaViewerSupportTest {

    @Test
    fun `detects media kind accurately including prismpart files`() {
        assertEquals(MediaKind.VIDEO, MediaViewerSupport.detectMediaKind("Movie.2160p.mkv.prismpart"))
        assertEquals(MediaKind.VIDEO, MediaViewerSupport.detectMediaKind("clip.mp4"))
        assertEquals(MediaKind.AUDIO, MediaViewerSupport.detectMediaKind("song.mp3.prismpart"))
        assertEquals(MediaKind.AUDIO, MediaViewerSupport.detectMediaKind("track.flac"))
        assertEquals(MediaKind.IMAGE, MediaViewerSupport.detectMediaKind("poster.webp"))
        assertEquals(MediaKind.PDF, MediaViewerSupport.detectMediaKind("manual.pdf.prismpart"))
        assertEquals(MediaKind.TEXT, MediaViewerSupport.detectMediaKind("subs.en.srt"))
        assertEquals(MediaKind.OTHER, MediaViewerSupport.detectMediaKind("archive.zip"))
    }

    @Test
    fun `falls back to magic header bytes when extension is missing`() {
        assertEquals(
            MediaKind.PDF,
            MediaViewerSupport.detectMediaKind("file_without_ext", magicHeader = "%PDF-1.7".toByteArray()),
        )
        assertEquals(
            MediaKind.IMAGE,
            MediaViewerSupport.detectMediaKind(
                "file_without_ext",
                magicHeader = byteArrayOf(0x89.toByte(), 'P'.code.toByte(), 'N'.code.toByte(), 'G'.code.toByte()),
            ),
        )
        assertEquals(
            MediaKind.VIDEO,
            MediaViewerSupport.detectMediaKind(
                "file_without_ext",
                magicHeader = byteArrayOf(0x1A.toByte(), 0x45.toByte(), 0xDF.toByte(), 0xA3.toByte()),
            ),
        )
    }

    @Test
    fun `formats durations cleanly`() {
        assertEquals("00:00", MediaViewerSupport.formatDurationMs(0L))
        assertEquals("01:05", MediaViewerSupport.formatDurationMs(65_000L))
        assertEquals("1:01:05", MediaViewerSupport.formatDurationMs(3_665_000L))
    }
}
