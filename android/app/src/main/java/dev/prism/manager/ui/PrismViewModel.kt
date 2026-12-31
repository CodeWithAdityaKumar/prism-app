package dev.prism.manager.ui

import android.app.Application
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.media.MediaCodecList
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.OpenableColumns
import android.webkit.MimeTypeMap
import androidx.core.content.FileProvider
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import dev.prism.manager.PrismApplication
import dev.prism.manager.core.CloudLinkResolver
import dev.prism.manager.core.PrismBridge
import dev.prism.manager.ui.player.MediaAudioOption
import dev.prism.manager.ui.player.MediaKind
import dev.prism.manager.ui.player.MediaSubtitleTrack
import dev.prism.manager.ui.player.MediaViewerSupport
import dev.prism.manager.ui.player.MediaViewerTarget
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale

data class PrismUiState(
    val ready: Boolean = false,
    val initStage: String = "Starting Prism engine…",
    val error: String? = null,
    val previousCrash: String? = null,
    val version: String = "1.4.4",
    val dataDir: String = "",
    val items: List<JSONObject> = emptyList(),
    val progress: Map<String, JSONObject> = emptyMap(),
    val categories: List<JSONObject> = emptyList(),
    val queues: List<JSONObject> = emptyList(),
    val settings: JSONObject = JSONObject(),
    val grabberProjects: List<JSONObject> = emptyList(),
    val grabberLive: Map<String, GrabberLiveState> = emptyMap(),
    val mediaJobs: List<JSONObject> = emptyList(),
    val captures: Map<String, JSONObject> = emptyMap(),
    val zipProgress: Map<String, JSONObject> = emptyMap(),
    val batches: Map<String, JSONObject> = emptyMap(),
    val videos: Map<String, JSONObject> = emptyMap(),
    val sendSnapshot: JSONObject? = null,
    val statistics: JSONObject? = null,
    val toolStatus: JSONObject? = null,
    val activeDetails: JSONObject? = null,
    val torrentInspect: TorrentInspectUi? = null,
    val videoTab: VideoTabState = VideoTabState(),
    val mirrorResolver: MirrorResolverState = MirrorResolverState(),
    val viewerTarget: MediaViewerTarget? = null,
    val browserNavigateUrl: String? = null,
    val toast: String? = null,
    val activeTab: Int = 0, // 0=Downloads, 1=Video/Browser, 2=Send, 3=Tools, 4=Settings
    val filterMode: String = "all", // all, active, paused, completed, trash, or cat:<id> / q:<id>
    val searchQuery: String = "",
    val lastClipboardPrompted: String = "",
)

data class VideoTabState(
    val urlInput: String = "",
    val probing: Boolean = false,
    val probeError: String? = null,
    val probeResult: JSONObject? = null,
    val playlistFilter: String = "",
    val expandedEntryUrl: String? = null,
    val entryProbes: Map<String, JSONObject> = emptyMap(),
    val entryErrors: Map<String, String> = emptyMap(),
    val entryLoading: Set<String> = emptySet(),
)

data class MirrorResolverState(
    val visible: Boolean = false,
    val inputUrl: String = "",
    val resolving: Boolean = false,
    val progressStep: String = "",
    val error: String? = null,
    val result: CloudLinkResolver.ResolvedLinkBundle? = null,
)

data class GrabberLiveState(
    val pages: Int = 0,
    val queued: Int = 0,
    val files: List<JSONObject> = emptyList(),
    val finished: Boolean = false,
)

data class TorrentInspectUi(
    val source: JSONObject,
    val meta: JSONObject,
)

class PrismViewModel(application: Application) : AndroidViewModel(application) {
    private val _ui = MutableStateFlow(PrismUiState())
    val ui: StateFlow<PrismUiState> = _ui.asStateFlow()

    private var detailsPollJob: Job? = null

    init {
        val crash = PrismApplication.readCrashLog(application)
        if (crash != null) {
            _ui.update { it.copy(previousCrash = crash) }
        }
        observeEvents()
        viewModelScope.launch {
            bootstrap()
        }
    }

    fun dismissPreviousCrash() {
        PrismApplication.clearCrashLog(getApplication())
        _ui.update { it.copy(previousCrash = null) }
    }

    fun retryBootstrap() {
        viewModelScope.launch {
            _ui.update { it.copy(error = null, ready = false, initStage = "Retrying startup…") }
            bootstrap()
        }
    }

    private suspend fun bootstrap() {
        runCatching {
            PrismBridge.ensureInitialized(getApplication()) { stage ->
                _ui.update { it.copy(initStage = stage) }
            }
            val boot = PrismBridge.invokeJson("bootstrap")
            val items = jsonArrayToList(boot.optJSONArray("items"))
            val categories = jsonArrayToList(boot.optJSONArray("categories"))
            val queues = jsonArrayToList(boot.optJSONArray("queues"))
            val grabbers = jsonArrayToList(boot.optJSONArray("grabberProjects"))
            val capturesList = jsonArrayToList(boot.optJSONArray("captures"))
            val capturesMap = capturesList.associateBy { it.optString("id") }
            val jobs = runCatching { jsonArrayToList(PrismBridge.invokeArray("mediaJobs")) }.getOrDefault(emptyList())
            _ui.update {
                it.copy(
                    ready = true,
                    error = null,
                    version = boot.optString("version", "1.4.2"),
                    dataDir = boot.optString("dataDir", ""),
                    items = items,
                    categories = categories,
                    queues = queues,
                    settings = boot.optJSONObject("settings") ?: JSONObject(),
                    grabberProjects = grabbers,
                    mediaJobs = jobs,
                    captures = capturesMap,
                )
            }
            refreshTools()
            PrismBridge.pythonWarning?.let { warn ->
                showToast("yt-dlp init warning: $warn")
            }
        }.onFailure { err ->
            _ui.update {
                it.copy(
                    error = "${err.javaClass.simpleName}: ${err.message ?: "Failed to start Prism"}\n\n${err.stackTraceToString()}"
                )
            }
        }
    }

    private fun observeEvents() {
        viewModelScope.launch {
            PrismBridge.coreEvents.collect { ev ->
                handleCoreEvent(ev)
            }
        }
        viewModelScope.launch {
            PrismBridge.sendEvents.collect { ev ->
                handleSendEvent(ev)
            }
        }
    }

