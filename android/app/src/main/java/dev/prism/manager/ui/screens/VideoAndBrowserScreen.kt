package dev.prism.manager.ui.screens

import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.ArrowForward
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import dev.prism.manager.ui.Format
import dev.prism.manager.ui.PrismUiState
import dev.prism.manager.ui.PrismViewModel
import dev.prism.manager.ui.components.BentoIconCircle
import dev.prism.manager.ui.components.BentoPillChip
import dev.prism.manager.ui.components.PrismCard
import dev.prism.manager.ui.components.PrismScreenHeader
import dev.prism.manager.ui.components.PrismSectionTitle
import dev.prism.manager.ui.components.bentoFieldColors
import dev.prism.manager.ui.jsonArrayToList
import dev.prism.manager.ui.optNullableStr
import dev.prism.manager.ui.optStr
import dev.prism.manager.ui.pickSubtitleDownload
import dev.prism.manager.ui.sortSubtitleTracks
import dev.prism.manager.ui.theme.LocalPrismPalette
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

data class SniffedMedia(
    val url: String,
    val kind: String, // hls | dash | direct
    val label: String,
)

@Composable
fun VideoAndBrowserScreen(
    ui: PrismUiState,
    vm: PrismViewModel,
) {
    val p = LocalPrismPalette.current
    var mode by remember { mutableIntStateOf(0) } // 0 = Video Prober, 1 = Browser Sniffer

    LaunchedEffect(ui.browserNavigateUrl) {
        if (!ui.browserNavigateUrl.isNullOrBlank()) {
            mode = 1
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(p.canvas)
    ) {
        PrismScreenHeader(
            title = "Video Hub",
            subtitle = "YouTube, playlists, subtitles & sniffer",
            icon = Icons.Outlined.OndemandVideo,
        )
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            BentoPillChip(
                label = "Video & Audio",
                selected = mode == 0,
                leadingIcon = Icons.Outlined.OndemandVideo,
                onClick = { mode = 0 },
            )
            BentoPillChip(
                label = "Browser Sniffer",
                selected = mode == 1,
                leadingIcon = Icons.Outlined.Language,
                onClick = { mode = 1 },
            )
            BentoPillChip(
                label = "Cloud / Mirrors",
                selected = false,
                leadingIcon = Icons.Outlined.CloudDownload,
                onClick = { vm.openMirrorResolver() },
            )
        }

        if (mode == 0) {
            VideoProberTab(ui = ui, vm = vm)
        } else {
            BrowserSnifferTab(vm = vm, navigateUrl = ui.browserNavigateUrl)
        }
    }
}

