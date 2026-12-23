package dev.prism.manager.ui.sheets

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import android.content.Intent
import android.net.Uri
import dev.prism.manager.core.CloudLinkResolver
import dev.prism.manager.ui.*
import dev.prism.manager.ui.components.BentoIconCircle
import dev.prism.manager.ui.components.PrismBadge
import dev.prism.manager.ui.components.PrismCard
import dev.prism.manager.ui.components.bentoFieldColors
import dev.prism.manager.ui.theme.LocalPrismPalette
import dev.prism.manager.ui.theme.PrismSpectrum
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject

@Composable
fun AddUrlDialog(
    onDismiss: () -> Unit,
    onSubmit: (url: String, referer: String?, user: String?, pass: String?) -> Unit,
) {
    var url by remember { mutableStateOf("") }
    var referer by remember { mutableStateOf("") }
    var showAdvanced by remember { mutableStateOf(false) }
    var username by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Add URL or Magnet") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = url,
                    onValueChange = { url = it },
                    label = { Text("http(s)://, ftp://, or magnet:?") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                TextButton(onClick = { showAdvanced = !showAdvanced }) {
                    Text(if (showAdvanced) "Hide Referer / Auth" else "Referer / Authentication")
                }
                if (showAdvanced) {
                    OutlinedTextField(
                        value = referer,
                        onValueChange = { referer = it },
                        label = { Text("Referer (optional)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedTextField(
                        value = username,
                        onValueChange = { username = it },
                        label = { Text("Username") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedTextField(
                        value = password,
                        onValueChange = { password = it },
                        label = { Text("Password") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    onSubmit(url, referer.ifBlank { null }, username.ifBlank { null }, password.ifBlank { null })
                    onDismiss()
                },
                enabled = url.isNotBlank(),
            ) { Text("Continue") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        },
    )
}

@Composable
fun CaptureDialog(
    capture: JSONObject,
    ui: PrismUiState,
    vm: PrismViewModel,
) {
    val p = LocalPrismPalette.current
    val scope = rememberCoroutineScope()
    val id = capture.optString("id")
    var fileName by remember(id, capture.optString("fileName")) { mutableStateOf(capture.optString("fileName")) }
    var saveDir by remember(id, capture.optString("saveDir")) { mutableStateOf(capture.optString("saveDir")) }
    var category by remember(id, capture.optString("category")) { mutableStateOf(capture.optString("category", "other")) }
    var description by remember(id) { mutableStateOf(capture.optStr("description")) }
    var username by remember(id) { mutableStateOf("") }
    var password by remember(id) { mutableStateOf("") }
    var startMode by remember(id) { mutableStateOf("now") }

    var showZipPeek by remember { mutableStateOf(false) }
    var zipFiles by remember { mutableStateOf<List<JSONObject>?>(null) }
    var zipError by remember { mutableStateOf<String?>(null) }

    val probing = capture.optBoolean("probing", false)
    val needsAuth = capture.optBoolean("needsAuth", false)
    val size = if (capture.isNull("size")) null else capture.optLong("size")
    val isZip = fileName.lowercase().endsWith(".zip")

    AlertDialog(
        onDismissRequest = { vm.cancelCapture(id) },
        title = { Text("Download File") },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    capture.optString("url"),
                    color = p.textSecondary,
                    fontSize = 11.sp,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (probing) {
                        CircularProgressIndicator(modifier = Modifier.size(14.dp), strokeWidth = 2.dp)
                        Spacer(Modifier.width(6.dp))
                        Text("Checking server…", fontSize = 12.sp, color = p.accent)
                    } else {
                        val sizeText = size?.let { Format.bytes(it) } ?: "Unknown size"
                        val res = if (capture.isNull("resumable")) {
                            ""
                        } else if (capture.optBoolean("resumable")) {
                            "Resumable"
                        } else {
                            "Not resumable"
                        }
                        Text(
                            listOf(sizeText, res).filter { it.isNotBlank() }.joinToString(" • "),
                            fontSize = 12.sp,
                            color = p.textSecondary,
                        )
                    }
                }
                OutlinedTextField(
                    value = fileName,
                    onValueChange = { fileName = it },
                    label = { Text("File name") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = saveDir,
                    onValueChange = { saveDir = it },
                    label = { Text("Save folder") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    ui.categories.forEach { cat ->
                        val cid = cat.optString("id")
                        FilterChip(
                            selected = category == cid,
                            onClick = { category = cid },
                            label = { Text(cat.optString("name"), fontSize = 12.sp) },
                        )
                    }
                }
                if (needsAuth) {
                    Text("Server requires login", color = p.warning, fontSize = 12.sp)
                    OutlinedTextField(value = username, onValueChange = { username = it }, label = { Text("Username") }, singleLine = true)
                    OutlinedTextField(value = password, onValueChange = { password = it }, label = { Text("Password") }, singleLine = true)
                    TextButton(onClick = { vm.reprobeCapture(id, username, password) }) {
                        Text("Re-check with Credentials")
                    }
                }
                if (isZip) {
                    OutlinedButton(onClick = {
                        showZipPeek = true
                        zipError = null
                        scope.launch {
                            runCatching { vm.zipContents(id) }
                                .onSuccess { zipFiles = it }
                                .onFailure { zipError = it.message ?: "Cannot list ZIP" }
                        }
                    }) {
                        Icon(Icons.Outlined.FolderZip, null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("What's inside (ZIP Peek)")
                    }
                }
                OutlinedButton(
                    onClick = {
                        val targetUrl = capture.optStr("url")
                        vm.cancelCapture(id)
                        vm.openUrlInVideoTab(targetUrl)
                    },
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Icon(Icons.Outlined.OndemandVideo, null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Fetch as Video / Audio (yt-dlp)", fontSize = 12.sp)
                }
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    FilterChip(selected = startMode == "now", onClick = { startMode = "now" }, label = { Text("Start Now") })
                    FilterChip(selected = startMode == "later", onClick = { startMode = "later" }, label = { Text("Later") })
                }
            }
        },
        confirmButton = {
            Button(onClick = {
                vm.confirmCapture(
                    id = id,
                    fileName = fileName.trim(),
                    saveDir = saveDir.trim(),
                    category = category,
                    description = description,
                    startMode = startMode,
                    username = username.ifBlank { null },
                    password = password.ifBlank { null },
                )
            }) { Text("Download") }
        },
        dismissButton = {
            TextButton(onClick = { vm.cancelCapture(id) }) { Text("Cancel") }
        },
    )

    if (showZipPeek) {
        AlertDialog(
            onDismissRequest = { showZipPeek = false },
            title = { Text("Files inside ZIP") },
            text = {
                when {
                    zipError != null -> Text(zipError!!, color = p.danger)
                    zipFiles == null -> Row(verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(10.dp))
                        Text("Reading ZIP directory…")
                    }
                    else -> LazyColumn(modifier = Modifier.heightIn(max = 300.dp)) {
                        items(zipFiles!!) { entry ->
                            val idx = entry.optInt("index")
                            Row(
                                modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(entry.optString("path"), fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Text(Format.bytes(entry.optLong("size")), fontSize = 11.sp, color = p.textSecondary)
                                }
                                if (entry.optBoolean("extractable", true)) {
                                    TextButton(onClick = { vm.extractZipFile(id, idx, saveDir) }) {
                                        Text("Extract", fontSize = 12.sp)
                                    }
                                }
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showZipPeek = false }) { Text("Close") }
            },
        )
    }
}

@Composable
fun DetailsDialog(
    details: JSONObject,
    vm: PrismViewModel,
) {
    val p = LocalPrismPalette.current
    val item = details.optJSONObject("item") ?: return
    val id = item.optString("id")
    val segments = jsonArrayToList(details.optJSONArray("segments"))
    val history = details.optJSONArray("speedHistory")
    val torrent = details.optJSONObject("torrent")

    var editName by remember(id) { mutableStateOf(item.optString("fileName")) }
    var editUrl by remember(id) { mutableStateOf(item.optString("url")) }
    var editConns by remember(id) { mutableStateOf(item.optInt("connections", 8).toString()) }
    var editChecksum by remember(id) { mutableStateOf(item.optStr("checksum", "")) }

    AlertDialog(
        onDismissRequest = { vm.closeDetails() },
        title = {
            Text(
                item.optString("fileName", "Details"),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Button(
                    onClick = {
                        vm.closeDetails()
                        vm.openDownloadPreview(item)
                    },
                    shape = RoundedCornerShape(999.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = p.inkPill, contentColor = p.onInkPill),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Icon(Icons.Outlined.PlayCircleOutline, null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Preview / Play in Prism", fontWeight = FontWeight.SemiBold)
                }

                // Speed Graph (Sky Bento Card)
                if (history != null && history.length() > 1) {
                    val vals = List(history.length()) { i -> history.optLong(i, 0L) }
                    val maxV = (vals.maxOrNull() ?: 1L).coerceAtLeast(1L)
                    PrismCard(
                        containerColor = p.bentoSky,
                        cornerRadius = 20.dp,
                        contentPadding = PaddingValues(12.dp),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text("Speed Waveform", color = p.textPrimary, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                            PrismBadge(text = "Peak ${Format.speed(maxV)}", color = p.info)
                        }
                        Spacer(Modifier.height(8.dp))
                        Canvas(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(68.dp)
                                .padding(horizontal = 4.dp, vertical = 4.dp)
                        ) {
                            val strokePath = Path()
                            val fillPath = Path()
                            vals.forEachIndexed { idx, v ->
                                val x = idx.toFloat() / (vals.size - 1).coerceAtLeast(1) * size.width
                                val y = size.height - (v.toFloat() / maxV.toFloat()) * size.height
                                if (idx == 0) {
                                    strokePath.moveTo(x, y)
                                    fillPath.moveTo(x, size.height)
                                    fillPath.lineTo(x, y)
                                } else {
                                    strokePath.lineTo(x, y)
                                    fillPath.lineTo(x, y)
                                }
                            }
                            fillPath.lineTo(size.width, size.height)
                            fillPath.close()
                            drawPath(
                                path = fillPath,
                                brush = Brush.verticalGradient(
                                    colors = listOf(
                                        p.inkPill.copy(alpha = 0.16f),
                                        Color.Transparent,
                                    )
                                ),
                            )
                            drawPath(
                                path = strokePath,
                                color = p.inkPill,
                                style = Stroke(width = 3f, cap = StrokeCap.Round, join = StrokeJoin.Round),
                            )
                        }
                    }
                }

                // Multi-connection Segment Map
                if (segments.isNotEmpty()) {
                    val prog = details.optJSONObject("progress")
                    val overallDone = prog?.optLong("downloaded") ?: item.optLong("downloaded", 0L)
                    val overallSize = when {
                        prog != null && !prog.isNull("size") -> prog.optLong("size")
                        !item.isNull("size") -> item.optLong("size")
                        else -> null
                    }
                    val overallSummary = if (overallSize != null && overallSize > 0L) {
                        "${Format.bytes(overallDone)} / ${Format.bytes(overallSize)}"
                    } else if (overallDone > 0L) {
                        Format.bytes(overallDone)
                    } else {
                        ""
                    }
                    Text(
                        if (overallSummary.isNotEmpty()) "Connections (${segments.size}) • $overallSummary"
                        else "Connections (${segments.size})",
                        color = p.textSecondary,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                    val totalSize = (overallSize ?: item.optLong("size", 1L)).coerceAtLeast(1L)
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(14.dp)
                            .clip(RoundedCornerShape(6.dp))
                            .background(p.track)
                    ) {
                        Canvas(modifier = Modifier.fillMaxSize()) {
                            segments.forEachIndexed { idx, seg ->
                                val start = seg.optLong("start").toFloat() / totalSize
                                val pos = seg.optLong("pos").toFloat() / totalSize
                                val color = PrismSpectrum.Colors[idx % PrismSpectrum.Colors.size]
                                val x1 = start * size.width
                                val x2 = pos * size.width
                                if (x2 > x1) {
                                    drawLine(
                                        color = color,
                                        start = Offset(x1, size.height / 2f),
                                        end = Offset(x2, size.height / 2f),
                                        strokeWidth = size.height,
                                    )
                                }
                            }
                        }
                    }
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        segments.forEachIndexed { idx, seg ->
                            val start = seg.optLong("start", 0L)
                            val pos = seg.optLong("pos", start)
                            val end = seg.optLong("end", 0L)
                            val doneBytes = (pos - start).coerceAtLeast(0L)
                            val segTotal = if (end > start && end < Long.MAX_VALUE / 2) (end - start) else null
                            val speed = seg.optLong("speed", 0L)
                            val state = seg.optStr("state", "idle")
                            val segColor = PrismSpectrum.Colors[idx % PrismSpectrum.Colors.size]
                            val amountText = when {
                                segTotal == 1L -> "${doneBytes.coerceAtMost(1L)} / 1 seg"
                                segTotal != null -> "${Format.bytes(doneBytes)} / ${Format.bytes(segTotal)}"
                                else -> Format.bytes(doneBytes)
                            }
                            val rightText = if (speed > 0L) {
                                "$amountText • ${Format.speed(speed)}"
                            } else {
                                amountText
                            }
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(7.dp)
                                        .clip(RoundedCornerShape(4.dp))
                                        .background(segColor)
                                )
                                Spacer(Modifier.width(6.dp))
                                Text(
                                    "#${idx + 1} ($state)",
                                    color = p.textSecondary,
                                    fontSize = 11.sp,
                                    modifier = Modifier.weight(1f),
                                )
                                Text(
                                    rightText,
                                    color = p.textPrimary,
                                    fontSize = 11.sp,
                                    maxLines = 1,
                                )
                            }
                        }
                    }
                }

                // Torrent peers
                if (torrent != null) {
                    val peers = jsonArrayToList(torrent.optJSONArray("peers"))
                    Text("Torrent Peers (${peers.size} / ${torrent.optInt("known", 0)} known)", color = p.textSecondary, fontSize = 12.sp)
                    peers.take(6).forEach { peer ->
                        Row(modifier = Modifier.fillMaxWidth()) {
                            Text(peer.optString("address"), fontSize = 11.sp, color = p.textPrimary, modifier = Modifier.weight(1f))
                            Text(Format.speed(peer.optLong("speed")), fontSize = 11.sp, color = p.accent)
                        }
                    }
                }

                HorizontalDivider()
                Text("Properties", color = p.textSecondary, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                OutlinedTextField(value = editName, onValueChange = { editName = it }, label = { Text("File Name") }, singleLine = true)
                OutlinedTextField(value = editUrl, onValueChange = { editUrl = it }, label = { Text("Refresh URL") }, singleLine = true)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = editConns,
                        onValueChange = { editConns = it },
                        label = { Text("Conns", maxLines = 1, softWrap = false) },
                        singleLine = true,
                        modifier = Modifier.weight(1f),
                    )
                    OutlinedTextField(
                        value = editChecksum,
                        onValueChange = { editChecksum = it },
                        label = { Text("sha256:...", maxLines = 1, softWrap = false) },
                        singleLine = true,
                        modifier = Modifier.weight(2f),
                    )
                }
                Button(
                    onClick = {
                        val patch = JSONObject()
                            .put("fileName", editName.trim())
                            .put("url", editUrl.trim())
                            .put("connections", editConns.toIntOrNull()?.coerceIn(1, 32) ?: 8)
                            .put("checksum", editChecksum.trim().ifBlank { null })
                        vm.updateItem(id, patch)
                    },
                    modifier = Modifier.fillMaxWidth(),
                ) { Text("Apply Properties") }
            }
        },
        confirmButton = {
            TextButton(onClick = { vm.closeDetails() }) { Text("Close") }
        },
    )
}

@Composable
fun TorrentDialog(
    inspect: TorrentInspectUi,
    vm: PrismViewModel,
) {
    val p = LocalPrismPalette.current
    val meta = inspect.meta
    val files = jsonArrayToList(meta.optJSONArray("files"))
    var selectedIndices by remember(meta) {
        mutableStateOf(files.mapIndexed { i, f -> f.optInt("index", i) }.toSet())
    }

    AlertDialog(
        onDismissRequest = { vm.dismissTorrentInspect() },
        title = { Text(meta.optString("name", "Add Torrent"), maxLines = 1, overflow = TextOverflow.Ellipsis) },
        text = {
            Column {
                Text(
                    "Total: ${Format.bytes(meta.optLong("totalSize", 0L))} • ${files.size} file(s)",
                    color = p.textSecondary,
                    fontSize = 12.sp,
                )
                Spacer(Modifier.height(8.dp))
                LazyColumn(modifier = Modifier.heightIn(max = 260.dp)) {
                    items(files) { f ->
                        val idx = f.optInt("index")
                        val checked = idx in selectedIndices
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    selectedIndices = if (checked) selectedIndices - idx else selectedIndices + idx
                                }
                                .padding(vertical = 3.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Checkbox(
                                checked = checked,
                                onCheckedChange = { on ->
                                    selectedIndices = if (on) selectedIndices + idx else selectedIndices - idx
                                },
                            )
                            Column(modifier = Modifier.weight(1f)) {
                                Text(f.optString("path", f.optString("name")), fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(Format.bytes(f.optLong("size")), fontSize = 11.sp, color = p.textSecondary)
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    val only = if (selectedIndices.size == files.size) null else selectedIndices.sorted()
                    vm.confirmTorrent(
                        source = inspect.source,
                        name = meta.optString("name", "Torrent"),
                        size = meta.optLong("totalSize"),
                        onlyFiles = only,
                        saveDir = null,
                    )
                },
                enabled = selectedIndices.isNotEmpty(),
            ) { Text("Download Torrent") }
        },
        dismissButton = {
            TextButton(onClick = { vm.dismissTorrentInspect() }) { Text("Cancel") }
        },
    )
}

@Composable
fun HuggingFaceDialog(
    ui: PrismUiState,
    vm: PrismViewModel,
    onDismiss: () -> Unit,
) {
    val p = LocalPrismPalette.current
    val scope = rememberCoroutineScope()
    var query by remember { mutableStateOf("") }
    var searching by remember { mutableStateOf(false) }
    var hits by remember { mutableStateOf<List<JSONObject>>(emptyList()) }
    var repo by remember { mutableStateOf<JSONObject?>(null) }
    var selectedFiles by remember { mutableStateOf<Set<String>>(emptySet()) }
    var err by remember { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Hugging Face Models") },
        text = {
            Column(modifier = Modifier.heightIn(max = 420.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    label = { Text("Search or paste owner/model") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        onClick = {
                            searching = true; err = null; repo = null
                            scope.launch {
                                runCatching { vm.hfSearch(query.trim()) }
                                    .onSuccess { hits = it }
                                    .onFailure { err = it.message }
                                searching = false
                            }
                        },
                        enabled = !searching && query.isNotBlank(),
                        modifier = Modifier.weight(1f),
                    ) { Text("Search") }
                    OutlinedButton(
                        onClick = {
                            searching = true; err = null
                            scope.launch {
                                runCatching { vm.hfRepo(query.trim()) }
                                    .onSuccess { r ->
                                        repo = r
                                        val rec = jsonArrayToStringList(r.optJSONArray("recommended"))
                                        val files = jsonArrayToList(r.optJSONArray("files"))
                                        selectedFiles = if (rec.isNotEmpty()) rec.toSet()
                                        else files.map { it.optString("path") }.toSet()
                                    }
                                    .onFailure { err = it.message }
                                searching = false
                            }
                        },
                        enabled = !searching && query.isNotBlank(),
                        modifier = Modifier.weight(1f),
                    ) { Text("Open Repo") }
                }
                if (searching) LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                if (err != null) Text(err!!, color = p.danger, fontSize = 12.sp)

                val currentRepo = repo
                if (currentRepo != null) {
                    val files = jsonArrayToList(currentRepo.optJSONArray("files"))
                    Text("${currentRepo.optString("id")} (${files.size} files)", fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                    LazyColumn(modifier = Modifier.weight(1f, fill = false).heightIn(max = 220.dp)) {
                        items(files) { f ->
                            val path = f.optString("path")
                            val checked = path in selectedFiles
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable {
                                        selectedFiles = if (checked) selectedFiles - path else selectedFiles + path
                                    },
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Checkbox(
                                    checked = checked,
                                    onCheckedChange = { on ->
                                        selectedFiles = if (on) selectedFiles + path else selectedFiles - path
                                    },
                                )
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(path, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Text(Format.bytes(f.optLong("size")), fontSize = 11.sp, color = p.textSecondary)
                                }
                            }
                        }
                    }
                } else if (hits.isNotEmpty()) {
                    LazyColumn(modifier = Modifier.weight(1f, fill = false).heightIn(max = 220.dp)) {
                        items(hits) { h ->
                            ListItem(
                                headlineContent = { Text(h.optString("id"), fontSize = 13.sp) },
                                supportingContent = { Text("${h.optLong("downloads")} downloads", fontSize = 11.sp) },
                                modifier = Modifier.clickable {
                                    query = h.optString("id")
                                    searching = true
                                    scope.launch {
                                        runCatching { vm.hfRepo(h.optString("id")) }
                                            .onSuccess { r ->
                                                repo = r
                                                val rec = jsonArrayToStringList(r.optJSONArray("recommended"))
                                                val files = jsonArrayToList(r.optJSONArray("files"))
                                                selectedFiles = if (rec.isNotEmpty()) rec.toSet()
                                                else files.map { it.optString("path") }.toSet()
                                            }
                                            .onFailure { err = it.message }
                                        searching = false
                                    }
                                },
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            val r = repo
            if (r != null) {
                Button(
                    onClick = {
                        val allFiles = jsonArrayToList(r.optJSONArray("files"))
                        val chosen = allFiles.filter { it.optString("path") in selectedFiles }
                        val base = ui.settings.optJSONObject("downloads")?.optString("defaultDir").orEmpty()
                        val folder = "$base/Models/${r.optString("id")}"
                        vm.hfAdd(
                            kind = r.optString("kind", "model"),
                            id = r.optString("id"),
                            sha = r.optString("sha"),
                            files = chosen,
                            folder = folder,
                        )
                        onDismiss()
                    },
                    enabled = selectedFiles.isNotEmpty(),
                ) { Text("Download (${selectedFiles.size})") }
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Close") }
        },
    )
}

@Composable
fun BatchCreateDialog(
    onDismiss: () -> Unit,
    vm: PrismViewModel,
) {
    var mode by remember { mutableIntStateOf(0) } // 0 = pattern, 1 = text links
    var input by remember { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Batch Download") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(selected = mode == 0, onClick = { mode = 0 }, label = { Text("Pattern [001-100]") })
                    FilterChip(selected = mode == 1, onClick = { mode = 1 }, label = { Text("Paste Links") })
                }
                OutlinedTextField(
                    value = input,
                    onValueChange = { input = it },
                    label = {
                        Text(if (mode == 0) "https://ex.com/part[01-10].zip" else "Paste multiple URLs…")
                    },
                    minLines = if (mode == 1) 4 else 1,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    if (mode == 0) vm.batchFromPattern(input.trim()) else vm.batchFromText(input)
                    onDismiss()
                },
                enabled = input.isNotBlank(),
            ) { Text("Expand Links") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        },
    )
}

@Composable
fun BatchConfirmDialog(
    batch: JSONObject,
    vm: PrismViewModel,
) {
    val id = batch.optString("id")
    val entries = jsonArrayToList(batch.optJSONArray("entries"))
    var selected by remember(id) { mutableStateOf(entries.map { it.optString("url") }.toSet()) }

    AlertDialog(
        onDismissRequest = { vm.cancelBatch(id) },
        title = { Text("Batch (${entries.size} links)") },
        text = {
            LazyColumn(modifier = Modifier.heightIn(max = 280.dp)) {
                items(entries) { e ->
                    val u = e.optString("url")
                    val checked = u in selected
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { selected = if (checked) selected - u else selected + u },
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Checkbox(
                            checked = checked,
                            onCheckedChange = { on -> selected = if (on) selected + u else selected - u },
                        )
                        Text(u, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = { vm.confirmBatch(id, selected.toList(), null) },
                enabled = selected.isNotEmpty(),
            ) { Text("Download (${selected.size})") }
        },
        dismissButton = {
            TextButton(onClick = { vm.cancelBatch(id) }) { Text("Cancel") }
        },
    )
}

@Composable
fun MirrorResolverDialog(
    state: MirrorResolverState,
    vm: PrismViewModel,
) {
    val p = LocalPrismPalette.current
    val clipboard = LocalClipboardManager.current
    val ctx = LocalContext.current

    Dialog(
        onDismissRequest = { vm.dismissMirrorResolver() },
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Surface(
            color = p.base,
            shape = RoundedCornerShape(28.dp),
            tonalElevation = 0.dp,
            modifier = Modifier
                .fillMaxWidth(0.94f)
                .heightIn(max = 700.dp),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        BentoIconCircle(
                            icon = Icons.Outlined.CloudDownload,
                            containerColor = p.bentoSky,
                            tint = p.textPrimary,
                            size = 38.dp,
                        )
                        Column {
                            Text(
                                "Mirror Extractor",
                                color = p.textPrimary,
                                fontWeight = FontWeight.Bold,
                                fontSize = 18.sp,
                            )
                            Text(
                                "HubDrive • HubCloud • HBLinks",
                                color = p.textSecondary,
                                fontSize = 11.sp,
                            )
                        }
                    }
                    BentoIconCircle(
                        icon = Icons.Outlined.Close,
                        containerColor = p.raised,
                        size = 34.dp,
                        iconSize = 17.dp,
                        onClick = { vm.dismissMirrorResolver() },
                    )
                }

                OutlinedTextField(
                    value = state.inputUrl,
                    onValueChange = vm::updateMirrorInput,
                    label = { Text("Paste HubDrive / HubCloud / Shortener URL", maxLines = 1) },
                    singleLine = true,
                    shape = RoundedCornerShape(16.dp),
                    colors = bentoFieldColors(),
                    trailingIcon = {
                        if (state.inputUrl.isNotEmpty()) {
                            IconButton(onClick = { vm.updateMirrorInput("") }) {
                                Icon(Icons.Outlined.Close, "Clear", modifier = Modifier.size(16.dp))
                            }
                        } else {
                            IconButton(onClick = {
                                val pasted = clipboard.getText()?.text?.trim().orEmpty()
                                if (pasted.isNotEmpty()) vm.updateMirrorInput(pasted)
                            }) {
                                Icon(Icons.Outlined.ContentPaste, "Paste", modifier = Modifier.size(16.dp))
                            }
                        }
                    },
                    modifier = Modifier.fillMaxWidth(),
                )

                Button(
                    onClick = { vm.resolveMirrorUrl(state.inputUrl) },
                    enabled = !state.resolving && state.inputUrl.isNotBlank(),
                    shape = RoundedCornerShape(999.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = p.inkPill, contentColor = p.onInkPill),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    if (state.resolving) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(16.dp),
                            strokeWidth = 2.dp,
                            color = p.onInkPill,
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(state.progressStep.ifBlank { "Resolving links…" }, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    } else {
                        Icon(Icons.Outlined.Search, null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Extract Download Links", fontWeight = FontWeight.SemiBold)
                    }
                }

                if (state.error != null) {
                    PrismCard(containerColor = p.bentoRose, cornerRadius = 16.dp, contentPadding = PaddingValues(12.dp)) {
                        Text(text = state.error, color = p.danger, fontSize = 12.sp)
                    }
                }

                val res = state.result
                if (res != null) {
                    if (!res.title.isNullOrBlank() || !res.fileSize.isNullOrBlank()) {
                        PrismCard(containerColor = p.bentoSky, cornerRadius = 20.dp, contentPadding = PaddingValues(12.dp)) {
                            if (!res.title.isNullOrBlank()) {
                                Text(
                                    text = res.title,
                                    color = p.textPrimary,
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 13.sp,
                                    maxLines = 3,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            if (!res.fileSize.isNullOrBlank()) {
                                Spacer(Modifier.height(6.dp))
                                PrismBadge(text = res.fileSize, color = p.textPrimary)
                            }
                        }
                    }

                    if (res.trace.isNotEmpty()) {
                        Text(
                            text = res.trace.joinToString(" → "),
                            color = p.textTertiary,
                            fontSize = 11.sp,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }

                    if (res.options.isNotEmpty()) {
                        val directCount = res.options.count { it.directDownloadable }
                        Text(
                            text = "Found ${res.options.size} servers • $directCount direct",
                            color = p.textSecondary,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                        LazyColumn(
                            modifier = Modifier
                                .fillMaxWidth()
                                .weight(1f, fill = false)
                                .heightIn(max = 380.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            items(res.options, key = { it.downloadUrl }) { opt ->
                                PrismCard(
                                    containerColor = if (opt.directDownloadable) p.bentoMint else p.bentoButter,
                                    cornerRadius = 18.dp,
                                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
                                ) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                    ) {
                                        Text(
                                            text = opt.serverName,
                                            color = p.textPrimary,
                                            fontWeight = FontWeight.Bold,
                                            fontSize = 14.sp,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.weight(1f),
                                        )
                                        Spacer(Modifier.width(8.dp))
                                        PrismBadge(
                                            text = if (opt.directDownloadable) "DIRECT" else "WEB",
                                            color = if (opt.directDownloadable) p.success else p.warning,
                                        )
                                    }

                                    Spacer(Modifier.height(6.dp))

                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Text(
                                            text = listOfNotNull(
                                                opt.sourceMirror,
                                                opt.note,
                                            ).distinct().joinToString(" • "),
                                            color = p.textSecondary,
                                            fontSize = 11.sp,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.weight(1f),
                                        )
                                        Spacer(Modifier.width(6.dp))
                                        BentoIconCircle(
                                            icon = Icons.Outlined.ContentCopy,
                                            size = 32.dp,
                                            iconSize = 15.dp,
                                            onClick = {
                                                clipboard.setText(AnnotatedString(opt.downloadUrl))
                                                vm.showToast("Link copied")
                                            },
                                        )
                                        Spacer(Modifier.width(4.dp))

                                        if (opt.directDownloadable) {
                                            BentoIconCircle(
                                                icon = Icons.Outlined.PlayArrow,
                                                size = 32.dp,
                                                iconSize = 17.dp,
                                                onClick = {
                                                    vm.openStreamPreview(
                                                        url = opt.downloadUrl,
                                                        title = opt.fileName ?: opt.serverName,
                                                        referer = opt.referer,
                                                    )
                                                },
                                            )
                                            Spacer(Modifier.width(4.dp))
                                            BentoIconCircle(
                                                icon = Icons.Outlined.Tune,
                                                size = 32.dp,
                                                iconSize = 15.dp,
                                                onClick = { vm.startResolvedOption(opt, startImmediately = false) },
                                            )
                                            Spacer(Modifier.width(6.dp))
                                            Button(
                                                onClick = { vm.startResolvedOption(opt, startImmediately = true) },
                                                shape = RoundedCornerShape(999.dp),
                                                colors = ButtonDefaults.buttonColors(
                                                    containerColor = p.inkPill,
                                                    contentColor = p.onInkPill,
                                                ),
                                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                                            ) {
                                                Icon(Icons.Outlined.Download, null, modifier = Modifier.size(14.dp))
                                                Spacer(Modifier.width(4.dp))
                                                Text("Download", fontSize = 12.sp, maxLines = 1, softWrap = false)
                                            }
                                        } else {
                                            Button(
                                                onClick = { vm.openUrlInBrowserSniffer(opt.downloadUrl) },
                                                shape = RoundedCornerShape(999.dp),
                                                colors = ButtonDefaults.buttonColors(
                                                    containerColor = p.inkPill,
                                                    contentColor = p.onInkPill,
                                                ),
                                                contentPadding = PaddingValues(horizontal = 11.dp, vertical = 6.dp),
                                            ) {
                                                Icon(Icons.Outlined.Language, null, modifier = Modifier.size(14.dp))
                                                Spacer(Modifier.width(4.dp))
                                                Text("Sniff", fontSize = 12.sp, maxLines = 1, softWrap = false)
                                            }
                                            Spacer(Modifier.width(4.dp))
                                            BentoIconCircle(
                                                icon = Icons.Outlined.OpenInBrowser,
                                                size = 32.dp,
                                                iconSize = 16.dp,
                                                onClick = {
                                                    runCatching {
                                                        ctx.startActivity(
                                                            Intent(Intent.ACTION_VIEW, Uri.parse(opt.downloadUrl))
                                                        )
                                                    }.onFailure { vm.showToast("Cannot open browser") }
                                                },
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
}
