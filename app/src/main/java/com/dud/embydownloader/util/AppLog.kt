package com.dud.embydownloader.util

import android.content.Context
import android.os.Build
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 简易追加日志。文件位于应用外部专属目录，可用系统文件管理或 Android Studio Device Explorer 取出。
 * 路径示例：Android/data/com.dud.embydownloader/files/logs/emby_downloader.log
 */
object AppLog {
    private const val DIR = "logs"
    private const val FILE_NAME = "emby_downloader.log"
    private val timeFormat = SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.US)
    private val lock = Any()

    fun logFile(context: Context): File {
        val base = context.getExternalFilesDir(null) ?: context.filesDir
        val dir = File(base, DIR).apply { mkdirs() }
        return File(dir, FILE_NAME)
    }

    fun relativePathHint(): String =
        "Android/data/com.dud.embydownloader/files/logs/$FILE_NAME"

    fun append(context: Context, tag: String, message: String, throwable: Throwable? = null) {
        synchronized(lock) {
            runCatching {
                val file = logFile(context)
                val sb = StringBuilder()
                sb.append('[').append(timeFormat.format(Date())).append("] ")
                sb.append(tag).append('\n')
                sb.append(message.trimEnd()).append('\n')
                if (throwable != null) {
                    sb.append(throwable::class.java.name).append(": ")
                        .append(throwable.message ?: "").append('\n')
                    sb.append(throwable.stackTraceToString()).append('\n')
                }
                sb.append("----\n")
                file.appendText(sb.toString(), Charsets.UTF_8)
            }
        }
    }

    fun appendSection(context: Context, tag: String, lines: List<String>) {
        append(context, tag, lines.joinToString("\n"))
    }

    fun deviceHeader(): String = buildString {
        appendLine("manufacturer=${Build.MANUFACTURER}")
        appendLine("model=${Build.MODEL}")
        appendLine("sdk=${Build.VERSION.SDK_INT}")
        appendLine("release=${Build.VERSION.RELEASE}")
    }
}
