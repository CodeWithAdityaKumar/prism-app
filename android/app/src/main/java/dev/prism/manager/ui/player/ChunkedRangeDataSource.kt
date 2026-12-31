package dev.prism.manager.ui.player

import android.net.Uri
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.BaseDataSource
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.DefaultHttpDataSource
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InterruptedIOException
import java.net.HttpURLConnection
import java.net.URL
import java.util.Collections
import java.util.concurrent.Callable
import java.util.concurrent.CancellationException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.Future
import java.util.concurrent.RejectedExecutionException

/**
 * Multi-connection chunked HTTP Range DataSource for ExoPlayer.
 *
 * Splits large HTTP(S) media streams (Cloudflare R2, Pixeldrain, YouTube googlevideo, etc.)
 * into 1 MB HTTP Range chunks and prefetches up to 3 chunks ahead in parallel into a bounded
 * 24 MB LRU cache, avoiding single-TCP stalls and buffering. Falls back to Media3's
 * DefaultHttpDataSource for HLS/DASH playlists or non-range servers.
 */
@UnstableApi
class ChunkedHttpDataSourceFactory(
    private val extraHeaders: Map<String, String> = emptyMap(),
) : DataSource.Factory {

    private val defaultUserAgent =
        "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36"

    private val fallbackFactory = DefaultHttpDataSource.Factory()
        .setAllowCrossProtocolRedirects(true)
        .setConnectTimeoutMs(15_000)
        .setReadTimeoutMs(20_000)
        .setUserAgent(extraHeaders["User-Agent"] ?: defaultUserAgent)
        .apply {
            val filtered = extraHeaders.filterKeys { !it.equals("User-Agent", ignoreCase = true) }
            if (filtered.isNotEmpty()) setDefaultRequestProperties(filtered)
        }

    private val executor: ExecutorService = Executors.newFixedThreadPool(PARALLEL_WORKERS)
    private val sessions = ConcurrentHashMap<String, ChunkedStreamSession>()

    override fun createDataSource(): DataSource {
        return ChunkedHttpDataSource(
            sessions = sessions,
            executor = executor,
            headers = normalizeHeaders(extraHeaders),
            fallbackFactory = fallbackFactory,
        )
    }

    fun release() {
        sessions.values.forEach { it.clear() }
        sessions.clear()
        executor.shutdownNow()
    }

    private fun normalizeHeaders(raw: Map<String, String>): Map<String, String> {
        val map = LinkedHashMap<String, String>()
        map["User-Agent"] = raw["User-Agent"] ?: defaultUserAgent
        raw.forEach { (k, v) ->
            if (!k.equals("Range", ignoreCase = true) && v.isNotBlank()) {
                map[k] = v
            }
        }
        return map
    }

    companion object {
        internal const val CHUNK_SIZE = 1024 * 1024 // 1 MB aligned chunks
        internal const val MAX_CACHED_CHUNKS = 24 // 24 MB sliding window cache
        internal const val PREFETCH_AHEAD = 3
        private const val PARALLEL_WORKERS = 4

        internal fun parseContentRangeTotal(header: String?): Long? {
            if (header.isNullOrBlank()) return null
            val slash = header.lastIndexOf('/')
            if (slash < 0 || slash >= header.lastIndex) return null
            val tail = header.substring(slash + 1).trim()
            if (tail == "*") return null
            return tail.toLongOrNull()?.takeIf { it > 0L }
        }
    }
}

