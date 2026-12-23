package dev.prism.manager.ui.player

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.pdf.PdfRenderer
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.view.SurfaceView
import androidx.annotation.OptIn
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.OpenInNew
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.Tracks
import androidx.media3.common.VideoSize
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.source.MergingMediaSource
import androidx.media3.extractor.DefaultExtractorsFactory
import androidx.media3.extractor.Extractor
import androidx.media3.extractor.ExtractorsFactory
import androidx.media3.extractor.mkv.MatroskaExtractor
import dev.prism.manager.ui.Format
import dev.prism.manager.ui.PrismViewModel
import dev.prism.manager.ui.components.BentoIconCircle
import dev.prism.manager.ui.components.BentoPillChip
import dev.prism.manager.ui.components.PrismBadge
import dev.prism.manager.ui.components.PrismCard
import dev.prism.manager.ui.theme.LocalPrismPalette
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale

enum class MediaKind {
    VIDEO,
    AUDIO,
    IMAGE,
    PDF,
    TEXT,
    OTHER,
}

data class MediaViewerTarget(
    val title: String,
    val localPath: String? = null,
    val streamUrl: String? = null,
    val audioStreamUrl: String? = null,
    val referer: String? = null,
    val extraHeaders: Map<String, String> = emptyMap(),
    val isPartial: Boolean = false,
    val mimeHint: String? = null,
    val kindOverride: MediaKind? = null,
    val downloadedBytes: Long = 0L,
    val totalBytes: Long? = null,
)

object MediaViewerSupport {
    private val VIDEO_EXTS = setOf("mp4", "mkv", "webm", "mov", "m4v", "3gp", "ts", "avi", "flv", "m3u8", "mpd")
    private val AUDIO_EXTS = setOf("mp3", "m4a", "aac", "flac", "ogg", "opus", "wav", "weba")
    private val IMAGE_EXTS = setOf("jpg", "jpeg", "png", "webp", "gif", "bmp", "heic", "heif")
    private val TEXT_EXTS = setOf("txt", "srt", "vtt", "ass", "json", "xml", "md", "log", "csv", "yaml", "yml")

    fun cleanExtension(nameOrPath: String): String {
        val noQuery = nameOrPath.substringBefore('?').substringBefore('#')
        val stripped = if (noQuery.endsWith(".prismpart", ignoreCase = true)) {
            noQuery.dropLast(".prismpart".length)
        } else {
            noQuery
        }
        val base = stripped.substringAfterLast('/')
        val dot = base.lastIndexOf('.')
        return if (dot in 1 until base.lastIndex) base.substring(dot + 1).lowercase(Locale.ROOT) else ""
    }

    fun detectMediaKind(
        title: String,
        pathOrUrl: String? = null,
        mimeHint: String? = null,
        magicHeader: ByteArray? = null,
    ): MediaKind {
        val ext = cleanExtension(title).ifBlank { cleanExtension(pathOrUrl.orEmpty()) }
        when {
            ext in VIDEO_EXTS -> return MediaKind.VIDEO
            ext in AUDIO_EXTS -> return MediaKind.AUDIO
            ext in IMAGE_EXTS -> return MediaKind.IMAGE
            ext == "pdf" -> return MediaKind.PDF
            ext in TEXT_EXTS -> return MediaKind.TEXT
        }

        val mime = mimeHint?.lowercase(Locale.ROOT).orEmpty()
        when {
            mime.startsWith("video/") -> return MediaKind.VIDEO
            mime.startsWith("audio/") -> return MediaKind.AUDIO
            mime.startsWith("image/") -> return MediaKind.IMAGE
            mime == "application/pdf" -> return MediaKind.PDF
            mime.startsWith("text/") || mime == "application/json" -> return MediaKind.TEXT
        }

        if (magicHeader != null && magicHeader.size >= 4) {
            detectKindFromMagicBytes(magicHeader)?.let { return it }
        }
        return MediaKind.OTHER
    }

    internal fun detectKindFromMagicBytes(bytes: ByteArray): MediaKind? {
        if (bytes.size >= 4) {
            val h4 = String(bytes, 0, 4, Charsets.ISO_8859_1)
            if (h4 == "%PDF") return MediaKind.PDF
            if (h4 == "fLaC" || h4 == "OggS") return MediaKind.AUDIO
            if (bytes[0] == 0x89.toByte() && bytes[1] == 'P'.code.toByte() &&
                bytes[2] == 'N'.code.toByte() && bytes[3] == 'G'.code.toByte()
            ) return MediaKind.IMAGE
            if (bytes[0] == 0xFF.toByte() && bytes[1] == 0xD8.toByte() && bytes[2] == 0xFF.toByte()) {
                return MediaKind.IMAGE
            }
            if (h4 == "GIF8") return MediaKind.IMAGE
            if (h4.startsWith("ID3")) return MediaKind.AUDIO
            if (bytes[0] == 0x1A.toByte() && bytes[1] == 0x45.toByte() &&
                bytes[2] == 0xDF.toByte() && bytes[3] == 0xA3.toByte()
            ) return MediaKind.VIDEO
        }
        if (bytes.size >= 12) {
            val box = String(bytes, 4, 4, Charsets.ISO_8859_1)
            if (box == "ftyp") return MediaKind.VIDEO
            val riff = String(bytes, 0, 4, Charsets.ISO_8859_1)
            val webp = String(bytes, 8, 4, Charsets.ISO_8859_1)
            if (riff == "RIFF" && webp == "WEBP") return MediaKind.IMAGE
            if (riff == "RIFF" && webp == "WAVE") return MediaKind.AUDIO
        }
        return null
    }

    fun formatDurationMs(ms: Long): String {
        val totalSec = (ms / 1000L).coerceAtLeast(0L)
        val hours = totalSec / 3600L
        val mins = (totalSec % 3600L) / 60L
        val secs = totalSec % 60L
        return if (hours > 0L) {
            String.format(Locale.US, "%d:%02d:%02d", hours, mins, secs)
        } else {
            String.format(Locale.US, "%02d:%02d", mins, secs)
        }
    }
}