@Composable
private fun VideoProberTab(ui: PrismUiState, vm: PrismViewModel) {
    val p = LocalPrismPalette.current
    val v = ui.videoTab

    val probe = v.probeResult
    val kind = probe?.optString("kind") ?: ""
    val entries = remember(probe) { jsonArrayToList(probe?.optJSONArray("entries")) }
    val filteredEntries = remember(entries, v.playlistFilter) {
        val q = v.playlistFilter.trim().lowercase()
        entries.withIndex().filter { (idx, entry) ->
            q.isEmpty() ||
                entry.optStr("title").lowercase().contains(q) ||
                "${idx + 1}".contains(q)
        }.toList()
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item(key = "url_card") {
            val clipboard = LocalClipboardManager.current
            PrismCard(containerColor = p.bentoLavender) {
                PrismSectionTitle(
                    title = "YouTube & 1,800+ Sites",
                    subtitle = "MP4 qualities, MP3 audio, thumbnail, subtitles & chapters.",
                    icon = Icons.Outlined.SmartDisplay,
                )
                Spacer(Modifier.height(12.dp))
                OutlinedTextField(
                    value = v.urlInput,
                    onValueChange = vm::setVideoUrlInput,
                    label = { Text("Video or Playlist URL") },
                    singleLine = true,
                    shape = RoundedCornerShape(16.dp),
                    colors = bentoFieldColors(),
                    trailingIcon = {
                        if (v.urlInput.isNotEmpty()) {
                            IconButton(onClick = { vm.setVideoUrlInput("") }) {
                                Icon(Icons.Outlined.Close, "Clear", modifier = Modifier.size(16.dp))
                            }
                        } else {
                            IconButton(onClick = {
                                val pasted = clipboard.getText()?.text?.trim().orEmpty()
                                if (pasted.isNotEmpty()) vm.setVideoUrlInput(pasted)
                            }) {
                                Icon(Icons.Outlined.ContentPaste, "Paste", modifier = Modifier.size(16.dp))
                            }
                        }
                    },
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(10.dp))
                Button(
                    onClick = { vm.fetchVideoUrl() },
                    enabled = !v.probing && v.urlInput.isNotBlank(),
                    shape = RoundedCornerShape(999.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = p.inkPill, contentColor = p.onInkPill),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    if (v.probing) {
                        CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp, color = p.onInkPill)
                        Spacer(Modifier.width(8.dp))
                        Text("Analyzing formats…")
                    } else {
                        Icon(Icons.Outlined.Search, null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Fetch Qualities", fontWeight = FontWeight.SemiBold)
                    }
                }
                if (v.probeError != null) {
                    Spacer(Modifier.height(8.dp))
                    Text(v.probeError, color = p.danger, fontSize = 12.sp)
                }
            }
        }

        if (probe != null) {
            if (kind == "playlist" && entries.isNotEmpty()) {
                val site = probe.optStr("extractor", "")
                val playlistTitle = probe.optStr("title", "Playlist")
                item(key = "playlist_header") {
                    PrismCard {
                        Text(
                            playlistTitle,
                            color = p.textPrimary,
                            fontWeight = FontWeight.Bold,
                            fontSize = 15.sp,
                        )
                        Spacer(Modifier.height(2.dp))
                        Text(
                            listOf(site, "Playlist (${entries.size} videos)")
                                .filter { it.isNotBlank() }
                                .joinToString(" • "),
                            color = p.accent,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Spacer(Modifier.height(4.dp))
                        Text(
                            "Tap any video below to load its thumbnail, qualities & subtitles inline without leaving this playlist.",
                            color = p.textSecondary,
                            fontSize = 11.sp,
                        )
                        Spacer(Modifier.height(8.dp))
                        OutlinedTextField(
                            value = v.playlistFilter,
                            onValueChange = vm::setPlaylistFilter,
                            placeholder = { Text("Search ${entries.size} videos…", fontSize = 13.sp) },
                            leadingIcon = { Icon(Icons.Outlined.Search, null, modifier = Modifier.size(18.dp)) },
                            trailingIcon = {
                                if (v.playlistFilter.isNotEmpty()) {
                                    IconButton(onClick = { vm.setPlaylistFilter("") }) {
                                        Icon(Icons.Outlined.Close, null, modifier = Modifier.size(16.dp))
                                    }
                                }
                            },
                            singleLine = true,
                            shape = RoundedCornerShape(12.dp),
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedContainerColor = p.sunken,
                                unfocusedContainerColor = p.sunken,
                                focusedBorderColor = p.accent.copy(alpha = 0.7f),
                                unfocusedBorderColor = p.borderSubtle,
                            ),
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }

                items(
                    items = filteredEntries,
                    key = { "${it.index}:${it.value.optString("url")}" },
                ) { (idx, entry) ->
                    val entryUrl = entry.optStr("url")
                    val entryTitle = entry.optStr("title", entryUrl)
                    val entryThumb = entry.optNullableStr("thumbnail")
                    val entryDur = if (!entry.isNull("duration")) Format.duration(entry.optDouble("duration")) else ""
                    val expanded = v.expandedEntryUrl == entryUrl
                    val isLoading = entryUrl in v.entryLoading
                    val entryErr = v.entryErrors[entryUrl]
                    val entryProbe = v.entryProbes[entryUrl]

                    Surface(
                        color = p.raised,
                        shape = RoundedCornerShape(16.dp),
                        border = BorderStroke(
                            1.dp,
                            if (expanded) p.accent.copy(alpha = 0.45f) else p.borderSubtle,
                        ),
                    ) {
                        Column(modifier = Modifier.padding(12.dp)) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { vm.togglePlaylistEntry(entryUrl) },
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                if (entryThumb != null) {
                                    RemoteThumbnail(
                                        url = entryThumb,
                                        badge = entryDur.takeIf { it.isNotBlank() },
                                        modifier = Modifier
                                            .width(88.dp)
                                            .height(50.dp)
                                            .clip(RoundedCornerShape(8.dp)),
                                    )
                                    Spacer(Modifier.width(10.dp))
                                } else {
                                    Text("${idx + 1}. ", color = p.textTertiary, fontSize = 12.sp)
                                }
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        "${idx + 1}. $entryTitle",
                                        color = p.textPrimary,
                                        fontSize = 13.sp,
                                        fontWeight = FontWeight.Medium,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    if (entryProbe != null) {
                                        Text(
                                            "Qualities ready",
                                            color = p.success,
                                            fontSize = 11.sp,
                                        )
                                    }
                                }
                                Spacer(Modifier.width(6.dp))
                                if (isLoading) {
                                    CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                                } else {
                                    Icon(
                                        imageVector = if (expanded) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore,
                                        contentDescription = if (expanded) "Collapse" else "Probe",
                                        tint = p.accent,
                                    )
                                }
                            }

                            if (expanded) {
                                Spacer(Modifier.height(10.dp))
                                HorizontalDivider()
                                Spacer(Modifier.height(10.dp))
                                when {
                                    isLoading && entryProbe == null -> {
                                        Row(
                                            modifier = Modifier.fillMaxWidth().padding(vertical = 12.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.Center,
                                        ) {
                                            CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                                            Spacer(Modifier.width(8.dp))
                                            Text("Fetching thumbnail, qualities & subtitles…", color = p.textSecondary, fontSize = 12.sp)
                                        }
                                    }
                                    entryErr != null -> {
                                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                            Text(entryErr, color = p.danger, fontSize = 12.sp)
                                            OutlinedButton(onClick = { vm.retryPlaylistEntry(entryUrl) }) {
                                                Text("Retry")
                                            }
                                        }
                                    }
                                    entryProbe != null -> {
                                        VideoOptionsPanel(
                                            probe = entryProbe,
                                            pageUrl = entryUrl,
                                            vm = vm,
                                            showHeader = false,
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            } else {
                item(key = "single_video_card") {
                    PrismCard {
                        VideoOptionsPanel(
                            probe = probe,
                            pageUrl = v.urlInput.trim(),
                            vm = vm,
                            showHeader = true,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun VideoOptionsPanel(
    probe: JSONObject,
    pageUrl: String,
    vm: PrismViewModel,
    showHeader: Boolean,
) {
    val p = LocalPrismPalette.current
    val probeKey = probe.optStr("id").ifBlank { pageUrl }
    val choices = remember(probeKey) { jsonArrayToList(probe.optJSONArray("choices")) }
    val subtitles = remember(probeKey) { sortSubtitleTracks(jsonArrayToList(probe.optJSONArray("subtitles"))) }
    val thumbUrl = probe.optNullableStr("thumbnail")
    val dur = if (!probe.isNull("duration")) Format.duration(probe.optDouble("duration")) else ""
    val site = probe.optStr("extractor", "")
    val title = probe.optStr("title", "Video")
    val fileStem = remember(title) {
        title.replace(Regex("""[\\/:*?"<>|]"""), "_").trim().ifBlank { "prism_video" }.take(60)
    }

    var audioOnly by remember(probeKey) { mutableStateOf(false) }
    var audioFormat by remember(probeKey) { mutableStateOf("mp3") }
    var container by remember(probeKey) { mutableStateOf("mp4") }
    var selectedIdx by remember(probeKey, audioOnly) { mutableIntStateOf(0) }
    var embedSubs by remember(probeKey) { mutableStateOf(subtitles.isNotEmpty()) }
    var writeSubs by remember(probeKey) { mutableStateOf(false) }
    var embedThumb by remember(probeKey) { mutableStateOf(true) }
    var writeThumb by remember(probeKey) { mutableStateOf(false) }
    var embedChapters by remember(probeKey) { mutableStateOf(true) }
    var sponsorBlock by remember(probeKey) { mutableStateOf(false) }
    var sectionStart by remember(probeKey) { mutableStateOf("") }
    var sectionEnd by remember(probeKey) { mutableStateOf("") }
    var downloadingSub by remember(probeKey) { mutableStateOf(false) }
    var showAllSubsDialog by remember(probeKey) { mutableStateOf(false) }
    var subSearchQuery by remember(probeKey) { mutableStateOf("") }
    var selectedSubIdx by remember(probeKey) {
        val defaultIdx = subtitles.indexOfFirst { !it.optBoolean("auto", false) && it.optStr("lang").startsWith("en") }
            .takeIf { it >= 0 }
            ?: subtitles.indexOfFirst { !it.optBoolean("auto", false) }.takeIf { it >= 0 }
            ?: subtitles.indexOfFirst { it.optStr("lang").equals("en", ignoreCase = true) }.takeIf { it >= 0 }
            ?: 0
        mutableIntStateOf(defaultIdx)
    }

    val selectedSubTrack = subtitles.getOrNull(selectedSubIdx)
    val selectedSubFile = remember(selectedSubTrack) {
        selectedSubTrack?.let { pickSubtitleDownload(it) }
    }

    Column {
        if (thumbUrl != null) {
            RemoteThumbnail(
                url = thumbUrl,
                badge = dur.takeIf { it.isNotBlank() },
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(16f / 9f)
                    .clip(RoundedCornerShape(14.dp))
                    .clickable {
                        vm.openStreamPreview(
                            url = thumbUrl,
                            title = "${fileStem}_thumbnail",
                            mimeHint = "image/jpeg",
                        )
                    },
            )
            Spacer(Modifier.height(10.dp))
        }
        if (showHeader) {
            Text(
                title,
                color = p.textPrimary,
                fontWeight = FontWeight.Bold,
                fontSize = 15.sp,
            )
            Text(
                listOf(site, dur).filter { it.isNotBlank() }.joinToString(" • "),
                color = p.textSecondary,
                fontSize = 12.sp,
            )
            Spacer(Modifier.height(8.dp))
        }

        if (thumbUrl != null || selectedSubFile != null) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (thumbUrl != null) {
                    val thumbExt = guessThumbExt(thumbUrl)
                    OutlinedButton(
                        onClick = {
                            vm.addUrl(
                                url = thumbUrl,
                                fileName = "${fileStem}_thumbnail.$thumbExt",
                            )
                        },
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                    ) {
                        Icon(Icons.Outlined.Image, null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(5.dp))
                        Text("Download Thumbnail", fontSize = 12.sp, maxLines = 1, softWrap = false)
                    }
                }
                if (selectedSubTrack != null && (selectedSubFile != null || pageUrl.isNotBlank())) {
                    val subLang = selectedSubTrack.optStr("lang", "sub")
                    OutlinedButton(
                        enabled = !downloadingSub,
                        onClick = {
                            downloadingSub = true
                            vm.downloadSubtitleTrack(
                                track = selectedSubTrack,
                                fileStem = fileStem,
                                pageUrl = pageUrl,
                            ) {
                                downloadingSub = false
                            }
                        },
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                    ) {
                        Icon(Icons.Outlined.Subtitles, null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(5.dp))
                        Text(
                            if (downloadingSub) "Saving Sub…" else "Download Sub ($subLang)",
                            fontSize = 12.sp,
                            maxLines = 1,
                            softWrap = false,
                        )
                    }
                }
            }
            Spacer(Modifier.height(8.dp))
        }

        Row(
            modifier = Modifier.horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            BentoPillChip(label = "Video", selected = !audioOnly, onClick = { audioOnly = false })
            BentoPillChip(label = "Audio Only", selected = audioOnly, onClick = { audioOnly = true })
        }
        Spacer(Modifier.height(8.dp))

        if (audioOnly) {
            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                listOf("mp3", "m4a", "opus", "flac").forEach { fmt ->
                    BentoPillChip(label = fmt.uppercase(), selected = audioFormat == fmt, onClick = { audioFormat = fmt })
                }
            }
        } else {
            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                listOf("mp4", "mkv", "webm").forEach { c ->
                    BentoPillChip(label = c.uppercase(), selected = container == c, onClick = { container = c })
                }
            }
        }

        Spacer(Modifier.height(10.dp))
        val filteredChoices = choices.filter {
            val ck = it.optString("kind")
            if (audioOnly) ck == "audio" else ck != "audio"
        }.ifEmpty { choices }

        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            filteredChoices.forEachIndexed { idx, ch ->
                val label = ch.optStr("label", "Option ${idx + 1}")
                val subLabel = ch.optStr("subLabel", "")
                val sizeEst = if (!ch.isNull("estSize")) Format.bytes(ch.optLong("estSize")) else ""
                val isSel = selectedIdx == idx
                Surface(
                    color = if (isSel) p.bentoSky else p.sunken,
                    shape = RoundedCornerShape(16.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(16.dp))
                        .clickable { selectedIdx = idx },
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 11.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(label, color = p.textPrimary, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                            if (subLabel.isNotBlank() || sizeEst.isNotBlank()) {
                                Text(
                                    listOf(subLabel, sizeEst).filter { it.isNotBlank() }.joinToString(" • "),
                                    color = p.textSecondary,
                                    fontSize = 11.sp,
                                )
                            }
                        }
                        if (isSel) {
                            BentoIconCircle(
                                icon = Icons.Outlined.Check,
                                containerColor = p.inkPill,
                                tint = p.onInkPill,
                                size = 26.dp,
                                iconSize = 15.dp,
                            )
                        }
                    }
                }
            }
        }

        if (subtitles.isNotEmpty()) {
            Spacer(Modifier.height(10.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("Subtitles (${subtitles.size} tracks)", color = p.textSecondary, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                if (subtitles.size > 15) {
                    Text(
                        "Search all",
                        color = p.accent,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .clickable { showAllSubsDialog = true }
                            .padding(horizontal = 6.dp, vertical = 2.dp),
                    )
                }
            }
            Spacer(Modifier.height(6.dp))
            val indexedVisibleSubs = remember(subtitles, selectedSubIdx) {
                val base = subtitles.mapIndexed { idx, tr -> idx to tr }.take(30).toMutableList()
                if (selectedSubIdx in subtitles.indices && base.none { it.first == selectedSubIdx }) {
                    base.add(0, selectedSubIdx to subtitles[selectedSubIdx])
                }
                base
            }
            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                indexedVisibleSubs.forEach { (sIdx, tr) ->
                    val lang = tr.optStr("lang", "?")
                    val name = tr.optNullableStr("name")
                    val auto = tr.optBoolean("auto", false)
                    val chipLabel = buildString {
                        append(name ?: lang)
                        if (name != null && !name.equals(lang, ignoreCase = true)) append(" ($lang)")
                        if (auto) append(" • auto")
                    }
                    BentoPillChip(
                        label = chipLabel,
                        selected = selectedSubIdx == sIdx,
                        onClick = { selectedSubIdx = sIdx },
                    )
                }
                if (subtitles.size > 30) {
                    BentoPillChip(
                        label = "More (${subtitles.size - 30}+)…",
                        selected = false,
                        onClick = { showAllSubsDialog = true },
                    )
                }
            }
        }

        Spacer(Modifier.height(10.dp))
        Row(
            modifier = Modifier.horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (!audioOnly && subtitles.isNotEmpty()) {
                BentoPillChip(label = "Embed Subs", selected = embedSubs, onClick = { embedSubs = !embedSubs })
                BentoPillChip(label = "Save Sub File", selected = writeSubs, onClick = { writeSubs = !writeSubs })
            }
            BentoPillChip(label = "Embed Thumb", selected = embedThumb, onClick = { embedThumb = !embedThumb })
            BentoPillChip(label = "Save Thumb File", selected = writeThumb, onClick = { writeThumb = !writeThumb })
            BentoPillChip(label = "Chapters", selected = embedChapters, onClick = { embedChapters = !embedChapters })
            BentoPillChip(label = "SponsorBlock", selected = sponsorBlock, onClick = { sponsorBlock = !sponsorBlock })
        }

        Spacer(Modifier.height(10.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            OutlinedTextField(
                value = sectionStart,
                onValueChange = { sectionStart = it },
                label = { Text("Start (mm:ss)", maxLines = 1) },
                singleLine = true,
                shape = RoundedCornerShape(16.dp),
                colors = bentoFieldColors(),
                modifier = Modifier.weight(1f),
            )
            OutlinedTextField(
                value = sectionEnd,
                onValueChange = { sectionEnd = it },
                label = { Text("End (optional)", maxLines = 1) },
                singleLine = true,
                shape = RoundedCornerShape(16.dp),
                colors = bentoFieldColors(),
                modifier = Modifier.weight(1f),
            )
        }

        Spacer(Modifier.height(14.dp))
        val chosen = filteredChoices.getOrNull(selectedIdx)
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            FilledTonalButton(
                onClick = {
                    if (chosen != null) {
                        vm.openVideoChoicePreview(
                            probe = probe,
                            choice = chosen,
                            fallbackTitle = title,
                            preferredSubLang = selectedSubTrack?.optNullableStr("lang"),
                        )
                    }
                },
                enabled = chosen != null,
                shape = RoundedCornerShape(999.dp),
                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 12.dp),
            ) {
                Icon(Icons.Outlined.PlayArrow, null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(4.dp))
                Text("Preview", fontWeight = FontWeight.SemiBold, fontSize = 13.sp, maxLines = 1, softWrap = false)
            }
            Button(
                onClick = {
                    if (chosen == null) return@Button
                    val opts = JSONObject()
                        .put("container", container)
                        .put("embedSubtitles", embedSubs && !audioOnly && subtitles.isNotEmpty())
                        .put("writeSubtitles", writeSubs && !audioOnly && subtitles.isNotEmpty())
                        .put("embedThumbnail", embedThumb)
                        .put("writeThumbnail", writeThumb)
                        .put("embedChapters", embedChapters)
                    if (selectedSubTrack != null) {
                        opts.put("subLangs", org.json.JSONArray(listOf(selectedSubTrack.optStr("lang", "en"))))
                        opts.put("autoSubtitles", selectedSubTrack.optBoolean("auto", false))
                    }
                    if (audioOnly) {
                        opts.put("audioFormat", audioFormat)
                    }
                    if (sponsorBlock) {
                        opts.put("sponsorblock", JSONObject().put("mode", "remove"))
                    }
                    val startSec = parseTimeSec(sectionStart)
                    val endSec = parseTimeSec(sectionEnd)
                    if (startSec != null && endSec != null && endSec > startSec) {
                        opts.put("section", JSONObject().put("start", startSec).put("end", endSec))
                    }
                    val decision = JSONObject()
                        .put("captureId", "")
                        .put("pageUrl", pageUrl)
                        .put("choice", chosen)
                        .put("options", opts)
                        .put("title", title)
                        .put("thumbnail", thumbUrl)
                        .put("duration", if (!probe.isNull("duration")) probe.optDouble("duration") else null)
                    vm.confirmVideo(decision)
                },
                enabled = chosen != null,
                shape = RoundedCornerShape(999.dp),
                colors = ButtonDefaults.buttonColors(containerColor = p.inkPill, contentColor = p.onInkPill),
                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 12.dp),
                modifier = Modifier.weight(1f),
            ) {
                Icon(Icons.Outlined.Download, null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(5.dp))
                Text(
                    if (audioOnly) "Download Audio" else "Download Video",
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 13.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }

    if (showAllSubsDialog) {
        Dialog(onDismissRequest = { showAllSubsDialog = false }) {
            Surface(
                color = p.canvas,
                shape = RoundedCornerShape(24.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 520.dp),
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            "Subtitle Languages (${subtitles.size})",
                            color = p.textPrimary,
                            fontWeight = FontWeight.Bold,
                            fontSize = 16.sp,
                            modifier = Modifier.weight(1f),
                        )
                        BentoIconCircle(
                            icon = Icons.Outlined.Close,
                            size = 32.dp,
                            iconSize = 16.dp,
                            onClick = { showAllSubsDialog = false },
                        )
                    }
                    OutlinedTextField(
                        value = subSearchQuery,
                        onValueChange = { subSearchQuery = it },
                        placeholder = { Text("Search language (English, hi, es)…", fontSize = 12.sp) },
                        singleLine = true,
                        shape = RoundedCornerShape(14.dp),
                        colors = bentoFieldColors(),
                        modifier = Modifier.fillMaxWidth(),
                    )
                    val q = subSearchQuery.trim().lowercase()
                    val filtered = subtitles.withIndex().filter { (_, tr) ->
                        q.isEmpty() ||
                            tr.optStr("lang").lowercase().contains(q) ||
                            tr.optStr("name").lowercase().contains(q)
                    }
                    LazyColumn(
                        modifier = Modifier.heightIn(max = 360.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        items(filtered) { indexed ->
                            val idx = indexed.index
                            val tr = indexed.value
                            val lang = tr.optStr("lang", "?")
                            val name = tr.optNullableStr("name")
                            val auto = tr.optBoolean("auto", false)
                            val label = buildString {
                                append(name ?: lang)
                                if (name != null && !name.equals(lang, ignoreCase = true)) append(" ($lang)")
                                if (auto) append(" • auto")
                            }
                            val isSel = selectedSubIdx == idx
                            Surface(
                                color = if (isSel) p.bentoSky else p.sunken,
                                shape = RoundedCornerShape(14.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(14.dp))
                                    .clickable {
                                        selectedSubIdx = idx
                                        showAllSubsDialog = false
                                    },
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Text(label, color = p.textPrimary, fontSize = 13.sp, modifier = Modifier.weight(1f))
                                    if (isSel) {
                                        BentoIconCircle(
                                            icon = Icons.Outlined.Check,
                                            containerColor = p.inkPill,
                                            tint = p.onInkPill,
                                            size = 24.dp,
                                            iconSize = 14.dp,
                                        )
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

private fun guessThumbExt(url: String): String {
    val clean = url.substringBefore('?').lowercase()
    return when {
        clean.endsWith(".png") -> "png"
        clean.endsWith(".webp") -> "webp"
        else -> "jpg"
    }
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
private fun BrowserSnifferTab(vm: PrismViewModel, navigateUrl: String? = null) {
    val p = LocalPrismPalette.current
    var address by remember { mutableStateOf(navigateUrl ?: "https://") }
    var currentUrl by remember { mutableStateOf(navigateUrl ?: "https://duckduckgo.com") }
    var pageTitle by remember { mutableStateOf<String?>(null) }
    var webViewRef by remember { mutableStateOf<WebView?>(null) }
    val sniffed = remember { mutableStateListOf<SniffedMedia>() }
    var showSniffedSheet by remember { mutableStateOf(false) }

    LaunchedEffect(navigateUrl, webViewRef) {
        val target = navigateUrl?.trim()
        if (!target.isNullOrBlank()) {
            address = target
            currentUrl = target
            webViewRef?.loadUrl(target)
            vm.consumeBrowserNavigateUrl()
        }
    }

    Column(modifier = Modifier.fillMaxSize()) {
        Surface(color = p.raised) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 8.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(onClick = { webViewRef?.goBack() }) {
                    Icon(Icons.AutoMirrored.Outlined.ArrowBack, "Back")
                }
                OutlinedTextField(
                    value = address,
                    onValueChange = { address = it },
                    singleLine = true,
                    placeholder = { Text("Enter URL…", fontSize = 12.sp) },
                    modifier = Modifier.weight(1f),
                )
                IconButton(onClick = {
                    val u = address.trim().let {
                        if (it.startsWith("http://") || it.startsWith("https://")) it else "https://$it"
                    }
                    currentUrl = u
                    webViewRef?.loadUrl(u)
                }) {
                    Icon(Icons.AutoMirrored.Outlined.ArrowForward, "Go")
                }
                IconButton(onClick = {
                    val u = webViewRef?.url ?: currentUrl
                    if (u.isNotBlank()) {
                        vm.selectTab(1)
                        vm.addUrl(u)
                    }
                }) {
                    Icon(Icons.Outlined.Download, "Grab page")
                }
            }
        }

        Box(modifier = Modifier.weight(1f)) {
            AndroidView(
                modifier = Modifier.fillMaxSize(),
                factory = { ctx ->
                    WebView(ctx).apply {
                        settings.javaScriptEnabled = true
                        settings.domStorageEnabled = true
                        settings.mediaPlaybackRequiresUserGesture = true
                        webChromeClient = object : WebChromeClient() {
                            override fun onReceivedTitle(view: WebView?, title: String?) {
                                pageTitle = title
                            }
                        }
                        webViewClient = object : WebViewClient() {
                            override fun onPageFinished(view: WebView?, url: String?) {
                                if (url != null) address = url
                            }

                            override fun shouldInterceptRequest(
                                view: WebView?,
                                request: WebResourceRequest?,
                            ): WebResourceResponse? {
                                val u = request?.url?.toString() ?: return null
                                val lower = u.lowercase().substringBefore('?')
                                val kind = when {
                                    lower.endsWith(".m3u8") -> "hls"
                                    lower.endsWith(".mpd") -> "dash"
                                    lower.endsWith(".mp4") || lower.endsWith(".webm") || lower.endsWith(".mkv") -> "direct"
                                    else -> null
                                }
                                if (kind != null && sniffed.none { it.url == u }) {
                                    val label = u.substringAfterLast('/').substringBefore('?').ifBlank { kind.uppercase() }
                                    sniffed.add(0, SniffedMedia(u, kind, label))
                                }
                                return super.shouldInterceptRequest(view, request)
                            }
                        }
                        setDownloadListener { url, userAgent, _, _, _ ->
                            val cookies = CookieManager.getInstance().getCookie(url)
                            vm.addUrl(
                                url = url,
                                referer = currentUrl,
                                cookies = cookies,
                                userAgent = userAgent,
                            )
                        }
                        loadUrl(currentUrl)
                        webViewRef = this
                    }
                },
            )

            if (sniffed.isNotEmpty()) {
                ExtendedFloatingActionButton(
                    onClick = { showSniffedSheet = true },
                    icon = { Icon(Icons.Outlined.VideoFile, null) },
                    text = { Text("Sniffed (${sniffed.size})") },
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .padding(16.dp),
                )
            }
        }
    }

    if (showSniffedSheet) {
        AlertDialog(
            onDismissRequest = { showSniffedSheet = false },
            title = { Text("Detected Media Streams") },
            text = {
                LazyColumn(modifier = Modifier.heightIn(max = 320.dp)) {
                    items(sniffed) { m ->
                        ListItem(
                            headlineContent = {
                                Text(m.label, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            },
                            supportingContent = {
                                Text("${m.kind.uppercase()} • ${m.url}", maxLines = 1, overflow = TextOverflow.Ellipsis)
                            },
                            trailingContent = {
                                Row {
                                    IconButton(onClick = {
                                        showSniffedSheet = false
                                        vm.openStreamPreview(
                                            url = m.url,
                                            title = m.label,
                                            referer = webViewRef?.url,
                                        )
                                    }) {
                                        Icon(Icons.Outlined.PlayArrow, "Play")
                                    }
                                    IconButton(onClick = {
                                        val stream = JSONObject()
                                            .put("url", m.url)
                                            .put("kind", m.kind)
                                            .put("label", m.label)
                                        vm.addStream(stream, webViewRef?.url, pageTitle)
                                        showSniffedSheet = false
                                    }) {
                                        Icon(Icons.Outlined.Download, "Download")
                                    }
                                }
                            },
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { sniffed.clear(); showSniffedSheet = false }) {
                    Text("Clear")
                }
            },
            dismissButton = {
                TextButton(onClick = { showSniffedSheet = false }) {
                    Text("Close")
                }
            },
        )
    }
}

private fun parseTimeSec(raw: String): Double? {
    val s = raw.trim()
    if (s.isEmpty()) return null
    val parts = s.split(":")
    return when (parts.size) {
        1 -> s.toDoubleOrNull()
        2 -> {
            val m = parts[0].toDoubleOrNull() ?: return null
            val sec = parts[1].toDoubleOrNull() ?: return null
            m * 60 + sec
        }
        3 -> {
            val h = parts[0].toDoubleOrNull() ?: return null
            val m = parts[1].toDoubleOrNull() ?: return null
            val sec = parts[2].toDoubleOrNull() ?: return null
            h * 3600 + m * 60 + sec
        }
        else -> null
    }
}

private val thumbCache = object : LruCache<String, Bitmap>(24) {}

@Composable
private fun RemoteThumbnail(
    url: String,
    badge: String?,
    modifier: Modifier = Modifier,
) {
    val p = LocalPrismPalette.current
    var bitmap by remember(url) { mutableStateOf<Bitmap?>(thumbCache.get(url)) }
    var failed by remember(url) { mutableStateOf(false) }

    LaunchedEffect(url) {
        if (bitmap != null) return@LaunchedEffect
        failed = false
        val loaded = withContext(Dispatchers.IO) { fetchThumbnailBitmap(url) }
        if (loaded != null) {
            thumbCache.put(url, loaded)
            bitmap = loaded
        } else {
            failed = true
        }
    }

    Box(
        modifier = modifier.background(p.sunken),
        contentAlignment = Alignment.Center,
    ) {
        val bmp = bitmap
        if (bmp != null) {
            Image(
                bitmap = bmp.asImageBitmap(),
                contentDescription = "Video thumbnail",
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        } else {
            Icon(
                imageVector = if (failed) Icons.Outlined.BrokenImage else Icons.Outlined.OndemandVideo,
                contentDescription = null,
                tint = p.textTertiary,
                modifier = Modifier.size(28.dp),
            )
        }
        if (!badge.isNullOrBlank()) {
            Surface(
                color = Color(0xCC000000),
                shape = RoundedCornerShape(4.dp),
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(6.dp),
            ) {
                Text(
                    badge,
                    color = Color.White,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                )
            }
        }
    }
}

private fun fetchThumbnailBitmap(rawUrl: String): Bitmap? = runCatching {
    val conn = (URL(rawUrl).openConnection() as HttpURLConnection).apply {
        connectTimeout = 8000
        readTimeout = 8000
        instanceFollowRedirects = true
        setRequestProperty("User-Agent", "Mozilla/5.0 (Android) Prism/1.4.2")
    }
    try {
        if (conn.responseCode !in 200..299) return@runCatching null
        val bytes = conn.inputStream.use { it.readBytes() }
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        var sample = 1
        while (bounds.outWidth / sample > 1280) {
            sample *= 2
        }
        val opts = BitmapFactory.Options().apply { inSampleSize = sample }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
    } finally {
        conn.disconnect()
    }
}.getOrNull()
