package com.dud.embydownloader.ui.home

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CloudDownload
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.dud.embydownloader.EmbyDownloaderApp
import com.dud.embydownloader.data.AppSession
import com.dud.embydownloader.emby.EmbyImages
import com.dud.embydownloader.emby.model.BaseItemDto
import com.dud.embydownloader.emby.model.SearchMediaType
import com.dud.embydownloader.ui.components.AppCard
import com.dud.embydownloader.ui.components.EmbyThumbImage
import com.dud.embydownloader.ui.components.EmptyState
import com.dud.embydownloader.util.UiAvatars

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(
    onOpenItem: (BaseItemDto) -> Unit,
    onOpenTransfer: () -> Unit,
    onOpenSettings: () -> Unit,
    viewModel: HomeViewModel = viewModel(factory = HomeViewModel.factory())
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val transferRepository = remember { EmbyDownloaderApp.transferRepository }
    val interruptPrompt by transferRepository.interruptPrompt.collectAsStateWithLifecycle()
    val keyboardController = LocalSoftwareKeyboardController.current
    val focusManager = LocalFocusManager.current
    val context = LocalContext.current
    val userName = AppSession.user?.Name?.takeIf { it.isNotBlank() } ?: "用户"
    val avatarUrl = remember(userName) { UiAvatars.url(userName) }
    val avatarRequest = remember(avatarUrl) {
        ImageRequest.Builder(context)
            .data(avatarUrl)
            .size(96)
            .crossfade(false)
            .build()
    }
    val gridState = rememberLazyGridState()

    LaunchedEffect(Unit) {
        transferRepository.checkInterruptedDownloads()
    }

    interruptPrompt?.let { prompt ->
        AlertDialog(
            onDismissRequest = { /* 须明确选择继续或放弃 */ },
            title = { Text("下载意外中断") },
            text = { Text(prompt.message) },
            confirmButton = {
                TextButton(onClick = { transferRepository.resumeInterruptedDownloads() }) {
                    Text("是")
                }
            },
            dismissButton = {
                TextButton(onClick = { transferRepository.discardInterruptedDownloads() }) {
                    Text("否")
                }
            }
        )
    }

    fun performSearch() {
        keyboardController?.hide()
        focusManager.clearFocus()
        viewModel.search()
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                title = {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        AsyncImage(
                            model = avatarRequest,
                            contentDescription = "用户头像",
                            modifier = Modifier
                                .size(36.dp)
                                .clip(CircleShape),
                            contentScale = ContentScale.Crop
                        )
                        Spacer(modifier = Modifier.width(10.dp))
                        Column {
                            Text(
                                text = userName,
                                style = MaterialTheme.typography.titleMedium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = "搜索媒体",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                },
                actions = {
                    IconButton(onClick = onOpenTransfer) {
                        Icon(Icons.Default.CloudDownload, contentDescription = "传输")
                    }
                    IconButton(onClick = onOpenSettings) {
                        Icon(Icons.Default.Settings, contentDescription = "设置")
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background,
                    titleContentColor = MaterialTheme.colorScheme.onBackground,
                    actionIconContentColor = MaterialTheme.colorScheme.onBackground
                )
            )
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(horizontal = 16.dp)
        ) {
            OutlinedTextField(
                value = state.query,
                onValueChange = viewModel::onQueryChange,
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
                shape = MaterialTheme.shapes.medium,
                colors = OutlinedTextFieldDefaults.colors(
                    focusedContainerColor = MaterialTheme.colorScheme.surface,
                    unfocusedContainerColor = MaterialTheme.colorScheme.surface,
                    focusedBorderColor = MaterialTheme.colorScheme.primary,
                    unfocusedBorderColor = MaterialTheme.colorScheme.outline.copy(alpha = 0.35f)
                ),
                placeholder = { Text("输入电影、剧集或音乐…") },
                leadingIcon = {
                    Icon(Icons.Default.Search, contentDescription = null)
                },
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { performSearch() }),
                trailingIcon = {
                    IconButton(onClick = ::performSearch) {
                        Icon(Icons.Default.Search, contentDescription = "搜索")
                    }
                }
            )
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.padding(top = 12.dp, bottom = 4.dp)
            ) {
                SearchMediaType.entries.forEach { type ->
                    FilterChip(
                        selected = state.mediaType == type,
                        onClick = { viewModel.onMediaTypeChange(type) },
                        label = { Text(type.label) },
                        shape = MaterialTheme.shapes.small,
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                            selectedLabelColor = MaterialTheme.colorScheme.onPrimaryContainer
                        )
                    )
                }
            }

            when {
                state.loading -> {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 48.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        CircularProgressIndicator()
                    }
                }
                state.error != null -> {
                    Text(
                        text = state.error!!,
                        color = MaterialTheme.colorScheme.error,
                        modifier = Modifier.padding(top = 16.dp)
                    )
                }
                state.items.isEmpty() && state.message != null -> {
                    EmptyState(
                        icon = Icons.Default.Search,
                        title = state.message!!,
                        subtitle = "换个关键词试试，或切换影片 / 音乐类型"
                    )
                }
                state.items.isEmpty() -> {
                    EmptyState(
                        icon = Icons.Default.Movie,
                        title = "开始搜索",
                        subtitle = "输入关键词后按回车或点搜索图标"
                    )
                }
                else -> {
                    LazyVerticalGrid(
                        columns = GridCells.Adaptive(minSize = 110.dp),
                        state = gridState,
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(top = 12.dp, bottom = 24.dp),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        items(
                            items = state.items,
                            key = { it.Id ?: it.hashCode().toString() },
                            contentType = { "media" }
                        ) { item ->
                            MediaGridItem(
                                item = item,
                                onClick = { onOpenItem(item) }
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun MediaGridItem(
    item: BaseItemDto,
    onClick: () -> Unit
) {
    // 约一列宽 ~110–160dp，封面按 2:3；服务端拉 240p 足够
    val coverUrl = remember(item.Id, item.ImageTags, item.SeriesId, item.AlbumId) {
        EmbyImages.primaryCoverUrl(item, maxHeight = 240, maxWidth = 160, quality = 65)
    }
    AppCard(
        modifier = Modifier.fillMaxWidth(),
        onClick = onClick
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(2f / 3f)
                    .clip(RoundedCornerShape(topStart = 16.dp, topEnd = 16.dp))
            ) {
                EmbyThumbImage(
                    url = coverUrl,
                    contentDescription = item.Name,
                    modifier = Modifier.fillMaxSize(),
                    decodeWidth = 160.dp,
                    decodeHeight = 240.dp
                )
                Surface(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(6.dp),
                    shape = RoundedCornerShape(999.dp),
                    color = MaterialTheme.colorScheme.surface.copy(alpha = 0.88f)
                ) {
                    Text(
                        text = typeLabel(item.Type),
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                }
            }
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 8.dp, vertical = 8.dp)
            ) {
                Text(
                    text = item.displayTitle(),
                    style = MaterialTheme.typography.titleSmall,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    textAlign = TextAlign.Start
                )
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = item.displaySubtitle(),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

private fun typeLabel(type: String?): String = when (type) {
    "Movie" -> "电影"
    "Episode" -> "单集"
    "Series" -> "剧集"
    "Season" -> "季"
    "Audio" -> "音乐"
    "MusicAlbum" -> "专辑"
    else -> type ?: "媒体"
}
