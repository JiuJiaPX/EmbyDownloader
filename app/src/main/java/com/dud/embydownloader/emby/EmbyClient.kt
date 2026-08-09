package com.dud.embydownloader.emby

import com.dud.embydownloader.download.DownloadCancelledException
import com.dud.embydownloader.download.DownloadControl
import com.dud.embydownloader.download.DownloadPausedException
import com.dud.embydownloader.emby.model.AuthenticationResult
import com.dud.embydownloader.emby.model.BaseItemDto
import com.dud.embydownloader.emby.model.PlaybackInfoResponse
import com.dud.embydownloader.emby.model.QueryResult
import com.dud.embydownloader.emby.model.SearchMediaType
import com.dud.embydownloader.emby.model.StreamTrackSelection
import com.dud.embydownloader.emby.model.isMkvContainer
import com.google.gson.Gson
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.io.OutputStream
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.util.UUID
import java.util.concurrent.TimeUnit

class EmbyClient(
    baseUrl: String,
    private val accessToken: String? = null,
    private val userId: String? = null,
    private val httpClient: OkHttpClient = defaultHttpClient
) {
    private val baseUrl = normalizeBaseUrl(baseUrl)
    private val gson = Gson()
    private val deviceId: String =
        UUID.nameUUIDFromBytes("EmbyDownload-Android".toByteArray()).toString()

    fun authenticate(username: String, password: String): AuthenticationResult {
        val body = gson.toJson(
            mapOf(
                "Username" to username,
                "Pw" to password
            )
        )
        val request = Request.Builder()
            .url("$baseUrl/Users/AuthenticateByName")
            .header("Content-Type", "application/json")
            .header("X-Emby-Authorization", authorizationHeader())
            .post(body.toRequestBody(JSON_MEDIA_TYPE))
            .build()

        httpClient.newCall(request).execute().use { response ->
            if (!response.isSuccessful) {
                throw EmbyApiException("登录失败（HTTP ${response.code}）：请检查地址、用户名或密码")
            }
            val result = gson.fromJson(response.body?.string().orEmpty(), AuthenticationResult::class.java)
            if (result.AccessToken.isNullOrBlank() || result.User?.Id.isNullOrBlank()) {
                throw EmbyApiException("登录失败：服务器未返回有效令牌")
            }
            return result
        }
    }

    fun search(term: String, mediaType: SearchMediaType, limit: Int = 50): List<BaseItemDto> {
        requireNotNull(accessToken) { "未登录" }
        requireNotNull(userId) { "未登录" }

        val query = buildString {
            append("SearchTerm=${encode(term)}")
            append("&IncludeItemTypes=${encode(mediaType.includeItemTypes)}")
            append("&Recursive=true")
            append("&Fields=${encode(DETAIL_FIELDS)}")
            append("&Limit=$limit")
            append("&UserId=${encode(userId)}")
        }
        return parseItems(
            authorizedGet("$baseUrl/Users/$userId/Items?$query"),
            "搜索失败"
        )
    }

    fun getDownloadableItems(parent: BaseItemDto): List<BaseItemDto> {
        requireNotNull(accessToken) { "未登录" }
        requireNotNull(userId) { "未登录" }
        val parentId = parent.Id ?: throw EmbyApiException("资源缺少 ID")

        return when (parent.Type) {
            "Series" -> getEpisodes(seriesId = parentId)
            "Season" -> getChildren(
                parentId = parentId,
                includeItemTypes = "Episode",
                recursive = false
            )
            "MusicAlbum" -> getChildren(
                parentId = parentId,
                includeItemTypes = "Audio",
                recursive = false
            )
            "MusicArtist" -> getChildren(
                parentId = parentId,
                includeItemTypes = "Audio",
                recursive = true
            )
            "Folder", "BoxSet" -> getChildren(
                parentId = parentId,
                includeItemTypes = "Movie,Episode,Audio",
                recursive = true
            )
            else -> listOf(parent)
        }
    }

    fun getEpisodes(seriesId: String, seasonId: String? = null): List<BaseItemDto> {
        requireNotNull(accessToken) { "未登录" }
        requireNotNull(userId) { "未登录" }

        val query = buildString {
            append("UserId=${encode(userId)}")
            append("&Fields=${encode(DETAIL_FIELDS)}")
            if (!seasonId.isNullOrBlank()) {
                append("&SeasonId=${encode(seasonId)}")
            }
        }
        return parseItems(
            authorizedGet("$baseUrl/Shows/$seriesId/Episodes?$query"),
            "加载剧集失败"
        )
    }

    fun getSeasons(seriesId: String): List<BaseItemDto> {
        requireNotNull(accessToken) { "未登录" }
        requireNotNull(userId) { "未登录" }

        val query = buildString {
            append("UserId=${encode(userId)}")
            append("&Fields=${encode(DETAIL_FIELDS)}")
        }
        return parseItems(
            authorizedGet("$baseUrl/Shows/$seriesId/Seasons?$query"),
            "加载季列表失败"
        ).sortedWith(compareBy(nullsLast()) { it.IndexNumber })
    }

    fun getChildren(
        parentId: String,
        includeItemTypes: String? = null,
        recursive: Boolean = false
    ): List<BaseItemDto> {
        requireNotNull(accessToken) { "未登录" }
        requireNotNull(userId) { "未登录" }

        val query = buildString {
            append("ParentId=${encode(parentId)}")
            append("&Recursive=$recursive")
            append("&Fields=${encode(DETAIL_FIELDS)}")
            includeItemTypes?.let { append("&IncludeItemTypes=${encode(it)}") }
            append("&SortBy=${encode("ParentIndexNumber,IndexNumber,SortName")}")
            append("&SortOrder=Ascending")
        }
        return parseItems(
            authorizedGet("$baseUrl/Users/$userId/Items?$query"),
            "加载子资源失败"
        )
    }

    fun getPlaybackInfo(itemId: String): PlaybackInfoResponse {
        requireNotNull(accessToken) { "未登录" }
        requireNotNull(userId) { "未登录" }
        val body = gson.toJson(
            mapOf(
                "UserId" to userId
            )
        )
        val request = Request.Builder()
            .url("$baseUrl/Items/$itemId/PlaybackInfo?UserId=${encode(userId)}")
            .header("X-Emby-Token", accessToken)
            .header("X-Emby-Authorization", authorizationHeader(accessToken))
            .header("Content-Type", "application/json")
            .post(body.toRequestBody(JSON_MEDIA_TYPE))
            .build()
        httpClient.newCall(request).execute().use { response ->
            if (!response.isSuccessful) {
                throw EmbyApiException("获取媒体信息失败（HTTP ${response.code}）")
            }
            return gson.fromJson(response.body?.string().orEmpty(), PlaybackInfoResponse::class.java)
                ?: throw EmbyApiException("获取媒体信息失败：空响应")
        }
    }

    /** 确保条目带有 MediaSources/MediaStreams（MKV 选轨用）。 */
    fun resolveItemForTracks(item: BaseItemDto): BaseItemDto {
        val itemId = item.Id ?: throw EmbyApiException("资源缺少 ID")
        val sources = item.MediaSources
        val hasStreams = sources?.any { !it.MediaStreams.isNullOrEmpty() } == true
        if (hasStreams) return item
        val playback = getPlaybackInfo(itemId)
        val mergedSources = playback.MediaSources?.takeIf { it.isNotEmpty() } ?: sources
        return item.copy(MediaSources = mergedSources)
    }

    fun buildRemuxStreamUrl(itemId: String, selection: StreamTrackSelection): String {
        val container = selection.outputContainer.ifBlank { "mkv" }
        return buildString {
            append("$baseUrl/Videos/$itemId/stream.$container?")
            append("MediaSourceId=${encode(selection.mediaSourceId)}")
            append("&VideoStreamIndex=${selection.videoStreamIndex}")
            append("&AudioStreamIndex=${selection.audioStreamIndex}")
            selection.subtitleStreamIndex?.let {
                append("&SubtitleStreamIndex=$it")
                append("&SubtitleMethod=Embed")
                append("&SubtitleCodec=copy")
            }
            selection.playSessionId?.takeIf { it.isNotBlank() }?.let {
                append("&PlaySessionId=${encode(it)}")
            }
            append("&DeviceId=${encode(deviceId)}")
            append("&Static=false")
            append("&VideoCodec=copy")
            append("&AudioCodec=copy")
            append("&EnableAutoStreamCopy=true")
            append("&CopyTimestamps=true")
        }
    }

    fun downloadItem(
        item: BaseItemDto,
        existingBytes: Long,
        openOutput: (append: Boolean) -> OutputStream,
        control: DownloadControl? = null,
        onProgress: ((downloadedBytes: Long, totalBytes: Long?) -> Unit)? = null,
        trackSelection: StreamTrackSelection? = null
    ): Long {
        requireNotNull(accessToken) { "未登录" }
        val itemId = item.Id ?: throw EmbyApiException("资源缺少 ID，无法下载")
        control?.check()

        val remux = trackSelection != null
        // remux 流一般不支持可靠 Range；从 0 重新拉（.part 会截断重写）
        val startBytes = if (remux) 0L else existingBytes.coerceAtLeast(0L)
        val knownSize = if (remux) null else item.MediaSources?.firstOrNull()?.Size?.takeIf { it > 0 }
        if (knownSize != null && startBytes >= knownSize) {
            onProgress?.invoke(startBytes, knownSize)
            return startBytes
        }

        val url = if (trackSelection != null) {
            buildRemuxStreamUrl(itemId, trackSelection)
        } else {
            "$baseUrl/Items/$itemId/Download"
        }

        val requestBuilder = Request.Builder()
            .url(url)
            .get()
            .header("X-Emby-Token", accessToken)
            .header("X-Emby-Authorization", authorizationHeader(accessToken))
        if (!remux && startBytes > 0L) {
            requestBuilder.header("Range", "bytes=$startBytes-")
        }

        val downloadClient = httpClient.newBuilder()
            .connectTimeout(30, TimeUnit.SECONDS)
            .readTimeout(45, TimeUnit.SECONDS)
            .writeTimeout(45, TimeUnit.SECONDS)
            .callTimeout(0, TimeUnit.MILLISECONDS)
            .build()

        val call = downloadClient.newCall(requestBuilder.build())
        control?.attachCall(call)
        try {
            return call.execute().use { response ->
                val status = response.code
                if (!response.isSuccessful) {
                    throw EmbyApiException("下载失败（HTTP $status）")
                }

                val append = !remux && status == 206 && startBytes > 0L
                val totalFromItem = if (remux) null else item.MediaSources?.firstOrNull()?.Size?.takeIf { it > 0 }
                val contentLength = response.header("Content-Length")?.toLongOrNull()?.takeIf { it > 0 }
                val contentRange = response.header("Content-Range")
                val totalBytes = parseContentRangeTotal(contentRange)
                    ?: if (append && contentLength != null) startBytes + contentLength else contentLength
                    ?: totalFromItem

                var downloaded = if (append) startBytes else 0L
                onProgress?.invoke(downloaded, totalBytes)

                val bufferSize = 256 * 1024
                try {
                    response.body!!.byteStream().use { input ->
                        openOutput(append).buffered(bufferSize).use { output ->
                            val buffer = ByteArray(bufferSize)
                            while (true) {
                                control?.check()
                                val read = try {
                                    input.read(buffer)
                                } catch (ex: IOException) {
                                    throw (control?.mapInterrupt(ex) ?: ex)
                                }
                                if (read < 0) break
                                output.write(buffer, 0, read)
                                downloaded += read
                                onProgress?.invoke(downloaded, totalBytes)
                            }
                            output.flush()
                        }
                    }
                } catch (ex: DownloadCancelledException) {
                    throw ex
                } catch (ex: DownloadPausedException) {
                    throw ex
                }

                if (totalBytes != null && totalBytes > 0L && downloaded < totalBytes) {
                    throw EmbyApiException("下载不完整（$downloaded/$totalBytes），将尝试续传")
                }
                downloaded
            }
        } catch (ex: IOException) {
            throw (control?.mapInterrupt(ex) ?: ex)
        } finally {
            control?.detachCall(call)
        }
    }

    fun suggestFileName(item: BaseItemDto, trackSelection: StreamTrackSelection? = null): String {
        val baseName = when (item.Type) {
            "Episode" -> {
                val series = item.SeriesName?.let { sanitizeFileName(it) + " - " }.orEmpty()
                val season = item.ParentIndexNumber?.let { "S${it.toString().padStart(2, '0')}" }.orEmpty()
                val episode = item.IndexNumber?.let { "E${it.toString().padStart(2, '0')}" }.orEmpty()
                val title = sanitizeFileName(item.Name ?: "episode")
                "$series$season$episode - $title".trim(' ', '-')
            }
            else -> sanitizeFileName(item.Name ?: "emby-item")
        }
        val container = trackSelection?.outputContainer
            ?: item.Container
            ?: item.MediaSources?.firstOrNull()?.Container
            ?: item.Path?.substringAfterLast('.', "")?.takeIf { it.isNotBlank() && it.length <= 5 }
            ?: if (item.isMkvContainer()) "mkv" else null
        return if (container.isNullOrBlank()) baseName else "$baseName.$container"
    }

    private fun authorizedGet(url: String): Request {
        val token = accessToken ?: throw EmbyApiException("未登录")
        return Request.Builder()
            .url(url)
            .header("X-Emby-Token", token)
            .header("X-Emby-Authorization", authorizationHeader(token))
            .get()
            .build()
    }

    private fun parseItems(request: Request, errorPrefix: String): List<BaseItemDto> {
        httpClient.newCall(request).execute().use { response ->
            if (!response.isSuccessful) {
                throw EmbyApiException("$errorPrefix（HTTP ${response.code}）")
            }
            return gson.fromJson(response.body?.string().orEmpty(), QueryResult::class.java)
                .Items
                .orEmpty()
        }
    }

    private fun authorizationHeader(token: String? = null): String {
        val parts = mutableListOf(
            """Client="EmbyDownload"""",
            """Device="Android"""",
            """DeviceId="$deviceId"""",
            """Version="1.0.0""""
        )
        if (!token.isNullOrBlank()) {
            parts += """Token="$token""""
        }
        return "Emby ${parts.joinToString(", ")}"
    }

    private fun parseContentRangeTotal(header: String?): Long? {
        if (header.isNullOrBlank()) return null
        val slash = header.lastIndexOf('/')
        if (slash < 0 || slash == header.lastIndex) return null
        val totalPart = header.substring(slash + 1).trim()
        if (totalPart == "*") return null
        return totalPart.toLongOrNull()?.takeIf { it > 0 }
    }

    companion object {
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()

        private const val DETAIL_FIELDS =
            "Overview,Path,MediaSources,CanDownload,Container,ProductionYear,Artists,Album,RunTimeTicks," +
                "SeriesName,SeasonName,IndexNumber,ParentIndexNumber,ImageTags,PrimaryImageAspectRatio," +
                "SeriesId,SeriesPrimaryImageTag,AlbumId,AlbumPrimaryImageTag,ParentId"

        val defaultHttpClient: OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(30, TimeUnit.SECONDS)
            .readTimeout(120, TimeUnit.SECONDS)
            .writeTimeout(120, TimeUnit.SECONDS)
            .build()

        fun normalizeBaseUrl(url: String): String {
            var normalized = url.trim().removeSuffix("/")
            if (!normalized.startsWith("http://") && !normalized.startsWith("https://")) {
                normalized = "http://$normalized"
            }
            return normalized
        }

        private fun encode(value: String): String =
            URLEncoder.encode(value, StandardCharsets.UTF_8)

        fun sanitizeFileName(name: String): String =
            name.replace(Regex("[\\\\/:*?\"<>|]"), "_").trim().ifBlank { "emby-item" }
    }
}

class EmbyApiException(message: String) : RuntimeException(message)