    private fun handleCoreEvent(ev: JSONObject) {
        val type = ev.optString("type")
        val payload = ev.opt("payload")
        when (type) {
            "itemsAdded" -> {
                val added = jsonArrayToList(payload as? JSONArray)
                _ui.update { st ->
                    val map = st.items.associateBy { it.optString("id") }.toMutableMap()
                    added.forEach { map[it.optString("id")] = it }
                    st.copy(items = map.values.sortedByDescending { it.optLong("addedAt") })
                }
            }
            "itemUpdated", "completed", "failed" -> {
                val item = payload as? JSONObject ?: return
                val id = item.optString("id")
                _ui.update { st ->
                    val list = st.items.toMutableList()
                    val idx = list.indexOfFirst { it.optString("id") == id }
                    if (idx >= 0) list[idx] = item else list.add(0, item)
                    val progress = st.progress.toMutableMap()
                    if (!isActiveStatus(item.optString("status"))) {
                        progress.remove(id)
                    }
                    st.copy(items = list, progress = progress)
                }
                if (type == "completed") {
                    showToast("Completed: ${item.optString("fileName")}")
                } else if (type == "failed") {
                    showToast("Failed: ${item.optString("fileName")}")
                }
            }
            "itemsRemoved" -> {
                val ids = jsonArrayToStringList(payload as? JSONArray).toSet()
                _ui.update { st ->
                    st.copy(
                        items = st.items.filterNot { it.optString("id") in ids },
                        progress = st.progress - ids,
                    )
                }
            }
            "progress" -> {
                val arr = payload as? JSONArray ?: return
                _ui.update { st ->
                    val map = st.progress.toMutableMap()
                    for (i in 0 until arr.length()) {
                        val p = arr.optJSONObject(i) ?: continue
                        map[p.optString("id")] = p
                    }
                    st.copy(progress = map)
                }
            }
            "queuesChanged" -> {
                _ui.update { it.copy(queues = jsonArrayToList(payload as? JSONArray)) }
            }
            "categoriesChanged" -> {
                _ui.update { it.copy(categories = jsonArrayToList(payload as? JSONArray)) }
            }
            "settingsChanged" -> {
                val s = payload as? JSONObject ?: return
                _ui.update { it.copy(settings = s) }
            }
            "captureRequested", "captureUpdated" -> {
                val c = payload as? JSONObject ?: return
                _ui.update { st ->
                    st.copy(captures = st.captures + (c.optString("id") to c))
                }
            }
            "zipProgress" -> {
                val z = payload as? JSONObject ?: return
                val key = "${z.optString("captureId")}:${z.optInt("index")}"
                _ui.update { st -> st.copy(zipProgress = st.zipProgress + (key to z)) }
            }
            "batchRequested" -> {
                val b = payload as? JSONObject ?: return
                _ui.update { st ->
                    st.copy(batches = st.batches + (b.optString("id") to b))
                }
            }
            "videoRequested" -> {
                val v = payload as? JSONObject ?: return
                val vUrl = v.optStr("url")
                if (vUrl.isNotBlank() && _ui.value.videoTab.urlInput != vUrl) {
                    openUrlInVideoTab(vUrl)
                }
            }
            "openTorrent" -> {
                val source = (payload as? JSONObject)?.optString("source") ?: return
                inspectTorrentUrl(source)
            }
            "clipboardUrls" -> {
                val urls = jsonArrayToStringList(payload as? JSONArray)
                if (urls.isNotEmpty()) {
                    addUrl(urls.first())
                }
            }
            "grabber" -> {
                val obj = payload as? JSONObject ?: return
                val pid = obj.optString("projectId")
                val evObj = obj.optJSONObject("event") ?: return
                val evType = evObj.optString("type")
                _ui.update { st ->
                    val prev = st.grabberLive[pid] ?: GrabberLiveState()
                    val next = when (evType) {
                        "pageVisited" -> prev.copy(
                            pages = evObj.optInt("pages", prev.pages),
                            queued = evObj.optInt("queued", prev.queued),
                        )
                        "fileFound" -> {
                            val file = evObj.optJSONObject("file")
                            if (file != null) prev.copy(files = prev.files + file) else prev
                        }
                        "finished" -> prev.copy(
                            pages = evObj.optInt("pages", prev.pages),
                            finished = true,
                        )
                        else -> prev
                    }
                    st.copy(grabberLive = st.grabberLive + (pid to next))
                }
                if (evType == "finished") {
                    refreshGrabbers()
                }
            }
            "mediaJob" -> {
                val job = payload as? JSONObject ?: return
                val id = job.optString("id")
                _ui.update { st ->
                    val list = st.mediaJobs.toMutableList()
                    val idx = list.indexOfFirst { it.optString("id") == id }
                    if (idx >= 0) list[idx] = job else list.add(0, job)
                    st.copy(mediaJobs = list)
                }
            }
            "openFile" -> {
                val path = (payload as? JSONObject)?.optString("path") ?: return
                openLocalPath(path)
            }
        }
    }

    private fun handleSendEvent(ev: JSONObject) {
        val type = ev.optString("type")
        val payload = ev.opt("payload")
        _ui.update { st ->
            val snap = st.sendSnapshot ?: JSONObject()
            val updated = JSONObject(snap.toString())
            when (type) {
                "status" -> {
                    updated.put("status", payload)
                    val running = (payload as? JSONObject)?.optBoolean("running") == true
                    PrismBridge.setMulticastLock(running)
                }
                "devices" -> updated.put("devices", payload)
                "history" -> updated.put("history", payload)
                "request" -> updated.put("request", payload)
                "transfer" -> {
                    val t = payload as? JSONObject
                    if (t != null) {
                        val tid = t.optString("id")
                        val arr = updated.optJSONArray("transfers") ?: JSONArray()
                        val list = jsonArrayToList(arr).toMutableList()
                        val idx = list.indexOfFirst { it.optString("id") == tid }
                        if (idx >= 0) list[idx] = t else list.add(0, t)
                        updated.put("transfers", JSONArray(list))
                    }
                }
                "transfers" -> updated.put("transfers", payload)
            }
            st.copy(sendSnapshot = updated)
        }
        if (type == "received" || type == "request") {
            viewModelScope.launch {
                runCatching {
                    val s = PrismBridge.invokeJson("sendSnapshot")
                    _ui.update { it.copy(sendSnapshot = s) }
                }
            }
        }
    }

    fun selectTab(tab: Int) {
        _ui.update { it.copy(activeTab = tab) }
        if (tab == 2 && _ui.value.sendSnapshot == null) {
            refreshSendSnapshot()
        } else if (tab == 3) {
            refreshGrabbers()
            refreshStats()
        } else if (tab == 4) {
            refreshTools()
        }
    }

    fun setFilter(filter: String) = _ui.update { it.copy(filterMode = filter) }
    fun setSearch(q: String) = _ui.update { it.copy(searchQuery = q) }
    fun showToast(msg: String) = _ui.update { it.copy(toast = msg) }
    fun clearToast() = _ui.update { it.copy(toast = null) }

    // ---- Intents & Clipboard ----
    fun openUrlInVideoTab(rawUrl: String) {
        val target = rawUrl.trim()
        if (target.isEmpty()) return
        _ui.update { it.copy(activeTab = 1) }
        fetchVideoUrl(target)
    }

    fun handleIncomingIntent(intent: Intent?) {
        if (intent == null) return
        when (intent.action) {
            Intent.ACTION_SEND -> {
                val text = intent.getStringExtra(Intent.EXTRA_TEXT)?.trim()
                    ?: intent.getStringExtra(Intent.EXTRA_SUBJECT)?.trim()
                    ?: return
                val url = extractFirstLink(text) ?: return
                if (url.startsWith("magnet:", ignoreCase = true)) {
                    inspectTorrentUrl(url)
                } else if (CloudLinkResolver.isLikelyCloudOrMirrorUrl(url)) {
                    openMirrorResolver(url)
                } else if (isLikelyVideoPage(url)) {
                    openUrlInVideoTab(url)
                } else {
                    addUrl(url)
                }
            }
            Intent.ACTION_VIEW -> {
                val data = intent.data ?: return
                val scheme = data.scheme?.lowercase() ?: ""
                val url = data.toString()
                if (scheme == "magnet") {
                    inspectTorrentUrl(url)
                } else if (scheme == "http" || scheme == "https") {
                    if (CloudLinkResolver.isLikelyCloudOrMirrorUrl(url)) {
                        openMirrorResolver(url)
                    } else if (isLikelyVideoPage(url)) {
                        openUrlInVideoTab(url)
                    } else {
                        addUrl(url)
                    }
                } else if (scheme == "content" || scheme == "file") {
                    openTorrentUri(data)
                }
            }
        }
    }

    fun checkClipboardOnFocus() {
        val enabled = _ui.value.settings.optJSONObject("clipboard")?.optBoolean("enabled") ?: true
        if (!enabled) return
        val cm = getApplication<Application>().getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
            ?: return
        val text = cm.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.text?.toString()?.trim()
            ?: return
        if (text.isBlank() || text == _ui.value.lastClipboardPrompted) return
        viewModelScope.launch {
            runCatching {
                val arr = PrismBridge.invokeArray("extractClipboardUrls", JSONObject().put("text", text))
                val urls = jsonArrayToStringList(arr)
                if (urls.isNotEmpty()) {
                    _ui.update { it.copy(lastClipboardPrompted = text) }
                    addUrl(urls.first())
                }
            }
        }
    }

    // ---- Downloads & Capture ----
    fun openMirrorResolver(initialUrl: String? = null) {
        val clean = initialUrl?.trim().orEmpty()
        _ui.update {
            it.copy(
                mirrorResolver = MirrorResolverState(
                    visible = true,
                    inputUrl = clean,
                    resolving = clean.isNotBlank(),
                    progressStep = if (clean.isNotBlank()) "Starting extraction…" else "",
                )
            )
        }
        if (clean.isNotBlank()) {
            resolveMirrorUrl(clean)
        }
    }

    fun updateMirrorInput(text: String) {
        _ui.update { it.copy(mirrorResolver = it.mirrorResolver.copy(inputUrl = text)) }
    }

    fun dismissMirrorResolver() {
        _ui.update { it.copy(mirrorResolver = MirrorResolverState()) }
    }

    fun resolveMirrorUrl(url: String) {
        val target = url.trim()
        if (target.isEmpty()) return
        _ui.update {
            it.copy(
                mirrorResolver = it.mirrorResolver.copy(
                    visible = true,
                    inputUrl = target,
                    resolving = true,
                    progressStep = "Connecting…",
                    error = null,
                    result = null,
                )
            )
        }
        viewModelScope.launch {
            runCatching {
                CloudLinkResolver.resolve(target) { step ->
                    _ui.update { st ->
                        st.copy(mirrorResolver = st.mirrorResolver.copy(progressStep = step))
                    }
                }
            }.onSuccess { bundle ->
                val noLinksMsg = if (bundle.options.isEmpty()) {
                    "No downloadable links found on this page."
                } else null
                _ui.update { st ->
                    st.copy(
                        mirrorResolver = st.mirrorResolver.copy(
                            resolving = false,
                            progressStep = "",
                            error = noLinksMsg,
                            result = bundle,
                        )
                    )
                }
            }.onFailure { err ->
                _ui.update { st ->
                    st.copy(
                        mirrorResolver = st.mirrorResolver.copy(
                            resolving = false,
                            progressStep = "",
                            error = err.message ?: "Failed to extract links",
                        )
                    )
                }
            }
        }
    }

