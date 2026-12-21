package dev.prism.manager.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import dev.prism.manager.MainActivity
import dev.prism.manager.R
import dev.prism.manager.core.PrismBridge
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.ConcurrentHashMap

class PrismForegroundService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_PAUSE_ALL -> {
                scope.launch { runCatching { PrismBridge.invokeRaw("pauseAll") } }
            }
            ACTION_STOP -> {
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
                return START_NOT_STICKY
            }
        }
        val notif = buildNotification(this, activeCount = activeItems.size, summaryText = currentSummary())
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(NOTIF_ID, notif, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } else {
            startForeground(NOTIF_ID, notif)
        }
        return START_STICKY
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    companion object {
        const val CHANNEL_DOWNLOADS = "prism_downloads"
        const val CHANNEL_EVENTS = "prism_events"
        private const val NOTIF_ID = 1001
        private const val ACTION_PAUSE_ALL = "dev.prism.manager.PAUSE_ALL"
        private const val ACTION_STOP = "dev.prism.manager.STOP_SERVICE"

        private val activeItems = ConcurrentHashMap<String, ActiveInfo>()
        @Volatile
        private var serviceRunning = false

        private data class ActiveInfo(
            val name: String,
            val downloaded: Long,
            val size: Long?,
            val speed: Long,
        )

        fun createChannels(context: Context) {
            val nm = context.getSystemService(NotificationManager::class.java) ?: return
            nm.createNotificationChannel(
                NotificationChannel(
                    CHANNEL_DOWNLOADS,
                    "Active Downloads",
                    NotificationManager.IMPORTANCE_LOW
                ).apply {
                    description = "Ongoing downloads, torrents, and Prism Send transfers"
                }
            )
            nm.createNotificationChannel(
                NotificationChannel(
                    CHANNEL_EVENTS,
                    "Completed & Alerts",
                    NotificationManager.IMPORTANCE_DEFAULT
                ).apply {
                    description = "Completed downloads, failures, and incoming Prism Send requests"
                }
            )
        }

        fun ensureRunning(context: Context) {
            if (serviceRunning) return
            serviceRunning = true
            runCatching {
                ContextCompat.startForegroundService(
                    context,
                    Intent(context, PrismForegroundService::class.java)
                )
            }
        }

        fun handleCoreEvent(context: Context, ev: JSONObject) {
            val type = ev.optString("type")
            val payload = ev.opt("payload")
            when (type) {
                "progress" -> {
                    val arr = payload as? JSONArray ?: return
                    for (i in 0 until arr.length()) {
                        val p = arr.optJSONObject(i) ?: continue
                        val id = p.optString("id")
                        val status = p.optString("status")
                        if (status == "downloading" || status == "connecting" || status == "retrying" || status == "processing") {
                            val existing = activeItems[id]
                            activeItems[id] = ActiveInfo(
                                name = existing?.name ?: "Downloading…",
                                downloaded = p.optLong("downloaded"),
                                size = if (p.isNull("size")) existing?.size else p.optLong("size"),
                                speed = p.optLong("speed"),
                            )
                        } else {
                            activeItems.remove(id)
                        }
                    }
                    updateNotification(context)
                }
                "itemUpdated" -> {
                    val item = payload as? JSONObject ?: return
                    val id = item.optString("id")
                    val status = item.optString("status")
                    if (status == "downloading" || status == "connecting" || status == "retrying" || status == "processing") {
                        activeItems[id] = ActiveInfo(
                            name = item.optString("fileName", "Download"),
                            downloaded = item.optLong("downloaded"),
                            size = if (item.isNull("size")) null else item.optLong("size"),
                            speed = 0L,
                        )
                        ensureRunning(context)
                        updateNotification(context)
                    } else {
                        activeItems.remove(id)
                        updateNotification(context)
                    }
                }
                "completed" -> {
                    val item = payload as? JSONObject ?: return
                    activeItems.remove(item.optString("id"))
                    updateNotification(context)
                    postEventNotification(
                        context,
                        item.optString("id").hashCode(),
                        "Download complete",
                        item.optString("fileName", "Finished")
                    )
                }
                "failed" -> {
                    val item = payload as? JSONObject ?: return
                    activeItems.remove(item.optString("id"))
                    updateNotification(context)
                    val errMsg = if (item.isNull("error")) "Error" else item.optString("error", "Error").ifBlank { "Error" }
                    postEventNotification(
                        context,
                        item.optString("id").hashCode(),
                        "Download failed",
                        "${item.optString("fileName")}: $errMsg"
                    )
                }
                "notify" -> {
                    val p = payload as? JSONObject ?: return
                    postEventNotification(
                        context,
                        System.currentTimeMillis().toInt(),
                        p.optString("title", "Prism"),
                        p.optString("body", "")
                    )
                }
            }
        }

        private fun updateNotification(context: Context) {
            val nm = context.getSystemService(NotificationManager::class.java) ?: return
            if (activeItems.isEmpty() && serviceRunning) {
                serviceRunning = false
                runCatching {
                    context.startService(
                        Intent(context, PrismForegroundService::class.java).setAction(ACTION_STOP)
                    )
                }
                return
            }
            if (activeItems.isNotEmpty()) {
                ensureRunning(context)
                nm.notify(
                    NOTIF_ID,
                    buildNotification(context, activeItems.size, currentSummary())
                )
            }
        }

        private fun currentSummary(): String {
            if (activeItems.isEmpty()) return "Ready"
            val totalSpeed = activeItems.values.sumOf { it.speed }
            val speedText = if (totalSpeed > 0) " • ${formatSpeed(totalSpeed)}" else ""
            val first = activeItems.values.firstOrNull()?.name ?: "Downloading"
            return if (activeItems.size == 1) {
                "$first$speedText"
            } else {
                "${activeItems.size} active downloads$speedText"
            }
        }

        private fun buildNotification(
            context: Context,
            activeCount: Int,
            summaryText: String,
        ): Notification {
            val openIntent = PendingIntent.getActivity(
                context,
                0,
                Intent(context, MainActivity::class.java),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
            )
            val pauseIntent = PendingIntent.getService(
                context,
                1,
                Intent(context, PrismForegroundService::class.java).setAction(ACTION_PAUSE_ALL),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
            )
            val builder = NotificationCompat.Builder(context, CHANNEL_DOWNLOADS)
                .setSmallIcon(R.mipmap.ic_launcher)
                .setContentTitle(if (activeCount > 0) "Prism Downloading" else "Prism Active")
                .setContentText(summaryText)
                .setContentIntent(openIntent)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
            if (activeCount > 0) {
                builder.addAction(0, "Pause all", pauseIntent)
            }
            return builder.build()
        }

        private fun postEventNotification(context: Context, id: Int, title: String, body: String) {
            val nm = context.getSystemService(NotificationManager::class.java) ?: return
            val openIntent = PendingIntent.getActivity(
                context,
                id,
                Intent(context, MainActivity::class.java),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
            )
            val notif = NotificationCompat.Builder(context, CHANNEL_EVENTS)
                .setSmallIcon(R.mipmap.ic_launcher)
                .setContentTitle(title)
                .setContentText(body)
                .setAutoCancel(true)
                .setContentIntent(openIntent)
                .build()
            nm.notify(id, notif)
        }

        private fun formatSpeed(bps: Long): String {
            return when {
                bps >= 1024 * 1024 -> String.format("%.1f MB/s", bps / (1024.0 * 1024.0))
                bps >= 1024 -> String.format("%.0f KB/s", bps / 1024.0)
                else -> "$bps B/s"
            }
        }
    }
}
