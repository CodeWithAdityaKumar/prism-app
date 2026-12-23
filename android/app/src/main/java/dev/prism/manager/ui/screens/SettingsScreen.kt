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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.prism.manager.ui.PrismUiState
import dev.prism.manager.ui.PrismViewModel
import dev.prism.manager.ui.components.BentoPillChip
import dev.prism.manager.ui.components.PrismCard
import dev.prism.manager.ui.components.PrismScreenHeader
import dev.prism.manager.ui.components.PrismSectionTitle
import dev.prism.manager.ui.components.bentoFieldColors
import dev.prism.manager.ui.theme.LocalPrismPalette
import dev.prism.manager.ui.theme.accentColorFor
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

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(p.canvas)
    ) {
        PrismScreenHeader(
            title = "Settings",
            subtitle = "Prism v${ui.version} • Android ARM64",
            icon = Icons.Outlined.Settings,
        )

        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 6.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (!hasAllFilesAccess && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                item {
                    PrismCard(containerColor = p.bentoButter) {
                        PrismSectionTitle(
                            title = "Storage Permission Recommended",
                            icon = Icons.Outlined.FolderOpen,
                            accentColor = p.warning,
                        )
                        Spacer(Modifier.height(8.dp))
                        Text(
                            "Grant All Files Access so Prism can write downloads directly to /storage/emulated/0/Download.",
                            color = p.textPrimary,
                            fontSize = 12.sp,
                        )
                        Spacer(Modifier.height(10.dp))
                        Button(
                            onClick = {
                                runCatching {
                                    val intent = Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION).apply {
                                        data = Uri.parse("package:${ctx.packageName}")
                                    }
                                    ctx.startActivity(intent)
                                }
                            },
                            shape = RoundedCornerShape(999.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = p.inkPill, contentColor = p.onInkPill),
                        ) {
                            Text("Grant Access")
                        }
                    }
                }
            }

            // Appearance
            item {
                PrismCard {
                    PrismSectionTitle(
                        title = "Appearance",
                        subtitle = "Theme mode & accent spectrum",
                        icon = Icons.Outlined.Palette,
                    )
                    Spacer(Modifier.height(12.dp))
                    Row(
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        listOf("system" to "System", "dark" to "Dark", "light" to "Light").forEach { (k, label) ->
                            BentoPillChip(
                                label = label,
                                selected = theme == k,
                                onClick = {
                                    vm.updateSettings(JSONObject().put("appearance", JSONObject().put("theme", k)))
                                },
                            )
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                    Row(
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        listOf("prism", "cyan", "emerald", "amber", "rose", "graphite").forEach { a ->
                            BentoPillChip(
                                label = a.replaceFirstChar { it.uppercase() },
                                selected = accent == a,
                                leadingDotColor = accentColorFor(a),
                                onClick = {
                                    vm.updateSettings(JSONObject().put("appearance", JSONObject().put("accent", a)))
                                },
                            )
                        }
                    }
                }
            }

            // Downloads & Engine (clean 2-column layout so labels never wrap)
            item {
                PrismCard {
                    PrismSectionTitle(
                        title = "Downloads & Engine",
                        icon = Icons.Outlined.Speed,
                    )
                    Spacer(Modifier.height(12.dp))
                    OutlinedTextField(
                        value = defaultDir,
                        onValueChange = { defaultDir = it },
                        label = { Text("Default download folder", maxLines = 1) },
                        singleLine = true,
                        shape = RoundedCornerShape(16.dp),
                        colors = bentoFieldColors(),
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Spacer(Modifier.height(10.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        OutlinedTextField(
                            value = maxConns,
                            onValueChange = { maxConns = it },
                            label = { Text("Connections (1–32)", maxLines = 1) },
                            singleLine = true,
                            shape = RoundedCornerShape(16.dp),
                            colors = bentoFieldColors(),
                            modifier = Modifier.weight(1f),
                        )
                        OutlinedTextField(
                            value = maxSimultaneous,
                            onValueChange = { maxSimultaneous = it },
                            label = { Text("Parallel jobs", maxLines = 1) },
                            singleLine = true,
                            shape = RoundedCornerShape(16.dp),
                            colors = bentoFieldColors(),
                            modifier = Modifier.weight(1f),
                        )
                    }
                    Spacer(Modifier.height(10.dp))
                    OutlinedTextField(
                        value = speedLimitMb,
                        onValueChange = { speedLimitMb = it },
                        label = { Text("Speed limit MB/s (0 = unlimited)", maxLines = 1) },
                        singleLine = true,
                        shape = RoundedCornerShape(16.dp),
                        colors = bentoFieldColors(),
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Spacer(Modifier.height(10.dp))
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
                        Text("Clipboard URL monitor", color = p.textPrimary, modifier = Modifier.weight(1f), fontSize = 13.sp)
                        Switch(
                            checked = clipboard.optBoolean("enabled", true),
                            onCheckedChange = { on ->
                                vm.updateSettings(JSONObject().put("clipboard", JSONObject().put("enabled", on)))
                            },
                        )
                    }
                    Spacer(Modifier.height(10.dp))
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
                        shape = RoundedCornerShape(999.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = p.inkPill, contentColor = p.onInkPill),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text("Save Engine Settings", fontWeight = FontWeight.SemiBold)
                    }
                }
            }

            // Proxy & Hugging Face (scrollable single-line mode pills -> zero SOCKS5 wrap)
            item {
                PrismCard {
                    PrismSectionTitle(
                        title = "Proxy & Hugging Face",
                        icon = Icons.Outlined.Hub,
                    )
                    Spacer(Modifier.height(12.dp))
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        listOf("none", "system", "http", "socks5").forEach { m ->
                            BentoPillChip(
                                label = m.uppercase(),
                                selected = proxyMode == m,
                                onClick = { proxyMode = m },
                            )
                        }
                    }
                    if (proxyMode == "http" || proxyMode == "socks5") {
                        Spacer(Modifier.height(10.dp))
                        OutlinedTextField(
                            value = proxyAddress,
                            onValueChange = { proxyAddress = it },
                            label = { Text("Proxy address (host:port)", maxLines = 1) },
                            singleLine = true,
                            shape = RoundedCornerShape(16.dp),
                            colors = bentoFieldColors(),
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                    Spacer(Modifier.height(10.dp))
                    OutlinedTextField(
                        value = hfEndpoint,
                        onValueChange = { hfEndpoint = it },
                        label = { Text("HF Mirror URL (optional)", maxLines = 1) },
                        singleLine = true,
                        shape = RoundedCornerShape(16.dp),
                        colors = bentoFieldColors(),
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Spacer(Modifier.height(10.dp))
                    OutlinedTextField(
                        value = hfToken,
                        onValueChange = { hfToken = it },
                        label = { Text("HF Access Token (optional)", maxLines = 1) },
                        singleLine = true,
                        shape = RoundedCornerShape(16.dp),
                        colors = bentoFieldColors(),
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Spacer(Modifier.height(12.dp))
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
                        shape = RoundedCornerShape(999.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = p.inkPill, contentColor = p.onInkPill),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text("Save Network & HF", fontWeight = FontWeight.SemiBold)
                    }
                }
            }

            // Video Engines & Diagnostics (Bento Sky Card)
            item {
                val ts = ui.toolStatus
                val ytdlpVer = ts?.optJSONObject("ytDlp")?.optString("version").orEmpty().ifBlank { "Embedded" }
                val ffVer = ts?.optJSONObject("ffmpeg")?.optString("version").orEmpty().ifBlank { "Embedded" }
                PrismCard(containerColor = p.bentoSky) {
                    PrismSectionTitle(
                        title = "Diagnostics",
                        subtitle = "Embedded media engines",
                        icon = Icons.Outlined.Memory,
                    )
                    Spacer(Modifier.height(12.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        PrismCard(
                            containerColor = if (p.isDark) p.overlay else androidx.compose.ui.graphics.Color.White.copy(alpha = 0.72f),
                            cornerRadius = 18.dp,
                            contentPadding = PaddingValues(12.dp),
                            modifier = Modifier.weight(1f),
                        ) {
                            Text("yt-dlp", color = p.textSecondary, fontSize = 11.sp)
                            Spacer(Modifier.height(2.dp))
                            Text(ytdlpVer, color = p.textPrimary, fontWeight = FontWeight.Bold, fontSize = 15.sp, maxLines = 1)
                        }
                        PrismCard(
                            containerColor = if (p.isDark) p.overlay else androidx.compose.ui.graphics.Color.White.copy(alpha = 0.72f),
                            cornerRadius = 18.dp,
                            contentPadding = PaddingValues(12.dp),
                            modifier = Modifier.weight(1f),
                        ) {
                            Text("FFmpeg", color = p.textSecondary, fontSize = 11.sp)
                            Spacer(Modifier.height(2.dp))
                            Text(ffVer, color = p.textPrimary, fontWeight = FontWeight.Bold, fontSize = 15.sp, maxLines = 1)
                        }
                    }
                    Spacer(Modifier.height(12.dp))
                    Button(
                        onClick = { vm.exportDiagnostics() },
                        shape = RoundedCornerShape(999.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = p.inkPill, contentColor = p.onInkPill),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Icon(Icons.Outlined.BugReport, null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Export Diagnostics ZIP", fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        }
    }
}