    fun startResolvedOption(
        option: CloudLinkResolver.DownloadServerOption,
        startImmediately: Boolean = true,
    ) {
        if (startImmediately) {
            _ui.update { it.copy(mirrorResolver = it.mirrorResolver.copy(visible = false)) }
        }
        addUrl(
            url = option.downloadUrl,
            referer = option.referer,
            fileName = option.fileName,
            bypassCloudResolver = true,
            autoStart = startImmediately,
        )
    }

    fun openUrlInBrowserSniffer(url: String) {
        _ui.update {
            it.copy(
                activeTab = 1,
                browserNavigateUrl = url,
                mirrorResolver = it.mirrorResolver.copy(visible = false),
            )
        }
    }

    fun consumeBrowserNavigateUrl() {
        _ui.update { it.copy(browserNavigateUrl = null) }
    }

    fun addUrl(
        url: String,
        referer: String? = null,
        username: String? = null,
        password: String? = null,
        fileName: String? = null,
        cookies: String? = null,
        userAgent: String? = null,
        bypassCloudResolver: Boolean = false,
        autoStart: Boolean = false,
    ) {
        val cleanUrl = url.trim()
        if (!bypassCloudResolver && CloudLinkResolver.isLikelyCloudOrMirrorUrl(cleanUrl)) {
            openMirrorResolver(cleanUrl)
            return
        }
        viewModelScope.launch {
            runCatching {
                val args = JSONObject().put("url", cleanUrl)
                if (!referer.isNullOrBlank()) args.put("referer", referer)
                if (!username.isNullOrBlank()) args.put("username", username)
                if (!password.isNullOrBlank()) args.put("password", password)
                if (!fileName.isNullOrBlank()) args.put("fileName", fileName)
                if (!cookies.isNullOrBlank()) args.put("cookies", cookies)
                if (!userAgent.isNullOrBlank()) args.put("userAgent", userAgent)
                val cap = PrismBridge.invokeJson("addUrl", args)
                if (cap.optStr("kind") == "video") {
                    val vUrl = cap.optStr("url").ifBlank { cleanUrl }
                    openUrlInVideoTab(vUrl)
                } else if (autoStart) {
                    val id = cap.optString("id")
                    val resolvedName = fileName?.takeIf { it.isNotBlank() } ?: cap.optString("fileName")
                    val body = JSONObject()
                        .put("id", id)
                        .put("mode", JSONObject().put("type", "now"))
                    if (resolvedName.isNotBlank()) body.put("fileName", resolvedName)
                    cap.optString("saveDir").takeIf { it.isNotBlank() }?.let { body.put("saveDir", it) }
                    cap.optString("category").takeIf { it.isNotBlank() }?.let { body.put("category", it) }
                    PrismBridge.invokeJson("confirmCapture", body)
                    _ui.update { it.copy(activeTab = 0) }
                    showToast("Download started${if (resolvedName.isNotBlank()) ": $resolvedName" else ""}")
                } else {
                    _ui.update { st -> st.copy(captures = st.captures + (cap.optString("id") to cap)) }
                }
            }.onFailure { showToast(it.message ?: "Invalid URL") }
        }
    }

    fun confirmCapture(
        id: String,
        fileName: String?,
        saveDir: String?,
        category: String?,
        description: String?,
        startMode: String, // "now", "later", or "queue:<id>"
        username: String?,
        password: String?,
    ) {
        viewModelScope.launch {
            runCatching {
                val modeJson = when {
                    startMode == "later" -> JSONObject().put("type", "later")
                    startMode.startsWith("queue:") -> JSONObject()
                        .put("type", "queue")
                        .put("queueId", startMode.removePrefix("queue:"))
                    else -> JSONObject().put("type", "now")
                }
                val body = JSONObject().put("id", id).put("mode", modeJson)
                if (!fileName.isNullOrBlank()) body.put("fileName", fileName)
                if (!saveDir.isNullOrBlank()) body.put("saveDir", saveDir)
                if (!category.isNullOrBlank()) body.put("category", category)
                if (!description.isNullOrBlank()) body.put("description", description)
                if (!username.isNullOrBlank()) body.put("username", username)
                if (!password.isNullOrBlank()) body.put("password", password)
                PrismBridge.invokeJson("confirmCapture", body)
                _ui.update { it.copy(captures = it.captures - id) }
            }.onFailure { showToast(it.message ?: "Failed to start download") }
        }
    }

    fun cancelCapture(id: String) {
        _ui.update { it.copy(captures = it.captures - id) }
        viewModelScope.launch {
            runCatching { PrismBridge.invokeRaw("cancelCapture", JSONObject().put("id", id)) }
        }
    }

    fun reprobeCapture(id: String, user: String?, pass: String?) {
        viewModelScope.launch {
            runCatching {
                PrismBridge.invokeRaw(
                    "reprobeCapture",
                    JSONObject().put("id", id).put("username", user).put("password", pass)
                )
            }
        }
    }

    suspend fun zipContents(captureId: String): List<JSONObject> {
        val arr = PrismBridge.invokeArray("zipContents", JSONObject().put("id", captureId))
        return jsonArrayToList(arr)
    }

