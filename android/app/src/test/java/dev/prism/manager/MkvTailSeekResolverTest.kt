package dev.prism.manager.ui.player

import androidx.media3.common.util.UnstableApi
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test
import java.io.ByteArrayOutputStream

@UnstableApi
class MkvTailSeekResolverTest {

    @Test
    fun `resolves chained SeekHead at EOF and builds accurate IndexSeekMap`() {
        fun vintSize(n: Int): ByteArray = byteArrayOf((0x80 or n).toByte())
        fun uintBe(v: Long): ByteArray {
            if (v == 0L) return byteArrayOf(0)
            val bytes = mutableListOf<Byte>()
            var cur = v
            while (cur > 0L) {
                bytes.add(0, (cur and 0xFF).toByte())
                cur = cur ushr 8
            }
            return bytes.toByteArray()
        }
        fun elem(idBytes: ByteArray, payload: ByteArray): ByteArray {
            val out = ByteArrayOutputStream()
            out.write(idBytes)
            out.write(vintSize(payload.size))
            out.write(payload)
            return out.toByteArray()
        }
        fun seekEntry(targetId: ByteArray, segOffset: Long): ByteArray {
            val inner = ByteArrayOutputStream()
            inner.write(elem(byteArrayOf(0x53, 0xAB.toByte()), targetId))
            inner.write(elem(byteArrayOf(0x53, 0xAC.toByte()), uintBe(segOffset)))
            return elem(byteArrayOf(0x4D, 0xBB.toByte()), inner.toByteArray())
        }
        fun cuePoint(time: Long, clusterPos: Long): ByteArray {
            val trackPos = elem(byteArrayOf(0xB7.toByte()), elem(byteArrayOf(0xF1.toByte()), uintBe(clusterPos)))
            val inner = ByteArrayOutputStream()
            inner.write(elem(byteArrayOf(0xB3.toByte()), uintBe(time)))
            inner.write(trackPos)
            return elem(byteArrayOf(0xBB.toByte()), inner.toByteArray())
        }

        // Build synthetic MKV:
        // [0..8] EBML header (minimal)
        // [8..] Segment header -> payload starts at segDataStart
        // Inside segment payload:
        //   SeekHead #1 at rel 0 -> points to SeekHead #2 at rel 300
        //   Padding / Cluster placeholder from rel 20..200
        //   Cues at rel 200 (2 points: t=0 @ rel 20, t=5000 @ rel 100)
        //   SeekHead #2 at rel 300 -> points to Cues at rel 200
        val ebml = byteArrayOf(0x1A, 0x45, 0xDF.toByte(), 0xA3.toByte(), 0x80.toByte())
        val cuesPayload = ByteArrayOutputStream().apply {
            write(cuePoint(0L, 20L))
            write(cuePoint(5000L, 100L))
        }.toByteArray()
        val cuesElem = elem(byteArrayOf(0x1C, 0x53, 0xBB.toByte(), 0x6B), cuesPayload)
        val seekHead2 = elem(
            byteArrayOf(0x11, 0x4D, 0x9B.toByte(), 0x74),
            seekEntry(byteArrayOf(0x1C, 0x53, 0xBB.toByte(), 0x6B), 200L),
        )
        val seekHead1 = elem(
            byteArrayOf(0x11, 0x4D, 0x9B.toByte(), 0x74),
            seekEntry(byteArrayOf(0x11, 0x4D, 0x9B.toByte(), 0x74), 300L),
        )

        val segPayload = ByteArray(300 + seekHead2.size)
        System.arraycopy(seekHead1, 0, segPayload, 0, seekHead1.size)
        System.arraycopy(cuesElem, 0, segPayload, 200, cuesElem.size)
        System.arraycopy(seekHead2, 0, segPayload, 300, seekHead2.size)

        // Segment header with 4-byte VINT size
        val segHeader = byteArrayOf(0x18, 0x53, 0x80.toByte(), 0x67, 0x10, 0x00, 0x00, 0x00)
        val fullFile = ebml + segHeader + segPayload
        val segDataStart = (ebml.size + segHeader.size).toLong()

        val reader = object : MkvTailSeekResolver.RangeReader {
            override fun totalLength(): Long = fullFile.size.toLong()
            override fun readRange(start: Long, endInclusive: Long): ByteArray {
                return fullFile.copyOfRange(start.toInt(), endInclusive.toInt() + 1)
            }
        }

        val resolved = MkvTailSeekResolver.resolve(reader)
        assertNotNull(resolved)
        assertArrayEquals(longArrayOf(0L, 5_000_000L), resolved!!.timesUs)
        assertArrayEquals(longArrayOf(segDataStart + 20L, segDataStart + 100L), resolved.positions)
        assertEquals(2, resolved.positions.size)
    }
}
