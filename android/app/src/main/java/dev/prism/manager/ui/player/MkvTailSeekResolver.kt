package dev.prism.manager.ui.player

import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.extractor.Extractor
import androidx.media3.extractor.ExtractorInput
import androidx.media3.extractor.ExtractorOutput
import androidx.media3.extractor.IndexSeekMap
import androidx.media3.extractor.PositionHolder
import androidx.media3.extractor.SeekMap
import androidx.media3.extractor.TrackOutput
import androidx.media3.extractor.mkv.MatroskaExtractor
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.RandomAccessFile
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Resolves chained Matroska SeekHead -> SeekHead -> Cues/Info tables at EOF so
 * ExoPlayer can seek accurately inside MKV files where muxers place Cues at the tail
 * behind a chained SeekHead (which stock MatroskaExtractor does not follow).
 */
@UnstableApi
object MkvTailSeekResolver {

    private const val ID_SEGMENT = 0x18538067L
    private const val ID_SEEK_HEAD = 0x114D9B74L
    private const val ID_SEEK_ENTRY = 0x4DBBL
    private const val ID_SEEK_ID = 0x53ABL
    private const val ID_SEEK_POSITION = 0x53ACL
    private const val ID_INFO = 0x1549A966L
    private const val ID_TIMECODE_SCALE = 0x2AD7B1L
    private const val ID_DURATION = 0x4489L
    private const val ID_CUES = 0x1C53BB6BL
    private const val ID_CUE_POINT = 0xBBL
    private const val ID_CUE_TIME = 0xB3L
    private const val ID_CUE_TRACK_POSITIONS = 0xB7L
    private const val ID_CUE_CLUSTER_POSITION = 0xF1L
    private const val ID_CLUSTER = 0x1F43B675L

    data class MkvSeekIndex(
        val positions: LongArray,
        val timesUs: LongArray,
        val durationUs: Long,
    )

    internal interface RangeReader {
        fun totalLength(): Long
        fun readRange(start: Long, endInclusive: Long): ByteArray
    }

    internal class FileRangeReader(private val file: File) : RangeReader {
        override fun totalLength(): Long = file.length()
        override fun readRange(start: Long, endInclusive: Long): ByteArray {
            if (!file.exists()) return ByteArray(0)
            val total = file.length()
            val s = start.coerceIn(0L, total)
            val e = endInclusive.coerceIn(s, (total - 1L).coerceAtLeast(s))
            val len = (e - s + 1L).toInt().coerceAtLeast(0)
            if (len == 0) return ByteArray(0)
            val out = ByteArray(len)
            RandomAccessFile(file, "r").use { raf ->
                raf.seek(s)
                var read = 0
                while (read < len) {
                    val n = raf.read(out, read, len - read)
                    if (n <= 0) break
                    read += n
                }
                return if (read == len) out else out.copyOf(read)
            }
        }
    }

