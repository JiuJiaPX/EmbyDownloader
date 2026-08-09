package com.dud.embydownloader.download

import android.content.Context
import android.net.Uri
import android.os.ParcelFileDescriptor
import com.arthenica.ffmpegkit.FFmpegKit
import com.arthenica.ffmpegkit.ReturnCode
import com.dud.embydownloader.emby.model.StreamTrackSelection
import com.dud.embydownloader.util.AppLog
import java.io.File
import java.io.FileInputStream

/**
 * 全量文件下载完成后，在本地用 FFmpeg 抽出所选轨。
 * 输入优先用 fd 直接读，避免再复制整文件到 cache。
 * MKV：尽量流复制（含软字幕）；MP4：字幕尽量嵌成 mov_text，失败则降级。
 */
object LocalRemuxer {

    fun remuxSelectedTracks(
        context: Context,
        sourceUri: Uri,
        selection: StreamTrackSelection,
        workId: String,
        control: DownloadControl? = null,
        onProgress: ((percent: Int) -> Unit)? = null
    ): File {
        control?.check()
        val container = selection.outputContainer.trim().lowercase().ifBlank { "mkv" }
        val cacheDir = File(context.cacheDir, "remux").apply { mkdirs() }
        val outputFile = File(cacheDir, "out_$workId.$container")
        runCatching { if (outputFile.exists()) outputFile.delete() }

        val attemptLogs = mutableListOf<String>()
        attemptLogs += "workId=$workId"
        attemptLogs += "sourceUri=$sourceUri"
        attemptLogs += "output=${outputFile.absolutePath}"
        attemptLogs += "selection=$selection"
        attemptLogs += "container=$container"
        attemptLogs += AppLog.deviceHeader().trimEnd()

        val pfd = try {
            context.contentResolver.openFileDescriptor(sourceUri, "r")
                ?: throw IllegalStateException("无法打开已下载文件（openFileDescriptor 返回 null）uri=$sourceUri")
        } catch (ex: Exception) {
            AppLog.append(context, "REMUX_OPEN_SOURCE", attemptLogs.joinToString("\n"), ex)
            throw IllegalStateException(
                "无法打开已下载文件：${ex.message}（日志：${AppLog.relativePathHint()}）",
                ex
            )
        }

        try {
            onProgress?.invoke(5)
            control?.check()
            val inputPath = "/proc/self/fd/${pfd.fd}"
            attemptLogs += "inputPath=$inputPath fd=${pfd.fd} sourceSizeHint=${
                runCatching { pfd.statSize }.getOrDefault(-1L)
            }"
            val withSub = selection.subtitleStreamIndex != null
            val isMp4 = container == "mp4"

            val attempts = buildList {
                add(Attempt(includeSubtitle = withSub, audioCopy = true))
                if (isMp4) {
                    add(Attempt(includeSubtitle = withSub, audioCopy = false))
                }
                if (withSub) {
                    add(Attempt(includeSubtitle = false, audioCopy = true))
                    if (isMp4) {
                        add(Attempt(includeSubtitle = false, audioCopy = false))
                    }
                }
            }.distinct()

            var ok = false
            for ((index, attempt) in attempts.withIndex()) {
                runCatching { if (outputFile.exists()) outputFile.delete() }
                onProgress?.invoke(10 + index * 20)
                val result = runFfmpeg(
                    inputPath = inputPath,
                    output = outputFile,
                    selection = selection,
                    container = container,
                    includeSubtitle = attempt.includeSubtitle,
                    audioCopy = attempt.audioCopy,
                    control = control,
                    keepAlive = pfd
                )
                attemptLogs += "--- attempt#${index + 1} sub=${attempt.includeSubtitle} audioCopy=${attempt.audioCopy} ---"
                attemptLogs += "cmd=${result.command}"
                attemptLogs += "returnCode=${result.returnCode}"
                attemptLogs += "success=${result.success}"
                if (!result.failStack.isNullOrBlank()) {
                    attemptLogs += "failStack=${result.failStack}"
                }
                if (!result.output.isNullOrBlank()) {
                    attemptLogs += "ffmpegOutput:\n${result.output.trim()}"
                }
                if (result.success) {
                    ok = true
                    break
                }
            }
            if (!ok) {
                AppLog.appendSection(context, "REMUX_FAIL", attemptLogs)
                throw IllegalStateException(
                    "本地混流失败（日志：${AppLog.relativePathHint()}）"
                )
            }
            onProgress?.invoke(95)
            if (!outputFile.isFile || outputFile.length() <= 0L) {
                attemptLogs += "outputExists=${outputFile.exists()} length=${outputFile.length()}"
                AppLog.appendSection(context, "REMUX_BAD_OUTPUT", attemptLogs)
                throw IllegalStateException(
                    "混流输出文件无效（日志：${AppLog.relativePathHint()}）"
                )
            }
            onProgress?.invoke(100)
            return outputFile
        } catch (ex: DownloadPausedException) {
            throw ex
        } catch (ex: DownloadCancelledException) {
            throw ex
        } catch (ex: IllegalStateException) {
            throw ex
        } catch (ex: Exception) {
            AppLog.append(context, "REMUX_EXCEPTION", attemptLogs.joinToString("\n"), ex)
            throw IllegalStateException(
                "本地混流异常：${ex.message}（日志：${AppLog.relativePathHint()}）",
                ex
            )
        } finally {
            runCatching { pfd.close() }
        }
    }

    private data class Attempt(
        val includeSubtitle: Boolean,
        val audioCopy: Boolean
    )

    private data class FfmpegResult(
        val command: String,
        val success: Boolean,
        val returnCode: String?,
        val output: String?,
        val failStack: String?
    )

    private fun runFfmpeg(
        inputPath: String,
        output: File,
        selection: StreamTrackSelection,
        container: String,
        includeSubtitle: Boolean,
        audioCopy: Boolean,
        control: DownloadControl?,
        keepAlive: ParcelFileDescriptor
    ): FfmpegResult {
        check(keepAlive.fd >= 0)
        control?.check()
        val isMp4 = container == "mp4"
        val cmd = buildString {
            append("-y -i \"$inputPath\" ")
            append("-map 0:${selection.videoStreamIndex} ")
            append("-map 0:${selection.audioStreamIndex} ")
            if (includeSubtitle && selection.subtitleStreamIndex != null) {
                append("-map 0:${selection.subtitleStreamIndex} ")
            }
            append("-c:v copy ")
            if (audioCopy) {
                append("-c:a copy ")
            } else {
                append("-c:a aac -b:a 192k ")
            }
            if (includeSubtitle && selection.subtitleStreamIndex != null) {
                if (isMp4) {
                    append("-c:s mov_text ")
                } else {
                    append("-c:s copy ")
                }
            }
            if (isMp4) {
                append("-movflags +faststart ")
            }
            append("\"${output.absolutePath}\"")
        }
        val session = try {
            FFmpegKit.execute(cmd)
        } catch (ex: Throwable) {
            // NoClassDefFoundError 等属于 Error，需转为普通失败，避免拖垮进程
            return FfmpegResult(
                command = cmd,
                success = false,
                returnCode = "throwable",
                output = ex.message,
                failStack = ex.stackTraceToString()
            )
        }
        control?.check()
        return FfmpegResult(
            command = cmd,
            success = ReturnCode.isSuccess(session.returnCode),
            returnCode = session.returnCode?.toString(),
            output = session.allLogsAsString,
            failStack = session.failStackTrace
        )
    }

    fun publishRemuxedFile(
        context: Context,
        remuxedFile: File,
        finalDisplayName: String,
        relativeSubdir: String?,
        treeUri: String?,
        control: DownloadControl?
    ): Uri {
        control?.check()
        return try {
            val outUri = MediaStorePublisher.createPart(
                context = context,
                finalDisplayName = finalDisplayName,
                relativeSubdir = relativeSubdir,
                treeUri = treeUri
            )
            MediaStorePublisher.openOutputStream(context, outUri, append = false).use { output ->
                FileInputStream(remuxedFile).use { input ->
                    val buffer = ByteArray(256 * 1024)
                    while (true) {
                        control?.check()
                        val read = input.read(buffer)
                        if (read < 0) break
                        output.write(buffer, 0, read)
                    }
                    output.flush()
                }
            }
            MediaStorePublisher.finalizePart(context, outUri, finalDisplayName)
            outUri
        } catch (ex: DownloadPausedException) {
            throw ex
        } catch (ex: DownloadCancelledException) {
            throw ex
        } catch (ex: Exception) {
            AppLog.append(
                context,
                "REMUX_PUBLISH",
                buildString {
                    appendLine("finalDisplayName=$finalDisplayName")
                    appendLine("relativeSubdir=$relativeSubdir")
                    appendLine("treeUri=$treeUri")
                    appendLine("remuxed=${remuxedFile.absolutePath} size=${remuxedFile.length()}")
                    append(AppLog.deviceHeader())
                },
                ex
            )
            throw IllegalStateException(
                "混流结果写入失败：${ex.message}（日志：${AppLog.relativePathHint()}）",
                ex
            )
        }
    }
}