@Composable
fun PrismMediaViewerDialog(
    target: MediaViewerTarget,
    vm: PrismViewModel,
) {
    val p = LocalPrismPalette.current
    var fullscreen by remember { mutableStateOf(false) }
    var reloadKey by remember(target.localPath, target.streamUrl, target.audioStreamUrl) { mutableIntStateOf(0) }

    val resolvedKind by produceState(
        initialValue = target.kindOverride ?: MediaViewerSupport.detectMediaKind(
            title = target.title,
            pathOrUrl = target.localPath ?: target.streamUrl,
            mimeHint = target.mimeHint,
        ),
        key1 = target.localPath,
        key2 = target.streamUrl,
        key3 = reloadKey,
    ) {
        if (target.kindOverride != null) {
            value = target.kindOverride
            return@produceState
        }
        value = withContext(Dispatchers.IO) {
            val header = target.localPath?.let { path ->
                runCatching {
                    val f = File(path)
                    if (f.exists()) FileInputStream(f).use { inp ->
                        val buf = ByteArray(16)
                        val n = inp.read(buf)
                        if (n > 0) buf.copyOf(n) else null
                    } else null
                }.getOrNull()
            }
            MediaViewerSupport.detectMediaKind(
                title = target.title,
                pathOrUrl = target.localPath ?: target.streamUrl,
                mimeHint = target.mimeHint,
                magicHeader = header,
            )
        }
    }

    Dialog(
        onDismissRequest = { vm.dismissMediaViewer() },
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            dismissOnClickOutside = !fullscreen,
        ),
    ) {
        Surface(
            color = p.canvas,
            shape = if (fullscreen) RoundedCornerShape(0.dp) else RoundedCornerShape(28.dp),
            modifier = if (fullscreen) {
                Modifier.fillMaxSize()
            } else {
                Modifier
                    .fillMaxWidth(0.95f)
                    .heightIn(min = 380.dp, max = 720.dp)
            },
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .then(if (fullscreen) Modifier.systemBarsPadding() else Modifier)
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                // Bento Header
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    BentoIconCircle(
                        icon = when (resolvedKind) {
                            MediaKind.VIDEO -> Icons.Outlined.Movie
                            MediaKind.AUDIO -> Icons.Outlined.MusicNote
                            MediaKind.IMAGE -> Icons.Outlined.Image
                            MediaKind.PDF -> Icons.Outlined.PictureAsPdf
                            MediaKind.TEXT -> Icons.Outlined.Description
                            MediaKind.OTHER -> Icons.Outlined.InsertDriveFile
                        },
                        containerColor = when (resolvedKind) {
                            MediaKind.VIDEO -> p.bentoSky
                            MediaKind.AUDIO -> p.bentoLavender
                            MediaKind.IMAGE -> p.bentoMint
                            MediaKind.PDF -> p.bentoButter
                            else -> p.raised
                        },
                        size = 40.dp,
                    )
                    Spacer(Modifier.width(10.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = target.title,
                            color = p.textPrimary,
                            fontWeight = FontWeight.Bold,
                            fontSize = 15.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Text(
                                text = when {
                                    target.isPartial -> "Live partial • ${Format.bytes(target.downloadedBytes)}"
                                    target.localPath != null -> Format.bytes(File(target.localPath).length())
                                    else -> "Chunked Stream"
                                },
                                color = p.textSecondary,
                                fontSize = 11.sp,
                                maxLines = 1,
                            )
                            if (target.isPartial) {
                                PrismBadge(text = "PREVIEW", color = p.warning)
                            }
                        }
                    }

                    if (target.isPartial) {
                        BentoIconCircle(
                            icon = Icons.Outlined.Refresh,
                            containerColor = p.bentoButter,
                            tint = p.warning,
                            size = 34.dp,
                            iconSize = 17.dp,
                            onClick = { reloadKey++ },
                        )
                        Spacer(Modifier.width(4.dp))
                    }
                    if (target.localPath != null) {
                        BentoIconCircle(
                            icon = Icons.AutoMirrored.Outlined.OpenInNew,
                            containerColor = p.raised,
                            size = 34.dp,
                            iconSize = 17.dp,
                            onClick = { vm.openExternalLocalPath(target.localPath) },
                        )
                        Spacer(Modifier.width(4.dp))
                    }
                    BentoIconCircle(
                        icon = if (fullscreen) Icons.Outlined.FullscreenExit else Icons.Outlined.Fullscreen,
                        containerColor = p.raised,
                        size = 34.dp,
                        iconSize = 18.dp,
                        onClick = { fullscreen = !fullscreen },
                    )
                    Spacer(Modifier.width(4.dp))
                    BentoIconCircle(
                        icon = Icons.Outlined.Close,
                        containerColor = p.raised,
                        size = 34.dp,
                        iconSize = 18.dp,
                        onClick = { vm.dismissMediaViewer() },
                    )
                }

                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .then(if (fullscreen) Modifier.weight(1f) else Modifier.heightIn(max = 580.dp)),
                ) {
                    when (resolvedKind) {
                        MediaKind.VIDEO -> VideoPlayerSection(
                            target = target,
                            reloadKey = reloadKey,
                            fullscreen = fullscreen,
                            onRetry = { reloadKey++ },
                            onOpenExternal = {
                                target.localPath?.let { vm.openExternalLocalPath(it) }
                            },
                        )
                        MediaKind.AUDIO -> AudioPlayerSection(
                            target = target,
                            reloadKey = reloadKey,
                            onRetry = { reloadKey++ },
                            onOpenExternal = {
                                target.localPath?.let { vm.openExternalLocalPath(it) }
                            },
                        )
                        MediaKind.IMAGE -> ImageViewerSection(
                            target = target,
                            reloadKey = reloadKey,
                            fullscreen = fullscreen,
                            onOpenExternal = {
                                target.localPath?.let { vm.openExternalLocalPath(it) }
                            },
                        )
                        MediaKind.PDF -> PdfViewerSection(
                            target = target,
                            reloadKey = reloadKey,
                            fullscreen = fullscreen,
                            onOpenExternal = {
                                target.localPath?.let { vm.openExternalLocalPath(it) }
                            },
                        )
                        MediaKind.TEXT -> TextViewerSection(target = target, reloadKey = reloadKey)
                        MediaKind.OTHER -> UnsupportedFileSection(
                            target = target,
                            onShare = { target.localPath?.let { vm.shareLocalPath(it) } },
                            onOpenExternal = { target.localPath?.let { vm.openExternalLocalPath(it) } },
                        )
                    }
                }
            }
        }
    }
}

