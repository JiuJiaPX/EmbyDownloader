package com.dud.embydownloader

import android.app.Application
import coil.ImageLoader
import coil.ImageLoaderFactory
import coil.disk.DiskCache
import coil.memory.MemoryCache
import coil.request.CachePolicy
import com.dud.embydownloader.data.InterruptedDownloadStore
import com.dud.embydownloader.data.SettingsRepository
import com.dud.embydownloader.download.TransferRepository
import okhttp3.Dispatcher
import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit

class EmbyDownloaderApp : Application(), ImageLoaderFactory {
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

    /** 限制并发拉图/解码，减轻搜索网格与页面切换时的主线程压力。 */
    override fun newImageLoader(): ImageLoader {
        val dispatcher = Dispatcher().apply {
            maxRequests = 8
            maxRequestsPerHost = 4
        }
        val okHttp = OkHttpClient.Builder()
            .dispatcher(dispatcher)
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .build()
        return ImageLoader.Builder(this)
            .okHttpClient(okHttp)
            .crossfade(false)
            .allowHardware(true)
            .memoryCachePolicy(CachePolicy.ENABLED)
            .diskCachePolicy(CachePolicy.ENABLED)
            .memoryCache {
                MemoryCache.Builder(this)
                    .maxSizePercent(0.18)
                    .build()
            }
            .diskCache {
                DiskCache.Builder()
                    .directory(cacheDir.resolve("coil_image_cache"))
                    .maxSizeBytes(96L * 1024 * 1024)
                    .build()
            }
            .build()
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