    fun extractZipFile(captureId: String, index: Int, dir: String) {
        viewModelScope.launch {
            runCatching {
                val path = PrismBridge.invokeRaw(
                    "extractZipFile",
                    JSONObject().put("id", captureId).put("index", index).put("dir", dir)
                )
                showToast("Extracted: ${path.trim('"')}")
            }.onFailure { showToast(it.message ?: "Failed to extract ZIP entry") }
        }
    }

    // ---- Batch ----
    fun batchFromPattern(pattern: String) {
        viewModelScope.launch {
            runCatching {
                val b = PrismBridge.invokeJson("batchFromPattern", JSONObject().put("pattern", pattern))
                _ui.update { it.copy(batches = it.batches + (b.optString("id") to b)) }
            }.onFailure { showToast(it.message ?: "Invalid batch pattern") }
        }
    }

    fun batchFromText(text: String) {
        viewModelScope.launch {
            runCatching {
                val b = PrismBridge.invokeJson("batchFromText", JSONObject().put("text", text))
                _ui.update { it.copy(batches = it.batches + (b.optString("id") to b)) }
            }.onFailure { showToast(it.message ?: "No links found") }
        }
    }

    fun confirmBatch(id: String, urls: List<String>, saveDir: String?) {
        viewModelScope.launch {
            runCatching {
                val body = JSONObject()
                    .put("id", id)
                    .put("urls", JSONArray(urls))
                    .put("mode", JSONObject().put("type", "now"))
                if (!saveDir.isNullOrBlank()) body.put("saveDir", saveDir)
                PrismBridge.invokeRaw("confirmBatch", body)
                _ui.update { it.copy(batches = it.batches - id) }
                showToast("Added ${urls.size} downloads")
            }.onFailure { showToast(it.message ?: "Batch failed") }
        }
    }

    fun cancelBatch(id: String) {
        _ui.update { it.copy(batches = it.batches - id) }
        viewModelScope.launch {
            runCatching { PrismBridge.invokeRaw("cancelBatch", JSONObject().put("id", id)) }
        }
    }

    // ---- Video & Sniffed Streams ----
    fun setVideoUrlInput(url: String) {
        _ui.update { it.copy(videoTab = it.videoTab.copy(urlInput = url)) }
    }

    fun setPlaylistFilter(query: String) {
        _ui.update { it.copy(videoTab = it.videoTab.copy(playlistFilter = query)) }
    }

    fun fetchVideoUrl(rawUrl: String = _ui.value.videoTab.urlInput) {
        val target = rawUrl.trim()
        if (target.isEmpty()) return
        _ui.update {
            it.copy(
                videoTab = it.videoTab.copy(
                    urlInput = target,
                    probing = true,
                    probeError = null,
                )
            )
        }
        viewModelScope.launch {
            runCatching { probeVideo(target) }
                .onSuccess { res ->
                    _ui.update {
                        it.copy(
                            videoTab = it.videoTab.copy(
                                probing = false,
                                probeError = null,
                                probeResult = res,
                                playlistFilter = "",
                                expandedEntryUrl = null,
                                entryProbes = emptyMap(),
                                entryErrors = emptyMap(),
                                entryLoading = emptySet(),
                            )
                        )
                    }
                }
                .onFailure { err ->
                    _ui.update {
                        it.copy(
                            videoTab = it.videoTab.copy(
                                probing = false,
                                probeError = err.message ?: "Probe failed",
                            )
                        )
                    }
                }
        }
    }

    fun togglePlaylistEntry(entryUrl: String) {
        val cur = _ui.value.videoTab
        if (cur.expandedEntryUrl == entryUrl) {
            _ui.update { it.copy(videoTab = it.videoTab.copy(expandedEntryUrl = null)) }
            return
        }
        _ui.update { it.copy(videoTab = it.videoTab.copy(expandedEntryUrl = entryUrl)) }
        if (cur.entryProbes.containsKey(entryUrl) || entryUrl in cur.entryLoading) return
        probePlaylistEntry(entryUrl)
    }

    fun retryPlaylistEntry(entryUrl: String) {
        probePlaylistEntry(entryUrl)
    }

    private fun probePlaylistEntry(entryUrl: String) {
        _ui.update { st ->
            st.copy(
                videoTab = st.videoTab.copy(
                    entryLoading = st.videoTab.entryLoading + entryUrl,
                    entryErrors = st.videoTab.entryErrors - entryUrl,
                )
            )
        }
        viewModelScope.launch {
            runCatching { probeVideo(entryUrl) }
                .onSuccess { res ->
                    _ui.update { st ->
                        st.copy(
                            videoTab = st.videoTab.copy(
                                entryLoading = st.videoTab.entryLoading - entryUrl,
                                entryProbes = st.videoTab.entryProbes + (entryUrl to res),
                            )
                        )
                    }
                }
                .onFailure { err ->
                    _ui.update { st ->
                        st.copy(
                            videoTab = st.videoTab.copy(
                                entryLoading = st.videoTab.entryLoading - entryUrl,
                                entryErrors = st.videoTab.entryErrors + (entryUrl to (err.message ?: "Probe failed")),
                            )
                        )
                    }
                }
        }
    }

    suspend fun probeVideo(url: String): JSONObject {
        return PrismBridge.invokeJson("probeVideo", JSONObject().put("url", url))
    }

    fun confirmVideo(decision: JSONObject) {
        viewModelScope.launch {
            runCatching {
                PrismBridge.invokeRaw("confirmVideo", decision)
                val cid = decision.optString("captureId")
                if (cid.isNotBlank()) {
                    _ui.update { it.copy(videos = it.videos - cid) }
                }
                showToast("Video download queued")
            }.onFailure { showToast(it.message ?: "Video download failed") }
        }
    }

    fun addStream(stream: JSONObject, pageUrl: String?, title: String?) {
        viewModelScope.launch {
            runCatching {
                val args = JSONObject().put("stream", stream)
                if (!pageUrl.isNullOrBlank()) args.put("pageUrl", pageUrl)
                if (!title.isNullOrBlank()) args.put("title", title)
                PrismBridge.invokeJson("addStream", args)
                showToast("Stream download started")
            }.onFailure { showToast(it.message ?: "Failed to add stream") }
        }
    }

    // ---- Torrents ----
    fun inspectTorrentUrl(urlOrMagnet: String) {
        viewModelScope.launch {
            runCatching {
                val source = JSONObject().put("type", "url").put("value", urlOrMagnet)
                val meta = PrismBridge.invokeJson("inspectTorrent", JSONObject().put("source", source))
                _ui.update { it.copy(torrentInspect = TorrentInspectUi(source, meta)) }
            }.onFailure { showToast(it.message ?: "Failed to inspect torrent") }
        }
    }

    fun openTorrentUri(uri: Uri) {
        viewModelScope.launch {
            runCatching {
                val bytes = withContext(Dispatchers.IO) {
                    getApplication<Application>().contentResolver.openInputStream(uri)?.use { it.readBytes() }
                } ?: error("Cannot read torrent file")
                val tmp = File(getApplication<Application>().cacheDir, "picked-${System.currentTimeMillis()}.torrent")
                withContext(Dispatchers.IO) { tmp.writeBytes(bytes) }
                val source = PrismBridge.invokeJson("readTorrentFile", JSONObject().put("path", tmp.absolutePath))
                val meta = PrismBridge.invokeJson("inspectTorrent", JSONObject().put("source", source))
                _ui.update { it.copy(torrentInspect = TorrentInspectUi(source, meta)) }
            }.onFailure { showToast(it.message ?: "Failed to open .torrent") }
        }
    }

    fun confirmTorrent(
        source: JSONObject,
        name: String,
        size: Long?,
        onlyFiles: List<Int>?,
        saveDir: String?,
    ) {
        viewModelScope.launch {
            runCatching {
                val args = JSONObject()
                    .put("source", source)
                    .put("name", name)
                    .put("mode", JSONObject().put("type", "now"))
                if (size != null) args.put("size", size)
                if (onlyFiles != null) args.put("onlyFiles", JSONArray(onlyFiles))
                if (!saveDir.isNullOrBlank()) args.put("saveDir", saveDir)
                PrismBridge.invokeJson("addTorrent", args)
                _ui.update { it.copy(torrentInspect = null) }
                showToast("Torrent started: $name")
            }.onFailure { showToast(it.message ?: "Failed to add torrent") }
        }
    }

    fun dismissTorrentInspect() = _ui.update { it.copy(torrentInspect = null) }

    // ---- Hugging Face ----
    suspend fun hfSearch(query: String): List<JSONObject> {
        val arr = PrismBridge.invokeArray("hfSearch", JSONObject().put("query", query))
        return jsonArrayToList(arr)
    }

    suspend fun hfRepo(input: String): JSONObject {
        return PrismBridge.invokeJson("hfRepo", JSONObject().put("input", input))
    }

    fun hfAdd(kind: String, id: String, sha: String, files: List<JSONObject>, folder: String) {
        viewModelScope.launch {
            runCatching {
                val body = JSONObject()
                    .put("kind", kind)
                    .put("id", id)
                    .put("sha", sha)
                    .put("files", JSONArray(files))
                    .put("folder", folder)
                val count = PrismBridge.invokeRaw("hfAdd", body)
                showToast("Queued $count files from $id")
            }.onFailure { showToast(it.message ?: "Hugging Face add failed") }
        }
    }

    // ---- Item actions ----
    fun startItem(id: String) = invokeBg("startItems", JSONObject().put("ids", JSONArray(listOf(id))))
    fun pauseItem(id: String) = invokeBg("pauseItems", JSONObject().put("ids", JSONArray(listOf(id))))
    fun pauseAll() = invokeBg("pauseAll")
    fun resumeAll() = invokeBg("resumeAll")
    fun redownload(id: String) = invokeBg("redownload", JSONObject().put("id", id))

    fun deleteItem(id: String, deleteFiles: Boolean, permanent: Boolean) {
        invokeBg(
            "deleteItems",
            JSONObject()
                .put("ids", JSONArray(listOf(id)))
                .put("deleteFiles", deleteFiles)
                .put("permanent", permanent)
        )
    }

    fun restoreItem(id: String) = invokeBg("restoreItems", JSONObject().put("ids", JSONArray(listOf(id))))
    fun emptyTrash() = invokeBg("emptyTrash")
    fun removeCompleted() = invokeBg("removeCompleted")

    fun updateItem(id: String, patch: JSONObject) {
        viewModelScope.launch {
            runCatching {
                PrismBridge.invokeJson("updateItem", JSONObject().put("id", id).put("patch", patch))
                showToast("Updated")
            }.onFailure { showToast(it.message ?: "Update failed") }
        }
    }

    fun extractArchive(id: String, password: String? = null, onNeedsPassword: () -> Unit = {}) {
        viewModelScope.launch {
            runCatching {
                val args = JSONObject().put("id", id)
                if (!password.isNullOrEmpty()) {
                    args.put("password", password).put("remember", true)
                }
                val out = PrismBridge.invokeJson("extractItem", args)
                val folder = out.optStr("folder")
                val reason = out.optStr("reason")
                when {
                    folder.isNotBlank() -> showToast("Extracted to $folder")
                    reason == "needsPassword" -> onNeedsPassword()
                    else -> showToast(out.optStr("detail", "Extraction: $reason"))
                }
            }.onFailure { showToast(it.message ?: "Extraction failed") }
        }
    }

    fun openDetails(id: String) {
        detailsPollJob?.cancel()
        detailsPollJob = viewModelScope.launch {
            while (true) {
                runCatching {
                    val d = PrismBridge.invokeJson("itemDetails", JSONObject().put("id", id))
                    _ui.update { it.copy(activeDetails = d) }
                }
                delay(400)
            }
        }
    }

    fun closeDetails() {
        detailsPollJob?.cancel()
        detailsPollJob = null
        _ui.update { it.copy(activeDetails = null) }
    }

    // ---- Queues, Categories, Grabber, Media Tools ----
    fun upsertQueue(q: JSONObject) = invokeBg("upsertQueue", JSONObject().put("queue", q))
    fun deleteQueue(id: String) = invokeBg("deleteQueue", JSONObject().put("id", id))
    fun startQueue(id: String) = invokeBg("startQueue", JSONObject().put("id", id))
    fun stopQueue(id: String) = invokeBg("stopQueue", JSONObject().put("id", id))
    fun assignToQueue(ids: List<String>, queueId: String?) {
        invokeBg(
            "assignToQueue",
            JSONObject().put("ids", JSONArray(ids)).put("queueId", queueId)
        )
    }

    fun refreshGrabbers() {
        viewModelScope.launch {
            runCatching {
                val list = jsonArrayToList(PrismBridge.invokeArray("grabberProjects"))
                _ui.update { it.copy(grabberProjects = list) }
            }
        }
    }

    fun startGrabber(name: String, config: JSONObject) {
        viewModelScope.launch {
            runCatching {
                val proj = PrismBridge.invokeJson(
                    "startGrabber",
                    JSONObject().put("name", name).put("config", config)
                )
                _ui.update { st ->
                    st.copy(
                        grabberProjects = listOf(proj) + st.grabberProjects,
                        grabberLive = st.grabberLive + (proj.optString("id") to GrabberLiveState()),
                    )
                }
            }.onFailure { showToast(it.message ?: "Grabber failed") }
        }
    }

    fun stopGrabber(id: String) = invokeBg("stopGrabber", JSONObject().put("projectId", id))
    fun deleteGrabber(id: String) {
        viewModelScope.launch {
            runCatching {
                PrismBridge.invokeRaw("deleteGrabberProject", JSONObject().put("projectId", id))
                refreshGrabbers()
            }
        }
    }

    fun downloadGrabbed(projectId: String, urls: List<String>) {
        viewModelScope.launch {
            runCatching {
                val n = PrismBridge.invokeRaw(
                    "downloadGrabbed",
                    JSONObject()
                        .put("projectId", projectId)
                        .put("urls", JSONArray(urls))
                        .put("keepStructure", true)
                )
                showToast("Queued $n grabbed files")
            }.onFailure { showToast(it.message ?: "Failed") }
        }
    }

    suspend fun mediaInspect(paths: List<String>): List<JSONObject> {
        val arr = PrismBridge.invokeArray("mediaInspect", JSONObject().put("paths", JSONArray(paths)))
        return jsonArrayToList(arr)
    }

    fun mediaStart(req: JSONObject) {
        viewModelScope.launch {
            runCatching {
                PrismBridge.invokeArray("mediaStart", req)
                showToast("Media job started")
            }.onFailure { showToast(it.message ?: "Media job failed") }
        }
    }

    fun mediaCancel(id: String) = invokeBg("mediaCancel", JSONObject().put("id", id))
    fun mediaClear() {
        viewModelScope.launch {
            runCatching {
                val list = jsonArrayToList(PrismBridge.invokeArray("mediaClear"))
                _ui.update { it.copy(mediaJobs = list) }
            }
        }
    }

    // ---- Prism Send ----
    fun refreshSendSnapshot() {
        viewModelScope.launch {
            runCatching {
                val snap = PrismBridge.invokeJson("sendSnapshot")
                _ui.update { it.copy(sendSnapshot = snap) }
            }
        }
    }

    fun sendStart() {
        viewModelScope.launch {
            runCatching {
                val snap = PrismBridge.invokeJson("sendStart")
                _ui.update { it.copy(sendSnapshot = snap) }
                PrismBridge.setMulticastLock(true)
            }.onFailure { showToast(it.message ?: "Failed to start Prism Send") }
        }
    }

    fun sendStop() {
        PrismBridge.setMulticastLock(false)
        invokeBg("sendStop")
    }

    fun sendRefresh() = invokeBg("sendRefresh")
    fun sendAddDevice(address: String) {
        viewModelScope.launch {
            runCatching {
                PrismBridge.invokeJson("sendAddDevice", JSONObject().put("address", address))
                refreshSendSnapshot()
            }.onFailure { showToast(it.message ?: "Device unreachable") }
        }
    }

    fun sendFilesOrText(deviceIds: List<String>, paths: List<String>, text: String?) {
        viewModelScope.launch {
            runCatching {
                val items = JSONArray()
                paths.forEach { p -> items.put(JSONObject().put("kind", "path").put("value", p)) }
                if (!text.isNullOrBlank()) {
                    items.put(JSONObject().put("kind", "text").put("value", text))
                }
                PrismBridge.invokeArray(
                    "sendItems",
                    JSONObject().put("devices", JSONArray(deviceIds)).put("items", items)
                )
                showToast("Sending…")
            }.onFailure { showToast(it.message ?: "Send failed") }
        }
    }

    fun sendRespond(requestId: String, accept: Boolean) {
        invokeBg("sendRespond", JSONObject().put("requestId", requestId).put("accept", accept))
    }

    fun sendPin(transferId: String, pin: String?) {
        invokeBg("sendPin", JSONObject().put("transferId", transferId).put("pin", pin))
    }

    fun sendCancel(transferId: String) = invokeBg("sendCancel", JSONObject().put("transferId", transferId))
    fun sendClearHistory() = invokeBg("sendClearHistory")

    // ---- Settings & Tools & Stats ----
    fun updateSettings(patch: JSONObject) {
        viewModelScope.launch {
            runCatching {
                val s = PrismBridge.invokeJson("updateSettings", JSONObject().put("patch", patch))
                _ui.update { it.copy(settings = s) }
            }.onFailure { showToast(it.message ?: "Failed to save settings") }
        }
    }

    fun toggleSpeedLimiter() = invokeBg("toggleSpeedLimiter")

    fun refreshStats() {
        viewModelScope.launch {
            runCatching {
                val s = PrismBridge.invokeJson("statistics")
                _ui.update { it.copy(statistics = s) }
            }
        }
    }

    fun refreshTools() {
        viewModelScope.launch {
            runCatching {
                val t = PrismBridge.invokeJson("toolStatus")
                _ui.update { it.copy(toolStatus = t) }
            }
        }
    }

    fun exportDiagnostics() {
        viewModelScope.launch {
            runCatching {
                val dl = _ui.value.settings.optJSONObject("downloads")?.optString("defaultDir")
                    ?: getApplication<Application>().filesDir.absolutePath
                val out = File(dl, "prism-diagnostics-${System.currentTimeMillis()}.zip")
                PrismBridge.invokeRaw("exportDiagnostics", JSONObject().put("path", out.absolutePath))
                showToast("Saved ${out.name}")
            }.onFailure { showToast(it.message ?: "Export failed") }
        }
    }

    fun openDownloadPreview(item: JSONObject) {
        val id = item.optString("id")
        val prog = _ui.value.progress[id]
        val saveDir = item.optString("saveDir")
        val fileName = item.optNullableStr("fileName") ?: item.optStr("url").substringAfterLast('/').ifBlank { "download" }
        val finalFile = if (saveDir.isNotBlank()) File(saveDir, fileName) else null
        val partFile = if (saveDir.isNotBlank()) File(saveDir, "$fileName.prismpart") else null
        val downloaded = prog?.optLong("downloaded") ?: item.optLong("downloaded", 0L)
        val total = when {
            prog != null && !prog.isNull("size") -> prog.optLong("size")
            !item.isNull("size") -> item.optLong("size")
            else -> null
        }

        when {
            finalFile != null && finalFile.exists() -> {
                _ui.update {
                    it.copy(
                        viewerTarget = MediaViewerTarget(
                            title = fileName,
                            localPath = finalFile.absolutePath,
                            isPartial = false,
                            downloadedBytes = finalFile.length(),
                            totalBytes = total ?: finalFile.length(),
                        )
                    )
                }
            }
            partFile != null && partFile.exists() -> {
                _ui.update {
                    it.copy(
                        viewerTarget = MediaViewerTarget(
                            title = fileName,
                            localPath = partFile.absolutePath,
                            streamUrl = item.optNullableStr("finalUrl") ?: item.optNullableStr("url"),
                            isPartial = true,
                            downloadedBytes = downloaded.coerceAtLeast(1L),
                            totalBytes = total,
                        )
                    )
                }
            }
            else -> {
                val url = item.optNullableStr("finalUrl") ?: item.optNullableStr("url")
                if (url != null && item.optString("kind") == "video" && isLikelyVideoPage(url)) {
                    viewModelScope.launch {
                        showToast("Loading stream…")
                        runCatching { probeVideo(url) }
                            .onSuccess { probe ->
                                val choices = jsonArrayToList(probe.optJSONArray("choices"))
                                val chosen = choices.firstOrNull { it.optString("kind") != "audio" }
                                    ?: choices.firstOrNull()
                                if (chosen != null) {
                                    openVideoChoicePreview(probe, chosen, fileName)
                                } else {
                                    showToast("No playable streams found")
                                }
                            }
                            .onFailure { showToast(it.message ?: "Failed to load stream") }
                    }
                    return
                }
                val extKind = url?.let { MediaViewerSupport.detectMediaKind(fileName, it) }
                if (url != null && extKind != null && extKind != MediaKind.OTHER && url.startsWith("http")) {
                    _ui.update {
                        it.copy(
                            viewerTarget = MediaViewerTarget(
                                title = fileName,
                                streamUrl = url,
                                isPartial = false,
                                totalBytes = total,
                            )
                        )
                    }
                } else {
                    showToast("No downloaded data on disk yet")
                }
            }
        }
    }

    fun openVideoChoicePreview(
        probe: JSONObject,
        choice: JSONObject,
        fallbackTitle: String = "Video Stream",
        preferredSubLang: String? = null,
    ) {
        val formats = jsonArrayToList(probe.optJSONArray("formats"))
        val byId = formats.associateBy { it.optString("formatId") }
        val isAudio = choice.optString("kind") == "audio"
        val title = probe.optStr("title").ifBlank { fallbackTitle }

        val muxedFmt = choice.optNullableStr("formatId")?.let { byId[it] }
        val videoFmt = choice.optNullableStr("videoFormatId")?.let { byId[it] }
        val audioFmt = choice.optNullableStr("audioFormatId")?.let { byId[it] }

        var chosenVideoFmt = when {
            isAudio -> null
            videoFmt != null -> videoFmt
            muxedFmt != null -> muxedFmt
            else -> formats.firstOrNull { it.optString("kind") != "audio" && it.optNullableStr("url") != null }
        }

        // If the picked video codec (e.g. 4K AV1) lacks a capable device decoder, pick a compatible
        // playable video format (H.264 / VP9 / HEVC) from `formats` so video renders instead of blacking out.
        var fallbackNotice: String? = null
        if (!isAudio && chosenVideoFmt != null) {
            val pickedVCodec = chosenVideoFmt.optNullableStr("vcodec")
            val pickedHeight = chosenVideoFmt.optInt("height", 0)
            if (!deviceSupportsVideoCodec(pickedVCodec, pickedHeight)) {
                val compatible = pickBestPlayableVideoFormat(formats, maxHeightPreferred = 1080)
                if (compatible != null && compatible.optNullableStr("url") != chosenVideoFmt.optNullableStr("url")) {
                    chosenVideoFmt = compatible
                    val h = compatible.optInt("height", 0).takeIf { it > 0 }?.let { "${it}p " }.orEmpty()
                    val cname = friendlyVideoCodecName(compatible.optNullableStr("vcodec"))
                    fallbackNotice = "Previewing ${h}$cname (device lacks ${friendlyVideoCodecName(pickedVCodec)} decoder)"
                }
            }
        }

        val primaryFmt = if (isAudio) {
            audioFmt ?: muxedFmt ?: formats.firstOrNull { it.optString("kind") == "audio" && it.optNullableStr("url") != null }
        } else {
            chosenVideoFmt ?: muxedFmt ?: formats.firstOrNull { it.optNullableStr("url") != null }
        }
        val mainUrl = primaryFmt?.optNullableStr("url")
        if (mainUrl.isNullOrBlank()) {
            showToast("No stream URL available for this quality")
            return
        }

        val audioOptions = if (!isAudio) extractPreviewAudioOptions(formats, audioFmt) else emptyList()
        val secondaryAudioUrl = if (!isAudio && primaryFmt.optString("kind") != "muxed") {
            audioOptions.firstOrNull()?.url ?: audioFmt?.optNullableStr("url")
        } else {
            null
        }
        val headers = extractFormatHeaders(primaryFmt)
        val previewSubs = buildPreviewSubtitleTracks(probe.optJSONArray("subtitles"))

        fallbackNotice?.let { showToast(it) }
        openStreamPreview(
            url = mainUrl,
            title = title,
            audioUrl = secondaryAudioUrl,
            headers = headers,
            kindOverride = if (isAudio) MediaKind.AUDIO else MediaKind.VIDEO,
            audioOptions = audioOptions,
            subtitleTracks = previewSubs,
            preferredSubtitleLang = preferredSubLang,
        )
    }

    fun openStreamPreview(
        url: String,
        title: String,
        referer: String? = null,
        mimeHint: String? = null,
        audioUrl: String? = null,
        headers: Map<String, String> = emptyMap(),
        kindOverride: MediaKind? = null,
        audioOptions: List<MediaAudioOption> = emptyList(),
        subtitleTracks: List<MediaSubtitleTrack> = emptyList(),
        preferredSubtitleLang: String? = null,
    ) {
        if (url.isBlank()) return
        _ui.update {
            it.copy(
                viewerTarget = MediaViewerTarget(
                    title = title.ifBlank { "Stream Preview" },
                    streamUrl = url,
                    audioStreamUrl = audioUrl,
                    referer = referer,
                    extraHeaders = headers,
                    isPartial = false,
                    mimeHint = mimeHint,
                    kindOverride = kindOverride,
                    audioOptions = audioOptions,
                    subtitleTracks = subtitleTracks,
                    preferredSubtitleLang = preferredSubtitleLang,
                )
            )
        }
    }

    fun downloadSubtitleTrack(
        track: JSONObject,
        fileStem: String,
        pageUrl: String? = null,
        onFinished: (Boolean) -> Unit = {},
    ) {
        val picked = pickSubtitleDownload(track)
        val lang = track.optStr("lang", "sub").replace(Regex("""[\\/:*?"<>|]"""), "_")
        val isAuto = track.optBoolean("auto", false)
        viewModelScope.launch {
            val savedFile = withContext(Dispatchers.IO) {
                val dlDirPath = _ui.value.settings.optJSONObject("downloads")?.optNullableStr("defaultDir")
                    ?: runCatching {
                        Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
                            ?.apply { mkdirs() }?.absolutePath
                    }.getOrNull()
                    ?: getApplication<Application>().filesDir.absolutePath
                val dlDir = File(dlDirPath).apply { mkdirs() }
                val safeStem = fileStem.replace(Regex("""[\\/:*?"<>|]"""), "_").trim().ifBlank { "subtitle" }

                // 1. Try direct HTTP fetch when non-HLS timedtext URL is present
                if (picked != null) {
                    val direct = runCatching {
                        val conn = (URL(picked.first).openConnection() as HttpURLConnection).apply {
                            connectTimeout = 15_000
                            readTimeout = 20_000
                            instanceFollowRedirects = true
                            setRequestProperty(
                                "User-Agent",
                                "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36",
                            )
                            if (!pageUrl.isNullOrBlank()) setRequestProperty("Referer", pageUrl)
                        }
                        try {
                            val code = conn.responseCode
                            if (code in 200..299) {
                                val bytes = conn.inputStream.use { it.readBytes() }
                                val text = bytes.toString(Charsets.UTF_8).trimStart()
                                if (bytes.isNotEmpty() &&
                                    !text.startsWith("<html", ignoreCase = true) &&
                                    !text.startsWith("<!doctype", ignoreCase = true)
                                ) {
                                    val out = uniqueFile(dlDir, "$safeStem.$lang", picked.second)
                                    out.writeBytes(bytes)
                                    out
                                } else {
                                    null
                                }
                            } else {
                                null
                            }
                        } finally {
                            conn.disconnect()
                        }
                    }.getOrNull()
                    if (direct != null) return@withContext direct
                }

                // 2. Fallback via embedded yt-dlp so expired/PO-tokened YouTube timedtext URLs still work
                if (!pageUrl.isNullOrBlank() && PrismBridge.isToolAvailable("yt-dlp")) {
                    val prefix = "sub_${System.currentTimeMillis()}"
                    val args = JSONArray().apply {
                        put("--skip-download")
                        put("--no-playlist")
                        put("--no-warnings")
                        if (isAuto) {
                            put("--write-auto-subs")
                        } else {
                            put("--write-subs")
                        }
                        put("--sub-langs")
                        put(track.optStr("lang", "en"))
                        put("--sub-format")
                        put("srt/vtt/best")
                        put("-P")
                        put(dlDir.absolutePath)
                        put("-o")
                        put("$prefix.%(ext)s")
                        put(pageUrl)
                    }
                    val raw = PrismBridge.runToolCapture("yt-dlp", args.toString(), 90L)
                    val code = runCatching { JSONObject(raw).optInt("code", 1) }.getOrDefault(1)
                    val downloaded = dlDir.listFiles()?.firstOrNull { f ->
                        f.isFile && f.name.startsWith("$prefix.") && f.length() > 0L
                    }
                    if (code == 0 && downloaded != null) {
                        val subExt = downloaded.extension.ifBlank { "srt" }
                        val renamed = uniqueFile(dlDir, "$safeStem.$lang", subExt)
                        if (downloaded.renameTo(renamed)) {
                            return@withContext renamed
                        }
                        return@withContext downloaded
                    }
                }
                null
            }

            if (savedFile != null) {
                MediaScannerConnection.scanFile(
                    getApplication(),
                    arrayOf(savedFile.absolutePath),
                    null,
                    null,
                )
                showToast("Subtitle saved: ${savedFile.name}")
                onFinished(true)
            } else {
                showToast("Failed to download subtitle ($lang)")
                onFinished(false)
            }
        }
    }

    private fun uniqueFile(dir: File, stem: String, ext: String): File {
        val cleanExt = ext.trimStart('.').ifBlank { "srt" }
        var candidate = File(dir, "$stem.$cleanExt")
        var n = 1
        while (candidate.exists()) {
            candidate = File(dir, "$stem ($n).$cleanExt")
            n++
        }
        return candidate
    }

    fun dismissMediaViewer() {
        _ui.update { it.copy(viewerTarget = null) }
    }

    fun openLocalPath(path: String) {
        val file = File(path)
        if (!file.exists()) {
            showToast("File not found on disk")
            return
        }
        val kind = MediaViewerSupport.detectMediaKind(file.name, path)
        if (kind != MediaKind.OTHER) {
            _ui.update {
                it.copy(
                    viewerTarget = MediaViewerTarget(
                        title = file.name,
                        localPath = file.absolutePath,
                        isPartial = false,
                        downloadedBytes = file.length(),
                        totalBytes = file.length(),
                    )
                )
            }
            return
        }
        openExternalLocalPath(path)
    }

    fun openExternalLocalPath(path: String) {
        val ctx = getApplication<Application>()
        val file = File(path)
        if (!file.exists()) {
            showToast("File not found on disk")
            return
        }
        runCatching {
            val uri = FileProvider.getUriForFile(ctx, "${ctx.packageName}.fileprovider", file)
            val ext = file.extension.lowercase()
            val mime = MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext) ?: "*/*"
            val intent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, mime)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            ctx.startActivity(intent)
        }.onFailure {
            showToast("No app found to open ${file.name}")
        }
    }

    fun shareLocalPath(path: String) {
        val ctx = getApplication<Application>()
        val file = File(path)
        if (!file.exists()) {
            showToast("File not found")
            return
        }
        runCatching {
            val uri = FileProvider.getUriForFile(ctx, "${ctx.packageName}.fileprovider", file)
            val ext = file.extension.lowercase()
            val mime = MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext) ?: "*/*"
            val intent = Intent(Intent.ACTION_SEND).apply {
                type = mime
                putExtra(Intent.EXTRA_STREAM, uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            val chooser = Intent.createChooser(intent, file.name).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            ctx.startActivity(chooser)
        }.onFailure { showToast("Share failed") }
    }

    suspend fun copyUriToCache(uri: Uri): String? = withContext(Dispatchers.IO) {
        val cr = getApplication<Application>().contentResolver
        var name = "shared-${System.currentTimeMillis()}"
        cr.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) {
                val idx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (idx >= 0) name = c.getString(idx) ?: name
            }
        }
        val out = File(getApplication<Application>().cacheDir, name)
        cr.openInputStream(uri)?.use { input ->
            out.outputStream().use { output -> input.copyTo(output) }
        } ?: return@withContext null
        out.absolutePath
    }

    private fun invokeBg(method: String, args: JSONObject = JSONObject()) {
        viewModelScope.launch {
            runCatching { PrismBridge.invokeRaw(method, args) }
                .onFailure { showToast(it.message ?: "$method failed") }
        }
    }

    private fun extractFirstLink(text: String): String? {
        val regex = Regex("""(https?://\S+|ftp://\S+|magnet:\?\S+)""", RegexOption.IGNORE_CASE)
        return regex.find(text)?.value?.trimEnd('.', ',', ')', ']', '>')
    }
}

