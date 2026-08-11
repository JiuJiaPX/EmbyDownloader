package com.dud.embydownloader.ui.transfer

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.CloudDownload
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.dud.embydownloader.download.TransferItem
import com.dud.embydownloader.download.TransferItemState
import com.dud.embydownloader.emby.model.DownloadPhase
import com.dud.embydownloader.ui.components.AppCard
import com.dud.embydownloader.ui.components.AppTopBar
import com.dud.embydownloader.ui.components.EmptyState
import com.dud.embydownloader.ui.components.StatusChip
import com.dud.embydownloader.ui.components.StatusTone
import com.dud.embydownloader.util.formatBytes
import com.dud.embydownloader.util.formatSpeed

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TransferScreen(
    onBack: () -> Unit,
    viewModel: TransferViewModel = viewModel(factory = TransferViewModel.factory())
) {
    val items by viewModel.items.collectAsStateWithLifecycle()
    val summary by viewModel.summary.collectAsStateWithLifecycle()

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            AppTopBar(
                title = "传输队列",
                navigationIcon = Icons.AutoMirrored.Filled.ArrowBack,
                onNavigationClick = onBack,
                actions = {
                    TextButton(onClick = viewModel::clearFinished) {
                        Text("清除已完成")
                    }
                }
            )
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(horizontal = 16.dp)
        ) {
            Text(
                text = summary,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(vertical = 8.dp)
            )
            if (items.isEmpty()) {
                EmptyState(
                    icon = Icons.Default.CloudDownload,
                    title = "暂无传输任务",
                    subtitle = "在搜索结果中选择内容加入下载队列"
                )
            } else {
                LazyColumn(
                    contentPadding = PaddingValues(bottom = 24.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    items(items, key = { it.id }) { item ->
                        TransferRow(
                            item = item,
                            onPause = { viewModel.pause(item.id) },
                            onResume = { viewModel.resume(item.id) },
                            onCancel = { viewModel.cancel(item.id) },
                            onRetry = { viewModel.retry(item.id) },
                            onRemove = { viewModel.remove(item.id) }
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun TransferRow(
    item: TransferItem,
    onPause: () -> Unit,
    onResume: () -> Unit,
    onCancel: () -> Unit,
    onRetry: () -> Unit,
    onRemove: () -> Unit
) {
    AppCard(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.Top
            ) {
                Text(
                    text = item.displayName,
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.weight(1f),
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                StatusChip(
                    text = stateLabel(item),
                    tone = stateTone(item.state)
                )
            }
            if (item.error.isNotBlank()) {
                Text(
                    text = item.error,
                    style = MaterialTheme.typography.bodySmall,
                    color = if (item.state == TransferItemState.RUNNING ||
                        item.state == TransferItemState.QUEUED
                    ) {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    } else {
                        MaterialTheme.colorScheme.error
                    }
                )
            }
            if (item.state == TransferItemState.RUNNING ||
                item.state == TransferItemState.PAUSED ||
                item.state == TransferItemState.QUEUED
            ) {
                LinearProgressIndicator(
                    progress = { item.progress },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(6.dp),
                    trackColor = MaterialTheme.colorScheme.surfaceVariant
                )
                Text(
                    text = buildString {
                        append(formatBytes(item.downloadedBytes))
                        if (item.totalBytes > 0) {
                            append(" / ")
                            append(formatBytes(item.totalBytes))
                        }
                        val speed = formatSpeed(item.speedBytesPerSec)
                        if (speed.isNotBlank()) append(" · $speed")
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically
            ) {
                when (item.state) {
                    TransferItemState.RUNNING -> {
                        IconButton(onClick = onPause) {
                            Icon(Icons.Default.Pause, contentDescription = "暂停")
                        }
                        IconButton(onClick = onCancel) {
                            Icon(Icons.Default.Close, contentDescription = "取消")
                        }
                    }
                    TransferItemState.PAUSED -> {
                        IconButton(onClick = onResume) {
                            Icon(Icons.Default.PlayArrow, contentDescription = "继续")
                        }
                        IconButton(onClick = onCancel) {
                            Icon(Icons.Default.Close, contentDescription = "取消")
                        }
                    }
                    TransferItemState.QUEUED -> {
                        IconButton(onClick = onCancel) {
                            Icon(Icons.Default.Close, contentDescription = "取消")
                        }
                    }
                    TransferItemState.FAILED, TransferItemState.CANCELLED -> {
                        IconButton(onClick = onRetry) {
                            Icon(Icons.Default.Refresh, contentDescription = "重试")
                        }
                        IconButton(onClick = onRemove) {
                            Icon(Icons.Default.Delete, contentDescription = "删除")
                        }
                    }
                    TransferItemState.COMPLETED -> {
                        IconButton(onClick = onRemove) {
                            Icon(Icons.Default.Delete, contentDescription = "删除")
                        }
                    }
                }
            }
        }
    }
}

private fun stateLabel(item: TransferItem): String {
    if (item.state == TransferItemState.RUNNING) {
        when (item.phase) {
            DownloadPhase.SAVING_TO_DESTINATION -> return "保存中"
            DownloadPhase.REMUXING -> return "混流中"
            DownloadPhase.DOWNLOADING -> Unit
        }
    }
    return when (item.state) {
        TransferItemState.QUEUED -> "排队"
        TransferItemState.RUNNING -> "下载中"
        TransferItemState.PAUSED -> "已暂停"
        TransferItemState.COMPLETED -> "已完成"
        TransferItemState.FAILED -> "失败"
        TransferItemState.CANCELLED -> "已取消"
    }
}

private fun stateTone(state: TransferItemState): StatusTone = when (state) {
    TransferItemState.QUEUED -> StatusTone.Neutral
    TransferItemState.RUNNING -> StatusTone.Active
    TransferItemState.PAUSED -> StatusTone.Warning
    TransferItemState.COMPLETED -> StatusTone.Success
    TransferItemState.FAILED -> StatusTone.Error
    TransferItemState.CANCELLED -> StatusTone.Neutral
}