internal class ChunkedStreamSession(
    private val url: String,
    private val headers: Map<String, String>,
    private val executor: ExecutorService,
) {
    @Volatile
    var probed: Boolean = false
        private set

    @Volatile
    var supportsRange: Boolean = false
        private set

    @Volatile
    var totalLength: Long = -1L
        private set

    private val probeLock = Any()

    // Bounded LRU cache of fetched chunk bytes
    private val chunkCache: MutableMap<Long, ByteArray> = Collections.synchronizedMap(
        object : LinkedHashMap<Long, ByteArray>(32, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Long, ByteArray>?): Boolean {
                return size > ChunkedHttpDataSourceFactory.MAX_CACHED_CHUNKS
            }
        }
    )

    private val inFlight = ConcurrentHashMap<Long, Future<ByteArray>>()

    fun ensureProbed() {
        if (probed) return
        synchronized(probeLock) {
            if (probed) return
            runCatching {
                val resp = fetchRangeBytes(0L, 0L)
                if (resp.status == 206) {
                    val total = ChunkedHttpDataSourceFactory.parseContentRangeTotal(resp.contentRange)
                    if (total != null && total > 0L) {
                        supportsRange = true
                        totalLength = total
                    }
                }
            }
            probed = true
        }
    }

    fun getChunk(chunkIndex: Long, shouldPrefetchAhead: Boolean): ByteArray {
        chunkCache[chunkIndex]?.let { cached ->
            if (shouldPrefetchAhead) prefetchAhead(chunkIndex)
            return cached
        }

        val fut = getOrStartChunkFuture(chunkIndex)
        if (shouldPrefetchAhead) prefetchAhead(chunkIndex)

        return try {
            fut.get()
        } catch (ie: InterruptedException) {
            Thread.currentThread().interrupt()
            throw InterruptedIOException("Chunk fetch interrupted")
        } catch (ce: CancellationException) {
            throw InterruptedIOException("Chunk fetch cancelled").initCause(ce)
        } catch (e: Exception) {
            val cause = e.cause
            if (cause is IOException) throw cause
            throw IOException(cause?.message ?: e.message ?: "Chunk read failed", cause ?: e)
        }
    }

    private fun prefetchAhead(currentIndex: Long) {
        if (totalLength <= 0L) return
        val maxIndex = (totalLength - 1L) / ChunkedHttpDataSourceFactory.CHUNK_SIZE
        for (step in 1..ChunkedHttpDataSourceFactory.PREFETCH_AHEAD) {
            val nextIdx = currentIndex + step
            if (nextIdx > maxIndex) break
            if (!chunkCache.containsKey(nextIdx) && !inFlight.containsKey(nextIdx)) {
                runCatching { getOrStartChunkFuture(nextIdx) }
            }
        }
    }

    private fun getOrStartChunkFuture(chunkIndex: Long): Future<ByteArray> {
        if (executor.isShutdown) {
            throw InterruptedIOException("Chunk executor released")
        }
        return inFlight.computeIfAbsent(chunkIndex) { idx ->
            try {
                executor.submit(
                    Callable {
                        try {
                            chunkCache[idx]?.let { return@Callable it }
                            val start = idx * ChunkedHttpDataSourceFactory.CHUNK_SIZE
                            val end = if (totalLength > 0L) {
                                minOf(totalLength - 1L, start + ChunkedHttpDataSourceFactory.CHUNK_SIZE - 1L)
                            } else {
                                start + ChunkedHttpDataSourceFactory.CHUNK_SIZE - 1L
                            }
                            if (end < start) {
                                return@Callable ByteArray(0)
                            }
                            val resp = fetchRangeBytes(start, end)
                            if (resp.status == 416) {
                                return@Callable ByteArray(0)
                            }
                            if (resp.status !in 200..299) {
                                throw IOException("HTTP ${resp.status} for chunk $idx")
                            }
                            chunkCache[idx] = resp.bytes
                            resp.bytes
                        } finally {
                            inFlight.remove(idx)
                        }
                    }
                )
            } catch (re: RejectedExecutionException) {
                throw InterruptedIOException("Chunk executor shut down").initCause(re)
            }
        }
    }

    fun clear() {
        inFlight.values.forEach { it.cancel(true) }
        inFlight.clear()
        chunkCache.clear()
    }

    private data class RangeResponse(
        val status: Int,
        val contentRange: String?,
        val bytes: ByteArray,
    )

    private fun fetchRangeBytes(start: Long, end: Long, redirectsLeft: Int = 5): RangeResponse {
        var currentUrl = url
        var hops = redirectsLeft
        while (true) {
            val conn = (URL(currentUrl).openConnection() as HttpURLConnection).apply {
                instanceFollowRedirects = false
                requestMethod = "GET"
                connectTimeout = 15_000
                readTimeout = 20_000
                headers.forEach { (k, v) -> setRequestProperty(k, v) }
                setRequestProperty("Range", "bytes=$start-$end")
            }
            try {
                val status = conn.responseCode
                if (status in listOf(301, 302, 303, 307, 308) && hops > 0) {
                    val loc = conn.getHeaderField("Location")
                    if (!loc.isNullOrBlank()) {
                        currentUrl = java.net.URI(currentUrl).resolve(loc).toString()
                        hops--
                        continue
                    }
                }
                val stream = if (status >= 400) conn.errorStream else conn.inputStream
                val data = stream?.use { input ->
                    val out = ByteArrayOutputStream()
                    val buf = ByteArray(16 * 1024)
                    while (true) {
                        if (Thread.currentThread().isInterrupted) {
                            throw InterruptedIOException("Aborted chunk read")
                        }
                        val n = input.read(buf)
                        if (n <= 0) break
                        out.write(buf, 0, n)
                    }
                    out.toByteArray()
                } ?: ByteArray(0)
                return RangeResponse(
                    status = status,
                    contentRange = conn.getHeaderField("Content-Range"),
                    bytes = data,
                )
            } finally {
                conn.disconnect()
            }
        }
    }
}

