package com.dud.embydownloader.download

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Environment
import android.provider.DocumentsContract
import android.provider.MediaStore
import android.provider.OpenableColumns
import androidx.documentfile.provider.DocumentFile
import com.dud.embydownloader.emby.EmbyClient
import com.dud.embydownloader.emby.model.BaseItemDto
import java.io.FileNotFoundException
import java.io.OutputStream

/**
 * 下载落盘：
 * - 未选自定义目录：MediaStore → Download/EmbyDownload
 * - 已选 SAF 目录：写入所选文件夹（剧集再分子目录）
 */
object MediaStorePublisher {
    private const val ROOT_FOLDER = "EmbyDownload"
    const val DEFAULT_LOCATION_LABEL = "Download/EmbyDownload"

    fun partDisplayName(finalDisplayName: String): String = "$finalDisplayName.part"

    fun displayLocationLabel(context: Context, treeUri: String?): String {
        if (treeUri.isNullOrBlank()) {
            return "$DEFAULT_LOCATION_LABEL（默认）"
        }
        val uri = Uri.parse(treeUri)
        val name = DocumentFile.fromTreeUri(context, uri)?.name
            ?: runCatching {
                DocumentsContract.getTreeDocumentId(uri).substringAfterLast(':')
            }.getOrNull()
        return name?.takeIf { it.isNotBlank() } ?: "自定义文件夹"
    }

    fun ensurePartUri(
        context: Context,
        finalDisplayName: String,
        relativeSubdir: String?,
        existingUri: String?,
        treeUri: String? = null
    ): Uri {
        if (!existingUri.isNullOrBlank()) {
            val uri = Uri.parse(existingUri)
            if (exists(context, uri)) return uri
        }
        return createPart(context, finalDisplayName, relativeSubdir, treeUri)
    }

    fun createPart(
        context: Context,
        finalDisplayName: String,
        relativeSubdir: String?,
        treeUri: String? = null
    ): Uri {
        return if (!treeUri.isNullOrBlank()) {
            createPartInTree(context, Uri.parse(treeUri), finalDisplayName, relativeSubdir)
        } else {
            createPartInMediaStore(context, finalDisplayName, relativeSubdir)
        }
    }

    private fun createPartInTree(
        context: Context,
        treeUri: Uri,
        finalDisplayName: String,
        relativeSubdir: String?
    ): Uri {
        val root = DocumentFile.fromTreeUri(context, treeUri)
            ?: throw IllegalStateException("无法访问所选下载目录，请重新选择")
        if (!root.canWrite()) {
            throw IllegalStateException("下载目录不可写，请重新选择")
        }
        val dir = if (relativeSubdir.isNullOrBlank()) {
            root
        } else {
            findOrCreateDirectory(root, relativeSubdir)
                ?: throw IllegalStateException("无法创建子文件夹：$relativeSubdir")
        }
        val partName = partDisplayName(finalDisplayName)
        dir.findFile(partName)?.delete()
        val file = dir.createFile("application/octet-stream", partName)
            ?: throw IllegalStateException("无法在所选目录创建文件")
        return file.uri
    }

