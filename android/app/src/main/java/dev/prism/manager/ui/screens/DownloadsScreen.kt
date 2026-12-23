package dev.prism.manager.ui.screens

import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Canvas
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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.prism.manager.ui.Format
import dev.prism.manager.ui.PrismUiState
import dev.prism.manager.ui.PrismViewModel
import dev.prism.manager.ui.components.BentoIconCircle
import dev.prism.manager.ui.components.BentoPillChip
import dev.prism.manager.ui.components.PrismCard
import dev.prism.manager.ui.components.PrismLogoMark
import dev.prism.manager.ui.components.bentoFieldColors
import dev.prism.manager.ui.isActiveStatus
import dev.prism.manager.ui.optNullableStr
import dev.prism.manager.ui.optStr
import dev.prism.manager.ui.theme.LocalPrismPalette
import org.json.JSONObject

@Composable
fun DownloadsScreen(
    ui: PrismUiState,
    vm: PrismViewModel,
    onOpenAddUrl: () -> Unit,
    onOpenMirrorExtractor: () -> Unit,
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
    val counts = remember(ui.items, ui.progress) {
        var all = 0
        var active = 0
        var paused = 0
        var done = 0
        var trash = 0
        ui.items.forEach { item ->
            val trashed = item.optBoolean("trashed", false)
            if (trashed) {
                trash++
            } else {
                all++
                val st = ui.progress[item.optString("id")]?.optString("status")
                    ?.takeIf { it.isNotBlank() } ?: item.optString("status", "idle")
                when {
                    isActiveStatus(st) -> active++
                    st == "completed" -> done++
                    else -> paused++
                }
            }
        }
        listOf(all, active, paused, done, trash)
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(p.canvas)
    ) {
        // Editorial Bento Header
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 12.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Surface(
                    color = p.raised,
                    shape = CircleShape,
                    modifier = Modifier.size(36.dp),
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        PrismLogoMark(size = 22.dp)
                    }
                }
                Spacer(Modifier.width(10.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = if (counts[1] > 0) "${counts[1]} downloading now" else "Prism Manager",
                        color = p.textSecondary,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                BentoIconCircle(
                    icon = Icons.Outlined.Speed,
                    containerColor = if (limiterOn) p.bentoButter else p.raised,
                    tint = if (limiterOn) p.warning else p.textPrimary,
                    size = 38.dp,
                    onClick = { vm.toggleSpeedLimiter() },
                )
                Spacer(Modifier.width(6.dp))
                BentoIconCircle(
                    icon = Icons.Outlined.PlayArrow,
                    containerColor = p.raised,
                    tint = p.textPrimary,
                    size = 38.dp,
                    onClick = { vm.resumeAll() },
                )
                Spacer(Modifier.width(6.dp))
                BentoIconCircle(
                    icon = Icons.Outlined.Pause,
                    containerColor = p.raised,
                    tint = p.textPrimary,
                    size = 38.dp,
                    onClick = { vm.pauseAll() },
                )
                Spacer(Modifier.width(8.dp))
                Box {
                    Button(
                        onClick = { showAddMenu = true },
                        shape = RoundedCornerShape(999.dp),
                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = p.inkPill,
                            contentColor = p.onInkPill,
                        ),
                    ) {
                        Icon(Icons.Outlined.Add, contentDescription = null, modifier = Modifier.size(17.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Add", fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                    }
                    DropdownMenu(expanded = showAddMenu, onDismissRequest = { showAddMenu = false }) {
                        DropdownMenuItem(
                            text = { Text("Add URL / Magnet") },
                            leadingIcon = { Icon(Icons.Outlined.Link, null) },
                            onClick = { showAddMenu = false; onOpenAddUrl() },
                        )
                        DropdownMenuItem(
                            text = { Text("Extract Cloud / Mirror Link") },
                            leadingIcon = { Icon(Icons.Outlined.CloudDownload, null, tint = p.accent) },
                            onClick = { showAddMenu = false; onOpenMirrorExtractor() },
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

            Spacer(Modifier.height(10.dp))

            Text(
                text = "Downloads",
                color = p.textPrimary,
                fontSize = 28.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = (-0.7).sp,
            )

            Spacer(Modifier.height(10.dp))

            OutlinedTextField(
                value = ui.searchQuery,
                onValueChange = vm::setSearch,
                placeholder = { Text("Search files or links…", fontSize = 13.sp, color = p.textTertiary) },
                leadingIcon = { Icon(Icons.Outlined.Search, null, modifier = Modifier.size(18.dp), tint = p.textTertiary) },
                trailingIcon = {
                    if (ui.searchQuery.isNotEmpty()) {
                        IconButton(onClick = { vm.setSearch("") }) {
                            Icon(Icons.Outlined.Close, null, modifier = Modifier.size(16.dp))
                        }
                    }
                },
                singleLine = true,
                shape = RoundedCornerShape(999.dp),
                colors = bentoFieldColors(),
                modifier = Modifier.fillMaxWidth(),
            )

            Spacer(Modifier.height(10.dp))

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                val baseChips = listOf(
                    Triple("all", "All", counts[0]),
                    Triple("active", "Active", counts[1]),
                    Triple("paused", "Paused", counts[2]),
                    Triple("completed", "Done", counts[3]),
                    Triple("trash", "Trash", counts[4]),
                )
                baseChips.forEach { (key, label, count) ->
                    val chipLabel = if (count > 0 || key == "all") "$label $count" else label
                    BentoPillChip(
                        label = chipLabel,
                        selected = ui.filterMode == key,
                        onClick = { vm.setFilter(key) },
                    )
                }
                ui.categories.forEach { cat ->
                    val cid = "cat:${cat.optString("id")}"
                    BentoPillChip(
                        label = cat.optString("name"),
                        selected = ui.filterMode == cid,
                        onClick = { vm.setFilter(cid) },
                    )
                }
            }

            if (ui.filterMode == "trash" && filtered.isNotEmpty()) {
                Row(modifier = Modifier.fillMaxWidth().padding(top = 4.dp), horizontalArrangement = Arrangement.End) {
                    TextButton(onClick = { vm.emptyTrash() }) { Text("Empty Trash", color = p.danger) }
                }
            } else if (ui.filterMode == "completed" && filtered.isNotEmpty()) {
                Row(modifier = Modifier.fillMaxWidth().padding(top = 4.dp), horizontalArrangement = Arrangement.End) {
                    TextButton(onClick = { vm.removeCompleted() }) { Text("Clear Completed") }
                }
            }
        }

        if (filtered.isEmpty() && counts[0] == 0) {
            // Bento Quick-Launch Empty View
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 6.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                item {
                    PrismCard(containerColor = p.bentoMint) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    "Ready to\ndownload",
                                    color = p.textPrimary,
                                    fontSize = 22.sp,
                                    fontWeight = FontWeight.Bold,
                                    lineHeight = 26.sp,
                                )
                                Spacer(Modifier.height(6.dp))
                                Text(
                                    "32-connection engine, HubDrive & HubCloud extractor, yt-dlp videos.",
                                    color = p.textSecondary,
                                    fontSize = 12.sp,
                                )
                            }
                            Spacer(Modifier.width(12.dp))
                            BentoIconCircle(
                                icon = Icons.Outlined.Bolt,
                                size = 54.dp,
                                iconSize = 26.dp,
                                tint = p.success,
                            )
                        }
                        Spacer(Modifier.height(14.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(
                                onClick = onOpenAddUrl,
                                shape = RoundedCornerShape(999.dp),
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = p.inkPill,
                                    contentColor = p.onInkPill,
                                ),
                            ) {
                                Text("Add URL", fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                            }
                            FilledTonalButton(
                                onClick = onOpenMirrorExtractor,
                                shape = RoundedCornerShape(999.dp),
                            ) {
                                Text("Cloud Links", fontSize = 12.sp)
                            }
                        }
                    }
                }
                item {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        PrismCard(
                            containerColor = p.bentoSky,
                            modifier = Modifier.weight(1f),
                            onClick = { vm.selectTab(1) },
                        ) {
                            BentoIconCircle(icon = Icons.Outlined.OndemandVideo, size = 38.dp)
                            Spacer(Modifier.height(12.dp))
                            Text("Video Hub", color = p.textPrimary, fontWeight = FontWeight.Bold, fontSize = 15.sp)
                            Text("YouTube & playlists", color = p.textSecondary, fontSize = 12.sp)
                        }
                        PrismCard(
                            containerColor = p.bentoButter,
                            modifier = Modifier.weight(1f),
                            onClick = onOpenTorrent,
                        ) {
                            BentoIconCircle(icon = Icons.Outlined.Hub, size = 38.dp)
                            Spacer(Modifier.height(12.dp))
                            Text("Torrents", color = p.textPrimary, fontWeight = FontWeight.Bold, fontSize = 15.sp)
                            Text("Magnet & .torrent", color = p.textSecondary, fontSize = 12.sp)
                        }
                    }
                }
            }
        } else if (filtered.isEmpty()) {
            Box(modifier = Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
                Text("No matching downloads", color = p.textSecondary, fontSize = 14.sp)
            }
        } else {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 6.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                // Bento Telemetry Summary Strip when viewing All or Active
                if (ui.filterMode == "all" || ui.filterMode == "active") {
                    item(key = "bento_summary") {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            // Sky Card: Live Speed + Wave
                            PrismCard(
                                containerColor = p.bentoSky,
                                cornerRadius = 24.dp,
                                contentPadding = PaddingValues(14.dp),
                                modifier = Modifier.weight(1f),
                            ) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    BentoIconCircle(icon = Icons.Outlined.Speed, size = 32.dp, iconSize = 16.dp)
                                    Spacer(Modifier.width(8.dp))
                                    Text("Speed", color = p.textSecondary, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                                }
                                Spacer(Modifier.height(10.dp))
                                Text(
                                    text = if (totalSpeed > 0) Format.speed(totalSpeed) else "Idle",
                                    color = p.textPrimary,
                                    fontSize = 20.sp,
                                    fontWeight = FontWeight.Bold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Spacer(Modifier.height(6.dp))
                                Canvas(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(18.dp)
                                ) {
                                    val path = Path().apply {
                                        moveTo(0f, size.height * 0.72f)
                                        lineTo(size.width * 0.22f, size.height * 0.72f)
                                        lineTo(size.width * 0.34f, size.height * 0.22f)
                                        lineTo(size.width * 0.45f, size.height * 0.85f)
                                        lineTo(size.width * 0.58f, size.height * 0.40f)
                                        lineTo(size.width * 0.74f, size.height * 0.65f)
                                        lineTo(size.width, size.height * 0.65f)
                                    }
                                    drawPath(
                                        path = path,
                                        color = p.textPrimary.copy(alpha = if (totalSpeed > 0) 0.75f else 0.3f),
                                        style = Stroke(width = 2.6f, cap = StrokeCap.Round, join = StrokeJoin.Round),
                                    )
                                }
                            }

                            // Mint Card: Queue Completion + Vertical Bars
                            val totalNonTrash = counts[0].coerceAtLeast(1)
                            val donePct = ((counts[3].toFloat() / totalNonTrash.toFloat()) * 100).toInt().coerceIn(0, 100)
                            val filledBars = ((donePct / 100f) * 6f).toInt().coerceIn(if (counts[3] > 0) 1 else 0, 6)
                            PrismCard(
                                containerColor = p.bentoMint,
                                cornerRadius = 24.dp,
                                contentPadding = PaddingValues(14.dp),
                                modifier = Modifier.weight(1f),
                            ) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    BentoIconCircle(icon = Icons.Outlined.TaskAlt, size = 32.dp, iconSize = 16.dp)
                                    Spacer(Modifier.width(8.dp))
                                    Text("Completed", color = p.textSecondary, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                                }
                                Spacer(Modifier.height(10.dp))
                                Text(
                                    text = "${counts[3]} / ${counts[0]}",
                                    color = p.textPrimary,
                                    fontSize = 20.sp,
                                    fontWeight = FontWeight.Bold,
                                    maxLines = 1,
                                )
                                Spacer(Modifier.height(6.dp))
                                Row(
                                    modifier = Modifier.fillMaxWidth().height(18.dp),
                                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                                    verticalAlignment = Alignment.Bottom,
                                ) {
                                    repeat(6) { idx ->
                                        Box(
                                            modifier = Modifier
                                                .weight(1f)
                                                .fillMaxHeight(if (idx < filledBars) 1f else 0.55f)
                                                .clip(RoundedCornerShape(4.dp))
                                                .background(
                                                    if (idx < filledBars) p.success else p.textPrimary.copy(alpha = 0.14f)
                                                )
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                items(filtered, key = { it.optString("id") }) { item ->
                    val id = item.optString("id")
                    DownloadCard(
                        item = item,
                        progress = ui.progress[id],
                        onStart = { vm.startItem(id) },
                        onPause = { vm.pauseItem(id) },
                        onDetails = { vm.openDetails(id) },
                        onPreview = { vm.openDownloadPreview(item) },
                        onOpenExternal = {
                            val path = "${item.optString("saveDir")}/${item.optString("fileName")}"
                            vm.openExternalLocalPath(path)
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
    onPreview: () -> Unit,
    onOpenExternal: () -> Unit,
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

    val cardTint = when {
        trashed -> p.raised
        status == "completed" -> p.bentoMint.copy(alpha = if (p.isDark) 0.9f else 0.72f)
        isActiveStatus(status) -> p.bentoSky.copy(alpha = if (p.isDark) 0.9f else 0.75f)
        status == "failed" -> p.bentoRose.copy(alpha = if (p.isDark) 0.9f else 0.75f)
        else -> p.raised
    }
    val statusColor = when (status) {
        "completed" -> p.success
        "failed" -> p.danger
        "paused", "idle" -> p.warning
        "downloading", "connecting", "retrying", "processing" -> p.info
        else -> p.textSecondary
    }

    val lowerName = name.lowercase()
    val isArchive = lowerName.endsWith(".zip") || lowerName.endsWith(".7z") ||
        lowerName.endsWith(".rar") || lowerName.endsWith(".tar.gz") ||
        lowerName.endsWith(".tgz") || lowerName.endsWith(".tar.xz") ||
        lowerName.endsWith(".tar.zst")

    val animatedFraction by animateFloatAsState(
        targetValue = fraction.coerceIn(0f, 1f),
        label = "dl_progress",
    )

    PrismCard(
        containerColor = cardTint,
        cornerRadius = 22.dp,
        contentPadding = PaddingValues(14.dp),
        modifier = Modifier.animateContentSize(),
        onClick = onDetails,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            BentoIconCircle(
                icon = when (kind) {
                    "torrent" -> Icons.Outlined.Hub
                    "video", "hls", "dash" -> Icons.Outlined.Movie
                    "received" -> Icons.Outlined.NearMe
                    else -> Icons.AutoMirrored.Outlined.InsertDriveFile
                },
                tint = statusColor,
                size = 42.dp,
                iconSize = 20.dp,
            )
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    name,
                    color = p.textPrimary,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(3.dp))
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
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(
                        detail ?: errorText ?: sizeLine.ifBlank { status.replaceFirstChar { it.uppercase() } },
                        color = if (status == "failed") p.danger else p.textSecondary,
                        fontSize = 12.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    if (status != "completed" && (size != null && size > 0L || fraction > 0f)) {
                        Text(
                            "${(animatedFraction * 100f).toInt().coerceIn(0, 100)}%",
                            color = p.textPrimary,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                        )
                    }
                }
            }

            Spacer(Modifier.width(6.dp))

            if (!trashed && status != "completed" && downloaded > 0L) {
                BentoIconCircle(
                    icon = Icons.Outlined.Visibility,
                    tint = p.textPrimary,
                    size = 34.dp,
                    iconSize = 17.dp,
                    onClick = onPreview,
                )
                Spacer(Modifier.width(4.dp))
            }

            if (trashed) {
                BentoIconCircle(icon = Icons.Outlined.RestoreFromTrash, tint = p.success, size = 36.dp, onClick = onRestore)
            } else if (isActiveStatus(status)) {
                BentoIconCircle(icon = Icons.Outlined.Pause, tint = p.textPrimary, size = 36.dp, onClick = onPause)
            } else if (status == "completed") {
                BentoIconCircle(icon = Icons.Outlined.PlayArrow, tint = p.success, size = 36.dp, iconSize = 19.dp, onClick = onPreview)
            } else {
                BentoIconCircle(
                    icon = Icons.Outlined.PlayArrow,
                    containerColor = p.inkPill,
                    tint = p.onInkPill,
                    size = 36.dp,
                    onClick = onStart,
                )
            }

            Box {
                IconButton(onClick = { menuOpen = true }, modifier = Modifier.size(34.dp)) {
                    Icon(Icons.Outlined.MoreVert, "More", tint = p.textSecondary, modifier = Modifier.size(18.dp))
                }
                DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                    DropdownMenuItem(
                        text = { Text(if (status == "completed") "Play / Preview in Prism" else "Live Preview (Check File)") },
                        leadingIcon = { Icon(Icons.Outlined.PlayCircleOutline, null, tint = p.accent) },
                        onClick = { menuOpen = false; onPreview() },
                    )
                    DropdownMenuItem(
                        text = { Text("Details & Connections") },
                        leadingIcon = { Icon(Icons.Outlined.Insights, null) },
                        onClick = { menuOpen = false; onDetails() },
                    )
                    if (status == "completed") {
                        DropdownMenuItem(
                            text = { Text("Open External App") },
                            leadingIcon = { Icon(Icons.AutoMirrored.Outlined.OpenInNew, null) },
                            onClick = { menuOpen = false; onOpenExternal() },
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
            Spacer(Modifier.height(10.dp))
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(6.dp)
                    .clip(RoundedCornerShape(999.dp))
                    .background(if (p.isDark) Color.White.copy(alpha = 0.12f) else Color.Black.copy(alpha = 0.08f))
            ) {
                if (isActiveStatus(status) && (size == null || size <= 0) && fraction <= 0f) {
                    LinearProgressIndicator(
                        modifier = Modifier.fillMaxSize(),
                        color = p.inkPill,
                        trackColor = Color.Transparent,
                    )
                } else {
                    Box(
                        modifier = Modifier
                            .fillMaxHeight()
                            .fillMaxWidth(animatedFraction.coerceIn(0.02f, 1f))
                            .clip(RoundedCornerShape(999.dp))
                            .background(if (status == "completed") p.success else p.inkPill)
                    )
                }
            }
        }
    }
}