@OptIn(UnstableApi::class)
@Composable
private fun buildConfiguredExoPlayer(
    target: MediaViewerTarget,
    reloadKey: Int,
): Pair<ExoPlayer?, String?> {
    val ctx = LocalContext.current
    val headers = remember(target.referer, target.extraHeaders) {
        buildMap {
            putAll(target.extraHeaders)
            if (!target.referer.isNullOrBlank()) put("Referer", target.referer)
        }
    }

    var playerState by remember(target.localPath, target.streamUrl, target.audioStreamUrl, reloadKey) {
        mutableStateOf<Pair<ExoPlayer?, String?>>(null to null)
    }

    DisposableEffect(target.localPath, target.streamUrl, target.audioStreamUrl, reloadKey) {
        val chunkFactory = ChunkedHttpDataSourceFactory(headers)
        val dsFactory = DefaultDataSource.Factory(ctx, chunkFactory)
        val defaultExtractors = DefaultExtractorsFactory()
            .setConstantBitrateSeekingEnabled(true)
        var cachedMkvIndex: MkvTailSeekResolver.MkvSeekIndex? = null
        var mkvIndexResolved = false
        val extractorsFactory = object : ExtractorsFactory {
            private fun wrapExtractors(raw: Array<Extractor>): Array<Extractor> {
                return raw.map { ext ->
                    if (ext is MatroskaExtractor) {
                        SeekableMatroskaExtractor(ext) {
                            if (!mkvIndexResolved) {
                                cachedMkvIndex = MkvTailSeekResolver.resolveForTarget(target)
                                mkvIndexResolved = true
                            }
                            cachedMkvIndex
                        }
                    } else {
                        ext
                    }
                }.toTypedArray()
            }

            override fun createExtractors(): Array<Extractor> =
                wrapExtractors(defaultExtractors.createExtractors())

            override fun createExtractors(
                uri: Uri,
                responseHeaders: Map<String, List<String>>,
            ): Array<Extractor> =
                wrapExtractors(defaultExtractors.createExtractors(uri, responseHeaders))
        }
        val mediaSourceFactory = DefaultMediaSourceFactory(dsFactory, extractorsFactory)
        val loadControl = DefaultLoadControl.Builder()
            .setBufferDurationsMs(
                15_000, // minBufferMs
                45_000, // maxBufferMs
                1_200,  // bufferForPlaybackMs -> fast start
                2_500,  // bufferForPlaybackAfterRebufferMs
            )
            .build()

        val exo = ExoPlayer.Builder(ctx)
            .setMediaSourceFactory(mediaSourceFactory)
            .setLoadControl(loadControl)
            .build()

        var initErr: String? = null
        runCatching {
            val primaryUri = when {
                target.localPath != null -> {
                    val f = File(target.localPath)
                    if (!f.exists() || f.length() == 0L) {
                        error("File has not written data to disk yet.")
                    }
                    Uri.fromFile(f)
                }
                !target.streamUrl.isNullOrBlank() -> Uri.parse(target.streamUrl)
                else -> error("No playable file or stream URL.")
            }

            if (target.localPath == null && !target.audioStreamUrl.isNullOrBlank()) {
                val videoSrc = mediaSourceFactory.createMediaSource(MediaItem.fromUri(primaryUri))
                val audioSrc = mediaSourceFactory.createMediaSource(MediaItem.fromUri(Uri.parse(target.audioStreamUrl)))
                exo.setMediaSource(MergingMediaSource(videoSrc, audioSrc))
            } else {
                exo.setMediaItem(MediaItem.fromUri(primaryUri))
            }
            exo.playWhenReady = true
            exo.prepare()
        }.onFailure { err ->
            initErr = err.message ?: "Failed to prepare stream"
        }

        playerState = exo to initErr

        onDispose {
            runCatching { exo.release() }
            runCatching { chunkFactory.release() }
            playerState = null to null
        }
    }

    return playerState
}