    private fun createPartInMediaStore(
        context: Context,
        finalDisplayName: String,
        relativeSubdir: String?
    ): Uri {
        val resolver = context.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.Downloads.DISPLAY_NAME, partDisplayName(finalDisplayName))
            put(MediaStore.Downloads.MIME_TYPE, "application/octet-stream")
            put(MediaStore.Downloads.RELATIVE_PATH, buildRelativePath(relativeSubdir))
            put(MediaStore.Downloads.IS_PENDING, 1)
        }
        val collection = MediaStore.Downloads.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        val uri = resolver.insert(collection, values)
            ?: throw IllegalStateException("无法创建 .part 文件")

        try {
            resolver.openOutputStream(uri, "w")?.use { /* touch */ }
                ?: throw FileNotFoundException("无法初始化 .part 文件")
            val visible = ContentValues().apply {
                put(MediaStore.Downloads.IS_PENDING, 0)
            }
            resolver.update(uri, visible, null, null)
        } catch (ex: Exception) {
            runCatching { resolver.delete(uri, null, null) }
            throw IllegalStateException("无法初始化下载文件：${ex.message}", ex)
        }
        return uri
    }

    fun openOutputStream(context: Context, uri: Uri, append: Boolean): OutputStream {
        val resolver = context.contentResolver
        val mode = if (append) "wa" else "w"
        return try {
            resolver.openOutputStream(uri, mode)
                ?: resolver.openOutputStream(uri)
                ?: throw FileNotFoundException("无法写入下载文件")
        } catch (ex: FileNotFoundException) {
            resolver.openOutputStream(uri, "w")?.close()
            resolver.openOutputStream(uri, mode)
                ?: throw FileNotFoundException("无法写入下载文件：${ex.message}")
        }
    }

    fun length(context: Context, uri: Uri): Long {
        runCatching {
            context.contentResolver.query(
                uri,
                arrayOf(OpenableColumns.SIZE),
                null,
                null,
                null
            )?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val idx = cursor.getColumnIndex(OpenableColumns.SIZE)
                    if (idx >= 0 && !cursor.isNull(idx)) {
                        return cursor.getLong(idx).coerceAtLeast(0L)
                    }
                }
            }
        }
        DocumentFile.fromSingleUri(context, uri)?.length()?.takeIf { it >= 0 }?.let { return it }
        return runCatching {
            context.contentResolver.openFileDescriptor(uri, "r")?.use { it.statSize } ?: 0L
        }.getOrDefault(0L)
    }

    fun exists(context: Context, uri: Uri): Boolean {
        DocumentFile.fromSingleUri(context, uri)?.let { return it.exists() }
        return runCatching {
            context.contentResolver.query(
                uri,
                arrayOf(OpenableColumns.DISPLAY_NAME),
                null,
                null,
                null
            )?.use { it.moveToFirst() } == true
        }.getOrDefault(false)
    }

    fun finalizePart(context: Context, partUri: Uri, finalDisplayName: String) {
        // MediaStore 下载项必须用 ContentValues 改名；
        // DocumentFile.fromSingleUri 对 media URI 也能拿到对象，但 renameTo 会抛 UnsupportedOperationException。
        if (isMediaStoreUri(partUri)) {
            finalizeViaMediaStore(context, partUri, finalDisplayName)
            return
        }

        val doc = DocumentFile.fromSingleUri(context, partUri)
        if (doc != null && doc.exists()) {
            if (doc.name == finalDisplayName) return
            try {
                doc.parentFile?.findFile(finalDisplayName)?.delete()
                if (doc.renameTo(finalDisplayName)) return
            } catch (_: UnsupportedOperationException) {
                // 个别 provider 不支持 DocumentFile 重命名，回退 MediaStore/ContentResolver
            }
        }
        finalizeViaMediaStore(context, partUri, finalDisplayName)
    }

    private fun finalizeViaMediaStore(context: Context, partUri: Uri, finalDisplayName: String) {
        val values = ContentValues().apply {
            put(MediaStore.Downloads.DISPLAY_NAME, finalDisplayName)
            put(MediaStore.Downloads.MIME_TYPE, guessMimeType(finalDisplayName))
            put(MediaStore.Downloads.IS_PENDING, 0)
        }
        val updated = context.contentResolver.update(partUri, values, null, null)
        if (updated <= 0) {
            // 部分机型 DISPLAY_NAME 冲突时 update=0，先删同名再试
            deleteConflictingMediaStoreDownload(context, partUri, finalDisplayName)
            val retry = context.contentResolver.update(partUri, values, null, null)
            if (retry <= 0) {
                throw IllegalStateException("无法完成文件命名")
            }
        }
    }

    private fun deleteConflictingMediaStoreDownload(
        context: Context,
        keepUri: Uri,
        finalDisplayName: String
    ) {
        runCatching {
            val collection = MediaStore.Downloads.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
            context.contentResolver.query(
                collection,
                arrayOf(MediaStore.Downloads._ID),
                "${MediaStore.Downloads.DISPLAY_NAME}=?",
                arrayOf(finalDisplayName),
                null
            )?.use { cursor ->
                val idIdx = cursor.getColumnIndex(MediaStore.Downloads._ID)
                while (cursor.moveToNext() && idIdx >= 0) {
                    val id = cursor.getLong(idIdx)
                    val conflict = Uri.withAppendedPath(collection, id.toString())
                    if (conflict != keepUri) {
                        runCatching { context.contentResolver.delete(conflict, null, null) }
                    }
                }
            }
        }
    }

    private fun isMediaStoreUri(uri: Uri): Boolean {
        val auth = uri.authority ?: return false
        return auth == "media" || auth.startsWith("media.")
    }

    fun delete(context: Context, uri: Uri) {
        if (isMediaStoreUri(uri)) {
            runCatching { context.contentResolver.delete(uri, null, null) }
            return
        }
        val doc = DocumentFile.fromSingleUri(context, uri)
        if (doc != null) {
            runCatching { doc.delete() }
            return
        }
        runCatching { context.contentResolver.delete(uri, null, null) }
    }

    fun delete(context: Context, uriString: String?) {
        if (uriString.isNullOrBlank()) return
        delete(context, Uri.parse(uriString))
    }

    fun relativeSubdirFor(item: BaseItemDto): String? {
        if (item.Type != "Episode") return null
        val series = item.SeriesName?.takeIf { it.isNotBlank() } ?: "未知剧集"
        return EmbyClient.sanitizeFileName(series)
    }

    private fun findOrCreateDirectory(parent: DocumentFile, name: String): DocumentFile? {
        parent.findFile(name)?.takeIf { it.isDirectory }?.let { return it }
        return parent.createDirectory(name)
    }

    private fun buildRelativePath(subdir: String?): String {
        val base = Environment.DIRECTORY_DOWNLOADS + "/" + ROOT_FOLDER
        return if (subdir.isNullOrBlank()) {
            "$base/"
        } else {
            "$base/$subdir/"
        }
    }

    private fun guessMimeType(name: String): String {
        val ext = name.substringAfterLast('.', "").lowercase()
            .let { if (it == "part") name.substringBeforeLast('.').substringAfterLast('.', "") else it }
            .lowercase()
        return when (ext) {
            "mp4", "m4v" -> "video/mp4"
            "mkv" -> "video/x-matroska"
            "avi" -> "video/x-msvideo"
            "ts", "m2ts" -> "video/mp2t"
            "mp3" -> "audio/mpeg"
            "flac" -> "audio/flac"
            "m4a", "aac" -> "audio/mp4"
            "wav" -> "audio/wav"
            else -> "application/octet-stream"
        }
    }
}
