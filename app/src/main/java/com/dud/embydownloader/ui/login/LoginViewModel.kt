package com.dud.embydownloader.ui.login

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.dud.embydownloader.EmbyDownloaderApp
import com.dud.embydownloader.data.AppSession
import com.dud.embydownloader.data.SavedAccount
import com.dud.embydownloader.data.SettingsRepository
import com.dud.embydownloader.emby.EmbyApiException
import com.dud.embydownloader.emby.EmbyClient
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class LoginUiState(
    val serverUrl: String = "",
    val username: String = "",
    val password: String = "",
    val remember: Boolean = true,
    val loading: Boolean = false,
    val error: String? = null,
    val loggedIn: Boolean = false
)

class LoginViewModel(
    private val settingsRepository: SettingsRepository = EmbyDownloaderApp.settingsRepository
) : ViewModel() {
    private val _uiState = MutableStateFlow(LoginUiState())
    val uiState: StateFlow<LoginUiState> = _uiState.asStateFlow()

    val savedAccounts: StateFlow<List<SavedAccount>> = settingsRepository.savedAccounts
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    fun onServerUrlChange(value: String) = _uiState.update { it.copy(serverUrl = value, error = null) }
    fun onUsernameChange(value: String) = _uiState.update { it.copy(username = value, error = null) }
    fun onPasswordChange(value: String) = _uiState.update { it.copy(password = value, error = null) }
    fun onRememberChange(value: Boolean) = _uiState.update { it.copy(remember = value) }

    fun fillAccount(account: SavedAccount) {
        _uiState.update {
            it.copy(
                serverUrl = account.serverUrl,
                username = account.username,
                password = account.password(),
                error = null
            )
        }
    }

    fun removeAccount(account: SavedAccount) {
        viewModelScope.launch { settingsRepository.removeAccount(account) }
    }

    fun login() {
        val state = _uiState.value
        if (state.serverUrl.isBlank() || state.username.isBlank()) {
            _uiState.update { it.copy(error = "请填写服务器地址和用户名") }
            return
        }
        viewModelScope.launch {
            _uiState.update { it.copy(loading = true, error = null) }
            try {
                val result = withContext(Dispatchers.IO) {
                    EmbyClient(state.serverUrl).authenticate(state.username, state.password)
                }
                val user = result.User ?: throw EmbyApiException("登录失败：无用户信息")
                AppSession.login(
                    serverUrl = state.serverUrl,
                    accessToken = result.AccessToken!!,
                    user = user,
                    serverId = result.ServerId,
                    username = state.username
                )
                if (state.remember) {
                    settingsRepository.rememberAccount(
                        state.serverUrl,
                        state.username,
                        state.password
                    )
                }
                _uiState.update { it.copy(loading = false, loggedIn = true) }
            } catch (ex: Exception) {
                _uiState.update {
                    it.copy(
                        loading = false,
                        error = ex.message ?: "登录失败"
                    )
                }
            }
        }
    }

    fun consumeLoggedIn() {
        _uiState.update { it.copy(loggedIn = false) }
    }

    companion object {
        fun factory(): ViewModelProvider.Factory = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T = LoginViewModel() as T
        }
    }
}