@OptIn(UnstableApi::class)
@Composable
private fun VideoPlayerSection(
    target: MediaViewerTarget,
    reloadKey: Int,
    fullscreen: Boolean,
    onRetry: () -> Unit,
    onOpenExternal: () -> Unit,
) {
    val p = LocalPrismPalette.current
    val (player, initErr) = buildConfiguredExoPlayer(target, reloadKey)

    var isBuffering by remember(reloadKey) { mutableStateOf(true) }
    var isPlaying by remember(reloadKey) { mutableStateOf(false) }
    var durationMs by remember(reloadKey) { mutableLongStateOf(0L) }
    var positionMs by remember(reloadKey) { mutableLongStateOf(0L) }
    var bufferedMs by remember(reloadKey) { mutableLongStateOf(0L) }
    var draggingSlider by remember { mutableStateOf(false) }
    var pendingSeekTargetMs by remember(reloadKey) { mutableStateOf<Long?>(null) }
    var pendingSeekTimestamp by remember(reloadKey) { mutableLongStateOf(0L) }
    var boundSurface by remember { mutableStateOf<SurfaceView?>(null) }
    var muted by remember { mutableStateOf(false) }
    var speed by remember { mutableFloatStateOf(1f) }
    var videoWidth by remember { mutableIntStateOf(16) }
    var videoHeight by remember { mutableIntStateOf(9) }
    var fitFill by remember { mutableStateOf(false) }
    var errorMsg by remember(reloadKey) { mutableStateOf(initErr) }
    var audioTracks by remember(reloadKey) { mutableStateOf<List<Pair<Tracks.Group, String>>>(emptyList()) }
    var selectedAudioLabel by remember(reloadKey) { mutableStateOf<String?>(null) }

    LaunchedEffect(initErr) {
        if (initErr != null) errorMsg = initErr
    }

    DisposableEffect(player) {
        if (player == null) {
            onDispose { }
        } else {
            val listener = object : Player.Listener {
                override fun onPlaybackStateChanged(playbackState: Int) {
                    isBuffering = playbackState == Player.STATE_BUFFERING
                    if (playbackState == Player.STATE_READY) {
                        errorMsg = null
                        pendingSeekTargetMs = null
                        val d = player.duration
                        if (d != C.TIME_UNSET && d > 0L) durationMs = d
                    }
                }

                override fun onIsPlayingChanged(playing: Boolean) {
                    isPlaying = playing
                }

                override fun onVideoSizeChanged(videoSize: VideoSize) {
                    if (videoSize.width > 0 && videoSize.height > 0) {
                        videoWidth = videoSize.width
                        videoHeight = videoSize.height
                    }
                }

                override fun onTracksChanged(tracks: Tracks) {
                    val found = mutableListOf<Pair<Tracks.Group, String>>()
                    tracks.groups.forEach { group ->
                        if (group.type == C.TRACK_TYPE_AUDIO && group.length > 0) {
                            val fmt = group.getTrackFormat(0)
                            val lang = fmt.language?.takeIf { it.isNotBlank() && it != "und" }
                            val title = lang?.uppercase(Locale.ROOT) ?: fmt.label ?: "Track ${found.size + 1}"
                            found += group to title
                            if (group.isSelected) selectedAudioLabel = title
                        }
                    }
                    audioTracks = found
                }

                override fun onPlayerError(error: PlaybackException) {
                    isBuffering = false
                    errorMsg = if (target.isPartial) {
                        "Partial file cannot continue decoding here yet (${error.errorCodeName}). Wait for more chunks or switch to Direct Stream."
                    } else {
                        "Stream error: ${error.localizedMessage ?: error.errorCodeName}"
                    }
                }
            }
            player.addListener(listener)
            onDispose { player.removeListener(listener) }
        }
    }

    LaunchedEffect(player, reloadKey) {
        while (player != null) {
            if (!draggingSlider) {
                val targetHold = pendingSeekTargetMs
                if (targetHold != null && (System.currentTimeMillis() - pendingSeekTimestamp) < 1500L) {
                    positionMs = targetHold
                } else {
                    if (targetHold != null) pendingSeekTargetMs = null
                    positionMs = player.currentPosition.coerceAtLeast(0L)
                }
                bufferedMs = player.bufferedPosition.coerceAtLeast(positionMs)
                val d = player.duration
                if (d != C.TIME_UNSET && d > 0L) durationMs = d
            }
            delay(250L)
        }
    }

    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .then(if (fullscreen) Modifier.weight(1f) else Modifier.height(250.dp))
                .clip(RoundedCornerShape(22.dp))
                .background(Color(0xFF090A0E)),
            contentAlignment = Alignment.Center,
        ) {
            val ratio = (videoWidth.toFloat() / videoHeight.coerceAtLeast(1).toFloat()).coerceIn(0.4f, 3.0f)
            AndroidView(
                modifier = if (fitFill) Modifier.fillMaxSize() else Modifier.aspectRatio(ratio),
                factory = { context ->
                    SurfaceView(context).also { sv ->
                        boundSurface = sv
                        player?.setVideoSurfaceView(sv)
                    }
                },
                update = { sv ->
                    if (boundSurface !== sv) {
                        boundSurface = sv
                        player?.setVideoSurfaceView(sv)
                    }
                },
            )

            if (isBuffering && errorMsg == null) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    CircularProgressIndicator(color = Color.White, strokeWidth = 2.5.dp, modifier = Modifier.size(28.dp))
                    Spacer(Modifier.height(8.dp))
                    Text("Buffering chunks…", color = Color.White.copy(alpha = 0.85f), fontSize = 12.sp)
                }
            }

            if (errorMsg != null) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Icon(Icons.Outlined.ErrorOutline, null, tint = p.warning, modifier = Modifier.size(30.dp))
                    Spacer(Modifier.height(6.dp))
                    Text(errorMsg!!, color = Color.White, fontSize = 12.sp)
                    Spacer(Modifier.height(10.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilledTonalButton(onClick = onRetry, shape = RoundedCornerShape(999.dp)) {
                            Text("Retry", fontSize = 12.sp)
                        }
                        if (target.localPath != null) {
                            OutlinedButton(onClick = onOpenExternal, shape = RoundedCornerShape(999.dp)) {
                                Text("External App", color = Color.White, fontSize = 12.sp)
                            }
                        }
                    }
                }
            }
        }

        if (audioTracks.size > 1) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("Audio:", color = p.textSecondary, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                audioTracks.forEach { (group, label) ->
                    BentoPillChip(
                        label = label,
                        selected = selectedAudioLabel == label,
                        onClick = {
                            val pInst = player ?: return@BentoPillChip
                            pInst.trackSelectionParameters = pInst.trackSelectionParameters
                                .buildUpon()
                                .setOverrideForType(TrackSelectionOverride(group.mediaTrackGroup, 0))
                                .build()
                            selectedAudioLabel = label
                        },
                    )
                }
            }
        }

        PrismCard(
            containerColor = p.bentoSky,
            cornerRadius = 22.dp,
            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 12.dp),
        ) {
            if (durationMs > 0L) {
                Slider(
                    value = positionMs.coerceIn(0L, durationMs).toFloat(),
                    onValueChange = {
                        draggingSlider = true
                        positionMs = it.toLong()
                    },
                    onValueChangeFinished = {
                        pendingSeekTargetMs = positionMs
                        pendingSeekTimestamp = System.currentTimeMillis()
                        player?.seekTo(positionMs)
                        draggingSlider = false
                    },
                    valueRange = 0f..durationMs.toFloat(),
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(MediaViewerSupport.formatDurationMs(positionMs), color = p.textSecondary, fontSize = 11.sp)
                    val aheadSec = ((bufferedMs - positionMs) / 1000L).coerceAtLeast(0L)
                    if (aheadSec > 0L && target.localPath == null) {
                        Text("+${aheadSec}s buffered", color = p.info, fontSize = 11.sp, fontWeight = FontWeight.Medium)
                    }
                    Text(MediaViewerSupport.formatDurationMs(durationMs), color = p.textSecondary, fontSize = 11.sp)
                }
            }

            Spacer(Modifier.height(6.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                BentoIconCircle(
                    icon = if (muted) Icons.Outlined.VolumeOff else Icons.Outlined.VolumeUp,
                    size = 38.dp,
                    onClick = {
                        muted = !muted
                        player?.volume = if (muted) 0f else 1f
                    },
                )
                BentoIconCircle(
                    icon = Icons.Outlined.Replay10,
                    size = 40.dp,
                    onClick = {
                        val pos = (positionMs - 10_000L).coerceAtLeast(0L)
                        pendingSeekTargetMs = pos
                        pendingSeekTimestamp = System.currentTimeMillis()
                        player?.seekTo(pos)
                        positionMs = pos
                    },
                )
                BentoIconCircle(
                    icon = if (isPlaying) Icons.Outlined.Pause else Icons.Outlined.PlayArrow,
                    containerColor = p.inkPill,
                    tint = p.onInkPill,
                    size = 52.dp,
                    iconSize = 26.dp,
                    onClick = {
                        val pInst = player ?: return@BentoIconCircle
                        if (pInst.isPlaying) {
                            pInst.pause()
                        } else {
                            pInst.play()
                        }
                    },
                )
                BentoIconCircle(
                    icon = Icons.Outlined.Forward10,
                    size = 40.dp,
                    onClick = {
                        val cap = if (durationMs > 0L) durationMs else Long.MAX_VALUE
                        val pos = (positionMs + 10_000L).coerceAtMost(cap)
                        pendingSeekTargetMs = pos
                        pendingSeekTimestamp = System.currentTimeMillis()
                        player?.seekTo(pos)
                        positionMs = pos
                    },
                )
                BentoPillChip(
                    label = "${speed}x",
                    selected = speed != 1f,
                    onClick = {
                        val speeds = listOf(1f, 1.25f, 1.5f, 2f, 0.75f)
                        val next = speeds[(speeds.indexOf(speed) + 1) % speeds.size]
                        speed = next
                        player?.setPlaybackSpeed(next)
                    },
                )
                BentoIconCircle(
                    icon = if (fitFill) Icons.Outlined.FitScreen else Icons.Outlined.AspectRatio,
                    size = 38.dp,
                    onClick = { fitFill = !fitFill },
                )
            }
        }
    }
}