fun isActiveStatus(s: String): Boolean =
    s == "connecting" || s == "downloading" || s == "retrying" || s == "processing" || s == "queued"

fun isLikelyVideoPage(rawUrl: String): Boolean {
    val host = runCatching {
        Uri.parse(rawUrl.trim())?.host?.lowercase()?.removePrefix("www.")?.removePrefix("m.")
    }.getOrNull() ?: run {
        Regex("""^https?://([^/?#]+)""", RegexOption.IGNORE_CASE)
            .find(rawUrl.trim())
            ?.groupValues
            ?.getOrNull(1)
            ?.lowercase()
            ?.removePrefix("www.")
            ?.removePrefix("m.")
            ?.substringBefore(':')
            ?: return false
    }
    val lower = rawUrl.lowercase()
    // Direct media, subtitle, image, or archive extensions should go to file capture, not yt-dlp.
    val path = lower.substringBefore('?').substringBefore('#')
    if (path.contains("/api/timedtext")) return false
    val directExt = listOf(
        ".mp4", ".mkv", ".webm", ".mp3", ".m4a", ".zip", ".7z", ".rar", ".apk", ".pdf",
        ".iso", ".exe", ".bin", ".torrent", ".srt", ".vtt", ".ass", ".ttml", ".jpg", ".jpeg", ".png", ".webp",
    )
    if (directExt.any { path.endsWith(it) }) return false

    val videoHosts = listOf(
        "youtube.com", "youtu.be", "music.youtube.com", "youtube-nocookie.com",
        "instagram.com", "tiktok.com", "vm.tiktok.com", "vt.tiktok.com",
        "x.com", "twitter.com", "fxtwitter.com", "vxtwitter.com",
        "facebook.com", "fb.watch", "vimeo.com", "dailymotion.com", "dai.ly",
        "twitch.tv", "clips.twitch.tv", "reddit.com", "redd.it",
        "bilibili.com", "b23.tv", "kick.com", "rumble.com", "soundcloud.com",
        "pinterest.com", "pin.it", "streamable.com", "threads.net", "threads.com",
    )
    return videoHosts.any { h -> host == h || host.endsWith(".$h") }
}