    internal class HttpRangeReader(
        private val url: String,
        private val headers: Map<String, String>,
    ) : RangeReader {
        @Volatile
        private var cachedTotal: Long = -1L

        override fun totalLength(): Long {
            if (cachedTotal > 0L) return cachedTotal
            val resp = fetch(0L, 0L)
            val total = ChunkedHttpDataSourceFactory.parseContentRangeTotal(resp.contentRange) ?: -1L
            cachedTotal = total
            return total
        }

        override fun readRange(start: Long, endInclusive: Long): ByteArray {
            val resp = fetch(start, endInclusive)
            ChunkedHttpDataSourceFactory.parseContentRangeTotal(resp.contentRange)?.let { cachedTotal = it }
            return resp.bytes
        }

        private data class Resp(val contentRange: String?, val bytes: ByteArray)

        private fun fetch(start: Long, endInclusive: Long, redirectsLeft: Int = 5): Resp {
            var cur = url
            var hops = redirectsLeft
            while (true) {
                val conn = (URL(cur).openConnection() as HttpURLConnection).apply {
                    instanceFollowRedirects = false
                    requestMethod = "GET"
                    connectTimeout = 10_000
                    readTimeout = 15_000
                    headers.forEach { (k, v) -> setRequestProperty(k, v) }
                    if (!headers.containsKey("User-Agent")) {
                        setRequestProperty(
                            "User-Agent",
                            "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 Chrome/131.0.0.0 Mobile Safari/537.36",
                        )
                    }
                    setRequestProperty("Range", "bytes=$start-$endInclusive")
                }
                try {
                    val status = conn.responseCode
                    if (status in listOf(301, 302, 303, 307, 308) && hops > 0) {
                        val loc = conn.getHeaderField("Location")
                        if (!loc.isNullOrBlank()) {
                            cur = URI(cur).resolve(loc).toString()
                            hops--
                            continue
                        }
                    }
                    if (status !in 200..299) return Resp(null, ByteArray(0))
                    val data = conn.inputStream.use { inp ->
                        val out = ByteArrayOutputStream()
                        val buf = ByteArray(16 * 1024)
                        while (true) {
                            val n = inp.read(buf)
                            if (n <= 0) break
                            out.write(buf, 0, n)
                        }
                        out.toByteArray()
                    }
                    return Resp(conn.getHeaderField("Content-Range"), data)
                } finally {
                    conn.disconnect()
                }
            }
        }
    }

    fun resolveForTarget(target: MediaViewerTarget): MkvSeekIndex? {
        val reader: RangeReader = when {
            target.localPath != null -> FileRangeReader(File(target.localPath))
            !target.streamUrl.isNullOrBlank() -> {
                val hdrs = buildMap {
                    putAll(target.extraHeaders)
                    if (!target.referer.isNullOrBlank()) put("Referer", target.referer)
                }
                HttpRangeReader(target.streamUrl, hdrs)
            }
            else -> return null
        }
        return runCatching { resolve(reader) }.getOrNull()
    }