@OptIn(UnstableApi::class)
@Composable
private fun AudioPlayerSection(
    target: MediaViewerTarget,
    reloadKey: Int,
    onRetry: () -> Unit,
    onOpenExternal: () -> Unit,
) {
    val p = LocalPrismPalette.current
    val (player, initErr) = buildConfiguredExoPlayer(target, reloadKey)

    var isBuffering by remember(reloadKey) { mutableStateOf(true) }
    var isPlaying by remember(reloadKey) { mutableStateOf(false) }
    var durationMs by remember(reloadKey) { mutableLongStateOf(0L) }
    var positionMs by remember(reloadKey) { mutableLongStateOf(0L) }
    var draggingSlider by remember { mutableStateOf(false) }
    var looping by remember { mutableStateOf(false) }
    var speed by remember { mutableFloatStateOf(1f) }
    var errorMsg by remember(reloadKey) { mutableStateOf(initErr) }

    var metaTitle by remember(reloadKey) { mutableStateOf(target.title) }
    var metaArtist by remember(reloadKey) { mutableStateOf<String?>(null) }
    var albumArt by remember(reloadKey) { mutableStateOf<Bitmap?>(null) }

    LaunchedEffect(target.localPath, reloadKey) {
        val path = target.localPath ?: return@LaunchedEffect
        withContext(Dispatchers.IO) {
            runCatching {
                val mmr = MediaMetadataRetriever()
                mmr.setDataSource(path)
                val t = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_TITLE)
                val a = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ARTIST)
                val art = mmr.embeddedPicture?.let { bytes ->
                    BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
                }
                mmr.release()
                if (!t.isNullOrBlank()) metaTitle = t
                if (!a.isNullOrBlank()) metaArtist = a
                albumArt = art
            }
        }
    }

    DisposableEffect(player) {
        if (player == null) {
            onDispose { }
        } else {
            val listener = object : Player.Listener {
                override fun onPlaybackStateChanged(playbackState: Int) {
                    isBuffering = playbackState == Player.STATE_BUFFERING
                    if (playbackState == Player.STATE_READY) {
                        errorMsg = null
                        val d = player.duration
                        if (d != C.TIME_UNSET && d > 0L) durationMs = d
                    }
                }

                override fun onIsPlayingChanged(playing: Boolean) {
                    isPlaying = playing
                }

                override fun onPlayerError(error: PlaybackException) {
                    isBuffering = false
                    errorMsg = "Audio playback failed (${error.errorCodeName})"
                }
            }
            player.addListener(listener)
            onDispose { player.removeListener(listener) }
        }
    }

    LaunchedEffect(player, reloadKey) {
        while (player != null) {
            if (!draggingSlider) {
                positionMs = player.currentPosition.coerceAtLeast(0L)
                val d = player.duration
                if (d != C.TIME_UNSET && d > 0L) durationMs = d
            }
            delay(250L)
        }
    }

    val pulseTransition = rememberInfiniteTransition(label = "eq")
    val pulse by pulseTransition.animateFloat(
        initialValue = 0.25f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(650, easing = LinearEasing), RepeatMode.Reverse),
        label = "eq_bar",
    )

    PrismCard(containerColor = p.bentoLavender, cornerRadius = 24.dp, contentPadding = PaddingValues(18.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (albumArt != null) {
                Image(
                    bitmap = albumArt!!.asImageBitmap(),
                    contentDescription = "Album art",
                    contentScale = ContentScale.Crop,
                    modifier = Modifier
                        .size(72.dp)
                        .clip(RoundedCornerShape(18.dp)),
                )
            } else {
                Surface(
                    color = if (p.isDark) p.overlay else Color.White,
                    shape = RoundedCornerShape(18.dp),
                    modifier = Modifier.size(72.dp),
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        if (isBuffering && errorMsg == null) {
                            CircularProgressIndicator(modifier = Modifier.size(26.dp), strokeWidth = 2.dp)
                        } else {
                            Icon(Icons.Outlined.MusicNote, null, tint = p.accent, modifier = Modifier.size(34.dp))
                        }
                    }
                }
            }
            Spacer(Modifier.width(14.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = metaTitle,
                    color = p.textPrimary,
                    fontWeight = FontWeight.Bold,
                    fontSize = 16.sp,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                if (!metaArtist.isNullOrBlank()) {
                    Text(metaArtist!!, color = p.textSecondary, fontSize = 13.sp, maxLines = 1)
                }
                Spacer(Modifier.height(6.dp))
                Row(
                    modifier = Modifier.height(16.dp),
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    verticalAlignment = Alignment.Bottom,
                ) {
                    val heights = listOf(0.45f, 0.9f, 0.6f, 1.0f, 0.5f, 0.8f, 0.4f)
                    heights.forEachIndexed { idx, base ->
                        val frac = if (isPlaying) ((base + pulse * (if (idx % 2 == 0) 0.4f else -0.25f)).coerceIn(0.2f, 1f)) else 0.25f
                        Box(
                            modifier = Modifier
                                .width(5.dp)
                                .fillMaxHeight(frac)
                                .clip(RoundedCornerShape(3.dp))
                                .background(p.inkPill.copy(alpha = if (isPlaying) 0.85f else 0.25f))
                        )
                    }
                }
            }
        }

        if (errorMsg != null) {
            Spacer(Modifier.height(10.dp))
            Text(errorMsg!!, color = p.danger, fontSize = 12.sp)
            Spacer(Modifier.height(6.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilledTonalButton(onClick = onRetry, shape = RoundedCornerShape(999.dp)) { Text("Retry") }
                if (target.localPath != null) {
                    OutlinedButton(onClick = onOpenExternal, shape = RoundedCornerShape(999.dp)) { Text("External") }
                }
            }
        }

        if (durationMs > 0L) {
            Spacer(Modifier.height(12.dp))
            Slider(
                value = positionMs.coerceIn(0L, durationMs).toFloat(),
                onValueChange = {
                    draggingSlider = true
                    positionMs = it.toLong()
                },
                onValueChangeFinished = {
                    player?.seekTo(positionMs)
                    draggingSlider = false
                },
                valueRange = 0f..durationMs.toFloat(),
            )
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(MediaViewerSupport.formatDurationMs(positionMs), color = p.textSecondary, fontSize = 11.sp)
                Text(MediaViewerSupport.formatDurationMs(durationMs), color = p.textSecondary, fontSize = 11.sp)
            }
        }

        Spacer(Modifier.height(10.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            BentoIconCircle(
                icon = Icons.Outlined.Repeat,
                containerColor = if (looping) p.inkPill else if (p.isDark) p.overlay else Color.White,
                tint = if (looping) p.onInkPill else p.textPrimary,
                size = 38.dp,
                onClick = {
                    looping = !looping
                    player?.repeatMode = if (looping) Player.REPEAT_MODE_ONE else Player.REPEAT_MODE_OFF
                },
            )
            BentoIconCircle(
                icon = Icons.Outlined.Replay10,
                size = 42.dp,
                onClick = {
                    val pos = (positionMs - 10_000L).coerceAtLeast(0L)
                    player?.seekTo(pos)
                    positionMs = pos
                },
            )
            BentoIconCircle(
                icon = if (isPlaying) Icons.Outlined.Pause else Icons.Outlined.PlayArrow,
                containerColor = p.inkPill,
                tint = p.onInkPill,
                size = 56.dp,
                iconSize = 28.dp,
                onClick = {
                    val pInst = player ?: return@BentoIconCircle
                    if (pInst.isPlaying) pInst.pause() else pInst.play()
                },
            )
            BentoIconCircle(
                icon = Icons.Outlined.Forward10,
                size = 42.dp,
                onClick = {
                    val cap = if (durationMs > 0L) durationMs else Long.MAX_VALUE
                    val pos = (positionMs + 10_000L).coerceAtMost(cap)
                    player?.seekTo(pos)
                    positionMs = pos
                },
            )
            BentoPillChip(
                label = "${speed}x",
                selected = speed != 1f,
                onClick = {
                    val speeds = listOf(1f, 1.25f, 1.5f, 2f, 0.75f)
                    val next = speeds[(speeds.indexOf(speed) + 1) % speeds.size]
                    speed = next
                    player?.setPlaybackSpeed(next)
                },
            )
        }
    }
}