fun jsonArrayToList(arr: JSONArray?): List<JSONObject> {
    if (arr == null) return emptyList()
    return List(arr.length()) { i -> arr.optJSONObject(i) }.filterNotNull()
}

fun JSONObject.optNullableStr(key: String): String? {
    if (isNull(key)) return null
    val v = optString(key, "")
    return v.takeIf { it.isNotBlank() && it != "null" }
}

fun JSONObject.optStr(key: String, fallback: String = ""): String =
    optNullableStr(key) ?: fallback

fun jsonArrayToStringList(arr: JSONArray?): List<String> {
    if (arr == null) return emptyList()
    return List(arr.length()) { i ->
        if (arr.isNull(i)) "" else arr.optString(i, "")
    }.filter { it.isNotBlank() && it != "null" }
}

private fun extractFormatHeaders(fmt: JSONObject): Map<String, String> {
    val hdrObj = fmt.optJSONObject("httpHeaders") ?: return emptyMap()
    return buildMap {
        hdrObj.keys().forEach { k ->
            val v = hdrObj.optString(k, "")
            if (v.isNotBlank()) put(k, v)
        }
    }
}

private fun friendlyVideoCodecName(vcodec: String?): String {
    val c = vcodec?.lowercase(Locale.ROOT).orEmpty()
    return when {
        c.startsWith("av01") || c == "av1" -> "AV1"
        c.startsWith("avc") || c.contains("h264") -> "H.264"
        c.startsWith("vp09") || c.startsWith("vp9") -> "VP9"
        c.startsWith("hev") || c.startsWith("hvc") || c.contains("hevc") -> "HEVC"
        else -> vcodec?.takeIf { it.isNotBlank() } ?: "video"
    }
}

