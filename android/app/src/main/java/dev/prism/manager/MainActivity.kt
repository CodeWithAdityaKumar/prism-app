package dev.prism.manager

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import dev.prism.manager.ui.PrismViewModel
import dev.prism.manager.ui.screens.*
import dev.prism.manager.ui.sheets.*
import dev.prism.manager.ui.theme.LocalPrismPalette
import dev.prism.manager.ui.theme.PrismTheme

class MainActivity : ComponentActivity() {
    private val vm: PrismViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        vm.handleIncomingIntent(intent)

        setContent {
            val ui by vm.ui.collectAsState()
            val appearance = ui.settings.optJSONObject("appearance")
            val themePref = appearance?.optString("theme", "system") ?: "system"
            val accent = appearance?.optString("accent", "prism") ?: "prism"
            val customAccent = appearance?.optString("customAccent", "") ?: ""

            PrismTheme(themePref = themePref, accentName = accent, customAccent = customAccent) {
                PrismAppScaffold(ui = ui, vm = vm)
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        vm.handleIncomingIntent(intent)
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) {
            vm.checkClipboardOnFocus()
        }
    }
}

@Composable
private fun PrismAppScaffold(
    ui: dev.prism.manager.ui.PrismUiState,
    vm: PrismViewModel,
) {
    val p = LocalPrismPalette.current
    val ctx = LocalContext.current
    val snackbarHostState = remember { SnackbarHostState() }

    var showAddUrl by remember { mutableStateOf(false) }
    var showBatchCreate by remember { mutableStateOf(false) }
    var showTorrentUrl by remember { mutableStateOf(false) }
    var torrentUrlInput by remember { mutableStateOf("") }
    var showHuggingFace by remember { mutableStateOf(false) }
    var passwordPromptItemId by remember { mutableStateOf<String?>(null) }
    var archivePassword by remember { mutableStateOf("") }

    val torrentFilePicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) vm.openTorrentUri(uri)
    }

    val notifPermLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { _ -> }

    LaunchedEffect(Unit) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                ctx,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) {
                notifPermLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
    }

    LaunchedEffect(ui.toast) {
        val msg = ui.toast ?: return@LaunchedEffect
        snackbarHostState.showSnackbar(msg)
        vm.clearToast()
    }

    Scaffold(
        containerColor = p.canvas,
        snackbarHost = { SnackbarHost(snackbarHostState) },
        bottomBar = {
            NavigationBar(containerColor = p.base) {
                NavigationBarItem(
                    selected = ui.activeTab == 0,
                    onClick = { vm.selectTab(0) },
                    icon = { Icon(Icons.Outlined.Download, null) },
                    label = { Text("Downloads", maxLines = 1, softWrap = false, fontSize = 11.sp) },
                )
                NavigationBarItem(
                    selected = ui.activeTab == 1,
                    onClick = { vm.selectTab(1) },
                    icon = { Icon(Icons.Outlined.OndemandVideo, null) },
                    label = { Text("Video", maxLines = 1, softWrap = false, fontSize = 11.sp) },
                )
                NavigationBarItem(
                    selected = ui.activeTab == 2,
                    onClick = { vm.selectTab(2) },
                    icon = { Icon(Icons.Outlined.NearMe, null) },
                    label = { Text("Send", maxLines = 1, softWrap = false, fontSize = 11.sp) },
                )
                NavigationBarItem(
                    selected = ui.activeTab == 3,
                    onClick = { vm.selectTab(3) },
                    icon = { Icon(Icons.Outlined.Build, null) },
                    label = { Text("Tools", maxLines = 1, softWrap = false, fontSize = 11.sp) },
                )
                NavigationBarItem(
                    selected = ui.activeTab == 4,
                    onClick = { vm.selectTab(4) },
                    icon = { Icon(Icons.Outlined.Settings, null) },
                    label = { Text("Settings", maxLines = 1, softWrap = false, fontSize = 11.sp) },
                )
            }
        },
    ) { padding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
        ) {
            val crashToShow = ui.error ?: ui.previousCrash
            when {
                crashToShow != null -> {
                    val clipboard = LocalClipboardManager.current
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Text(
                            if (ui.error != null) "Prism failed to start" else "Previous crash report captured",
                            style = MaterialTheme.typography.titleMedium,
                            color = p.danger,
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(onClick = {
                                clipboard.setText(AnnotatedString(crashToShow))
                                vm.showToast("Error copied to clipboard")
                            }) {
                                Text("Copy Error")
                            }
                            if (ui.error != null) {
                                OutlinedButton(onClick = { vm.retryBootstrap() }) {
                                    Text("Retry")
                                }
                            } else {
                                OutlinedButton(onClick = { vm.dismissPreviousCrash() }) {
                                    Text("Continue")
                                }
                            }
                        }
                        Surface(
                            color = p.raised,
                            shape = MaterialTheme.shapes.medium,
                            modifier = Modifier
                                .fillMaxWidth()
                                .weight(1f),
                        ) {
                            Text(
                                text = crashToShow,
                                color = p.textSecondary,
                                fontFamily = FontFamily.Monospace,
                                fontSize = 11.sp,
                                modifier = Modifier
                                    .verticalScroll(rememberScrollState())
                                    .padding(12.dp),
                            )
                        }
                    }
                }
                !ui.ready -> {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            CircularProgressIndicator(color = p.accent)
                            Spacer(Modifier.height(12.dp))
                            Text(ui.initStage, color = p.textSecondary)
                        }
                    }
                }
                else -> {
                    when (ui.activeTab) {
                        0 -> DownloadsScreen(
                            ui = ui,
                            vm = vm,
                            onOpenAddUrl = { showAddUrl = true },
                            onOpenBatch = { showBatchCreate = true },
                            onOpenTorrent = { torrentUrlInput = ""; showTorrentUrl = true },
                            onOpenHuggingFace = { showHuggingFace = true },
                            onPickTorrentFile = { torrentFilePicker.launch(arrayOf("application/x-bittorrent", "*/*")) },
                            onAskArchivePassword = { id -> archivePassword = ""; passwordPromptItemId = id },
                        )
                        1 -> VideoAndBrowserScreen(ui = ui, vm = vm)
                        2 -> SendScreen(ui = ui, vm = vm)
                        3 -> ToolsScreen(ui = ui, vm = vm)
                        else -> SettingsScreen(ui = ui, vm = vm)
                    }
                }
            }
        }
    }

    // Active Modal Dialogs
    if (showAddUrl) {
        AddUrlDialog(
            onDismiss = { showAddUrl = false },
            onSubmit = { url, ref, user, pass ->
                if (url.trim().startsWith("magnet:", ignoreCase = true)) {
                    vm.inspectTorrentUrl(url.trim())
                } else {
                    vm.addUrl(url, referer = ref, username = user, password = pass)
                }
            },
        )
    }

    if (showBatchCreate) {
        BatchCreateDialog(onDismiss = { showBatchCreate = false }, vm = vm)
    }

    if (showTorrentUrl) {
        AlertDialog(
            onDismissRequest = { showTorrentUrl = false },
            title = { Text("Add Torrent") },
            text = {
                OutlinedTextField(
                    value = torrentUrlInput,
                    onValueChange = { torrentUrlInput = it },
                    label = { Text("magnet:?xt=... or .torrent URL") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        vm.inspectTorrentUrl(torrentUrlInput.trim())
                        showTorrentUrl = false
                    },
                    enabled = torrentUrlInput.isNotBlank(),
                ) { Text("Inspect") }
            },
            dismissButton = {
                TextButton(onClick = { showTorrentUrl = false }) { Text("Cancel") }
            },
        )
    }

    if (showHuggingFace) {
        HuggingFaceDialog(ui = ui, vm = vm, onDismiss = { showHuggingFace = false })
    }

    ui.captures.values.firstOrNull()?.let { cap ->
        CaptureDialog(capture = cap, ui = ui, vm = vm)
    }

    ui.batches.values.firstOrNull()?.let { batch ->
        BatchConfirmDialog(batch = batch, vm = vm)
    }

    ui.torrentInspect?.let { ti ->
        TorrentDialog(inspect = ti, vm = vm)
    }

    ui.activeDetails?.let { details ->
        DetailsDialog(details = details, vm = vm)
    }

    passwordPromptItemId?.let { id ->
        AlertDialog(
            onDismissRequest = { passwordPromptItemId = null },
            title = { Text("Archive Password") },
            text = {
                OutlinedTextField(
                    value = archivePassword,
                    onValueChange = { archivePassword = it },
                    label = { Text("Enter password") },
                    singleLine = true,
                )
            },
            confirmButton = {
                Button(onClick = {
                    val pass = archivePassword
                    passwordPromptItemId = null
                    vm.extractArchive(id, password = pass) {
                        vm.showToast("Incorrect password")
                    }
                }) { Text("Extract") }
            },
            dismissButton = {
                TextButton(onClick = { passwordPromptItemId = null }) { Text("Cancel") }
            },
        )
    }
}
