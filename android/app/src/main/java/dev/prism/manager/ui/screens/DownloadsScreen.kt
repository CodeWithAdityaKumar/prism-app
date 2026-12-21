package dev.prism.manager.ui.screens

import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.InsertDriveFile
import androidx.compose.material.icons.automirrored.outlined.OpenInNew
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.prism.manager.ui.Format
import dev.prism.manager.ui.PrismUiState
import dev.prism.manager.ui.PrismViewModel
import dev.prism.manager.ui.isActiveStatus
import dev.prism.manager.ui.optNullableStr
import dev.prism.manager.ui.optStr
import dev.prism.manager.ui.theme.LocalPrismPalette
import dev.prism.manager.ui.theme.PrismSpectrum
import org.json.JSONObject

@Composable
fun DownloadsScreen(
    ui: PrismUiState,
    vm: PrismViewModel,
    onOpenAddUrl: () -> Unit,
    onOpenBatch: () -> Unit,
    onOpenTorrent: () -> Unit,
    onOpenHuggingFace: () -> Unit,
    onPickTorrentFile: () -> Unit,
    onAskArchivePassword: (String) -> Unit,
) {
    val p = LocalPrismPalette.current
    var showAddMenu by remember { mutableStateOf(false) }

    val filtered = remember(ui.items, ui.filterMode, ui.searchQuery, ui.progress) {
        val q = ui.searchQuery.trim().lowercase()
        ui.items.filter { item ->
            val trashed = item.optBoolean("trashed", false)
            val status = ui.progress[item.optString("id")]?.optString("status")
                ?.takeIf { it.isNotBlank() } ?: item.optString("status", "idle")
            val matchFilter = when {
                ui.filterMode == "trash" -> trashed
                trashed -> false
                ui.filterMode == "all" -> true
                ui.filterMode == "active" -> isActiveStatus(status)
                ui.filterMode == "paused" -> status == "paused" || status == "failed" || status == "idle"
                ui.filterMode == "completed" -> status == "completed"
                ui.filterMode.startsWith("cat:") -> item.optString("category") == ui.filterMode.removePrefix("cat:")
                ui.filterMode.startsWith("q:") -> item.optString("queueId") == ui.filterMode.removePrefix("q:")
                else -> true
            }
            val matchSearch = q.isEmpty() ||
                item.optString("fileName").lowercase().contains(q) ||
                item.optString("url").lowercase().contains(q)
            matchFilter && matchSearch
        }
    }

    val limiterOn = ui.settings.optJSONObject("downloads")?.optBoolean("speedLimiterEnabled") == true
    val totalSpeed = ui.progress.values.sumOf { it.optLong("speed", 0L) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(p.canvas)
    ) {
        // Header Bar
        Surface(color = p.base, tonalElevation = 1.dp) {
            Column(modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(
                        modifier = Modifier
                            .size(10.dp)
                            .clip(CircleShape)
                            .background(PrismSpectrum.Gradient)
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        "Prism",
                        color = p.textPrimary,
                        fontSize = 20.sp,
                        fontWeight = FontWeight.Bold,
                    )
                    if (totalSpeed > 0) {
                        Spacer(Modifier.width(8.dp))
                        Surface(
                            color = p.accent.copy(alpha = 0.16f),
                            shape = RoundedCornerShape(999.dp),
                        ) {
                            Text(
                                Format.speed(totalSpeed),
                                color = p.accent,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                            )
                        }
                    }
                    Spacer(Modifier.weight(1f))
                    IconButton(onClick = { vm.toggleSpeedLimiter() }) {
                        Icon(
                            Icons.Outlined.Speed,
                            contentDescription = "Speed limiter",
                            tint = if (limiterOn) p.warning else p.textSecondary,
                        )
                    }
                    IconButton(onClick = { vm.resumeAll() }) {
                        Icon(Icons.Outlined.PlayArrow, contentDescription = "Resume all", tint = p.textSecondary)
                    }
                    IconButton(onClick = { vm.pauseAll() }) {
                        Icon(Icons.Outlined.Pause, contentDescription = "Pause all", tint = p.textSecondary)
                    }
                    Box {
                        FilledTonalButton(
                            onClick = { showAddMenu = true },
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                        ) {
                            Icon(Icons.Outlined.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Add", fontSize = 13.sp)
                        }
                        DropdownMenu(expanded = showAddMenu, onDismissRequest = { showAddMenu = false }) {
                            DropdownMenuItem(
                                text = { Text("Add URL / Magnet") },
                                leadingIcon = { Icon(Icons.Outlined.Link, null) },
                                onClick = { showAddMenu = false; onOpenAddUrl() },
                            )
                            DropdownMenuItem(
                                text = { Text("Batch Links / Pattern") },
                                leadingIcon = { Icon(Icons.Outlined.DynamicFeed, null) },
                                onClick = { showAddMenu = false; onOpenBatch() },
                            )
                            DropdownMenuItem(
                                text = { Text("Add Torrent (Magnet / URL)") },
                                leadingIcon = { Icon(Icons.Outlined.Hub, null) },
                                onClick = { showAddMenu = false; onOpenTorrent() },
                            )
                            DropdownMenuItem(
                                text = { Text("Open .torrent File") },
                                leadingIcon = { Icon(Icons.Outlined.FileOpen, null) },
                                onClick = { showAddMenu = false; onPickTorrentFile() },
                            )
                            DropdownMenuItem(
                                text = { Text("Hugging Face AI Model") },
                                leadingIcon = { Icon(Icons.Outlined.Psychology, null) },
                                onClick = { showAddMenu = false; onOpenHuggingFace() },
                            )
                        }
                    }
                }

                Spacer(Modifier.height(8.dp))

                OutlinedTextField(
                    value = ui.searchQuery,
                    onValueChange = vm::setSearch,
                    placeholder = { Text("Search downloads…", fontSize = 13.sp) },
                    leadingIcon = { Icon(Icons.Outlined.Search, null, modifier = Modifier.size(18.dp)) },
                    trailingIcon = {
                        if (ui.searchQuery.isNotEmpty()) {
                            IconButton(onClick = { vm.setSearch("") }) {
                                Icon(Icons.Outlined.Close, null, modifier = Modifier.size(16.dp))
                            }
                        }
                    },
                    singleLine = true,
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.fillMaxWidth(),
                )

                Spacer(Modifier.height(8.dp))

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    val baseChips = listOf(
                        "all" to "All",
                        "active" to "Active",
                        "paused" to "Paused",
                        "completed" to "Done",
                        "trash" to "Trash",
                    )
                    baseChips.forEach { (key, label) ->
                        FilterChip(
                            selected = ui.filterMode == key,
                            onClick = { vm.setFilter(key) },
                            label = { Text(label, fontSize = 12.sp) },
                        )
                    }
                    ui.categories.forEach { cat ->
                        val cid = "cat:${cat.optString("id")}"
                        FilterChip(
                            selected = ui.filterMode == cid,
                            onClick = { vm.setFilter(cid) },
                            label = { Text(cat.optString("name"), fontSize = 12.sp) },
                        )
                    }
                }

                if (ui.filterMode == "trash" && filtered.isNotEmpty()) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
                        horizontalArrangement = Arrangement.End,
                    ) {
                        TextButton(onClick = { vm.emptyTrash() }) {
                            Text("Empty Trash", color = p.danger)
                        }
                    }
                } else if (ui.filterMode == "completed" && filtered.isNotEmpty()) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
                        horizontalArrangement = Arrangement.End,
                    ) {
                        TextButton(onClick = { vm.removeCompleted() }) {
                            Text("Clear Completed List")
                        }
                    }
                }
            }
        }

        if (filtered.isEmpty()) {
            Box(
                modifier = Modifier.fillMaxSize().padding(24.dp),
                contentAlignment = Alignment.Center,
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Icon(
                        Icons.Outlined.Download,
                        contentDescription = null,
                        tint = p.textTertiary,
                        modifier = Modifier.size(48.dp),
                    )
                    Spacer(Modifier.height(10.dp))
                    Text("No downloads here", color = p.textPrimary, fontWeight = FontWeight.SemiBold)
                    Spacer(Modifier.height(4.dp))
                    Text(
                        "Tap Add to paste a URL, magnet link, batch pattern, or Hugging Face model.",
                        color = p.textSecondary,
                        fontSize = 13.sp,
                    )
                }
            }
        } else {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(12.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                items(filtered, key = { it.optString("id") }) { item ->
                    val id = item.optString("id")
                    DownloadCard(
                        item = item,
                        progress = ui.progress[id],
                        onStart = { vm.startItem(id) },
                        onPause = { vm.pauseItem(id) },
                        onDetails = { vm.openDetails(id) },
                        onOpen = {
                            val path = "${item.optString("saveDir")}/${item.optString("fileName")}"
                            vm.openLocalPath(path)
                        },
                        onShare = {
                            val path = "${item.optString("saveDir")}/${item.optString("fileName")}"
                            vm.shareLocalPath(path)
                        },
                        onExtract = {
                            vm.extractArchive(id) { onAskArchivePassword(id) }
                        },
                        onRedownload = { vm.redownload(id) },
                        onRestore = { vm.restoreItem(id) },
                        onDelete = { deleteFiles, permanent ->
                            vm.deleteItem(id, deleteFiles, permanent)
                        },
                    )
                }
            }
        }
    }
}

