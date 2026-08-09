package com.dud.embydownloader.download

import com.dud.embydownloader.emby.model.BaseItemDto
import com.dud.embydownloader.emby.model.DownloadPhase
import com.dud.embydownloader.emby.model.StreamTrackSelection
import java.util.UUID

enum class TransferItemState {
    QUEUED, RUNNING, PAUSED, COMPLETED, FAILED, CANCELLED
}

data class TransferItem(
    val id: String = UUID.randomUUID().toString(),
    val embyItem: BaseItemDto,
    val fileName: String,
    val state: TransferItemState = TransferItemState.QUEUED,
    val phase: DownloadPhase = DownloadPhase.DOWNLOADING,
    val downloadedBytes: Long = 0L,
    val totalBytes: Long = embyItem.MediaSources?.firstOrNull()?.Size ?: -1L,
    val speedBytesPerSec: Long = 0L,
    val error: String = "",
    /** MediaStore 中可见的 .part 文件 URI（下载过程中） */
    val partContentUri: String? = null,
    /** MKV 等按轨 remux 下载选择；为 null 则整文件下载 */
    val trackSelection: StreamTrackSelection? = null,
    @Transient val control: DownloadControl = DownloadControl(),
    @Transient val workerRunning: Boolean = false
) {
    val displayName: String = embyItem.displayTitle()

    val isActive: Boolean
        get() = state == TransferItemState.RUNNING || state == TransferItemState.PAUSED

    val progress: Float
        get() {
            if (totalBytes <= 0L) return 0f
            return (downloadedBytes.toFloat() / totalBytes.toFloat()).coerceIn(0f, 1f)
        }
}
