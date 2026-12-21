package dev.prism.manager

import android.app.Application
import android.content.Context
import dev.prism.manager.core.PrismBridge
import dev.prism.manager.service.PrismForegroundService
import java.io.File

class PrismApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        installCrashRecorder(this)
        PrismBridge.attachContext(this)
        runCatching { PrismForegroundService.createChannels(this) }
    }

    companion object {
        private const val CRASH_FILE = "last_crash.txt"

        private fun installCrashRecorder(context: Context) {
            val prev = Thread.getDefaultUncaughtExceptionHandler()
            val file = File(context.filesDir, CRASH_FILE)
            Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
                runCatching {
                    file.writeText(
                        "Thread: ${thread.name}\n${throwable.stackTraceToString()}"
                    )
                }
                prev?.uncaughtException(thread, throwable)
            }
        }

        fun readCrashLog(context: Context): String? = runCatching {
            val f = File(context.filesDir, CRASH_FILE)
            if (f.exists()) f.readText().takeIf { it.isNotBlank() } else null
        }.getOrNull()

        fun clearCrashLog(context: Context) {
            runCatching { File(context.filesDir, CRASH_FILE).delete() }
        }
    }
}
