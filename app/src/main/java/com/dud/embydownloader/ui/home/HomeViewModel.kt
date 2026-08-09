package com.dud.embydownloader.ui.home

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.dud.embydownloader.data.AppSession
import com.dud.embydownloader.emby.model.BaseItemDto
import com.dud.embydownloader.emby.model.SearchMediaType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class HomeUiState(
    val query: String = "",
    val mediaType: SearchMediaType = SearchMediaType.MOVIE,
    val items: List<BaseItemDto> = emptyList(),
    val loading: Boolean = false,
    val error: String? = null,
    val message: String? = null
)

class HomeViewModel : ViewModel() {
    private val _uiState = MutableStateFlow(HomeUiState())
    val uiState: StateFlow<HomeUiState> = _uiState.asStateFlow()

    fun onQueryChange(value: String) = _uiState.update { it.copy(query = value, error = null) }

    fun onMediaTypeChange(type: SearchMediaType) {
        _uiState.update { it.copy(mediaType = type) }
        if (_uiState.value.query.isNotBlank()) search()
    }

    fun search() {
        val query = _uiState.value.query.trim()
        if (query.isBlank()) {
            _uiState.update { it.copy(error = "请输入搜索关键词") }
            return
        }
        if (!AppSession.isLoggedIn) {
            _uiState.update { it.copy(error = "未登录") }
            return
        }
        viewModelScope.launch {
            _uiState.update { it.copy(loading = true, error = null, message = null) }
            try {
                val results = withContext(Dispatchers.IO) {
                    AppSession.createClient().search(query, _uiState.value.mediaType)
                }
                _uiState.update {
                    it.copy(
                        loading = false,
                        items = results,
                        message = if (results.isEmpty()) "未找到结果" else null
                    )
                }
            } catch (ex: Exception) {
                _uiState.update {
                    it.copy(loading = false, error = ex.message ?: "搜索失败", items = emptyList())
                }
            }
        }
    }

    companion object {
        fun factory(): ViewModelProvider.Factory = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T = HomeViewModel() as T
        }
    }
}
