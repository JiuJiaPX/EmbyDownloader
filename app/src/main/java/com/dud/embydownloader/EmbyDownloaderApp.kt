package com.dud.embydownloader

import android.app.Application
import com.dud.embydownloader.data.InterruptedDownloadStore
import com.dud.embydownloader.data.SettingsRepository
import com.dud.embydownloader.download.TransferRepository

class EmbyDownloaderApp : Application() {
    lateinit var settingsRepository: SettingsRepository
        private set
    lateinit var interruptedDownloadStore: InterruptedDownloadStore
        private set
    lateinit var transferRepository: TransferRepository
        private set

    override fun onCreate() {
        super.onCreate()
        instance = this
        settingsRepository = SettingsRepository(this)
        interruptedDownloadStore = InterruptedDownloadStore(this)
        transferRepository = TransferRepository(this, interruptedDownloadStore, settingsRepository)
    }

    companion object {
        lateinit var instance: EmbyDownloaderApp
            private set

        val settingsRepository: SettingsRepository
            get() = instance.settingsRepository

        val interruptedDownloadStore: InterruptedDownloadStore
            get() = instance.interruptedDownloadStore

        val transferRepository: TransferRepository
            get() = instance.transferRepository
    }
}
