package dev.prism.manager.ui.screens

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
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
import dev.prism.manager.ui.components.BentoIconCircle
import dev.prism.manager.ui.components.PrismCard
import dev.prism.manager.ui.components.PrismScreenHeader
import dev.prism.manager.ui.components.PrismSectionTitle
import dev.prism.manager.ui.components.bentoFieldColors
import dev.prism.manager.ui.jsonArrayToList
import dev.prism.manager.ui.optStr
import dev.prism.manager.ui.theme.LocalPrismPalette
import kotlinx.coroutines.launch

@Composable
fun SendScreen(
    ui: PrismUiState,
    vm: PrismViewModel,
) {
    val p = LocalPrismPalette.current
    val scope = rememberCoroutineScope()
    val snap = ui.sendSnapshot
    val status = snap?.optJSONObject("status")
    val running = status?.optBoolean("running") == true
    val alias = status?.optString("alias").orEmpty().ifBlank { "This Device" }
    val devices = jsonArrayToList(snap?.optJSONArray("devices"))
    val transfers = jsonArrayToList(snap?.optJSONArray("transfers"))
    val history = jsonArrayToList(snap?.optJSONArray("history"))
    val incoming = snap?.optJSONObject("request")

    var selectedDevices by remember { mutableStateOf(setOf<String>()) }
    var textToSend by remember { mutableStateOf("") }
    var manualAddress by remember { mutableStateOf("") }
    var showAddDialog by remember { mutableStateOf(false) }

    val filePicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenMultipleDocuments()
    ) { uris ->
        if (uris.isEmpty()) return@rememberLauncherForActivityResult
        if (selectedDevices.isEmpty()) {
            vm.showToast("Select a nearby device first")
            return@rememberLauncherForActivityResult
        }
        scope.launch {
            val paths = uris.mapNotNull { vm.copyUriToCache(it) }
            if (paths.isNotEmpty()) {
                vm.sendFilesOrText(selectedDevices.toList(), paths, null)
            }
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(p.canvas)
    ) {
        PrismScreenHeader(
            title = "Prism Send",
            subtitle = if (running) "Discoverable as $alias on Wi-Fi" else "LocalSend v2 peer-to-peer transfer",
            icon = Icons.Outlined.NearMe,
            badgeText = if (running) "ONLINE" else "OFFLINE",
            badgeColor = if (running) p.success else p.textTertiary,
        )

        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(14.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item {
                PrismCard(
                    containerColor = if (running) p.bentoMint else p.raised,
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        BentoIconCircle(
                            icon = Icons.Outlined.WifiTethering,
                            tint = if (running) p.success else p.textSecondary,
                            size = 40.dp,
                        )
                        Spacer(Modifier.width(12.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                if (running) "Discovery Active" else "Start Local Discovery",
                                color = p.textPrimary,
                                fontWeight = FontWeight.Bold,
                                fontSize = 16.sp,
                            )
                            Text(
                                if (running) "Visible to Prism & LocalSend v2 devices" else "Share files & links over Wi-Fi",
                                color = p.textSecondary,
                                fontSize = 12.sp,
                            )
                        }
                        Switch(
                            checked = running,
                            onCheckedChange = { on -> if (on) vm.sendStart() else vm.sendStop() },
                        )
                    }
                    if (running) {
                        Spacer(Modifier.height(12.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            FilledTonalButton(onClick = { vm.sendRefresh() }, shape = RoundedCornerShape(999.dp)) {
                                Icon(Icons.Outlined.Refresh, null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("Scan")
                            }
                            FilledTonalButton(onClick = { showAddDialog = true }, shape = RoundedCornerShape(999.dp)) {
                                Icon(Icons.Outlined.AddLink, null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("Add IP")
                            }
                        }
                    }
                }
            }

            // Nearby Devices
            item {
                PrismCard {
                    PrismSectionTitle(
                        title = "Nearby Devices (${devices.size})",
                        icon = Icons.Outlined.Devices,
                    )
                    Spacer(Modifier.height(8.dp))
                    if (devices.isEmpty()) {
                        Text(
                            if (running) "Looking for phones and computers running Prism or LocalSend on the same Wi-Fi…"
                            else "Turn on Prism Send above to discover nearby devices.",
                            color = p.textSecondary,
                            fontSize = 12.sp,
                        )
                    } else {
                        devices.forEach { d ->
                            val id = d.optString("id")
                            val checked = id in selectedDevices
                            Surface(
                                color = if (checked) p.accent.copy(alpha = 0.12f) else p.sunken,
                                shape = RoundedCornerShape(10.dp),
                                border = BorderStroke(1.dp, if (checked) p.accent.copy(alpha = 0.35f) else p.borderSubtle),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 3.dp)
                                    .clickable {
                                        selectedDevices = if (checked) selectedDevices - id else selectedDevices + id
                                    },
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Checkbox(
                                        checked = checked,
                                        onCheckedChange = { on ->
                                            selectedDevices = if (on) selectedDevices + id else selectedDevices - id
                                        },
                                    )
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            d.optString("alias", d.optString("ip")),
                                            color = p.textPrimary,
                                            fontWeight = FontWeight.Medium,
                                            fontSize = 14.sp,
                                        )
                                        Text(
                                            "${d.optString("ip")}:${d.optInt("port")} • ${d.optString("deviceType")}",
                                            color = p.textSecondary,
                                            fontSize = 11.sp,
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // Send Actions
            item {
                PrismCard(containerColor = p.bentoSky) {
                    PrismSectionTitle(
                        title = "Send to Selected",
                        icon = Icons.Outlined.Send,
                    )
                    Spacer(Modifier.height(12.dp))
                    Button(
                        onClick = { filePicker.launch(arrayOf("*/*")) },
                        enabled = running && selectedDevices.isNotEmpty(),
                        shape = RoundedCornerShape(999.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = p.inkPill, contentColor = p.onInkPill),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Icon(Icons.Outlined.AttachFile, null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Send Files", fontWeight = FontWeight.SemiBold)
                    }
                    Spacer(Modifier.height(10.dp))
                    OutlinedTextField(
                        value = textToSend,
                        onValueChange = { textToSend = it },
                        label = { Text("Send text or link") },
                        shape = RoundedCornerShape(16.dp),
                        colors = bentoFieldColors(),
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Spacer(Modifier.height(8.dp))
                    FilledTonalButton(
                        onClick = {
                            vm.sendFilesOrText(selectedDevices.toList(), emptyList(), textToSend)
                            textToSend = ""
                        },
                        enabled = running && selectedDevices.isNotEmpty() && textToSend.isNotBlank(),
                        shape = RoundedCornerShape(999.dp),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text("Send Text")
                    }
                }
            }

            if (transfers.isNotEmpty()) {
                item {
                    Text("Transfers", color = p.textPrimary, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                }
                items(transfers, key = { it.optString("id") }) { tr ->
                    val tid = tr.optString("id")
                    val state = tr.optString("state")
                    val done = tr.optLong("done", 0L)
                    val total = tr.optLong("total", 0L)
                    val peerAlias = tr.optJSONObject("device")?.optString("alias").orEmpty().ifBlank { "Device" }
                    val frac = if (total > 0) (done.toDouble() / total.toDouble()).toFloat().coerceIn(0f, 1f) else 0f
                    PrismCard(cornerRadius = 12.dp, contentPadding = PaddingValues(12.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    "${tr.optString("direction").uppercase()} • $peerAlias",
                                    color = p.textPrimary,
                                    fontWeight = FontWeight.Medium,
                                    fontSize = 13.sp,
                                )
                                Text(
                                    "$state • ${Format.bytes(done)} / ${Format.bytes(total)}",
                                    color = p.textSecondary,
                                    fontSize = 11.sp,
                                )
                            }
                            if (state == "transferring" || state == "waiting" || state == "needPin") {
                                IconButton(onClick = { vm.sendCancel(tid) }) {
                                    Icon(Icons.Outlined.Close, "Cancel", tint = p.danger)
                                }
                            }
                        }
                        Spacer(Modifier.height(6.dp))
                        LinearProgressIndicator(progress = { frac }, modifier = Modifier.fillMaxWidth())
                    }
                }
            }

            if (history.isNotEmpty()) {
                item {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            "History",
                            color = p.textPrimary,
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 14.sp,
                            modifier = Modifier.weight(1f),
                        )
                        TextButton(onClick = { vm.sendClearHistory() }) { Text("Clear") }
                    }
                }
                items(history.take(20)) { h ->
                    val names = dev.prism.manager.ui.jsonArrayToStringList(h.optJSONArray("names")).joinToString(", ")
                    val summary = h.optStr("text").ifBlank { names }.ifBlank { h.optStr("device") }
                    val okLabel = if (h.optBoolean("ok", true)) "Done" else "Failed"
                    PrismCard(cornerRadius = 12.dp, contentPadding = PaddingValues(11.dp)) {
                        Text(
                            summary,
                            color = p.textPrimary,
                            fontSize = 13.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            "${h.optString("direction")} • ${h.optString("device")} • $okLabel • ${Format.bytes(h.optLong("total"))}",
                            color = p.textSecondary,
                            fontSize = 11.sp,
                        )
                    }
                }
            }
        }
    }

    if (incoming != null) {
        val reqId = incoming.optString("id")
        val peer = incoming.optJSONObject("device")?.optStr("alias", "Nearby device") ?: "Nearby device"
        val files = jsonArrayToList(incoming.optJSONArray("files"))
        AlertDialog(
            onDismissRequest = {},
            title = { Text("Incoming from $peer") },
            text = {
                Column {
                    Text("${files.size} item(s):")
                    Spacer(Modifier.height(6.dp))
                    files.take(6).forEach { f ->
                        Text(
                            "• ${f.optString("name")} (${Format.bytes(f.optLong("size"))})",
                            fontSize = 12.sp,
                        )
                    }
                }
            },
            confirmButton = {
                Button(onClick = { vm.sendRespond(reqId, true) }) { Text("Accept") }
            },
            dismissButton = {
                TextButton(onClick = { vm.sendRespond(reqId, false) }) { Text("Decline") }
            },
        )
    }

    if (showAddDialog) {
        AlertDialog(
            onDismissRequest = { showAddDialog = false },
            title = { Text("Add Device by IP") },
            text = {
                OutlinedTextField(
                    value = manualAddress,
                    onValueChange = { manualAddress = it },
                    label = { Text("IP or IP:Port (e.g. 192.168.1.25)") },
                    singleLine = true,
                )
            },
            confirmButton = {
                Button(onClick = {
                    vm.sendAddDevice(manualAddress.trim())
                    showAddDialog = false
                }) { Text("Connect") }
            },
            dismissButton = {
                TextButton(onClick = { showAddDialog = false }) { Text("Cancel") }
            },
        )
    }
}