    internal fun resolve(reader: RangeReader): MkvSeekIndex? {
        val total = reader.totalLength()
        if (total <= 128L) return null

        val headSize = minOf(total - 1L, 16_383L)
        val head = reader.readRange(0L, headSize)
        if (head.size < 32) return null

        val seg = findSegmentStart(head) ?: return null
        val segmentDataStart = seg

        var timecodeScale = 1_000_000L
        var durationTimecodes = Double.NaN
        val seekEntries = LinkedHashMap<Long, Long>() // elementId -> absolutePos

        // Parse top-level elements present in header (SeekHead #1, Info, etc.)
        scanElements(head, segmentDataStart.toInt(), head.size) { eid, ds, de ->
            if (eid == ID_CLUSTER) return@scanElements false
            when (eid) {
                ID_SEEK_HEAD -> parseSeekHeadEntries(head, ds, de, segmentDataStart, seekEntries)
                ID_INFO -> {
                    val info = parseInfoElement(head, ds, de)
                    if (info.first != null) timecodeScale = info.first!!
                    if (info.second != null) durationTimecodes = info.second!!
                }
            }
            true
        }

        // Read last 512 KB (covers typical tail SeekHead #2 + Cues + Info in one Range request)
        val tailStart = maxOf(0L, total - 524_288L)
        val tail = reader.readRange(tailStart, total - 1L)

        fun readAbsoluteWindow(absPos: Long, fallbackLen: Long): Pair<ByteArray, Int>? {
            if (absPos < 0L || absPos >= total) return null
            if (absPos >= tailStart && (absPos - tailStart) < tail.size) {
                return tail to (absPos - tailStart).toInt()
            }
            if (absPos < head.size) {
                return head to absPos.toInt()
            }
            val end = minOf(total - 1L, absPos + fallbackLen - 1L)
            val fetched = reader.readRange(absPos, end)
            if (fetched.isEmpty()) return null
            return fetched to 0
        }

        // Follow chained SeekHead if Cues not already known
        var visitedSeekHeads = 0
        val processedHeads = HashSet<Long>()
        while (!seekEntries.containsKey(ID_CUES) && visitedSeekHeads < 3) {
            val nextHeadPos = seekEntries[ID_SEEK_HEAD]?.takeIf { processedHeads.add(it) } ?: break
            visitedSeekHeads++
            val win = readAbsoluteWindow(nextHeadPos, 16_384L) ?: break
            val (buf, off) = win
            val elem = readElementHeader(buf, off) ?: break
            if (elem.id == ID_SEEK_HEAD) {
                parseSeekHeadEntries(
                    buf = buf,
                    start = elem.dataStart,
                    end = minOf(buf.size, elem.dataEnd),
                    segmentDataStart = segmentDataStart,
                    out = seekEntries,
                )
            }
        }

        // Parse Info if duration wasn't in header
        if (durationTimecodes.isNaN()) {
            seekEntries[ID_INFO]?.let { infoPos ->
                readAbsoluteWindow(infoPos, 4096L)?.let { (buf, off) ->
                    readElementHeader(buf, off)?.let { elem ->
                        if (elem.id == ID_INFO) {
                            val info = parseInfoElement(buf, elem.dataStart, minOf(buf.size, elem.dataEnd))
                            if (info.first != null) timecodeScale = info.first!!
                            if (info.second != null) durationTimecodes = info.second!!
                        }
                    }
                }
            }
        }

        // Locate Cues: either from SeekHead or scan tail buffer directly
        var cuesBuf: ByteArray? = null
        var cuesDataStart = -1
        var cuesDataEnd = -1

        val cuesAbsPos = seekEntries[ID_CUES]
        if (cuesAbsPos != null) {
            val win = readAbsoluteWindow(cuesAbsPos, 2_097_152L)
            if (win != null) {
                val (buf, off) = win
                val elem = readElementHeader(buf, off)
                if (elem != null && elem.id == ID_CUES) {
                    if (elem.dataEnd <= buf.size) {
                        cuesBuf = buf
                        cuesDataStart = elem.dataStart
                        cuesDataEnd = elem.dataEnd
                    } else {
                        // Cues exceeded initial window; fetch exact Cues span
                        val exactEnd = minOf(total - 1L, cuesAbsPos + (elem.dataEnd - off).toLong() - 1L)
                        val exact = reader.readRange(cuesAbsPos, exactEnd)
                        val exactElem = readElementHeader(exact, 0)
                        if (exactElem != null && exactElem.id == ID_CUES) {
                            cuesBuf = exact
                            cuesDataStart = exactElem.dataStart
                            cuesDataEnd = minOf(exact.size, exactElem.dataEnd)
                        }
                    }
                }
            }
        }

        if (cuesBuf == null || cuesDataStart < 0 || cuesDataEnd <= cuesDataStart) {
            return null
        }

        val rawPoints = ArrayList<Pair<Long, Long>>()
        scanElements(cuesBuf, cuesDataStart, cuesDataEnd) { eid, ds, de ->
            if (eid == ID_CUE_POINT) {
                var cueTime: Long? = null
                var clusterRelPos: Long? = null
                scanElements(cuesBuf, ds, de) { peid, pds, pde ->
                    when (peid) {
                        ID_CUE_TIME -> cueTime = readUnsignedInt(cuesBuf, pds, pde - pds)
                        ID_CUE_TRACK_POSITIONS -> {
                            if (clusterRelPos == null) {
                                scanElements(cuesBuf, pds, pde) { teid, tds, tde ->
                                    if (teid == ID_CUE_CLUSTER_POSITION) {
                                        clusterRelPos = readUnsignedInt(cuesBuf, tds, tde - tds)
                                    }
                                    true
                                }
                            }
                        }
                    }
                    true
                }
                if (cueTime != null && clusterRelPos != null) {
                    val timeUs = (cueTime!! * timecodeScale) / 1000L
                    val absBytePos = segmentDataStart + clusterRelPos!!
                    if (absBytePos in 0L until total && timeUs >= 0L) {
                        rawPoints += timeUs to absBytePos
                    }
                }
            }
            true
        }

        if (rawPoints.isEmpty()) return null

        // Sort strictly ascending by timeUs and deduplicate identical timestamps
        rawPoints.sortWith(compareBy<Pair<Long, Long>> { it.first }.thenBy { it.second })
        val dedupTimes = ArrayList<Long>(rawPoints.size)
        val dedupPos = ArrayList<Long>(rawPoints.size)
        var lastTime = Long.MIN_VALUE
        for ((t, p) in rawPoints) {
            if (t > lastTime) {
                dedupTimes += t
                dedupPos += p
                lastTime = t
            }
        }

        val durationUs = if (!durationTimecodes.isNaN() && durationTimecodes > 0.0) {
            ((durationTimecodes * timecodeScale) / 1000.0).toLong()
        } else {
            C.TIME_UNSET
        }

        return MkvSeekIndex(
            positions = dedupPos.toLongArray(),
            timesUs = dedupTimes.toLongArray(),
            durationUs = durationUs,
        )
    }

