package com.dud.embydownloader.ui.episode

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.dud.embydownloader.emby.model.MediaStreamInfo
import com.dud.embydownloader.emby.model.StreamTrackSelection

data class TrackPickerState(
    val itemTitle: String,
    val mediaSourceId: String,
    val playSessionId: String?,
    val videoTracks: List<MediaStreamInfo>,
    val audioTracks: List<MediaStreamInfo>,
    val subtitleTracks: List<MediaStreamInfo>,
    val outputContainer: String = "mkv",
    val remainingCount: Int = 0,
    val loading: Boolean = false,
    val error: String? = null
)

@Composable
fun MkvTrackSelectDialog(
    state: TrackPickerState,
    onConfirm: (StreamTrackSelection, applyToRemaining: Boolean) -> Unit,
    onDismiss: () -> Unit
) {
    if (state.loading) {
        AlertDialog(
            onDismissRequest = onDismiss,
            title = { Text("解析媒体轨") },
            text = {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    CircularProgressIndicator(modifier = Modifier.size(28.dp))
                    Text("正在读取「${state.itemTitle}」的轨道信息…")
                }
            },
            confirmButton = {
                TextButton(onClick = onDismiss) { Text("取消") }
            }
        )
        return
    }

    if (state.error != null) {
        AlertDialog(
            onDismissRequest = onDismiss,
            title = { Text("无法选轨") },
            text = { Text(state.error) },
            confirmButton = {
                TextButton(onClick = onDismiss) { Text("确定") }
            }
        )
        return
    }

    val defaultVideo = state.videoTracks.firstOrNull { it.IsDefault == true }
        ?: state.videoTracks.firstOrNull()
    val defaultAudio = state.audioTracks.firstOrNull { it.IsDefault == true }
        ?: state.audioTracks.firstOrNull()

    var videoIndex by remember(state.mediaSourceId) {
        mutableStateOf(defaultVideo?.Index)
    }
    var audioIndex by remember(state.mediaSourceId) {
        mutableStateOf(defaultAudio?.Index)
    }
    var subtitleIndex by remember(state.mediaSourceId) {
        mutableStateOf<Int?>(null)
    }
    var applyToRemaining by remember(state.mediaSourceId) {
        mutableStateOf(state.remainingCount > 0)
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("选择下载轨道") },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 420.dp)
                    .verticalScroll(rememberScrollState())
            ) {
                Text(
                    text = state.itemTitle,
                    style = MaterialTheme.typography.titleSmall,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = when (state.outputContainer.lowercase()) {
                        "mp4" ->
                            "将先下载完整文件，再在本地混流成 MP4（仅保留所选轨道）。软字幕会尽量嵌入，失败可能丢失。"
                        else ->
                            "将先下载完整文件，再在本地混流成 MKV（仅保留所选轨道，以减小占用）。软字幕会尽量完整保留。"
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 4.dp, bottom = 8.dp)
                )

                TrackSectionTitle("视频轨")
                state.videoTracks.forEach { track ->
                    val idx = track.Index ?: return@forEach
                    TrackRadioRow(
                        label = track.trackLabel(),
                        selected = videoIndex == idx,
                        onClick = { videoIndex = idx }
                    )
                }

                HorizontalDivider(modifier = Modifier.padding(vertical = 8.dp))
                TrackSectionTitle("音频轨")
                state.audioTracks.forEach { track ->
                    val idx = track.Index ?: return@forEach
                    TrackRadioRow(
                        label = track.trackLabel(),
                        selected = audioIndex == idx,
                        onClick = { audioIndex = idx }
                    )
                }

                HorizontalDivider(modifier = Modifier.padding(vertical = 8.dp))
                TrackSectionTitle("字幕轨")
                TrackRadioRow(
                    label = "不嵌入字幕",
                    selected = subtitleIndex == null,
                    onClick = { subtitleIndex = null }
                )
                state.subtitleTracks.forEach { track ->
                    val idx = track.Index ?: return@forEach
                    TrackRadioRow(
                        label = track.trackLabel(),
                        selected = subtitleIndex == idx,
                        onClick = { subtitleIndex = idx }
                    )
                }

                if (state.remainingCount > 0) {
                    Spacer(modifier = Modifier.padding(top = 8.dp))
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { applyToRemaining = !applyToRemaining }
                    ) {
                        Checkbox(
                            checked = applyToRemaining,
                            onCheckedChange = { applyToRemaining = it }
                        )
                        Text(
                            text = "同样应用到其余 ${state.remainingCount} 项（按语言匹配）",
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    val v = videoIndex
                    val a = audioIndex
                    if (v == null || a == null) return@TextButton
                    onConfirm(
                        StreamTrackSelection(
                            mediaSourceId = state.mediaSourceId,
                            playSessionId = state.playSessionId,
                            videoStreamIndex = v,
                            audioStreamIndex = a,
                            subtitleStreamIndex = subtitleIndex,
                            outputContainer = state.outputContainer
                        ),
                        applyToRemaining
                    )
                },
                enabled = videoIndex != null && audioIndex != null
            ) {
                Text("开始下载")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("取消") }
        }
    )
}

@Composable
private fun TrackSectionTitle(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.labelLarge,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(bottom = 4.dp)
    )
}

@Composable
private fun TrackRadioRow(
    label: String,
    selected: Boolean,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .selectable(
                selected = selected,
                onClick = onClick,
                role = Role.RadioButton
            )
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        RadioButton(selected = selected, onClick = onClick)
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.padding(start = 4.dp)
        )
    }
}
