package com.dud.embydownloader.download

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import com.dud.embydownloader.data.AppSession
import com.dud.embydownloader.data.InterruptedDownloadRecord
import com.dud.embydownloader.data.InterruptedDownloadStore
import com.dud.embydownloader.data.SettingsRepository
import com.dud.embydownloader.emby.EmbyApiException
import com.dud.embydownloader.emby.EmbyRateLimitedException
import com.dud.embydownloader.emby.model.BaseItemDto
import com.dud.embydownloader.emby.model.DownloadPhase
import com.dud.embydownloader.emby.model.StreamTrackSelection
import com.dud.embydownloader.util.AppLog
import com.google.gson.Gson
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger

data class InterruptedDownloadPrompt(
    val records: List<InterruptedDownloadRecord>
) {
    val message: String
        get() {
            val first = records.firstOrNull()?.displayName ?: "未知"
            return if (records.size == 1) {
                "「$first」下载意外中断，是否继续下载？"
            } else {
                "发现 ${records.size} 项意外中断的下载（如「$first」等），是否全部继续？"
            }
        }
}

class TransferRepository(
    private val appContext: Context,
    private val interruptedStore: InterruptedDownloadStore,
    private val settingsRepository: SettingsRepository
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    /** 网络下载专用线程池；池大小按初始上限，实际并发由 [maxConcurrent] 控制。 */
    private val downloadDispatcher = Executors.newFixedThreadPool(DEFAULT_MAX_CONCURRENT) { r ->
        Thread(r, "emby-dl").apply { isDaemon = true }
    }.asCoroutineDispatcher()
    private val scheduleMutex = Mutex()
    private val controls = ConcurrentHashMap<String, DownloadControl>()
    private val workerFlags = ConcurrentHashMap<String, Boolean>()
    private val lastPersistAtMs = ConcurrentHashMap<String, Long>()
    /** 服务端若返回 429，会降为 1，避免第二路反复重试失败。 */
    private val maxConcurrent = AtomicInteger(DEFAULT_MAX_CONCURRENT)
    private val gson = Gson()

    private val _items = MutableStateFlow<List<TransferItem>>(emptyList())
    val items: StateFlow<List<TransferItem>> = _items.asStateFlow()

    private val _summary = MutableStateFlow("暂无传输任务")
    val summary: StateFlow<String> = _summary.asStateFlow()

    private val _interruptPrompt = MutableStateFlow<InterruptedDownloadPrompt?>(null)
    val interruptPrompt: StateFlow<InterruptedDownloadPrompt?> = _interruptPrompt.asStateFlow()

    val isBusy: Boolean
        get() = _items.value.any { it.isActive || it.state == TransferItemState.QUEUED }

    fun enqueue(
        embyItems: List<BaseItemDto>,
        trackSelections: Map<String, StreamTrackSelection> = emptyMap()
    ): Boolean {
        if (embyItems.isEmpty()) return false
        if (!AppSession.isLoggedIn) return false

        val client = AppSession.createClient()
        val created = embyItems.map { item ->
            val selection = item.Id?.let { trackSelections[it] }
            val fileName = client.suggestFileName(item, selection)
            val control = DownloadControl()
            val transfer = TransferItem(
                embyItem = item,
                fileName = fileName,
                totalBytes = item.MediaSources?.firstOrNull()?.Size ?: -1L,
                trackSelection = selection,
                control = control
            )
            controls[transfer.id] = control
            workerFlags[transfer.id] = false
            transfer
        }
        _items.update { it + created }
        refreshSummary()
        ensureServiceRunning()
        scope.launch { kickScheduler() }
        return true
    }

    /** 登录成功后检查是否有归属本账号的意外中断任务。 */
    fun checkInterruptedDownloads() {
        scope.launch {
            if (!AppSession.isLoggedIn) return@launch
            val userId = AppSession.user?.Id ?: return@launch
            val records = interruptedStore.getForAccount(AppSession.serverUrl, userId)
                .filter { record -> _items.value.none { it.id == record.id } }
            _interruptPrompt.value = if (records.isEmpty()) null else InterruptedDownloadPrompt(records)
        }
    }

    fun resumeInterruptedDownloads() {
        val prompt = _interruptPrompt.value ?: return
        _interruptPrompt.value = null
        scope.launch {
            for (record in prompt.records) {
                restoreRecord(record)
            }
            ensureServiceRunning()
            kickScheduler()
        }
    }

    fun discardInterruptedDownloads() {
        val prompt = _interruptPrompt.value ?: return
        _interruptPrompt.value = null
        scope.launch {
            for (record in prompt.records) {
                MediaStorePublisher.delete(appContext, record.partContentUri)
                interruptedStore.remove(record.id)
            }
        }
    }

    fun pause(itemId: String) {
        val item = _items.value.find { it.id == itemId } ?: return
        if (item.state != TransferItemState.RUNNING) return
        controls[itemId]?.pause()
        updateItem(itemId) { it.copy(state = TransferItemState.PAUSED, speedBytesPerSec = 0) }
        refreshSummary()
        persistItem(itemId, force = true)
    }

    fun resume(itemId: String) {
        val item = _items.value.find { it.id == itemId } ?: return
        when (item.state) {
            TransferItemState.PAUSED,
            TransferItemState.FAILED,
            TransferItemState.CANCELLED,
            TransferItemState.QUEUED -> {
                val control = DownloadControl()
                controls[itemId] = control
                updateItem(itemId) {
                    it.copy(state = TransferItemState.QUEUED, error = "", control = control)
                }
                persistItem(itemId, force = true)
                ensureServiceRunning()
                scope.launch { kickScheduler() }
            }
            else -> Unit
        }
    }

    fun cancel(itemId: String) {
        val item = _items.value.find { it.id == itemId } ?: return
        when (item.state) {
            TransferItemState.QUEUED -> {
                updateItem(itemId) { it.copy(state = TransferItemState.CANCELLED) }
                clearPersisted(itemId)
                refreshSummary()
                scope.launch { kickScheduler() }
            }
            TransferItemState.RUNNING, TransferItemState.PAUSED -> {
                controls[itemId]?.cancel()
                updateItem(itemId) {
                    it.copy(state = TransferItemState.CANCELLED, speedBytesPerSec = 0)
                }
                refreshSummary()
                if (workerFlags[itemId] != true) {
                    // worker 已退出：立刻清 .part + 持久化
                    cleanupPartial(itemId)
                    scope.launch { kickScheduler() }
                }
            }
            else -> Unit
        }
    }

    fun retry(itemId: String) {
        val item = _items.value.find { it.id == itemId } ?: return
        if (item.state != TransferItemState.FAILED && item.state != TransferItemState.CANCELLED) return
        val control = DownloadControl()
        controls[itemId] = control
        updateItem(itemId) { it.copy(state = TransferItemState.QUEUED, error = "", control = control) }
        persistItem(itemId, force = true)
        ensureServiceRunning()
        scope.launch { kickScheduler() }
    }

    fun removeFinished() {
        _items.update { list ->
            list.filterNot {
                it.state == TransferItemState.COMPLETED || it.state == TransferItemState.CANCELLED
            }
        }
        refreshSummary()
    }

    fun removeItem(itemId: String, deletePartial: Boolean) {
        val item = _items.value.find { it.id == itemId } ?: return
        if (item.isActive) controls[itemId]?.cancel()
        if (deletePartial && item.state != TransferItemState.COMPLETED) {
            MediaStorePublisher.delete(appContext, item.partContentUri)
        }
        clearPersisted(itemId)
        controls.remove(itemId)
        workerFlags.remove(itemId)
        _items.update { list -> list.filterNot { it.id == itemId } }
        refreshSummary()
        scope.launch { kickScheduler() }
    }

    private fun restoreRecord(record: InterruptedDownloadRecord) {
        if (_items.value.any { it.id == record.id }) return
        val embyItem = runCatching {
            gson.fromJson(record.embyItemJson, BaseItemDto::class.java)
        }.getOrNull() ?: return

        var partUri = record.partContentUri
        var downloaded = record.downloadedBytes
        val trackSelection = record.trackSelectionJson?.let { raw ->
            runCatching { gson.fromJson(raw, StreamTrackSelection::class.java) }.getOrNull()
        }
        if (!partUri.isNullOrBlank()) {
            val uri = Uri.parse(partUri)
            if (!MediaStorePublisher.exists(appContext, uri)) {
                partUri = null
                downloaded = 0L
            } else {
                downloaded = MediaStorePublisher.length(appContext, uri).takeIf { it > 0 } ?: downloaded
            }
        }

        val control = DownloadControl()
        val transfer = TransferItem(
            id = record.id,
            embyItem = embyItem,
            fileName = record.fileName,
            state = TransferItemState.QUEUED,
            downloadedBytes = downloaded,
            totalBytes = record.totalBytes,
            partContentUri = partUri,
            trackSelection = trackSelection,
            control = control
        )
        controls[transfer.id] = control
        workerFlags[transfer.id] = false
        _items.update { it + transfer }
        persistItem(transfer.id, force = true)
        refreshSummary()
    }

    private suspend fun kickScheduler() {
        scheduleMutex.withLock {
            val snapshot = _items.value
            // 混流不占下载槽，避免「一个在混流时另一个只能排队」
            val usedSlots = snapshot.count { item ->
                workerFlags[item.id] == true && item.phase != DownloadPhase.REMUXING
            }
            val limit = maxConcurrent.get().coerceAtLeast(1)
            var slots = (limit - usedSlots).coerceAtLeast(0)
            if (slots <= 0) return@withLock
            val launched = mutableListOf<String>()
            for (item in snapshot) {
                if (slots <= 0) break
                if (item.state != TransferItemState.QUEUED) continue
                if (workerFlags[item.id] == true) continue
                launchItem(item.id)
                launched += item.fileName
                slots--
            }
            if (launched.isNotEmpty()) {
                AppLog.append(
                    appContext,
                    "SCHEDULE",
                    "start ${launched.size} task(s) usedWas=$usedSlots max=$limit names=$launched"
                )
            }
        }
        refreshSummary()
    }

    private fun launchItem(itemId: String) {
        workerFlags[itemId] = true
        val control = controls.getOrPut(itemId) { DownloadControl() }.also { it.reset() }
        updateItem(itemId) {
            it.copy(state = TransferItemState.RUNNING, control = control, error = "")
        }
        persistItem(itemId, force = true)
        scope.launch {
            try {
                downloadWithRetry(itemId)
                val current = _items.value.find { it.id == itemId }
                if (control.isCancelled || current?.state == TransferItemState.CANCELLED) {
                    cleanupPartial(itemId)
                    updateItem(itemId) {
                        it.copy(state = TransferItemState.CANCELLED, speedBytesPerSec = 0)
                    }
                } else if (current?.state == TransferItemState.PAUSED || control.isPaused) {
                    syncDownloadedFromPart(itemId)
                    updateItem(itemId) {
                        it.copy(state = TransferItemState.PAUSED, speedBytesPerSec = 0, error = "")
                    }
                    persistItem(itemId, force = true)
                } else if (current?.state != TransferItemState.COMPLETED &&
                    current?.state != TransferItemState.QUEUED
                ) {
                    markCompletedLocally(itemId)
                }
            } catch (ex: Throwable) {
                if (ex is kotlinx.coroutines.CancellationException) throw ex
                if (ex is DownloadPausedException) {
                    val current = _items.value.find { it.id == itemId }
                    if (current?.state == TransferItemState.PAUSED ||
                        current?.state == TransferItemState.RUNNING
                    ) {
                        syncDownloadedFromPart(itemId)
                        updateItem(itemId) {
                            it.copy(state = TransferItemState.PAUSED, speedBytesPerSec = 0, error = "")
                        }
                        persistItem(itemId, force = true)
                    }
                    return@launch
                }
                if (ex is DownloadCancelledException) {
                    cleanupPartial(itemId)
                    updateItem(itemId) {
                        it.copy(state = TransferItemState.CANCELLED, speedBytesPerSec = 0)
                    }
                    return@launch
                }
                if (ex is EmbyRateLimitedException) {
                    handleRateLimited(itemId, ex)
                    return@launch
                }
                if (control.isCancelled) {
                    cleanupPartial(itemId)
                    updateItem(itemId) {
                        it.copy(state = TransferItemState.CANCELLED, speedBytesPerSec = 0)
                    }
                } else if (control.isPaused) {
                    val current = _items.value.find { it.id == itemId }
                    if (current?.state != TransferItemState.QUEUED) {
                        syncDownloadedFromPart(itemId)
                        updateItem(itemId) {
                            it.copy(state = TransferItemState.PAUSED, speedBytesPerSec = 0, error = "")
                        }
                        persistItem(itemId, force = true)
                    }
                } else {
                    val message = when (ex) {
                        is EmbyApiException -> ex.message
                        else -> ex.message ?: ex::class.java.simpleName
                    }
                    val current = _items.value.find { it.id == itemId }
                    AppLog.append(
                        appContext,
                        "TRANSFER_FAIL",
                        buildString {
                            appendLine("itemId=$itemId")
                            appendLine("fileName=${current?.fileName}")
                            appendLine("phase=${current?.phase}")
                            appendLine("trackSelection=${current?.trackSelection}")
                            appendLine("partContentUri=${current?.partContentUri}")
                            appendLine("downloadedBytes=${current?.downloadedBytes}")
                            appendLine("totalBytes=${current?.totalBytes}")
                            append(AppLog.deviceHeader())
                        },
                        ex
                    )
                    updateItem(itemId) {
                        it.copy(
                            state = TransferItemState.FAILED,
                            phase = DownloadPhase.DOWNLOADING,
                            speedBytesPerSec = 0,
                            error = message ?: "下载失败"
                        )
                    }
                    persistItem(itemId, force = true)
                }
            } finally {
                workerFlags[itemId] = false
                refreshSummary()
                kickScheduler()
            }
        }
    }

    /** 429：若另有任务在下，降为单路并把本任务重新入队；单独仍 429 则按失败处理。 */
    private fun handleRateLimited(itemId: String, ex: EmbyRateLimitedException) {
        syncDownloadedFromPart(itemId)
        val othersDownloading = _items.value.any { other ->
            other.id != itemId &&
                workerFlags[other.id] == true &&
                other.phase != DownloadPhase.REMUXING
        }
        if (othersDownloading || maxConcurrent.get() > 1) {
            maxConcurrent.set(1)
            AppLog.append(
                appContext,
                "RATE_LIMIT",
                "HTTP 429 → maxConcurrent=1, requeue itemId=$itemId others=$othersDownloading"
            )
            updateItem(itemId) {
                it.copy(
                    state = TransferItemState.QUEUED,
                    phase = DownloadPhase.DOWNLOADING,
                    speedBytesPerSec = 0,
                    error = "服务器限制同时下载，已改为逐个排队…"
                )
            }
            persistItem(itemId, force = true)
            return
        }
        AppLog.append(appContext, "TRANSFER_FAIL", "rate limited alone itemId=$itemId", ex)
        updateItem(itemId) {
            it.copy(
                state = TransferItemState.FAILED,
                phase = DownloadPhase.DOWNLOADING,
                speedBytesPerSec = 0,
                error = ex.message ?: "服务器限流（HTTP 429）"
            )
        }
        persistItem(itemId, force = true)
    }

    private suspend fun downloadWithRetry(itemId: String) {
        var attempt = 0
        var lastError: Exception? = null
        while (attempt <= MAX_AUTO_RETRIES) {
            val control = controls[itemId] ?: DownloadControl()
            if (control.isCancelled) throw DownloadCancelledException()
            if (control.isPaused) throw DownloadPausedException()
            try {
                runDownload(itemId)
                return
            } catch (ex: DownloadCancelledException) {
                throw ex
            } catch (ex: DownloadPausedException) {
                throw ex
            } catch (ex: EmbyRateLimitedException) {
                throw ex
            } catch (ex: Exception) {
                lastError = ex
                attempt++
                if (attempt > MAX_AUTO_RETRIES || control.isCancelled || control.isPaused) break
                // 续传前同步 .part 已写入长度，避免并发超时后用旧进度开 Range
                syncDownloadedFromPart(itemId)
                updateItem(itemId) {
                    it.copy(
                        speedBytesPerSec = 0,
                        error = "连接中断，正在重试（$attempt/$MAX_AUTO_RETRIES）…"
                    )
                }
                persistItem(itemId, force = true)
                delay((1_500L * attempt).coerceAtMost(12_000L))
                if (control.isCancelled) throw DownloadCancelledException()
                if (control.isPaused) throw DownloadPausedException()
                updateItem(itemId) { it.copy(error = "") }
            }
        }
        val control = controls[itemId]
        if (control?.isPaused == true) throw DownloadPausedException()
        if (control?.isCancelled == true) throw DownloadCancelledException()
        throw lastError ?: EmbyApiException("下载失败")
    }

    private suspend fun runDownload(itemId: String) {
        val item = _items.value.find { it.id == itemId }
            ?: throw EmbyApiException("任务不存在")
        val control = controls[itemId] ?: item.control
        val client = AppSession.createClient()
        val subdir = MediaStorePublisher.relativeSubdirFor(item.embyItem)
        val treeUri = settingsRepository.currentDownloadTreeUri()
        val selection = item.trackSelection

        // 轨道下载：先存完整源文件，再本地混流成最终格式（mkv/mp4）
        // 源文件名加 .full，避免与最终产物同名冲突（尤其输出也是 mkv 时）
        val intermediateName = if (selection != null) {
            val base = client.suggestFileName(item.embyItem, trackSelection = null)
            val dot = base.lastIndexOf('.')
            if (dot > 0) {
                base.substring(0, dot) + ".full" + base.substring(dot)
            } else {
                "$base.full"
            }
        } else {
            item.fileName
        }
        val finalName = if (selection != null) {
            client.suggestFileName(item.embyItem, selection)
        } else {
            item.fileName
        }

        val partUri = MediaStorePublisher.ensurePartUri(
            context = appContext,
            finalDisplayName = intermediateName,
            relativeSubdir = subdir,
            existingUri = item.partContentUri,
            treeUri = treeUri
        )
        updateItem(itemId) {
            it.copy(
                partContentUri = partUri.toString(),
                fileName = finalName
            )
        }
        persistItem(itemId, force = true)

        val existing = MediaStorePublisher.length(appContext, partUri)
        if (existing > 0L) {
            updateItem(itemId) { it.copy(downloadedBytes = existing) }
        }

        var lastBytes = if (existing > 0L) existing else item.downloadedBytes
        var lastTimeNs = System.nanoTime()

        fun emit(downloaded: Long, total: Long?, phase: DownloadPhase) {
            val now = System.nanoTime()
            val elapsed = now - lastTimeNs
            val speed = if (elapsed >= 200_000_000L) {
                val s = ((downloaded - lastBytes) * 1_000_000_000L) / elapsed
                lastBytes = downloaded
                lastTimeNs = now
                s.coerceAtLeast(0)
            } else {
                _items.value.find { it.id == itemId }?.speedBytesPerSec ?: 0L
            }
            updateItem(itemId) {
                it.copy(
                    downloadedBytes = downloaded,
                    totalBytes = if (total != null && total > 0) total else it.totalBytes,
                    speedBytesPerSec = speed,
                    phase = phase
                )
            }
            persistItem(itemId, force = false)
        }

        val publishedSize = withContext(downloadDispatcher) {
            client.downloadItem(
                item = item.embyItem,
                existingBytes = existing,
                openOutput = { append ->
                    MediaStorePublisher.openOutputStream(appContext, partUri, append)
                },
                control = control,
                onProgress = { downloaded, total ->
                    emit(downloaded, total, DownloadPhase.DOWNLOADING)
                }
            )
        }

        // 先落成完整源文件名（非 .part）
        updateItem(itemId) { it.copy(phase = DownloadPhase.SAVING_TO_DESTINATION, speedBytesPerSec = 0) }
        MediaStorePublisher.finalizePart(appContext, partUri, intermediateName)

        var resultSize = publishedSize
        if (selection != null) {
            updateItem(itemId) {
                it.copy(
                    phase = DownloadPhase.REMUXING,
                    speedBytesPerSec = 0,
                    error = "正在本地混流所选轨道…"
                )
            }
            persistItem(itemId, force = true)
            // 混流让出下载槽，立刻拉起下一个排队任务
            kickScheduler()
            val sourceUri = partUri
            val remuxed = LocalRemuxer.remuxSelectedTracks(
                context = appContext,
                sourceUri = sourceUri,
                selection = selection,
                workId = itemId,
                control = control,
                onProgress = { percent ->
                    updateItem(itemId) {
                        it.copy(
                            phase = DownloadPhase.REMUXING,
                            error = "正在本地混流（$percent%）…"
                        )
                    }
                }
            )
            try {
                LocalRemuxer.publishRemuxedFile(
                    context = appContext,
                    remuxedFile = remuxed,
                    finalDisplayName = finalName,
                    relativeSubdir = subdir,
                    treeUri = treeUri,
                    control = control
                )
                resultSize = remuxed.length()
                // 混流成功后再删除完整源文件
                MediaStorePublisher.delete(appContext, sourceUri)
            } finally {
                runCatching { remuxed.delete() }
            }
        }

        updateItem(itemId) {
            it.copy(
                state = TransferItemState.COMPLETED,
                downloadedBytes = resultSize,
                totalBytes = if (it.totalBytes <= 0) resultSize else it.totalBytes,
                speedBytesPerSec = 0,
                phase = DownloadPhase.DOWNLOADING,
                error = "",
                partContentUri = null,
                fileName = finalName
            )
        }
        clearPersisted(itemId)
    }

    private fun markCompletedLocally(itemId: String) {
        updateItem(itemId) {
            it.copy(
                state = TransferItemState.COMPLETED,
                phase = DownloadPhase.DOWNLOADING,
                speedBytesPerSec = 0,
                error = ""
            )
        }
        clearPersisted(itemId)
    }

    private fun cleanupPartial(itemId: String) {
        val item = _items.value.find { it.id == itemId } ?: return
        MediaStorePublisher.delete(appContext, item.partContentUri)
        updateItem(itemId) { it.copy(downloadedBytes = 0, partContentUri = null) }
        clearPersisted(itemId)
    }

    private fun syncDownloadedFromPart(itemId: String) {
        val item = _items.value.find { it.id == itemId } ?: return
        val uri = item.partContentUri ?: return
        val length = MediaStorePublisher.length(appContext, Uri.parse(uri))
        if (length > 0L) {
            updateItem(itemId) { it.copy(downloadedBytes = length) }
        }
    }

    private fun persistItem(itemId: String, force: Boolean) {
        if (!AppSession.isLoggedIn) return
        val userId = AppSession.user?.Id ?: return
        val item = _items.value.find { it.id == itemId } ?: return
        if (item.partContentUri.isNullOrBlank() &&
            item.state != TransferItemState.RUNNING &&
            item.state != TransferItemState.PAUSED &&
            item.state != TransferItemState.FAILED &&
            item.state != TransferItemState.QUEUED
        ) {
            return
        }
        // 尚未真正开始下载（没有 .part）的排队项不持久化
        if (item.partContentUri.isNullOrBlank() && item.state == TransferItemState.QUEUED) return
        if (item.state == TransferItemState.COMPLETED || item.state == TransferItemState.CANCELLED) {
            clearPersisted(itemId)
            return
        }

        val now = System.currentTimeMillis()
        val last = lastPersistAtMs[itemId] ?: 0L
        if (!force && now - last < PERSIST_THROTTLE_MS) return
        lastPersistAtMs[itemId] = now

        val record = InterruptedDownloadRecord(
            id = item.id,
            serverUrl = AppSession.serverUrl,
            userId = userId,
            username = AppSession.username,
            displayName = item.displayName,
            fileName = item.fileName,
            embyItemJson = gson.toJson(item.embyItem),
            partContentUri = item.partContentUri,
            downloadedBytes = item.downloadedBytes,
            totalBytes = item.totalBytes,
            trackSelectionJson = item.trackSelection?.let { gson.toJson(it) },
            updatedAt = now
        )
        scope.launch {
            runCatching { interruptedStore.upsert(record) }
        }
    }

    private fun clearPersisted(itemId: String) {
        lastPersistAtMs.remove(itemId)
        scope.launch {
            runCatching { interruptedStore.remove(itemId) }
        }
    }

    private fun updateItem(itemId: String, transform: (TransferItem) -> TransferItem) {
        _items.update { list ->
            list.map { if (it.id == itemId) transform(it) else it }
        }
    }

    private fun refreshSummary() {
        val items = _items.value
        val total = items.size
        val done = items.count { it.state == TransferItemState.COMPLETED }
        val failed = items.count { it.state == TransferItemState.FAILED }
        val active = items.count { it.isActive }
        val queued = items.count { it.state == TransferItemState.QUEUED }
        _summary.value = when {
            total == 0 -> "暂无传输任务"
            active > 0 -> "下载中 $active · 排队 $queued · 完成 $done/$total"
            queued > 0 -> "排队 $queued · 完成 $done/$total"
            failed > 0 -> "有 $failed 项失败 · 完成 $done/$total"
            done == total -> "全部完成（$done）"
            else -> "完成 $done/$total"
        }
    }

    private fun ensureServiceRunning() {
        val intent = Intent(appContext, DownloadForegroundService::class.java)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            appContext.startForegroundService(intent)
        } else {
            appContext.startService(intent)
        }
    }

    companion object {
        private const val DEFAULT_MAX_CONCURRENT = 2
        private const val MAX_AUTO_RETRIES = 5
        private const val PERSIST_THROTTLE_MS = 2_000L
    }
}
