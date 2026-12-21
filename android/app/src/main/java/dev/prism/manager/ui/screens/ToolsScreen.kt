package dev.prism.manager.ui.screens

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.OpenInNew
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.prism.manager.ui.Format
import dev.prism.manager.ui.PrismUiState
import dev.prism.manager.ui.PrismViewModel
import dev.prism.manager.ui.jsonArrayToList
import dev.prism.manager.ui.optNullableStr
import dev.prism.manager.ui.theme.LocalPrismPalette
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject

@Composable
fun ToolsScreen(
    ui: PrismUiState,
    vm: PrismViewModel,
) {
    val p = LocalPrismPalette.current
    var subTab by remember { mutableIntStateOf(0) } // 0 = Media Tools, 1 = Site Grabber, 2 = Queues & Stats

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(p.canvas)
    ) {
        Surface(color = p.base, tonalElevation = 1.dp) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 14.dp, vertical = 10.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                FilterChip(selected = subTab == 0, onClick = { subTab = 0 }, label = { Text("Media Tools") })
                FilterChip(selected = subTab == 1, onClick = { subTab = 1 }, label = { Text("Site Grabber") })
                FilterChip(selected = subTab == 2, onClick = { subTab = 2 }, label = { Text("Queues & Stats") })
            }
        }

        when (subTab) {
            0 -> MediaToolsTab(ui, vm)
            1 -> SiteGrabberTab(ui, vm)
            else -> QueuesAndStatsTab(ui, vm)
        }
    }
}

