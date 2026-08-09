package com.dud.embydownloader.ui.settings

import android.app.Application
import android.content.Intent
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.dud.embydownloader.EmbyDownloaderApp
import com.dud.embydownloader.data.AppSession
import com.dud.embydownloader.data.RemuxOutputFormat
import com.dud.embydownloader.data.SettingsRepository
import com.dud.embydownloader.data.ThemeMode
import com.dud.embydownloader.download.MediaStorePublisher
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

class SettingsViewModel(
    application: Application,
    private val settingsRepository: SettingsRepository = EmbyDownloaderApp.settingsRepository
) : AndroidViewModel(application) {
    val themeMode: StateFlow<ThemeMode> = settingsRepository.themeMode
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), ThemeMode.SYSTEM)

    val trackSelectDownloadEnabled: StateFlow<Boolean> =
        settingsRepository.trackSelectDownloadEnabled
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), true)

    val remuxOutputFormat: StateFlow<RemuxOutputFormat> =
        settingsRepository.remuxOutputFormat
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), RemuxOutputFormat.MKV)

    val downloadTreeUri: StateFlow<String?> = settingsRepository.downloadTreeUri
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    val downloadLocationLabel: StateFlow<String> = settingsRepository.downloadTreeUri
        .map { uri ->
            MediaStorePublisher.displayLocationLabel(getApplication(), uri)
        }
        .stateIn(
            viewModelScope,
            SharingStarted.WhileSubscribed(5_000),
            MediaStorePublisher.DEFAULT_LOCATION_LABEL + "（默认）"
        )

    private val _showTrackSelectTrafficHint = MutableStateFlow(false)
    val showTrackSelectTrafficHint: StateFlow<Boolean> = _showTrackSelectTrafficHint.asStateFlow()

    fun setFollowSystem(follow: Boolean) {
        viewModelScope.launch {
            if (follow) {
                settingsRepository.setThemeMode(ThemeMode.SYSTEM)
            } else {
                val current = themeMode.value
                settingsRepository.setThemeMode(
                    if (current == ThemeMode.SYSTEM) ThemeMode.LIGHT else current
                )
            }
        }
    }

    fun setManualTheme(dark: Boolean) {
        viewModelScope.launch {
            settingsRepository.setThemeMode(if (dark) ThemeMode.DARK else ThemeMode.LIGHT)
        }
    }

    /** 关闭直接生效；开启时先弹出流量说明，确认后再写入。 */
    fun onTrackSelectDownloadToggle(enabled: Boolean) {
        if (!enabled) {
            viewModelScope.launch {
                settingsRepository.setTrackSelectDownloadEnabled(false)
            }
            return
        }
        if (trackSelectDownloadEnabled.value) return
        _showTrackSelectTrafficHint.value = true
    }

    fun confirmEnableTrackSelectDownload() {
        _showTrackSelectTrafficHint.value = false
        viewModelScope.launch {
            settingsRepository.setTrackSelectDownloadEnabled(true)
        }
    }

    fun dismissTrackSelectTrafficHint() {
        _showTrackSelectTrafficHint.value = false
    }

    fun setRemuxOutputFormat(format: RemuxOutputFormat) {
        viewModelScope.launch {
            settingsRepository.setRemuxOutputFormat(format)
        }
    }

    fun onDownloadDirectoryPicked(uri: Uri?) {
        if (uri == null) return
        val app = getApplication<Application>()
        val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
        viewModelScope.launch {
            downloadTreeUri.value?.let { old ->
                runCatching {
                    app.contentResolver.releasePersistableUriPermission(Uri.parse(old), flags)
                }
            }
            runCatching {
                app.contentResolver.takePersistableUriPermission(uri, flags)
            }
            settingsRepository.setDownloadTreeUri(uri.toString())
        }
    }

    fun resetDownloadDirectory() {
        val app = getApplication<Application>()
        val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
        viewModelScope.launch {
            downloadTreeUri.value?.let { old ->
                runCatching {
                    app.contentResolver.releasePersistableUriPermission(Uri.parse(old), flags)
                }
            }
            settingsRepository.setDownloadTreeUri(null)
        }
    }

    fun logout() {
        AppSession.logout()
    }

    companion object {
        fun factory(): ViewModelProvider.Factory = viewModelFactory {
            initializer {
                val app = this[ViewModelProvider.AndroidViewModelFactory.APPLICATION_KEY] as Application
                SettingsViewModel(app)
            }
        }
    }
}
