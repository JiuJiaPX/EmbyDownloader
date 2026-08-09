package com.dud.embydownloader.download

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import com.dud.embydownloader.EmbyDownloaderApp
import com.dud.embydownloader.MainActivity
import com.dud.embydownloader.R
import com.dud.embydownloader.emby.model.DownloadPhase
import com.dud.embydownloader.util.formatBytes
import com.dud.embydownloader.util.formatSpeed
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

class DownloadForegroundService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var observeJob: Job? = null
    private val activeProgressIds = mutableSetOf<Int>()
    private val knownStates = mutableMapOf<String, TransferItemState>()
    private val completedNamesThisSession = linkedSetOf<String>()

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        createChannels()
        val bootstrap = buildProgressSummaryNotification(
            title = getString(R.string.download_notification_title),
            text = "准备下载…",
            progress = -1
        )
        ServiceCompat.startForeground(
            this,
            SUMMARY_NOTIFICATION_ID,
            bootstrap,
            ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
        )
        observeJob = scope.launch {
            val repo = EmbyDownloaderApp.transferRepository
            // 不用 collectLatest：避免保存阶段高频进度把“完成”通知刷新冲掉
            repo.items.collect { items ->
                syncNotifications(items, repo.summary.value)
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int = START_STICKY

    override fun onDestroy() {
        observeJob?.cancel()
        scope.cancel()
        clearProgressNotifications()
        super.onDestroy()
    }

    private fun syncNotifications(items: List<TransferItem>, summary: String) {
        val nm = getSystemService(NotificationManager::class.java)

        // 先处理新完成的任务：取消进度通知，再发完成通知（避免 OEM 复用 ongoing 进度条）
        items.forEach { item ->
            val previous = knownStates[item.id]
            if (item.state == TransferItemState.COMPLETED &&
                previous != TransferItemState.COMPLETED
            ) {
                completedNamesThisSession += item.displayName
                val progressId = progressNotificationId(item.id)
                nm.cancel(progressId)
                activeProgressIds.remove(progressId)
                nm.notify(
                    completedNotificationId(item.id),
                    buildCompletedItemNotification(item)
                )
            }
        }
        knownStates.clear()
        items.forEach { knownStates[it.id] = it.state }

        val visible = items.filter {
            it.state == TransferItemState.RUNNING ||
                it.state == TransferItemState.PAUSED ||
                it.state == TransferItemState.QUEUED
        }

        if (visible.isEmpty()) {
            clearProgressNotifications()
            ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
            if (completedNamesThisSession.isNotEmpty()) {
                nm.notify(
                    COMPLETED_SUMMARY_ID,
                    buildCompletedSummaryNotification(completedNamesThisSession.toList())
                )
                completedNamesThisSession.clear()
            }
            stopSelf()
            return
        }

        val runningOrPaused = visible.filter {
            it.state == TransferItemState.RUNNING || it.state == TransferItemState.PAUSED
        }
        val queuedCount = visible.count { it.state == TransferItemState.QUEUED }

        val currentProgressIds = linkedSetOf<Int>()
        runningOrPaused.forEach { item ->
            val id = progressNotificationId(item.id)
            currentProgressIds += id
            nm.notify(id, buildProgressItemNotification(item))
        }

        (activeProgressIds - currentProgressIds).forEach { leftoverId ->
            nm.cancel(leftoverId)
        }
        activeProgressIds.clear()
        activeProgressIds.addAll(currentProgressIds)

        val overallProgress = overallProgressPercent(runningOrPaused)
        val title = when {
            runningOrPaused.size > 1 -> "正在下载 ${runningOrPaused.size} 项"
            runningOrPaused.size == 1 -> {
                val item = runningOrPaused.first()
                when (item.phase) {
                    DownloadPhase.SAVING_TO_DESTINATION -> "正在保存 · ${item.displayName}"
                    DownloadPhase.REMUXING -> "正在混流 · ${item.displayName}"
                    DownloadPhase.DOWNLOADING -> item.displayName
                }
            }
            else -> getString(R.string.download_notification_title)
        }
        val text = when {
            runningOrPaused.isEmpty() && queuedCount > 0 -> "排队中 $queuedCount 项"
            runningOrPaused.size > 1 -> {
                val lines = runningOrPaused.joinToString(" · ") {
                    val tag = when (it.phase) {
                        DownloadPhase.SAVING_TO_DESTINATION -> "保存"
                        DownloadPhase.REMUXING -> "混流"
                        DownloadPhase.DOWNLOADING -> "${itemPercent(it)}%"
                    }
                    "${shortName(it.displayName)} $tag"
                }
                if (queuedCount > 0) "$lines · 排队 $queuedCount" else lines
            }
            runningOrPaused.size == 1 -> itemDetailLine(runningOrPaused.first())
            else -> summary
        }

        val summaryNotification = buildProgressSummaryNotification(
            title = title,
            text = text,
            progress = overallProgress,
            bigText = if (runningOrPaused.size > 1) {
                buildString {
                    runningOrPaused.forEach { item ->
                        appendLine("• ${item.displayName}")
                        appendLine("  ${itemDetailLine(item)}")
                    }
                    if (queuedCount > 0) append("排队 $queuedCount 项")
                }.trim()
            } else {
                null
            }
        )
        startForeground(SUMMARY_NOTIFICATION_ID, summaryNotification)
    }

    private fun clearProgressNotifications() {
        val nm = getSystemService(NotificationManager::class.java)
        activeProgressIds.forEach { nm.cancel(it) }
        activeProgressIds.clear()
        nm.cancel(SUMMARY_NOTIFICATION_ID)
    }

    private fun createChannels() {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel(
                PROGRESS_CHANNEL_ID,
                getString(R.string.download_channel_name),
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = getString(R.string.download_channel_desc)
            }
        )
        nm.createNotificationChannel(
            NotificationChannel(
                COMPLETED_CHANNEL_ID,
                getString(R.string.download_completed_channel_name),
                NotificationManager.IMPORTANCE_DEFAULT
            ).apply {
                description = getString(R.string.download_completed_channel_desc)
            }
        )
    }

    private fun contentPendingIntent(requestCode: Int = 0): PendingIntent {
        val launch = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        return PendingIntent.getActivity(
            this,
            requestCode,
            launch,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    private fun buildProgressSummaryNotification(
        title: String,
        text: String,
        progress: Int,
        bigText: String? = null
    ): Notification {
        val builder = NotificationCompat.Builder(this, PROGRESS_CHANNEL_ID)
            .setContentTitle(title)
            .setContentText(text)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentIntent(contentPendingIntent(1))
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setCategory(NotificationCompat.CATEGORY_PROGRESS)
            .setGroup(GROUP_KEY)
            .setGroupSummary(true)

        if (!bigText.isNullOrBlank()) {
            builder.setStyle(NotificationCompat.BigTextStyle().bigText(bigText))
        }
        applyProgress(builder, progress)
        return builder.build()
    }

    private fun buildProgressItemNotification(item: TransferItem): Notification {
        val percent = itemPercent(item)
        val title = when (item.state) {
            TransferItemState.PAUSED -> "已暂停 · ${item.displayName}"
            TransferItemState.RUNNING -> when (item.phase) {
                DownloadPhase.SAVING_TO_DESTINATION -> "正在保存 · ${item.displayName}"
                DownloadPhase.REMUXING -> "正在混流 · ${item.displayName}"
                DownloadPhase.DOWNLOADING -> item.displayName
            }
            else -> item.displayName
        }
        val builder = NotificationCompat.Builder(this, PROGRESS_CHANNEL_ID)
            .setContentTitle(title)
            .setContentText(itemDetailLine(item))
            .setSmallIcon(
                if (item.state == TransferItemState.PAUSED) {
                    android.R.drawable.ic_media_pause
                } else {
                    android.R.drawable.stat_sys_download
                }
            )
            .setContentIntent(contentPendingIntent(progressNotificationId(item.id)))
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setCategory(NotificationCompat.CATEGORY_PROGRESS)
            .setGroup(GROUP_KEY)
            .setSortKey(item.id)
            .setProgress(100, if (item.totalBytes > 0) percent else 0, item.totalBytes <= 0)

        return builder.build()
    }

    private fun buildCompletedItemNotification(item: TransferItem): Notification {
        val location = downloadLocationLabel()
        return NotificationCompat.Builder(this, COMPLETED_CHANNEL_ID)
            .setContentTitle(getString(R.string.download_completed_title))
            .setContentText(item.displayName)
            .setStyle(
                NotificationCompat.BigTextStyle()
                    .bigText("${item.displayName}\n已保存到 $location")
            )
            .setSmallIcon(android.R.drawable.stat_sys_download_done)
            .setContentIntent(contentPendingIntent(completedNotificationId(item.id)))
            .setAutoCancel(true)
            .setOngoing(false)
            .setOnlyAlertOnce(true)
            .setCategory(NotificationCompat.CATEGORY_STATUS)
            .setGroup(GROUP_KEY)
            // 明确清掉进度条样式
            .setProgress(0, 0, false)
            .build()
    }

    private fun buildCompletedSummaryNotification(names: List<String>): Notification {
        val title = getString(R.string.download_completed_title)
        val text = if (names.size == 1) {
            names.first()
        } else {
            "共完成 ${names.size} 项"
        }
        val location = downloadLocationLabel()
        val bigText = buildString {
            names.forEach { appendLine("• $it") }
            append("已保存到 $location")
        }
        return NotificationCompat.Builder(this, COMPLETED_CHANNEL_ID)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(bigText.trim()))
            .setSmallIcon(android.R.drawable.stat_sys_download_done)
            .setContentIntent(contentPendingIntent(2))
            .setAutoCancel(true)
            .setOngoing(false)
            .setCategory(NotificationCompat.CATEGORY_STATUS)
            .setGroup(GROUP_KEY)
            .setGroupSummary(true)
            .setProgress(0, 0, false)
            .build()
    }

    private fun applyProgress(builder: NotificationCompat.Builder, progress: Int) {
        if (progress < 0) {
            builder.setProgress(100, 0, true)
        } else {
            builder.setProgress(100, progress.coerceIn(0, 100), false)
        }
    }

    private fun itemPercent(item: TransferItem): Int =
        (item.progress * 100f).roundToInt().coerceIn(0, 100)

    private fun overallProgressPercent(items: List<TransferItem>): Int {
        if (items.isEmpty()) return -1
        val withTotal = items.filter { it.totalBytes > 0 }
        if (withTotal.isEmpty()) return -1
        val downloaded = withTotal.sumOf { it.downloadedBytes.coerceAtMost(it.totalBytes) }
        val total = withTotal.sumOf { it.totalBytes }
        if (total <= 0L) return -1
        return ((downloaded.toDouble() / total.toDouble()) * 100.0).roundToInt().coerceIn(0, 100)
    }

    private fun itemDetailLine(item: TransferItem): String = buildString {
        if (item.state == TransferItemState.RUNNING) {
            when (item.phase) {
                DownloadPhase.SAVING_TO_DESTINATION -> {
                    append("正在写入公共下载目录")
                    if (item.totalBytes > 0) {
                        append(" · ")
                        append(itemPercent(item))
                        append('%')
                    }
                    return@buildString
                }
                DownloadPhase.REMUXING -> {
                    append(item.error.ifBlank { "正在本地混流所选轨道" })
                    return@buildString
                }
                DownloadPhase.DOWNLOADING -> Unit
            }
        }
        append(formatBytes(item.downloadedBytes))
        if (item.totalBytes > 0) {
            append(" / ")
            append(formatBytes(item.totalBytes))
            append(" · ")
            append(itemPercent(item))
            append('%')
        }
        val speed = formatSpeed(item.speedBytesPerSec)
        if (speed.isNotBlank() && item.state == TransferItemState.RUNNING) {
            append(" · ")
            append(speed)
        }
    }

    private fun shortName(name: String, max: Int = 18): String =
        if (name.length <= max) name else name.take(max - 1) + "…"

    private fun downloadLocationLabel(): String {
        val uri = runCatching {
            kotlinx.coroutines.runBlocking {
                EmbyDownloaderApp.settingsRepository.currentDownloadTreeUri()
            }
        }.getOrNull()
        return MediaStorePublisher.displayLocationLabel(this, uri)
    }

    companion object {
        private const val PROGRESS_CHANNEL_ID = "emby_download"
        private const val COMPLETED_CHANNEL_ID = "emby_download_completed"
        private const val GROUP_KEY = "emby_download_group"
        private const val SUMMARY_NOTIFICATION_ID = 1001
        private const val COMPLETED_SUMMARY_ID = 1002
        private const val PROGRESS_ITEM_BASE = 2000
        private const val COMPLETED_ITEM_BASE = 3000

        fun progressNotificationId(itemId: String): Int =
            PROGRESS_ITEM_BASE + (itemId.hashCode() and 0x7FFFFFFF) % 100000

        fun completedNotificationId(itemId: String): Int =
            COMPLETED_ITEM_BASE + (itemId.hashCode() and 0x7FFFFFFF) % 100000

        fun stop(context: Context) {
            context.stopService(Intent(context, DownloadForegroundService::class.java))
        }
    }
}