@Composable
private fun ImageViewerSection(
    target: MediaViewerTarget,
    reloadKey: Int,
    fullscreen: Boolean,
    onOpenExternal: () -> Unit,
) {
    val p = LocalPrismPalette.current
    var bitmap by remember(reloadKey) { mutableStateOf<Bitmap?>(null) }
    var loading by remember(reloadKey) { mutableStateOf(true) }
    var errorMsg by remember(reloadKey) { mutableStateOf<String?>(null) }
    var scale by remember(reloadKey) { mutableFloatStateOf(1f) }
    var offset by remember(reloadKey) { mutableStateOf(Offset.Zero) }
    var rotation by remember(reloadKey) { mutableFloatStateOf(0f) }

    LaunchedEffect(target.localPath, target.streamUrl, reloadKey) {
        loading = true
        errorMsg = null
        val loaded = withContext(Dispatchers.IO) {
            runCatching {
                when {
                    target.localPath != null -> decodeSampledFile(target.localPath, 2048, 2048)
                    !target.streamUrl.isNullOrBlank() -> {
                        val conn = (URL(target.streamUrl).openConnection() as HttpURLConnection).apply {
                            connectTimeout = 10_000
                            readTimeout = 15_000
                            setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android 14)")
                            if (!target.referer.isNullOrBlank()) setRequestProperty("Referer", target.referer)
                        }
                        try {
                            conn.inputStream.use { BitmapFactory.decodeStream(it) }
                        } finally {
                            conn.disconnect()
                        }
                    }
                    else -> null
                }
            }.getOrNull()
        }
        bitmap = loaded
        loading = false
        if (loaded == null) {
            errorMsg = if (target.isPartial) "Partial image header not yet complete." else "Could not decode image."
        }
    }

    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .then(if (fullscreen) Modifier.weight(1f) else Modifier.height(360.dp))
                .clip(RoundedCornerShape(22.dp))
                .background(p.sunken)
                .pointerInput(Unit) {
                    detectTransformGestures { _, pan, zoom, _ ->
                        val nextScale = (scale * zoom).coerceIn(1f, 5f)
                        scale = nextScale
                        offset = if (nextScale > 1f) offset + pan else Offset.Zero
                    }
                }
                .pointerInput(Unit) {
                    detectTapGestures(
                        onDoubleTap = {
                            if (scale > 1.2f) {
                                scale = 1f
                                offset = Offset.Zero
                            } else {
                                scale = 2.5f
                            }
                        }
                    )
                },
            contentAlignment = Alignment.Center,
        ) {
            when {
                loading -> CircularProgressIndicator(color = p.accent)
                bitmap != null -> Image(
                    bitmap = bitmap!!.asImageBitmap(),
                    contentDescription = target.title,
                    contentScale = ContentScale.Fit,
                    modifier = Modifier
                        .fillMaxSize()
                        .graphicsLayer {
                            scaleX = scale
                            scaleY = scale
                            translationX = offset.x
                            translationY = offset.y
                            rotationZ = rotation
                        },
                )
                else -> Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.padding(16.dp)) {
                    Text(errorMsg ?: "Unable to load image", color = p.danger, fontSize = 13.sp)
                    if (target.localPath != null) {
                        Spacer(Modifier.height(8.dp))
                        FilledTonalButton(onClick = onOpenExternal, shape = RoundedCornerShape(999.dp)) {
                            Text("Open in Gallery")
                        }
                    }
                }
            }
        }

        PrismCard(containerColor = p.bentoMint, cornerRadius = 18.dp, contentPadding = PaddingValues(10.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = bitmap?.let { "${it.width} × ${it.height} px • ${(scale * 100).toInt()}%" } ?: "Pinch or double-tap to zoom",
                    color = p.textPrimary,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    BentoIconCircle(
                        icon = Icons.Outlined.RotateRight,
                        size = 34.dp,
                        iconSize = 17.dp,
                        onClick = { rotation = (rotation + 90f) % 360f },
                    )
                    BentoIconCircle(
                        icon = Icons.Outlined.ZoomOutMap,
                        size = 34.dp,
                        iconSize = 17.dp,
                        onClick = {
                            scale = 1f
                            offset = Offset.Zero
                            rotation = 0f
                        },
                    )
                }
            }
        }
    }
}

