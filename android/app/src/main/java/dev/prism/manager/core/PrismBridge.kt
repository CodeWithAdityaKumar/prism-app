package dev.prism.manager.core

import android.content.Context
import android.net.wifi.WifiManager
import android.os.Environment
import android.os.PowerManager
import android.util.Log
import com.arthenica.ffmpegkit.FFmpegKit
import com.arthenica.ffmpegkit.FFmpegKitConfig
import com.arthenica.ffmpegkit.FFmpegSession
import com.arthenica.ffmpegkit.FFprobeKit
import com.arthenica.ffmpegkit.ReturnCode
import com.chaquo.python.PyObject
import com.chaquo.python.Python
import com.chaquo.python.android.AndroidPlatform
import dev.prism.manager.service.PrismForegroundService
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

object PrismBridge {
    private const val TAG = "PrismBridge"

    private val nativeLoaded = AtomicBoolean(false)
    private val initialized = AtomicBoolean(false)
    private val pythonReady = AtomicBoolean(false)
    private val initMutex = Mutex()
    private val toolLock = Any()
    @Volatile
    private var initError: Throwable? = null
    @Volatile
    var pythonWarning: String? = null
        private set

    private val nextReqId = AtomicLong(1L)
    private val pending = ConcurrentHashMap<Long, CompletableDeferred<Result<String>>>()
    private val activeFfmpegSessions = ConcurrentHashMap<Long, Long>()
    private val activePythonCalls = ConcurrentHashMap<Long, Boolean>()

    private val _coreEvents = MutableSharedFlow<JSONObject>(extraBufferCapacity = 256)
    val coreEvents: SharedFlow<JSONObject> = _coreEvents.asSharedFlow()

    private val _sendEvents = MutableSharedFlow<JSONObject>(extraBufferCapacity = 128)
    val sendEvents: SharedFlow<JSONObject> = _sendEvents.asSharedFlow()

    @Volatile
    private var appContext: Context? = null
    private var wakeLock: PowerManager.WakeLock? = null
    private var multicastLock: WifiManager.MulticastLock? = null

    fun attachContext(context: Context) {
        if (appContext == null) {
            appContext = context.applicationContext
        }
    }

