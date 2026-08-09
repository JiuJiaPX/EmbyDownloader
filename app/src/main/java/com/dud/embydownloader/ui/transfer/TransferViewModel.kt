package com.dud.embydownloader.ui.transfer

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.dud.embydownloader.EmbyDownloaderApp
import com.dud.embydownloader.download.TransferItem
import com.dud.embydownloader.download.TransferRepository
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn

class TransferViewModel(
    private val transferRepository: TransferRepository = EmbyDownloaderApp.transferRepository
) : ViewModel() {
    val items: StateFlow<List<TransferItem>> = transferRepository.items
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val summary: StateFlow<String> = transferRepository.summary
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), "暂无传输任务")

    fun pause(id: String) = transferRepository.pause(id)
    fun resume(id: String) = transferRepository.resume(id)
    fun cancel(id: String) = transferRepository.cancel(id)
    fun retry(id: String) = transferRepository.retry(id)
    fun remove(id: String) = transferRepository.removeItem(id, deletePartial = true)
    fun clearFinished() = transferRepository.removeFinished()

    companion object {
        fun factory(): ViewModelProvider.Factory = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T = TransferViewModel() as T
        }
    }
}
