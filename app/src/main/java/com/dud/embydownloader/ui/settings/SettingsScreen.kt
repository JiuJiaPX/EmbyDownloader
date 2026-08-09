package com.dud.embydownloader.ui.settings

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Logout
import androidx.compose.material.icons.filled.BrightnessAuto
import androidx.compose.material.icons.filled.DarkMode
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.LightMode
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Restore
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.dud.embydownloader.data.AppSession
import com.dud.embydownloader.data.RemuxOutputFormat
import com.dud.embydownloader.data.ThemeMode
import com.dud.embydownloader.ui.components.AppCard
import com.dud.embydownloader.ui.components.AppTopBar
import com.dud.embydownloader.ui.components.SectionLabel

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    onBack: () -> Unit,
    onLoggedOut: () -> Unit,
    viewModel: SettingsViewModel = viewModel(factory = SettingsViewModel.factory())
) {
    val themeMode by viewModel.themeMode.collectAsStateWithLifecycle()
    val trackSelectEnabled by viewModel.trackSelectDownloadEnabled.collectAsStateWithLifecycle()
    val remuxFormat by viewModel.remuxOutputFormat.collectAsStateWithLifecycle()
    val showTrafficHint by viewModel.showTrackSelectTrafficHint.collectAsStateWithLifecycle()
    val downloadLocationLabel by viewModel.downloadLocationLabel.collectAsStateWithLifecycle()
    val downloadTreeUri by viewModel.downloadTreeUri.collectAsStateWithLifecycle()
    val followSystem = themeMode == ThemeMode.SYSTEM
    val listColors = ListItemDefaults.colors(containerColor = MaterialTheme.colorScheme.surface)

    val folderPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocumentTree()
    ) { uri ->
        viewModel.onDownloadDirectoryPicked(uri)
    }

    if (showTrafficHint) {
        AlertDialog(
            onDismissRequest = viewModel::dismissTrackSelectTrafficHint,
            title = { Text("启用选择轨道下载？") },
            text = {
                Text(
                    "该功能仅用于降低本地存储压力。" +
                        "传输仍会按源文件完整大小消耗流量，下载完成后再于本机混流所选轨道。"
                )
            },
            confirmButton = {
                TextButton(onClick = viewModel::confirmEnableTrackSelectDownload) {
                    Text("仍要开启")
                }
            },
            dismissButton = {
                TextButton(onClick = viewModel::dismissTrackSelectTrafficHint) {
                    Text("取消")
                }
            }
        )
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            AppTopBar(
                title = "设置",
                navigationIcon = Icons.AutoMirrored.Filled.ArrowBack,
                onNavigationClick = onBack
            )
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp)
                .padding(bottom = 24.dp)
        ) {
            SectionLabel("外观")
            AppCard(modifier = Modifier.fillMaxWidth()) {
                Column {
                    ListItem(
                        headlineContent = { Text("跟随系统") },
                        supportingContent = { Text("根据系统深浅色自动切换") },
                        leadingContent = {
                            Icon(Icons.Default.BrightnessAuto, contentDescription = null)
                        },
                        trailingContent = {
                            Switch(
                                checked = followSystem,
                                onCheckedChange = viewModel::setFollowSystem
                            )
                        },
                        colors = listColors
                    )
                    AnimatedVisibility(visible = !followSystem) {
                        Column {
                            HorizontalDivider(
                                color = MaterialTheme.colorScheme.outline.copy(alpha = 0.2f)
                            )
                            ListItem(
                                headlineContent = { Text("浅色") },
                                leadingContent = {
                                    Icon(Icons.Default.LightMode, contentDescription = null)
                                },
                                trailingContent = {
                                    RadioButton(
                                        selected = themeMode == ThemeMode.LIGHT,
                                        onClick = { viewModel.setManualTheme(dark = false) }
                                    )
                                },
                                modifier = Modifier.fillMaxWidth(),
                                colors = listColors
                            )
                            ListItem(
                                headlineContent = { Text("深色") },
                                leadingContent = {
                                    Icon(Icons.Default.DarkMode, contentDescription = null)
                                },
                                trailingContent = {
                                    RadioButton(
                                        selected = themeMode == ThemeMode.DARK,
                                        onClick = { viewModel.setManualTheme(dark = true) }
                                    )
                                },
                                modifier = Modifier.fillMaxWidth(),
                                colors = listColors
                            )
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(12.dp))
            SectionLabel("下载")
            AppCard(modifier = Modifier.fillMaxWidth()) {
                Column {
                    ListItem(
                        headlineContent = { Text("下载位置") },
                        supportingContent = {
                            Text(
                                if (downloadTreeUri.isNullOrBlank()) {
                                    "$downloadLocationLabel\n剧集按系列分子文件夹 · 点击更换"
                                } else {
                                    "$downloadLocationLabel\n自定义目录 · 点击更换"
                                }
                            )
                        },
                        leadingContent = {
                            Icon(Icons.Default.Folder, contentDescription = null)
                        },
                        trailingContent = {
                            if (!downloadTreeUri.isNullOrBlank()) {
                                IconButton(onClick = viewModel::resetDownloadDirectory) {
                                    Icon(
                                        Icons.Default.Restore,
                                        contentDescription = "恢复默认下载位置"
                                    )
                                }
                            }
                        },
                        modifier = Modifier.clickable {
                            folderPicker.launch(null)
                        },
                        colors = listColors
                    )
                    HorizontalDivider(
                        color = MaterialTheme.colorScheme.outline.copy(alpha = 0.2f)
                    )
                    ListItem(
                        headlineContent = { Text("选择轨道下载") },
                        supportingContent = {
                            Text("先下完整文件，再本地混流所选轨道以减小占用")
                        },
                        leadingContent = {
                            Icon(Icons.Default.Tune, contentDescription = null)
                        },
                        trailingContent = {
                            Switch(
                                checked = trackSelectEnabled,
                                onCheckedChange = viewModel::onTrackSelectDownloadToggle
                            )
                        },
                        colors = listColors
                    )
                    AnimatedVisibility(visible = trackSelectEnabled) {
                        Column {
                            HorizontalDivider(
                                color = MaterialTheme.colorScheme.outline.copy(alpha = 0.2f)
                            )
                            Text(
                                text = "下载的格式",
                                style = MaterialTheme.typography.labelLarge,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)
                            )
                            RemuxOutputFormat.entries.forEach { format ->
                                ListItem(
                                    headlineContent = { Text(format.label) },
                                    supportingContent = { Text(format.hint) },
                                    trailingContent = {
                                        RadioButton(
                                            selected = remuxFormat == format,
                                            onClick = { viewModel.setRemuxOutputFormat(format) }
                                        )
                                    },
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .selectable(
                                            selected = remuxFormat == format,
                                            onClick = { viewModel.setRemuxOutputFormat(format) },
                                            role = Role.RadioButton
                                        ),
                                    colors = listColors
                                )
                            }
                        }
                    }
                }
            }

            if (AppSession.isLoggedIn) {
                Spacer(modifier = Modifier.height(12.dp))
                SectionLabel("账号")
                AppCard(modifier = Modifier.fillMaxWidth()) {
                    ListItem(
                        headlineContent = {
                            Text(AppSession.user?.Name ?: "未知用户")
                        },
                        supportingContent = { Text(AppSession.serverUrl) },
                        leadingContent = {
                            Icon(Icons.Default.Person, contentDescription = null)
                        },
                        colors = listColors
                    )
                }
                Spacer(modifier = Modifier.height(20.dp))
                Button(
                    onClick = {
                        viewModel.logout()
                        onLoggedOut()
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(52.dp),
                    shape = MaterialTheme.shapes.small,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.error,
                        contentColor = MaterialTheme.colorScheme.onError
                    )
                ) {
                    Icon(
                        Icons.AutoMirrored.Filled.Logout,
                        contentDescription = null,
                        modifier = Modifier.padding(end = 8.dp)
                    )
                    Text("退出登录")
                }
            }
        }
    }
}