private fun mimeForVideoCodec(vcodec: String?): String? {
    val c = vcodec?.lowercase(Locale.ROOT)?.trim().orEmpty()
    return when {
        c.startsWith("av01") || c == "av1" -> "video/av01"
        c.startsWith("avc") || c.contains("h264") -> "video/avc"
        c.startsWith("vp09") || c.startsWith("vp9") -> "video/x-vnd.on2.vp9"
        c.startsWith("vp8") || c.startsWith("vp08") -> "video/x-vnd.on2.vp8"
        c.startsWith("hev") || c.startsWith("hvc") || c.contains("hevc") -> "video/hevc"
        else -> null
    }
}

internal fun deviceSupportsVideoCodec(vcodec: String?, height: Int = 0): Boolean {
    val mime = mimeForVideoCodec(vcodec) ?: return true
    return runCatching {
        val list = MediaCodecList(MediaCodecList.ALL_CODECS).codecInfos
        val matching = list.filter { info ->
            !info.isEncoder && info.supportedTypes.any { it.equals(mime, ignoreCase = true) }
        }
        if (matching.isEmpty()) return@runCatching false
        // Software decoders (especially libgav1/c2.android.av1) routinely stall or drop frames at >=1440p;
        // prefer falling back to H.264/VP9 hardware decoders for high-res AV1 preview.
        if (mime == "video/av01" && height >= 1080) {
            val hasHardware = matching.any { info ->
                if (Build.VERSION.SDK_INT >= 29) {
                    info.isHardwareAccelerated
                } else {
                    !info.name.startsWith("OMX.google.", ignoreCase = true) &&
                        !info.name.startsWith("c2.android.", ignoreCase = true)
                }
            }
            if (!hasHardware) return@runCatching false
        }
        true
    }.getOrDefault(true)
}