@Composable
private fun DownloadCard(
    item: JSONObject,
    progress: JSONObject?,
    onStart: () -> Unit,
    onPause: () -> Unit,
    onDetails: () -> Unit,
    onOpen: () -> Unit,
    onShare: () -> Unit,
    onExtract: () -> Unit,
    onRedownload: () -> Unit,
    onRestore: () -> Unit,
    onDelete: (deleteFiles: Boolean, permanent: Boolean) -> Unit,
) {
    val p = LocalPrismPalette.current
    var menuOpen by remember { mutableStateOf(false) }

    val status = progress?.optNullableStr("status") ?: item.optStr("status", "idle")
    val downloaded = progress?.optLong("downloaded") ?: item.optLong("downloaded", 0L)
    val size = when {
        progress != null && !progress.isNull("size") -> progress.optLong("size")
        !item.isNull("size") -> item.optLong("size")
        else -> null
    }
    val speed = progress?.optLong("speed", 0L) ?: 0L
    val eta = if (progress != null && !progress.isNull("etaSecs")) progress.optLong("etaSecs") else null
    val conns = progress?.optInt("connections", 0) ?: 0
    val detail = progress?.optNullableStr("detail")
    val fraction = when {
        status == "completed" -> 1f
        progress != null && !progress.isNull("fraction") -> progress.optDouble("fraction", 0.0).toFloat()
        size != null && size > 0 -> (downloaded.toDouble() / size.toDouble()).toFloat().coerceIn(0f, 1f)
        else -> 0f
    }

    val name = item.optNullableStr("fileName") ?: item.optStr("url")
    val kind = item.optStr("kind", "http")
    val trashed = item.optBoolean("trashed", false)
    val errorText = item.optNullableStr("error")

    val statusColor = when (status) {
        "completed" -> p.success
        "failed" -> p.danger
        "paused", "idle" -> p.warning
        "downloading", "connecting", "retrying", "processing" -> p.accent
        else -> p.textSecondary
    }

    val lowerName = name.lowercase()
    val isArchive = lowerName.endsWith(".zip") || lowerName.endsWith(".7z") ||
        lowerName.endsWith(".rar") || lowerName.endsWith(".tar.gz") ||
        lowerName.endsWith(".tgz") || lowerName.endsWith(".tar.xz") ||
        lowerName.endsWith(".tar.zst")

    Surface(
        color = p.raised,
        shape = RoundedCornerShape(14.dp),
        tonalElevation = 1.dp,
        modifier = Modifier
            .fillMaxWidth()
            .animateContentSize()
            .clickable { onDetails() },
    ) {
        Column(modifier = Modifier.padding(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Surface(
                    color = statusColor.copy(alpha = 0.14f),
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.size(38.dp),
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = when (kind) {
                                "torrent" -> Icons.Outlined.Hub
                                "video", "hls", "dash" -> Icons.Outlined.Movie
                                "received" -> Icons.Outlined.NearMe
                                else -> Icons.AutoMirrored.Outlined.InsertDriveFile
                            },
                            contentDescription = null,
                            tint = statusColor,
                            modifier = Modifier.size(20.dp),
                        )
                    }
                }
                Spacer(Modifier.width(10.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        name,
                        color = p.textPrimary,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Spacer(Modifier.height(2.dp))
                    val sizeLine = buildString {
                        if (size != null && size > 0) {
                            append("${Format.bytes(downloaded)} / ${Format.bytes(size)}")
                        } else if (downloaded > 0) {
                            append(Format.bytes(downloaded))
                        }
                        if (speed > 0) {
                            if (isNotEmpty()) append(" • ")
                            append(Format.speed(speed))
                        }
                        val etaStr = Format.eta(eta)
                        if (etaStr.isNotEmpty()) {
                            append(" • $etaStr")
                        }
                        if (conns > 0) {
                            append(" • ${conns}c")
                        }
                    }
                    Text(
                        detail ?: errorText ?: sizeLine.ifBlank { status.replaceFirstChar { it.uppercase() } },
                        color = if (status == "failed") p.danger else p.textSecondary,
                        fontSize = 12.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }

                if (trashed) {
                    IconButton(onClick = onRestore) {
                        Icon(Icons.Outlined.RestoreFromTrash, "Restore", tint = p.success)
                    }
                } else if (isActiveStatus(status)) {
                    IconButton(onClick = onPause) {
                        Icon(Icons.Outlined.Pause, "Pause", tint = p.warning)
                    }
                } else if (status == "completed") {
                    IconButton(onClick = onOpen) {
                        Icon(Icons.AutoMirrored.Outlined.OpenInNew, "Open", tint = p.success)
                    }
                } else {
                    IconButton(onClick = onStart) {
                        Icon(Icons.Outlined.PlayArrow, "Start", tint = p.accent)
                    }
                }

                Box {
                    IconButton(onClick = { menuOpen = true }) {
                        Icon(Icons.Outlined.MoreVert, "More", tint = p.textSecondary)
                    }
                    DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                        DropdownMenuItem(
                            text = { Text("Details & Connections") },
                            leadingIcon = { Icon(Icons.Outlined.Insights, null) },
                            onClick = { menuOpen = false; onDetails() },
                        )
                        if (status == "completed") {
                            DropdownMenuItem(
                                text = { Text("Open file") },
                                leadingIcon = { Icon(Icons.AutoMirrored.Outlined.OpenInNew, null) },
                                onClick = { menuOpen = false; onOpen() },
                            )
                            DropdownMenuItem(
                                text = { Text("Share") },
                                leadingIcon = { Icon(Icons.Outlined.Share, null) },
                                onClick = { menuOpen = false; onShare() },
                            )
                            if (isArchive) {
                                DropdownMenuItem(
                                    text = { Text("Extract Archive") },
                                    leadingIcon = { Icon(Icons.Outlined.FolderZip, null) },
                                    onClick = { menuOpen = false; onExtract() },
                                )
                            }
                        }
                        DropdownMenuItem(
                            text = { Text("Restart Download") },
                            leadingIcon = { Icon(Icons.Outlined.Refresh, null) },
                            onClick = { menuOpen = false; onRedownload() },
                        )
                        if (trashed) {
                            DropdownMenuItem(
                                text = { Text("Restore") },
                                leadingIcon = { Icon(Icons.Outlined.Restore, null) },
                                onClick = { menuOpen = false; onRestore() },
                            )
                            DropdownMenuItem(
                                text = { Text("Delete Forever + Files", color = p.danger) },
                                leadingIcon = { Icon(Icons.Outlined.DeleteForever, null, tint = p.danger) },
                                onClick = { menuOpen = false; onDelete(true, true) },
                            )
                        } else {
                            DropdownMenuItem(
                                text = { Text("Remove from List") },
                                leadingIcon = { Icon(Icons.Outlined.DeleteOutline, null) },
                                onClick = { menuOpen = false; onDelete(false, false) },
                            )
                            DropdownMenuItem(
                                text = { Text("Delete with Files", color = p.danger) },
                                leadingIcon = { Icon(Icons.Outlined.DeleteForever, null, tint = p.danger) },
                                onClick = { menuOpen = false; onDelete(true, true) },
                            )
                        }
                    }
                }
            }

            if (status != "completed" || fraction > 0f) {
                Spacer(Modifier.height(8.dp))
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(5.dp)
                        .clip(RoundedCornerShape(999.dp))
                        .background(p.track)
                ) {
                    if (isActiveStatus(status) && (size == null || size <= 0) && fraction <= 0f) {
                        LinearProgressIndicator(
                            modifier = Modifier.fillMaxSize(),
                            color = statusColor,
                            trackColor = Color.Transparent,
                        )
                    } else {
                        Box(
                            modifier = Modifier
                                .fillMaxHeight()
                                .fillMaxWidth(fraction.coerceIn(0.02f, 1f))
                                .clip(RoundedCornerShape(999.dp))
                                .background(
                                    if (status == "completed") p.success else statusColor
                                )
                        )
                    }
                }
            }
        }
    }
}