@Composable
private fun MediaToolsTab(ui: PrismUiState, vm: PrismViewModel) {
    val p = LocalPrismPalette.current
    val scope = rememberCoroutineScope()
    var pickedPaths by remember { mutableStateOf<List<String>>(emptyList()) }
    var inspected by remember { mutableStateOf<List<JSONObject>>(emptyList()) }
    var opKind by remember { mutableIntStateOf(0) } // 0 = Convert, 1 = Make Smaller, 2 = ZIP
    var targetFormat by remember { mutableStateOf("mp4") }
    var quality by remember { mutableStateOf("standard") }
    var targetMb by remember { mutableStateOf("10") }

    val picker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenMultipleDocuments()
    ) { uris ->
        if (uris.isEmpty()) return@rememberLauncherForActivityResult
        scope.launch {
            val paths = uris.mapNotNull { vm.copyUriToCache(it) }
            pickedPaths = paths
            inspected = runCatching { vm.mediaInspect(paths) }.getOrDefault(emptyList())
        }
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            Surface(color = p.raised, shape = RoundedCornerShape(14.dp)) {
                Column(modifier = Modifier.padding(14.dp)) {
                    Text(
                        "Convert, Make Smaller, Pack ZIP",
                        color = p.textPrimary,
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 15.sp,
                    )
                    Spacer(Modifier.height(6.dp))
                    OutlinedButton(
                        onClick = { picker.launch(arrayOf("*/*")) },
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Icon(Icons.Outlined.FolderOpen, null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(
                            if (pickedPaths.isEmpty()) "Pick Files from Device"
                            else "${pickedPaths.size} file(s) selected"
                        )
                    }

                    if (inspected.isNotEmpty()) {
                        Spacer(Modifier.height(8.dp))
                        inspected.forEach { info ->
                            Text(
                                "• ${info.optString("name")} (${info.optString("kind")} • ${Format.bytes(info.optLong("size"))})",
                                color = p.textSecondary,
                                fontSize = 12.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }

                    Spacer(Modifier.height(10.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilterChip(selected = opKind == 0, onClick = { opKind = 0 }, label = { Text("Convert") })
                        FilterChip(selected = opKind == 1, onClick = { opKind = 1 }, label = { Text("Make Smaller") })
                        FilterChip(selected = opKind == 2, onClick = { opKind = 2 }, label = { Text("ZIP") })
                    }

                    Spacer(Modifier.height(8.dp))
                    when (opKind) {
                        0 -> {
                            Row(
                                modifier = Modifier.horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                listOf("mp4", "webm", "mp3", "m4a", "ogg", "wav", "webp", "png", "jpg").forEach { fmt ->
                                    FilterChip(
                                        selected = targetFormat == fmt,
                                        onClick = { targetFormat = fmt },
                                        label = { Text(fmt.uppercase()) },
                                    )
                                }
                            }
                            Spacer(Modifier.height(6.dp))
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                listOf("standard", "high").forEach { q ->
                                    FilterChip(
                                        selected = quality == q,
                                        onClick = { quality = q },
                                        label = { Text(q.replaceFirstChar { it.uppercase() }) },
                                    )
                                }
                            }
                        }
                        1 -> {
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                listOf("8", "10", "25", "50", "100").forEach { mb ->
                                    FilterChip(
                                        selected = targetMb == mb,
                                        onClick = { targetMb = mb },
                                        label = { Text("$mb MB") },
                                    )
                                }
                            }
                            Spacer(Modifier.height(6.dp))
                            OutlinedTextField(
                                value = targetMb,
                                onValueChange = { targetMb = it },
                                label = { Text("Target Size (MB)") },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                        2 -> {
                            Text(
                                "Packs all selected files into a clean ZIP archive.",
                                color = p.textSecondary,
                                fontSize = 12.sp,
                            )
                        }
                    }

                    Spacer(Modifier.height(10.dp))
                    Button(
                        onClick = {
                            if (pickedPaths.isEmpty()) return@Button
                            val req = when (opKind) {
                                0 -> JSONObject()
                                    .put("op", "convert")
                                    .put("paths", JSONArray(pickedPaths))
                                    .put("target", targetFormat)
                                    .put("quality", quality)
                                1 -> {
                                    val mb = targetMb.toLongOrNull()?.coerceAtLeast(1L) ?: 10L
                                    JSONObject()
                                        .put("op", "shrink")
                                        .put("paths", JSONArray(pickedPaths))
                                        .put("targetBytes", mb * 1024L * 1024L)
                                        .put("label", "${mb}MB")
                                }
                                else -> JSONObject()
                                    .put("op", "zip")
                                    .put("paths", JSONArray(pickedPaths))
                            }
                            vm.mediaStart(req)
                        },
                        enabled = pickedPaths.isNotEmpty(),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text("Start Job")
                    }
                }
            }
        }

        if (ui.mediaJobs.isNotEmpty()) {
            item {
                Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text("Jobs", color = p.textPrimary, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                    TextButton(onClick = { vm.mediaClear() }) { Text("Clear Finished") }
                }
            }
            items(ui.mediaJobs, key = { it.optString("id") }) { job ->
                val state = job.optString("state")
                val prog = if (!job.isNull("progress")) job.optDouble("progress", 0.0).toFloat() else 0f
                val outPath = job.optNullableStr("output")
                val detailText = job.optNullableStr("detail")
                Surface(color = p.raised, shape = RoundedCornerShape(12.dp)) {
                    Column(modifier = Modifier.padding(12.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(job.optString("name"), color = p.textPrimary, fontWeight = FontWeight.Medium, fontSize = 13.sp)
                                Text(
                                    if (detailText != null) "$state • $detailText" else state,
                                    color = if (state == "failed") p.danger else p.textSecondary,
                                    fontSize = 11.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            if (state == "done" && outPath != null) {
                                IconButton(onClick = { vm.openLocalPath(outPath) }) {
                                    Icon(Icons.AutoMirrored.Outlined.OpenInNew, "Open", tint = p.success)
                                }
                                IconButton(onClick = { vm.shareLocalPath(outPath) }) {
                                    Icon(Icons.Outlined.Share, "Share", tint = p.accent)
                                }
                            } else if (state == "running" || state == "queued" || state == "preparing") {
                                IconButton(onClick = { vm.mediaCancel(job.optString("id")) }) {
                                    Icon(Icons.Outlined.Close, "Cancel", tint = p.danger)
                                }
                            }
                        }
                        if (state == "running") {
                            Spacer(Modifier.height(6.dp))
                            LinearProgressIndicator(progress = { prog.coerceIn(0f, 1f) }, modifier = Modifier.fillMaxWidth())
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SiteGrabberTab(ui: PrismUiState, vm: PrismViewModel) {
    val p = LocalPrismPalette.current
    var startUrl by remember { mutableStateOf("") }
    var projectName by remember { mutableStateOf("") }
    var depth by remember { mutableStateOf("2") }
    var exts by remember { mutableStateOf("pdf, zip, mp4, jpg, png") }
    var scopeMode by remember { mutableStateOf("sameHost") }
    var includeEmbedded by remember { mutableStateOf(true) }
    var selectedProjectId by remember { mutableStateOf<String?>(null) }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            Surface(color = p.raised, shape = RoundedCornerShape(14.dp)) {
                Column(modifier = Modifier.padding(14.dp)) {
                    Text("Site Grabber Crawler", color = p.textPrimary, fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
                    Spacer(Modifier.height(8.dp))
                    OutlinedTextField(
                        value = startUrl,
                        onValueChange = { startUrl = it },
                        label = { Text("Start URL (https://...)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Spacer(Modifier.height(6.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(
                            value = projectName,
                            onValueChange = { projectName = it },
                            label = { Text("Project Name") },
                            singleLine = true,
                            modifier = Modifier.weight(2f),
                        )
                        OutlinedTextField(
                            value = depth,
                            onValueChange = { depth = it },
                            label = { Text("Depth") },
                            singleLine = true,
                            modifier = Modifier.weight(1f),
                        )
                    }
                    Spacer(Modifier.height(6.dp))
                    OutlinedTextField(
                        value = exts,
                        onValueChange = { exts = it },
                        label = { Text("Extensions (comma-separated, blank = any)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Spacer(Modifier.height(8.dp))
                    Row(
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        listOf(
                            "sameHost" to "Same Host",
                            "sameDomain" to "Same Domain",
                            "subPath" to "Subpath",
                            "any" to "Any",
                        ).forEach { (k, label) ->
                            FilterChip(selected = scopeMode == k, onClick = { scopeMode = k }, label = { Text(label) })
                        }
                        FilterChip(
                            selected = includeEmbedded,
                            onClick = { includeEmbedded = !includeEmbedded },
                            label = { Text("Embedded Media") },
                        )
                    }
                    Spacer(Modifier.height(10.dp))
                    Button(
                        onClick = {
                            val extArr = JSONArray(
                                exts.split(",").map { it.trim().trimStart('.') }.filter { it.isNotEmpty() }
                            )
                            val cfg = JSONObject()
                                .put("startUrl", startUrl.trim())
                                .put("depth", depth.toIntOrNull()?.coerceIn(0, 6) ?: 2)
                                .put("scope", scopeMode)
                                .put("extensions", extArr)
                                .put("includeEmbedded", includeEmbedded)
                                .put("filesAnyHost", true)
                                .put("fetchSizes", true)
                            vm.startGrabber(projectName.trim(), cfg)
                        },
                        enabled = startUrl.isNotBlank(),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text("Start Crawl")
                    }
                }
            }
        }

        items(ui.grabberProjects, key = { it.optString("id") }) { proj ->
            val pid = proj.optString("id")
            val live = ui.grabberLive[pid]
            val savedFiles = jsonArrayToList(proj.optJSONObject("results")?.optJSONArray("files"))
            val files = if (live != null && live.files.isNotEmpty()) live.files else savedFiles
            val running = live != null && !live.finished && proj.optJSONObject("results")?.optBoolean("running") == true
            Surface(color = p.raised, shape = RoundedCornerShape(14.dp)) {
                Column(modifier = Modifier.padding(12.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(
                            modifier = Modifier
                                .weight(1f)
                                .clickable { selectedProjectId = if (selectedProjectId == pid) null else pid }
                        ) {
                            Text(proj.optString("name"), color = p.textPrimary, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                            Text(
                                "${files.size} files found" + if (live != null) " • ${live.pages} pages" else "",
                                color = p.textSecondary,
                                fontSize = 12.sp,
                            )
                        }
                        if (running) {
                            IconButton(onClick = { vm.stopGrabber(pid) }) {
                                Icon(Icons.Outlined.Stop, "Stop", tint = p.warning)
                            }
                        }
                        if (files.isNotEmpty()) {
                            TextButton(onClick = {
                                vm.downloadGrabbed(pid, files.map { it.optString("url") })
                            }) {
                                Text("Download All")
                            }
                        }
                        IconButton(onClick = { vm.deleteGrabber(pid) }) {
                            Icon(Icons.Outlined.DeleteOutline, "Delete", tint = p.danger)
                        }
                    }

                    if (selectedProjectId == pid && files.isNotEmpty()) {
                        Spacer(Modifier.height(6.dp))
                        files.take(25).forEach { f ->
                            Row(
                                modifier = Modifier.fillMaxWidth().padding(vertical = 3.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    f.optString("fileName", f.optString("url")),
                                    color = p.textPrimary,
                                    fontSize = 12.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f),
                                )
                                TextButton(onClick = { vm.downloadGrabbed(pid, listOf(f.optString("url"))) }) {
                                    Text("Get", fontSize = 12.sp)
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
private fun QueuesAndStatsTab(ui: PrismUiState, vm: PrismViewModel) {
    val p = LocalPrismPalette.current
    var newQueueName by remember { mutableStateOf("") }
    var newQueueConc by remember { mutableStateOf("2") }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            Surface(color = p.raised, shape = RoundedCornerShape(14.dp)) {
                Column(modifier = Modifier.padding(14.dp)) {
                    Text("Queues", color = p.textPrimary, fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
                    Spacer(Modifier.height(8.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(
                            value = newQueueName,
                            onValueChange = { newQueueName = it },
                            label = { Text("New queue name") },
                            singleLine = true,
                            modifier = Modifier.weight(2f),
                        )
                        OutlinedTextField(
                            value = newQueueConc,
                            onValueChange = { newQueueConc = it },
                            label = { Text("Max") },
                            singleLine = true,
                            modifier = Modifier.weight(1f),
                        )
                    }
                    Spacer(Modifier.height(8.dp))
                    Button(
                        onClick = {
                            if (newQueueName.isBlank()) return@Button
                            vm.upsertQueue(
                                JSONObject()
                                    .put("id", "")
                                    .put("name", newQueueName.trim())
                                    .put("maxConcurrent", newQueueConc.toIntOrNull()?.coerceIn(1, 32) ?: 2)
                            )
                            newQueueName = ""
                        },
                        enabled = newQueueName.isNotBlank(),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text("Create Queue")
                    }
                }
            }
        }

        items(ui.queues, key = { it.optString("id") }) { q ->
            val qid = q.optString("id")
            val running = q.optBoolean("running", false)
            val builtin = q.optBoolean("builtin", false)
            Surface(color = p.raised, shape = RoundedCornerShape(12.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(q.optString("name"), color = p.textPrimary, fontWeight = FontWeight.Medium)
                        Text(
                            "Max concurrent: ${q.optInt("maxConcurrent", 3)}" +
                                if (running) " • Running" else " • Stopped",
                            color = p.textSecondary,
                            fontSize = 12.sp,
                        )
                    }
                    IconButton(onClick = { if (running) vm.stopQueue(qid) else vm.startQueue(qid) }) {
                        Icon(
                            if (running) Icons.Outlined.Stop else Icons.Outlined.PlayArrow,
                            contentDescription = null,
                            tint = if (running) p.warning else p.success,
                        )
                    }
                    if (!builtin) {
                        IconButton(onClick = { vm.deleteQueue(qid) }) {
                            Icon(Icons.Outlined.DeleteOutline, null, tint = p.danger)
                        }
                    }
                }
            }
        }

        val stats = ui.statistics
        if (stats != null) {
            val total = stats.optJSONObject("total")
            val hosts = jsonArrayToList(stats.optJSONArray("hosts"))
            item {
                Surface(color = p.raised, shape = RoundedCornerShape(14.dp)) {
                    Column(modifier = Modifier.padding(14.dp)) {
                        Text("Statistics", color = p.textPrimary, fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
                        Spacer(Modifier.height(6.dp))
                        if (total != null) {
                            Text(
                                "Total: ${total.optLong("files")} files • ${Format.bytes(total.optLong("bytes"))}",
                                color = p.accent,
                                fontWeight = FontWeight.SemiBold,
                            )
                        }
                        Spacer(Modifier.height(6.dp))
                        hosts.take(6).forEach { h ->
                            Row(modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp)) {
                                Text(h.optString("key").ifBlank { "(Direct)" }, color = p.textPrimary, fontSize = 12.sp, modifier = Modifier.weight(1f))
                                Text("${h.optLong("files")} • ${Format.bytes(h.optLong("bytes"))}", color = p.textSecondary, fontSize = 12.sp)
                            }
                        }
                    }
                }
            }
        }
    }
}
