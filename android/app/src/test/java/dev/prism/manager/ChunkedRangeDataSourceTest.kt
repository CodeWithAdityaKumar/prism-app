package dev.prism.manager.ui.player

import androidx.media3.common.util.UnstableApi
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

@UnstableApi
class ChunkedRangeDataSourceTest {

    @Test
    fun `parses valid Content-Range totals and rejects unknown`() {
        assertEquals(14679959597L, ChunkedHttpDataSourceFactory.parseContentRangeTotal("bytes 0-0/14679959597"))
        assertEquals(953120410L, ChunkedHttpDataSourceFactory.parseContentRangeTotal("bytes 0-1048575/953120410"))
        assertNull(ChunkedHttpDataSourceFactory.parseContentRangeTotal("bytes 0-100/*"))
        assertNull(ChunkedHttpDataSourceFactory.parseContentRangeTotal(null))
        assertNull(ChunkedHttpDataSourceFactory.parseContentRangeTotal("bytes 0-0/0"))
    }
}