@UnstableApi
private class ChunkedHttpDataSource(
    private val sessions: ConcurrentHashMap<String, ChunkedStreamSession>,
    private val executor: ExecutorService,
    private val headers: Map<String, String>,
    private val fallbackFactory: DataSource.Factory,
) : BaseDataSource(/* isNetwork = */ true) {

    private var activeDelegate: DataSource? = null
    private var activeSession: ChunkedStreamSession? = null
    private var activeUri: Uri? = null
    private var opened = false
    private var cursor = 0L
    private var bytesRemaining = 0L
    private var unboundedRead = false

    override fun open(dataSpec: DataSpec): Long {
        activeUri = dataSpec.uri
        val url = dataSpec.uri.toString()
        val lowerPath = url.substringBefore('?').lowercase()

        // Delegate non-HTTP, manifest playlists (HLS/DASH), and small subtitle text files directly
        val isDirectTextOrManifest = lowerPath.endsWith(".m3u8") ||
            lowerPath.endsWith(".mpd") ||
            lowerPath.endsWith(".vtt") ||
            lowerPath.endsWith(".srt") ||
            lowerPath.endsWith(".ass") ||
            lowerPath.endsWith(".ttml") ||
            lowerPath.contains("/api/timedtext")
        if (!url.startsWith("http", ignoreCase = true) || isDirectTextOrManifest) {
            transferInitializing(dataSpec)
            val delegate = fallbackFactory.createDataSource()
            activeDelegate = delegate
            val len = delegate.open(dataSpec)
            opened = true
            transferStarted(dataSpec)
            return len
        }

        val session = sessions.computeIfAbsent(url) {
            ChunkedStreamSession(url = it, headers = headers, executor = executor)
        }
        session.ensureProbed()

        if (!session.supportsRange || session.totalLength <= 0L) {
            transferInitializing(dataSpec)
            val delegate = fallbackFactory.createDataSource()
            activeDelegate = delegate
            val len = delegate.open(dataSpec)
            opened = true
            transferStarted(dataSpec)
            return len
        }

        transferInitializing(dataSpec)
        val total = session.totalLength
        val pos = dataSpec.position.coerceAtLeast(0L)
        if (pos > total) {
            throw IOException("Requested position $pos beyond content length $total")
        }

        activeSession = session
        cursor = pos
        unboundedRead = dataSpec.length == C.LENGTH_UNSET.toLong()
        bytesRemaining = if (unboundedRead) {
            total - pos
        } else {
            minOf(dataSpec.length, total - pos)
        }
        opened = true
        transferStarted(dataSpec)
        return bytesRemaining
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        activeDelegate?.let { d ->
            val n = d.read(buffer, offset, length)
            if (n > 0) bytesTransferred(n)
            return n
        }
        if (length == 0) return 0
        if (bytesRemaining <= 0L) return C.RESULT_END_OF_INPUT

        val session = activeSession ?: return C.RESULT_END_OF_INPUT
        val chunkIndex = cursor / ChunkedHttpDataSourceFactory.CHUNK_SIZE
        val offsetInChunk = (cursor % ChunkedHttpDataSourceFactory.CHUNK_SIZE).toInt()
        val shouldPrefetch = unboundedRead || bytesRemaining > ChunkedHttpDataSourceFactory.CHUNK_SIZE / 2

        val chunkBytes = session.getChunk(chunkIndex, shouldPrefetchAhead = shouldPrefetch)
        if (offsetInChunk >= chunkBytes.size) {
            return C.RESULT_END_OF_INPUT
        }

        val availableInChunk = chunkBytes.size - offsetInChunk
        val toRead = minOf(length.toLong(), bytesRemaining, availableInChunk.toLong()).toInt()
        if (toRead <= 0) return C.RESULT_END_OF_INPUT

        System.arraycopy(chunkBytes, offsetInChunk, buffer, offset, toRead)
        cursor += toRead
        bytesRemaining -= toRead
        bytesTransferred(toRead)
        return toRead
    }

    override fun getUri(): Uri? = activeDelegate?.uri ?: activeUri

    override fun close() {
        val delegate = activeDelegate
        if (delegate != null) {
            activeDelegate = null
            delegate.close()
        }
        if (opened) {
            opened = false
            activeSession = null
            transferEnded()
        }
    }
}