    suspend fun ensureInitialized(
        context: Context,
        onStage: (String) -> Unit = {},
    ) {
        val app = context.applicationContext
        appContext = app
        if (initialized.get()) return
        initMutex.withLock {
            if (initialized.get()) return
            initError = null
            withContext(Dispatchers.IO) {
                try {
                    if (nativeLoaded.compareAndSet(false, true)) {
                        onStage("Loading Prism native library…")
                        try {
                            runCatching { System.loadLibrary("c++_shared") }
                            System.loadLibrary("prism_android")
                        } catch (t: Throwable) {
                            nativeLoaded.set(false)
                            throw t
                        }
                    }

                    val dataDir = File(app.filesDir, "prism").apply { mkdirs() }.absolutePath
                    val cacheDir = File(app.cacheDir, "prism-tmp").apply { mkdirs() }.absolutePath
                    val downloadsDir = runCatching {
                        Environment.getExternalStoragePublicDirectory(
                            Environment.DIRECTORY_DOWNLOADS
                        )?.apply { mkdirs() }?.absolutePath
                    }.getOrNull()
                        ?: File(
                            app.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS) ?: app.filesDir,
                            "Downloads"
                        ).apply { mkdirs() }.absolutePath

                    onStage("Preparing embedded video tools…")
                    runCatching {
                        if (!Python.isStarted()) {
                            Python.start(AndroidPlatform(app))
                        }
                        val subBridge = object {
                            @Suppress("unused")
                            fun runSubprocess(tool: String, argsJson: String): String =
                                runToolCapture(tool, argsJson, 300L)
                        }
                        Python.getInstance()
                            .getModule("prism_ytdlp")
                            .callAttr("setup", dataDir, cacheDir, subBridge)
                        pythonReady.set(true)
                        pythonWarning = null
                    }.onFailure { err ->
                        pythonReady.set(false)
                        pythonWarning = err.message ?: err.javaClass.simpleName
                        Log.w(TAG, "Python/yt-dlp setup failed (non-fatal)", err)
                    }

                    onStage("Starting Prism engine…")
                    nativeInit(app, this@PrismBridge, dataDir, cacheDir, downloadsDir)
                    initialized.set(true)
                } catch (t: Throwable) {
                    initError = t
                    throw t
                }
            }
        }
    }

    suspend fun init(context: Context) {
        ensureInitialized(context)
    }

    fun setMulticastLock(held: Boolean) {
        val ctx = appContext ?: return
        try {
            if (held) {
                if (multicastLock == null) {
                    val wm = ctx.getSystemService(Context.WIFI_SERVICE) as? WifiManager
                    multicastLock = wm?.createMulticastLock("prism-send")?.apply {
                        setReferenceCounted(false)
                    }
                }
                if (multicastLock?.isHeld == false) {
                    multicastLock?.acquire()
                }
            } else {
                if (multicastLock?.isHeld == true) {
                    multicastLock?.release()
                }
            }
        } catch (t: Throwable) {
            Log.w(TAG, "MulticastLock toggle failed: ${t.message}")
        }
    }

    suspend fun invokeRaw(method: String, args: JSONObject = JSONObject()): String {
        val ctx = appContext
        if (!initialized.get()) {
            if (ctx != null) {
                ensureInitialized(ctx)
            } else {
                throw IllegalStateException(initError?.message ?: "PrismBridge is not initialized")
            }
        }
        val id = nextReqId.getAndIncrement()
        val deferred = CompletableDeferred<Result<String>>()
        pending[id] = deferred
        try {
            nativeInvoke(id, method, args.toString())
        } catch (t: Throwable) {
            pending.remove(id)
            throw t
        }
        return deferred.await().getOrThrow()
    }

    suspend fun invokeJson(method: String, args: JSONObject = JSONObject()): JSONObject {
        val raw = invokeRaw(method, args)
        val trimmed = raw.trim()
        return if (trimmed.startsWith("{")) JSONObject(trimmed) else JSONObject().put("value", raw)
    }

    suspend fun invokeArray(method: String, args: JSONObject = JSONObject()): JSONArray {
        val raw = invokeRaw(method, args).trim()
        return if (raw.startsWith("[")) JSONArray(raw) else JSONArray()
    }

    // ---- JNI entry points ----
    @JvmStatic
    private external fun nativeInit(
        context: Context,
        bridge: PrismBridge,
        dataDir: String,
        cacheDir: String,
        downloadDir: String,
    )

    @JvmStatic
    private external fun nativeInvoke(reqId: Long, method: String, argsJson: String)

    @JvmStatic
    private external fun nativePushToolLine(callId: Long, isErr: Boolean, line: String)

    // ---- Callbacks from Rust ----
    @Suppress("unused")
    fun onInvokeResult(reqId: Long, ok: Boolean, payload: String) {
        val d = pending.remove(reqId) ?: return
        if (ok) {
            d.complete(Result.success(payload))
        } else {
            d.complete(Result.failure(IllegalStateException(payload)))
        }
    }

    @Suppress("unused")
    fun onCoreEvent(json: String) {
        runCatching { JSONObject(json) }.getOrNull()?.let { obj ->
            _coreEvents.tryEmit(obj)
            val ctx = appContext
            if (ctx != null) {
                PrismForegroundService.handleCoreEvent(ctx, obj)
            }
        }
    }

    @Suppress("unused")
    fun onSendEvent(json: String) {
        runCatching { JSONObject(json) }.getOrNull()?.let { obj ->
            _sendEvents.tryEmit(obj)
        }
    }

    @Suppress("unused")
    fun onKeepAwake(on: Boolean) {
        val ctx = appContext ?: return
        try {
            if (on) {
                if (wakeLock == null) {
                    val pm = ctx.getSystemService(Context.POWER_SERVICE) as? PowerManager
                    wakeLock = pm?.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "Prism::Downloads")?.apply {
                        setReferenceCounted(false)
                    }
                }
                if (wakeLock?.isHeld == false) {
                    wakeLock?.acquire(6 * 60 * 60 * 1000L)
                }
                PrismForegroundService.ensureRunning(ctx)
            } else {
                if (wakeLock?.isHeld == true) {
                    wakeLock?.release()
                }
            }
        } catch (t: Throwable) {
            Log.w(TAG, "KeepAwake failed: ${t.message}")
        }
    }

    @Suppress("unused")
    fun isToolAvailable(tool: String): Boolean = when (tool) {
        "yt-dlp" -> pythonReady.get()
        "ffmpeg", "ffprobe" -> synchronized(toolLock) {
            runCatching { !FFmpegKitConfig.getFFmpegVersion().isNullOrBlank() }.getOrDefault(false)
        }
        else -> false
    }

    @Suppress("unused")
    fun toolVersion(tool: String): String? = runCatching {
        when (tool) {
            "yt-dlp" -> if (pythonReady.get()) {
                synchronized(toolLock) {
                    Python.getInstance().getModule("prism_ytdlp").callAttr("version").toString()
                }
            } else null
            "ffmpeg", "ffprobe" -> synchronized(toolLock) {
                FFmpegKitConfig.getFFmpegVersion()
            }
            else -> null
        }
    }.getOrNull()

    @Suppress("unused")
    fun runToolCapture(tool: String, argsJson: String, @Suppress("UNUSED_PARAMETER") timeoutSecs: Long): String {
        return try {
            when (tool) {
                "yt-dlp" -> {
                    Python.getInstance()
                        .getModule("prism_ytdlp")
                        .callAttr("run_capture", argsJson)
                        .toString()
                }
                "ffmpeg" -> {
                    val args = jsonArrayToArray(argsJson)
                    val session = FFmpegKit.executeWithArguments(args)
                    val code = session.returnCode?.value ?: if (ReturnCode.isSuccess(session.returnCode)) 0 else 1
                    val out = session.output ?: session.allLogsAsString ?: ""
                    JSONObject()
                        .put("code", code)
                        .put("stdout", out)
                        .put("stderr", if (code == 0) "" else out)
                        .toString()
                }
                "ffprobe" -> {
                    val args = jsonArrayToArray(argsJson)
                    val session = FFprobeKit.executeWithArguments(args)
                    val code = session.returnCode?.value ?: if (ReturnCode.isSuccess(session.returnCode)) 0 else 1
                    val out = session.output ?: session.allLogsAsString ?: ""
                    JSONObject()
                        .put("code", code)
                        .put("stdout", out)
                        .put("stderr", if (code == 0) "" else out)
                        .toString()
                }
                else -> JSONObject().put("code", 1).put("stdout", "").put("stderr", "Unknown tool: $tool").toString()
            }
        } catch (t: Throwable) {
            JSONObject()
                .put("code", 1)
                .put("stdout", "")
                .put("stderr", t.message ?: t.toString())
                .toString()
        }
    }

    @Suppress("unused")
    fun runToolStreaming(tool: String, argsJson: String, callId: Long): Int {
        return try {
            when (tool) {
                "yt-dlp" -> {
                    activePythonCalls[callId] = true
                    val cb = object {
                        @Suppress("unused")
                        fun onLine(id: Long, isErr: Boolean, line: String) {
                            nativePushToolLine(id, isErr, line)
                        }
                    }
                    val res: PyObject = Python.getInstance()
                        .getModule("prism_ytdlp")
                        .callAttr("run_streaming", argsJson, callId, cb)
                    activePythonCalls.remove(callId)
                    res.toInt()
                }
                "ffmpeg" -> {
                    val args = stripPipeProgressArgs(jsonArrayToArray(argsJson))
                    val done = java.util.concurrent.CountDownLatch(1)
                    var exitCode = 1
                    lateinit var session: FFmpegSession
                    session = FFmpegKit.executeWithArgumentsAsync(
                        args,
                        { completed ->
                            exitCode = completed.returnCode?.value ?: 1
                            if (ReturnCode.isSuccess(completed.returnCode)) {
                                exitCode = 0
                                nativePushToolLine(callId, false, "progress=end")
                            } else {
                                val fail = completed.failStackTrace ?: completed.allLogsAsString ?: ""
                                fail.lines().filter { it.isNotBlank() }.takeLast(10).forEach { line ->
                                    nativePushToolLine(callId, true, line)
                                }
                            }
                            activeFfmpegSessions.remove(callId)
                            done.countDown()
                        },
                        { log ->
                            val msg = log.message ?: ""
                            if (msg.isNotBlank()) {
                                msg.lines().forEach { line ->
                                    nativePushToolLine(callId, true, line)
                                }
                            }
                        },
                        { stats ->
                            val us = (stats.time * 1000.0).toLong().coerceAtLeast(0L)
                            nativePushToolLine(callId, false, "out_time_us=$us")
                            nativePushToolLine(callId, false, "progress=continue")
                        }
                    )
                    activeFfmpegSessions[callId] = session.sessionId
                    done.await()
                    exitCode
                }
                else -> 1
            }
        } catch (t: Throwable) {
            Log.e(TAG, "runToolStreaming($tool) failed", t)
            nativePushToolLine(callId, true, t.message ?: t.toString())
            activePythonCalls.remove(callId)
            activeFfmpegSessions.remove(callId)
            1
        }
    }

    @Suppress("unused")
    fun cancelTool(callId: Long) {
        activeFfmpegSessions.remove(callId)?.let { sid ->
            FFmpegKit.cancel(sid)
        }
        if (activePythonCalls.remove(callId) != null) {
            runCatching {
                Python.getInstance().getModule("prism_ytdlp").callAttr("cancel", callId)
            }
        }
    }

    private fun jsonArrayToArray(argsJson: String): Array<String> {
        val arr = JSONArray(argsJson)
        return Array(arr.length()) { idx -> arr.optString(idx, "") }
    }

    private fun stripPipeProgressArgs(args: Array<String>): Array<String> {
        val out = ArrayList<String>(args.size)
        var skipNext = false
        for (a in args) {
            if (skipNext) {
                skipNext = false
                continue
            }
            if (a == "-progress") {
                skipNext = true
                continue
            }
            out.add(a)
        }
        return out.toTypedArray()
    }
}