@Composable
private fun PdfViewerSection(
    target: MediaViewerTarget,
    reloadKey: Int,
    fullscreen: Boolean,
    onOpenExternal: () -> Unit,
) {
    val p = LocalPrismPalette.current
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val listState = rememberLazyListState()

    var pageCount by remember(reloadKey) { mutableIntStateOf(0) }
    var renderedPages by remember(reloadKey) { mutableStateOf<Map<Int, Bitmap>>(emptyMap()) }
    var errorMsg by remember(reloadKey) { mutableStateOf<String?>(null) }
    var loading by remember(reloadKey) { mutableStateOf(true) }
    var rendererRef by remember { mutableStateOf<PdfRenderer?>(null) }
    var pfdRef by remember { mutableStateOf<ParcelFileDescriptor?>(null) }
    var zoom by remember { mutableFloatStateOf(1f) }

    DisposableEffect(target.localPath, target.streamUrl, reloadKey) {
        var activeRenderer: PdfRenderer? = null
        var activePfd: ParcelFileDescriptor? = null
        var tempCacheFile: File? = null

        val job = scope.launch {
            loading = true
            errorMsg = null
            renderedPages = emptyMap()
            pageCount = 0

            val fileToOpen: File? = withContext(Dispatchers.IO) {
                when {
                    target.localPath != null -> File(target.localPath).takeIf { it.exists() && it.length() > 0L }
                    !target.streamUrl.isNullOrBlank() -> runCatching {
                        val tmp = File(ctx.cacheDir, "preview-${System.currentTimeMillis()}.pdf")
                        val conn = (URL(target.streamUrl).openConnection() as HttpURLConnection).apply {
                            connectTimeout = 10_000
                            readTimeout = 20_000
                            setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android 14)")
                            if (!target.referer.isNullOrBlank()) setRequestProperty("Referer", target.referer)
                        }
                        conn.inputStream.use { inp ->
                            FileOutputStream(tmp).use { out -> inp.copyTo(out) }
                        }
                        conn.disconnect()
                        tempCacheFile = tmp
                        tmp
                    }.getOrNull()
                    else -> null
                }
            }

            if (fileToOpen == null) {
                errorMsg = "PDF file is not available yet."
                loading = false
                return@launch
            }

            runCatching {
                val pfd = ParcelFileDescriptor.open(fileToOpen, ParcelFileDescriptor.MODE_READ_ONLY)
                val renderer = PdfRenderer(pfd)
                activePfd = pfd
                activeRenderer = renderer
                pfdRef = pfd
                rendererRef = renderer
                pageCount = renderer.pageCount
                val initial = mutableMapOf<Int, Bitmap>()
                withContext(Dispatchers.IO) {
                    val preload = minOf(renderer.pageCount, 3)
                    for (idx in 0 until preload) {
                        renderPdfPage(renderer, idx)?.let { initial[idx] = it }
                    }
                }
                renderedPages = initial
                loading = false
            }.onFailure { err ->
                loading = false
                errorMsg = if (target.isPartial) {
                    "Partial PDF cannot be opened until the download finishes or reaches the PDF index."
                } else {
                    err.message ?: "Failed to open PDF"
                }
            }
        }

        onDispose {
            job.cancel()
            runCatching { activeRenderer?.close() }
            runCatching { activePfd?.close() }
            runCatching { tempCacheFile?.delete() }
            rendererRef = null
            pfdRef = null
        }
    }

    val currentPage by remember {
        derivedStateOf { (listState.firstVisibleItemIndex + 1).coerceAtLeast(1) }
    }

    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (pageCount > 0) {
            PrismCard(containerColor = p.bentoButter, cornerRadius = 18.dp, contentPadding = PaddingValues(10.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    PrismBadge(text = "Page $currentPage / $pageCount", color = p.textPrimary)
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                        BentoIconCircle(
                            icon = Icons.Outlined.ChevronLeft,
                            size = 32.dp,
                            iconSize = 18.dp,
                            onClick = {
                                scope.launch {
                                    val prev = (listState.firstVisibleItemIndex - 1).coerceAtLeast(0)
                                    listState.animateScrollToItem(prev)
                                }
                            },
                        )
                        BentoIconCircle(
                            icon = Icons.Outlined.ChevronRight,
                            size = 32.dp,
                            iconSize = 18.dp,
                            onClick = {
                                scope.launch {
                                    val next = (listState.firstVisibleItemIndex + 1).coerceAtMost(pageCount - 1)
                                    listState.animateScrollToItem(next)
                                }
                            },
                        )
                        BentoIconCircle(
                            icon = Icons.Outlined.ZoomIn,
                            size = 32.dp,
                            iconSize = 17.dp,
                            onClick = { zoom = if (zoom >= 2f) 1f else zoom + 0.5f },
                        )
                    }
                }
            }
        }

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .then(if (fullscreen) Modifier.weight(1f) else Modifier.height(380.dp))
                .clip(RoundedCornerShape(20.dp))
                .background(p.sunken),
            contentAlignment = Alignment.Center,
        ) {
            when {
                loading -> CircularProgressIndicator(color = p.accent)
                errorMsg != null -> Column(
                    modifier = Modifier.padding(16.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text(errorMsg!!, color = p.danger, fontSize = 12.sp)
                    if (target.localPath != null) {
                        Spacer(Modifier.height(10.dp))
                        FilledTonalButton(onClick = onOpenExternal, shape = RoundedCornerShape(999.dp)) {
                            Text("Open in PDF App")
                        }
                    }
                }
                pageCount > 0 -> {
                    LazyColumn(
                        state = listState,
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(10.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        itemsIndexed(List(pageCount) { it }, key = { idx, _ -> idx }) { pageIndex, _ ->
                            val bmp = renderedPages[pageIndex]
                            LaunchedEffect(pageIndex, rendererRef) {
                                if (bmp == null && rendererRef != null) {
                                    val r = rendererRef ?: return@LaunchedEffect
                                    val rendered = withContext(Dispatchers.IO) {
                                        synchronized(r) { renderPdfPage(r, pageIndex) }
                                    }
                                    if (rendered != null) {
                                        renderedPages = renderedPages + (pageIndex to rendered)
                                    }
                                }
                            }
                            Surface(
                                color = Color.White,
                                shape = RoundedCornerShape(14.dp),
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                if (bmp != null) {
                                    Image(
                                        bitmap = bmp.asImageBitmap(),
                                        contentDescription = "Page ${pageIndex + 1}",
                                        contentScale = ContentScale.FillWidth,
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .graphicsLayer {
                                                scaleX = zoom
                                                scaleY = zoom
                                            },
                                    )
                                } else {
                                    Box(
                                        modifier = Modifier.fillMaxWidth().height(220.dp),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        CircularProgressIndicator(modifier = Modifier.size(22.dp))
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun TextViewerSection(target: MediaViewerTarget, reloadKey: Int) {
    val p = LocalPrismPalette.current
    var text by remember(reloadKey) { mutableStateOf<String?>(null) }
    var loading by remember(reloadKey) { mutableStateOf(true) }

    LaunchedEffect(target.localPath, target.streamUrl, reloadKey) {
        loading = true
        text = withContext(Dispatchers.IO) {
            runCatching {
                when {
                    target.localPath != null -> {
                        val f = File(target.localPath)
                        if (!f.exists()) null else FileInputStream(f).use { inp ->
                            val buf = ByteArray(256 * 1024)
                            val n = inp.read(buf)
                            if (n > 0) String(buf, 0, n, Charsets.UTF_8) else ""
                        }
                    }
                    !target.streamUrl.isNullOrBlank() -> {
                        val conn = (URL(target.streamUrl).openConnection() as HttpURLConnection).apply {
                            connectTimeout = 10_000
                            readTimeout = 10_000
                        }
                        try {
                            conn.inputStream.bufferedReader().readText().take(256 * 1024)
                        } finally {
                            conn.disconnect()
                        }
                    }
                    else -> null
                }
            }.getOrNull()
        }
        loading = false
    }

    PrismCard(containerColor = p.sunken, cornerRadius = 20.dp, contentPadding = PaddingValues(14.dp)) {
        if (loading) {
            Box(Modifier.fillMaxWidth().height(240.dp), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(color = p.accent)
            }
        } else {
            Text(
                text = text ?: "Unable to read text content.",
                color = p.textPrimary,
                fontFamily = FontFamily.Monospace,
                fontSize = 11.sp,
                lineHeight = 16.sp,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 180.dp, max = 420.dp)
                    .verticalScroll(rememberScrollState()),
            )
        }
    }
}

@Composable
private fun UnsupportedFileSection(
    target: MediaViewerTarget,
    onShare: () -> Unit,
    onOpenExternal: () -> Unit,
) {
    val p = LocalPrismPalette.current
    PrismCard(containerColor = p.raised, cornerRadius = 22.dp, contentPadding = PaddingValues(18.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            BentoIconCircle(icon = Icons.Outlined.InsertDriveFile, containerColor = p.bentoButter, size = 46.dp)
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text("No built-in preview for this format", color = p.textPrimary, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                Text(
                    target.localPath ?: target.streamUrl.orEmpty(),
                    color = p.textSecondary,
                    fontSize = 11.sp,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        if (target.localPath != null) {
            Spacer(Modifier.height(14.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Button(
                    onClick = onOpenExternal,
                    shape = RoundedCornerShape(999.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = p.inkPill, contentColor = p.onInkPill),
                    modifier = Modifier.weight(1f),
                ) {
                    Icon(Icons.AutoMirrored.Outlined.OpenInNew, null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Open External")
                }
                FilledTonalButton(
                    onClick = onShare,
                    shape = RoundedCornerShape(999.dp),
                    modifier = Modifier.weight(1f),
                ) {
                    Icon(Icons.Outlined.Share, null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Share")
                }
            }
        }
    }
}

private fun decodeSampledFile(path: String, reqWidth: Int, reqHeight: Int): Bitmap? {
    val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeFile(path, opts)
    var inSample = 1
    if (opts.outHeight > reqHeight || opts.outWidth > reqWidth) {
        val halfH = opts.outHeight / 2
        val halfW = opts.outWidth / 2
        while ((halfH / inSample) >= reqHeight && (halfW / inSample) >= reqWidth) {
            inSample *= 2
        }
    }
    return BitmapFactory.decodeFile(path, BitmapFactory.Options().apply { inSampleSize = inSample })
}

private fun renderPdfPage(renderer: PdfRenderer, pageIndex: Int): Bitmap? {
    return runCatching {
        val page = renderer.openPage(pageIndex)
        page.use { p ->
            val scale = 2
            val bmp = Bitmap.createBitmap(
                (p.width * scale).coerceAtMost(1600),
                (p.height * scale).coerceAtMost(2400),
                Bitmap.Config.ARGB_8888,
            )
            bmp.eraseColor(android.graphics.Color.WHITE)
            p.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
            bmp
        }
    }.getOrNull()
}
