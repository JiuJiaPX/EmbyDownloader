package com.dud.embydownloader.download

import okhttp3.Call
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

class DownloadCancelledException : RuntimeException("下载已取消")

class DownloadPausedException : RuntimeException("下载已暂停")

/**
 * 硬暂停：pause/cancel 会 cancel 当前 OkHttp Call，打断阻塞的 read。
 * 暂停后由上层用 Range 续传重新拉起，而不是在同一条死链路上“解冻”。
 */
class DownloadControl {
    private val paused = AtomicBoolean(false)
    private val cancelled = AtomicBoolean(false)
    private val activeCall = AtomicReference<Call?>(null)

    fun attachCall(call: Call) {
        activeCall.set(call)
        if (cancelled.get() || paused.get()) {
            call.cancel()
        }
    }

    fun detachCall(call: Call) {
        activeCall.compareAndSet(call, null)
    }

    fun pause() {
        paused.set(true)
        activeCall.get()?.cancel()
    }

    fun resume() {
        if (cancelled.get()) return
        paused.set(false)
    }

    fun cancel() {
        cancelled.set(true)
        paused.set(false)
        activeCall.get()?.cancel()
    }

    fun reset() {
        paused.set(false)
        cancelled.set(false)
        activeCall.set(null)
    }

    val isPaused: Boolean
        get() = paused.get()

    val isCancelled: Boolean
        get() = cancelled.get()

    fun check() {
        if (cancelled.get()) throw DownloadCancelledException()
        if (paused.get()) throw DownloadPausedException()
    }

    /** 将 Call.cancel() 引起的 IO 异常映射为暂停/取消。 */
    fun mapInterrupt(cause: Exception): Exception {
        if (cancelled.get()) return DownloadCancelledException()
        if (paused.get()) return DownloadPausedException()
        return cause
    }
}