    private data class ElemHeader(val id: Long, val dataStart: Int, val dataEnd: Int)

    private fun findSegmentStart(head: ByteArray): Long? {
        var i = 0
        while (i < head.size - 4) {
            val h = readElementHeader(head, i) ?: return null
            if (h.id == ID_SEGMENT) return h.dataStart.toLong()
            if (h.dataEnd <= i) return null
            i = h.dataEnd
        }
        return null
    }

    private fun parseSeekHeadEntries(
        buf: ByteArray,
        start: Int,
        end: Int,
        segmentDataStart: Long,
        out: MutableMap<Long, Long>,
    ) {
        scanElements(buf, start, end) { eid, ds, de ->
            if (eid == ID_SEEK_ENTRY) {
                var sid: Long? = null
                var spos: Long? = null
                scanElements(buf, ds, de) { fid, fds, fde ->
                    when (fid) {
                        ID_SEEK_ID -> sid = readUnsignedInt(buf, fds, fde - fds)
                        ID_SEEK_POSITION -> spos = readUnsignedInt(buf, fds, fde - fds)
                    }
                    true
                }
                if (sid != null && spos != null) {
                    out[sid!!] = segmentDataStart + spos!!
                }
            }
            true
        }
    }

    private fun parseInfoElement(buf: ByteArray, start: Int, end: Int): Pair<Long?, Double?> {
        var scale: Long? = null
        var duration: Double? = null
        scanElements(buf, start, end) { eid, ds, de ->
            when (eid) {
                ID_TIMECODE_SCALE -> scale = readUnsignedInt(buf, ds, de - ds)
                ID_DURATION -> duration = readFloat(buf, ds, de - ds)
            }
            true
        }
        return scale to duration
    }

    private inline fun scanElements(
        buf: ByteArray,
        start: Int,
        end: Int,
        onElement: (id: Long, dataStart: Int, dataEnd: Int) -> Boolean,
    ) {
        var i = start.coerceAtLeast(0)
        val limit = end.coerceAtMost(buf.size)
        while (i < limit) {
            val h = readElementHeader(buf, i) ?: break
            val safeEnd = minOf(h.dataEnd, limit)
            if (h.dataStart > limit || safeEnd < h.dataStart) break
            val cont = onElement(h.id, h.dataStart, safeEnd)
            if (!cont || h.dataEnd <= i) break
            i = h.dataEnd
        }
    }