internal fun pickBestPlayableVideoFormat(
    formats: List<JSONObject>,
    maxHeightPreferred: Int = 1080,
): JSONObject? {
    val candidates = formats.filter { f ->
        val kind = f.optString("kind")
        val url = f.optNullableStr("url")
        val usable = f.optBoolean("usable", true)
        usable && (kind == "video" || kind == "muxed") && !url.isNullOrBlank() &&
            deviceSupportsVideoCodec(f.optNullableStr("vcodec"), f.optInt("height", 0))
    }
    if (candidates.isEmpty()) return null
    val codecOrder = { vc: String? ->
        val c = vc?.lowercase(Locale.ROOT).orEmpty()
        when {
            c.startsWith("avc") || c.contains("h264") -> 0
            c.startsWith("vp09") || c.startsWith("vp9") -> 1
            c.startsWith("hev") || c.startsWith("hvc") -> 2
            else -> 3
        }
    }
    val preferred = candidates.filter { it.optInt("height", 0) in 1..maxHeightPreferred }
        .ifEmpty { candidates }
    return preferred.minWithOrNull(
        compareBy<JSONObject>(
            { -it.optInt("height", 0) },
            { codecOrder(it.optNullableStr("vcodec")) },
            { -it.optDouble("fps", 0.0) },
            { -it.optDouble("tbr", 0.0) },
        )
    )
}

internal fun extractPreviewAudioOptions(
    formats: List<JSONObject>,
    defaultAudioFmt: JSONObject?,
): List<MediaAudioOption> {
    val audioFormats = formats.filter { f ->
        f.optString("kind") == "audio" &&
            f.optBoolean("usable", true) &&
            !f.optNullableStr("url").isNullOrBlank() &&
            !f.optString("formatId").endsWith("-drc")
    }
    if (audioFormats.isEmpty()) {
        return defaultAudioFmt?.optNullableStr("url")?.let { url ->
            listOf(
                MediaAudioOption(
                    label = defaultAudioFmt.optNullableStr("formatNote") ?: "Original",
                    lang = defaultAudioFmt.optNullableStr("language") ?: "und",
                    url = url,
                    headers = extractFormatHeaders(defaultAudioFmt),
                )
            )
        } ?: emptyList()
    }

    val byLang = linkedMapOf<String, JSONObject>()
    val defaultLang = defaultAudioFmt?.optNullableStr("language")?.lowercase(Locale.ROOT)
    val defaultUrl = defaultAudioFmt?.optNullableStr("url")
    if (defaultAudioFmt != null && !defaultUrl.isNullOrBlank()) {
        byLang[defaultLang ?: "__default"] = defaultAudioFmt
    }

    audioFormats
        .sortedWith(
            compareByDescending<JSONObject> { it.optInt("languagePreference", -1) }
                .thenBy { !(it.optString("acodec").lowercase(Locale.ROOT).startsWith("mp4a")) }
                .thenByDescending { it.optDouble("abr", it.optDouble("tbr", 0.0)) }
        )
        .forEach { f ->
            val langKey = f.optNullableStr("language")?.lowercase(Locale.ROOT) ?: "__default"
            if (!byLang.containsKey(langKey)) {
                byLang[langKey] = f
            }
        }

    return byLang.entries.mapIndexed { idx, (langKey, f) ->
        val url = f.optStr("url")
        val langDisplay = if (langKey == "__default") {
            if (idx == 0) "Original" else "Audio ${idx + 1}"
        } else {
            val loc = Locale.forLanguageTag(langKey)
            loc.displayLanguage.takeIf { it.isNotBlank() && !it.equals(langKey, ignoreCase = true) }
                ?.let { "$it ($langKey)" }
                ?: langKey.uppercase(Locale.ROOT)
        }
        val note = f.optNullableStr("formatNote")?.takeIf {
            it.isNotBlank() && !it.equals("medium", true) && !it.equals("low", true)
        }
        val label = listOfNotNull(langDisplay, note).distinct().joinToString(" • ")
        MediaAudioOption(
            label = label,
            lang = if (langKey == "__default") "orig" else langKey,
            url = url,
            headers = extractFormatHeaders(f),
        )
    }
}

fun pickSubtitleDownload(
    track: JSONObject,
    preferredOrder: List<String> = listOf("srt", "vtt", "ttml", "ass"),
): Pair<String, String>? {
    val fmts = jsonArrayToList(track.optJSONArray("formats"))
    if (fmts.isEmpty()) return null
    for (ext in preferredOrder) {
        val match = fmts.firstOrNull { f ->
            val u = f.optStr("url")
            f.optStr("ext").equals(ext, ignoreCase = true) &&
                (u.startsWith("http://") || u.startsWith("https://")) &&
                !u.contains(".m3u8") &&
                !f.optStr("protocol").contains("m3u8", ignoreCase = true)
        }
        if (match != null) return match.optStr("url") to ext
    }
    val fallback = fmts.firstOrNull { f ->
        val u = f.optStr("url")
        val ext = f.optStr("ext").lowercase(Locale.ROOT)
        (u.startsWith("http://") || u.startsWith("https://")) &&
            !u.contains(".m3u8") &&
            ext != "json3" && ext != "srv1" && ext != "srv2" && ext != "srv3"
    } ?: fmts.firstOrNull { f ->
        val u = f.optStr("url")
        u.startsWith("http://") || u.startsWith("https://")
    } ?: return null
    return fallback.optStr("url") to fallback.optStr("ext", "vtt")
}

fun sortSubtitleTracks(tracks: List<JSONObject>): List<JSONObject> {
    return tracks.sortedWith(
        compareBy<JSONObject>(
            { it.optBoolean("auto", false) }, // Manual tracks first
            { tr ->
                val l = tr.optStr("lang").lowercase(Locale.ROOT)
                when {
                    l.endsWith("-orig") -> 0
                    l == "en" || l.startsWith("en-") -> 1
                    l == "hi" || l.startsWith("hi-") -> 2
                    else -> 3
                }
            },
            { it.optStr("name").ifBlank { it.optStr("lang") }.lowercase(Locale.ROOT) },
        )
    )
}

internal fun buildPreviewSubtitleTracks(subArray: JSONArray?): List<MediaSubtitleTrack> {
    val sorted = sortSubtitleTracks(jsonArrayToList(subArray))
    return sorted.mapNotNull { tr ->
        val picked = pickSubtitleDownload(tr, listOf("vtt", "srt", "ttml", "ass")) ?: return@mapNotNull null
        val lang = tr.optStr("lang", "und")
        val name = tr.optNullableStr("name")
        val auto = tr.optBoolean("auto", false)
        val label = buildString {
            append(name ?: lang)
            if (name != null && !name.equals(lang, ignoreCase = true)) append(" ($lang)")
            if (auto) append(" • auto")
        }
        MediaSubtitleTrack(
            label = label,
            lang = lang,
            url = picked.first,
            mimeType = MediaViewerSupport.subtitleMimeForExt(picked.second),
            isAuto = auto,
        )
    }
}
