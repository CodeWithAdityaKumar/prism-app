package dev.prism.manager.ui.screens

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.Settings
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.prism.manager.ui.Format
import dev.prism.manager.ui.PrismUiState
import dev.prism.manager.ui.PrismViewModel
import dev.prism.manager.ui.theme.LocalPrismPalette
import org.json.JSONObject

@Composable
fun SettingsScreen(
    ui: PrismUiState,
    vm: PrismViewModel,
) {
    val p = LocalPrismPalette.current
    val ctx = LocalContext.current
    val appearance = ui.settings.optJSONObject("appearance") ?: JSONObject()
    val downloads = ui.settings.optJSONObject("downloads") ?: JSONObject()
    val connection = ui.settings.optJSONObject("connection") ?: JSONObject()
    val archives = ui.settings.optJSONObject("archives") ?: JSONObject()
    val clipboard = ui.settings.optJSONObject("clipboard") ?: JSONObject()
    val hf = ui.settings.optJSONObject("huggingFace") ?: JSONObject()
    val proxy = ui.settings.optJSONObject("proxy") ?: JSONObject()

    val theme = appearance.optString("theme", "system")
    val accent = appearance.optString("accent", "prism")
    var defaultDir by remember(downloads) { mutableStateOf(downloads.optString("defaultDir", "")) }
    var maxConns by remember(downloads) { mutableStateOf(downloads.optInt("defaultConnections", 8).toString()) }
    var maxSimultaneous by remember(downloads) { mutableStateOf(downloads.optInt("maxSimultaneous", 0).toString()) }
    var speedLimitMb by remember(downloads) {
        val bps = downloads.optLong("speedLimit", 0L)
        mutableStateOf(if (bps > 0) (bps / (1024L * 1024L)).toString() else "0")
    }
    var hfToken by remember(hf) { mutableStateOf(hf.optString("token", "")) }
    var hfEndpoint by remember(hf) { mutableStateOf(hf.optString("endpoint", "")) }
    var proxyAddress by remember(proxy) { mutableStateOf(proxy.optString("address", "")) }
    var proxyMode by remember(proxy) { mutableStateOf(proxy.optString("mode", "system")) }

    val hasAllFilesAccess = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
        Environment.isExternalStorageManager()
    } else true

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .background(p.canvas),
        contentPadding = PaddingValues(14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (!hasAllFilesAccess && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            item {
                Surface(color = p.warning.copy(alpha = 0.14f), shape = RoundedCornerShape(14.dp)) {
                    Column(modifier = Modifier.padding(14.dp)) {
                        Text("Storage Permission Recommended", color = p.warning, fontWeight = FontWeight.Bold)
                        Spacer(Modifier.height(4.dp))
                        Text(
                            "Grant All Files Access so Prism can write multi-segment downloads directly to /storage/emulated/0/Download.",
                            color = p.textPrimary,
                            fontSize = 12.sp,
                        )
                        Spacer(Modifier.height(8.dp))
                        Button(onClick = {
                            runCatching {
                                val intent = Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION).apply {
                                    data = Uri.parse("package:${ctx.packageName}")
                                }
                                ctx.startActivity(intent)
                            }
                        }) {
                            Text("Grant All Files Access")
                        }
                    }
                }
            }
        }

        // Appearance
        item {
            Surface(color = p.raised, shape = RoundedCornerShape(14.dp)) {
                Column(modifier = Modifier.padding(14.dp)) {
                    Text("Appearance", color = p.textPrimary, fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
                    Spacer(Modifier.height(8.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf("system" to "System", "dark" to "Dark", "light" to "Light").forEach { (k, label) ->
                            FilterChip(
                                selected = theme == k,
                                onClick = {
                                    vm.updateSettings(JSONObject().put("appearance", JSONObject().put("theme", k)))
                                },
                                label = { Text(label) },
                            )
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                    Row(
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        listOf("prism", "cyan", "emerald", "amber", "rose", "graphite").forEach { a ->
                            FilterChip(
                                selected = accent == a,
                                onClick = {
                                    vm.updateSettings(JSONObject().put("appearance", JSONObject().put("accent", a)))
                                },
                                label = { Text(a.replaceFirstChar { it.uppercase() }) },
                            )
                        }
                    }
                }
            }
        }

        // Downloads & Engine
        item {
            Surface(color = p.raised, shape = RoundedCornerShape(14.dp)) {
                Column(modifier = Modifier.padding(14.dp)) {
                    Text("Downloads & Engine", color = p.textPrimary, fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
                    Spacer(Modifier.height(8.dp))
                    OutlinedTextField(
                        value = defaultDir,
                        onValueChange = { defaultDir = it },
                        label = { Text("Default download folder") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Spacer(Modifier.height(8.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(
                            value = maxConns,
                            onValueChange = { maxConns = it },
                            label = { Text("Connections (1-32)") },
                            singleLine = true,
                            modifier = Modifier.weight(1f),
                        )
                        OutlinedTextField(
                            value = maxSimultaneous,
                            onValueChange = { maxSimultaneous = it },
                            label = { Text("Parallel jobs") },
                            singleLine = true,
                            modifier = Modifier.weight(1f),
                        )
                        OutlinedTextField(
                            value = speedLimitMb,
                            onValueChange = { speedLimitMb = it },
                            label = { Text("Limit MB/s") },
                            singleLine = true,
                            modifier = Modifier.weight(1f),
                        )
                    }
                    Spacer(Modifier.height(8.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Auto-extract finished archives", color = p.textPrimary, modifier = Modifier.weight(1f), fontSize = 13.sp)
                        Switch(
                            checked = archives.optBoolean("autoExtract", false),
                            onCheckedChange = { on ->
                                vm.updateSettings(JSONObject().put("archives", JSONObject().put("autoExtract", on)))
                            },
                        )
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Clipboard URL monitor (on focus)", color = p.textPrimary, modifier = Modifier.weight(1f), fontSize = 13.sp)
                        Switch(
                            checked = clipboard.optBoolean("enabled", true),
                            onCheckedChange = { on ->
                                vm.updateSettings(JSONObject().put("clipboard", JSONObject().put("enabled", on)))
                            },
                        )
                    }
                    Spacer(Modifier.height(8.dp))
                    Button(
                        onClick = {
                            val conns = maxConns.toIntOrNull()?.coerceIn(1, 32) ?: 8
                            val sim = maxSimultaneous.toIntOrNull()?.coerceIn(0, 20) ?: 0
                            val mb = speedLimitMb.toLongOrNull()?.coerceAtLeast(0L) ?: 0L
                            vm.updateSettings(
                                JSONObject().put(
                                    "downloads",
                                    JSONObject()
                                        .put("defaultDir", defaultDir.trim())
                                        .put("defaultConnections", conns)
                                        .put("maxSimultaneous", sim)
                                        .put("speedLimit", mb * 1024L * 1024L)
                                )
                            )
                            vm.showToast("Saved download settings")
                        },
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text("Save Engine Settings")
                    }
                }
            }
        }

        // Proxy & Hugging Face
        item {
            Surface(color = p.raised, shape = RoundedCornerShape(14.dp)) {
                Column(modifier = Modifier.padding(14.dp)) {
                    Text("Proxy & Hugging Face", color = p.textPrimary, fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
                    Spacer(Modifier.height(8.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf("none", "system", "http", "socks5").forEach { m ->
                            FilterChip(selected = proxyMode == m, onClick = { proxyMode = m }, label = { Text(m.uppercase()) })
                        }
                    }
                    if (proxyMode == "http" || proxyMode == "socks5") {
                        Spacer(Modifier.height(6.dp))
                        OutlinedTextField(
                            value = proxyAddress,
                            onValueChange = { proxyAddress = it },
                            label = { Text("Proxy address (host:port)") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                    Spacer(Modifier.height(8.dp))
                    OutlinedTextField(
                        value = hfEndpoint,
                        onValueChange = { hfEndpoint = it },
                        label = { Text("HF Mirror (blank = huggingface.co)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Spacer(Modifier.height(6.dp))
                    OutlinedTextField(
                        value = hfToken,
                        onValueChange = { hfToken = it },
                        label = { Text("HF Access Token (for gated models)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Spacer(Modifier.height(8.dp))
                    Button(
                        onClick = {
                            vm.updateSettings(
                                JSONObject()
                                    .put(
                                        "proxy",
                                        JSONObject()
                                            .put("mode", proxyMode)
                                            .put("address", proxyAddress.trim())
                                    )
                                    .put(
                                        "huggingFace",
                                        JSONObject()
                                            .put("endpoint", hfEndpoint.trim())
                                            .put("token", hfToken.trim())
                                    )
                            )
                            vm.showToast("Saved network & Hugging Face settings")
                        },
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text("Save Network & HF")
                    }
                }
            }
        }

        // Embedded Video Engines & Diagnostics
        item {
            Surface(color = p.raised, shape = RoundedCornerShape(14.dp)) {
                Column(modifier = Modifier.padding(14.dp)) {
                    Text("Video Engines & Diagnostics", color = p.textPrimary, fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
                    Spacer(Modifier.height(6.dp))
                    val ts = ui.toolStatus
                    val ytdlpVer = ts?.optJSONObject("ytDlp")?.optString("version").orEmpty().ifBlank { "Embedded" }
                    val ffVer = ts?.optJSONObject("ffmpeg")?.optString("version").orEmpty().ifBlank { "Embedded" }
                    Text("yt-dlp: $ytdlpVer", color = p.textSecondary, fontSize = 12.sp)
                    Text("ffmpeg / ffprobe: $ffVer", color = p.textSecondary, fontSize = 12.sp)
                    Text("Prism v${ui.version} • Android ARM64", color = p.textTertiary, fontSize = 12.sp)
                    Spacer(Modifier.height(10.dp))
                    OutlinedButton(
                        onClick = { vm.exportDiagnostics() },
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text("Export Diagnostics ZIP")
                    }
                }
            }
        }
    }
}