    private fun readElementHeader(buf: ByteArray, offset: Int): ElemHeader? {
        val idVint = readVint(buf, offset, maskLengthBit = false) ?: return null
        val sizeVint = readVint(buf, idVint.second, maskLengthBit = true) ?: return null
        val size = sizeVint.first
        val dataStart = sizeVint.second
        val dataEnd = if (size < 0L || size > (buf.size.toLong() + 1_000_000_000L)) {
            buf.size
        } else {
            val sum = dataStart.toLong() + size
            if (sum > Int.MAX_VALUE) Int.MAX_VALUE else sum.toInt()
        }
        return ElemHeader(idVint.first, dataStart, dataEnd)
    }

    internal fun readVint(buf: ByteArray, offset: Int, maskLengthBit: Boolean): Pair<Long, Int>? {
        if (offset < 0 || offset >= buf.size) return null
        val first = buf[offset].toInt() and 0xFF
        if (first == 0) return null
        var len = 1
        var mask = 0x80
        while (len <= 8 && (first and mask) == 0) {
            len++
            mask = mask ushr 1
        }
        if (len > 8 || offset + len > buf.size) return null
        var value = (if (maskLengthBit) (first and (mask - 1)) else first).toLong()
        for (i in 1 until len) {
            value = (value shl 8) or (buf[offset + i].toInt() and 0xFF).toLong()
        }
        return value to (offset + len)
    }

    private fun readUnsignedInt(buf: ByteArray, start: Int, len: Int): Long {
        if (start < 0 || len <= 0 || start + len > buf.size) return 0L
        var v = 0L
        for (i in 0 until len) {
            v = (v shl 8) or (buf[start + i].toInt() and 0xFF).toLong()
        }
        return v
    }

    private fun readFloat(buf: ByteArray, start: Int, len: Int): Double? {
        if (start < 0 || start + len > buf.size) return null
        return when (len) {
            4 -> ByteBuffer.wrap(buf, start, 4).order(ByteOrder.BIG_ENDIAN).float.toDouble()
            8 -> ByteBuffer.wrap(buf, start, 8).order(ByteOrder.BIG_ENDIAN).double
            else -> null
        }
    }
}

/**
 * Intercepts MatroskaExtractor's SeekMap emission and upgrades Unseekable maps using
 * MkvTailSeekResolver when MKV Cues sit behind a chained tail SeekHead.
 */
@UnstableApi
internal class SeekableMatroskaExtractor(
    private val delegate: MatroskaExtractor,
    private val resolveSeekIndex: () -> MkvTailSeekResolver.MkvSeekIndex?,
) : Extractor {

    override fun sniff(input: ExtractorInput): Boolean = delegate.sniff(input)

    override fun init(output: ExtractorOutput) {
        val wrapped = object : ExtractorOutput {
            override fun track(id: Int, type: Int): TrackOutput = output.track(id, type)

            override fun endTracks() = output.endTracks()

            override fun seekMap(seekMap: SeekMap) {
                if (!seekMap.isSeekable) {
                    val idx = runCatching { resolveSeekIndex() }.getOrNull()
                    if (idx != null && idx.positions.isNotEmpty()) {
                        val dur = when {
                            seekMap.durationUs != C.TIME_UNSET && seekMap.durationUs > 0L -> seekMap.durationUs
                            idx.durationUs != C.TIME_UNSET && idx.durationUs > 0L -> idx.durationUs
                            else -> idx.timesUs.last()
                        }
                        output.seekMap(IndexSeekMap(idx.positions, idx.timesUs, dur))
                        return
                    }
                }
                output.seekMap(seekMap)
            }
        }
        delegate.init(wrapped)
    }

    override fun read(input: ExtractorInput, seekPosition: PositionHolder): Int =
        delegate.read(input, seekPosition)

    override fun seek(position: Long, timeUs: Long) = delegate.seek(position, timeUs)

    override fun release() = delegate.release()

    override fun getUnderlyingImplementation(): Extractor = delegate.underlyingImplementation
}
