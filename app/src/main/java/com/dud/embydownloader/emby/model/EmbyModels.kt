package com.dud.embydownloader.emby.model

data class AuthenticationResult(
    val User: UserDto? = null,
    val AccessToken: String? = null,
    val ServerId: String? = null
)

data class UserDto(
    val Id: String? = null,
    val Name: String? = null,
    val ServerId: String? = null
)

data class QueryResult(
    val Items: List<BaseItemDto>? = null,
    val TotalRecordCount: Int = 0
)

data class BaseItemDto(
    val Id: String? = null,
    val Name: String? = null,
    val Type: String? = null,
    val Overview: String? = null,
    val ProductionYear: Int? = null,
    val Artists: List<String>? = null,
    val Album: String? = null,
    val SeriesName: String? = null,
    val SeasonName: String? = null,
    val IndexNumber: Int? = null,
    val ParentIndexNumber: Int? = null,
    val RunTimeTicks: Long? = null,
    val Container: String? = null,
    val Path: String? = null,
    val MediaSources: List<MediaSourceInfo>? = null,
    val CanDownload: Boolean? = null,
    val ImageTags: Map<String, String>? = null,
    val SeriesId: String? = null,
    val SeriesPrimaryImageTag: String? = null,
    val AlbumId: String? = null,
    val AlbumPrimaryImageTag: String? = null,
    val ParentId: String? = null
) {
    fun displayTitle(): String {
        if (Type == "Episode") {
            val season = ParentIndexNumber?.let { "S${it.toString().padStart(2, '0')}" }.orEmpty()
            val episode = IndexNumber?.let { "E${it.toString().padStart(2, '0')}" }.orEmpty()
            val code = "$season$episode"
            val name = Name ?: "未命名"
            return if (code.isNotBlank()) "$code · $name" else name
        }
        return Name ?: "未命名"
    }

    fun displaySubtitle(): String {
        val parts = mutableListOf<String>()
        Type?.let { parts += typeLabel(it) }
        SeriesName?.takeIf { it.isNotBlank() }?.let { parts += it }
        SeasonName?.takeIf { it.isNotBlank() }?.let { parts += it }
        ProductionYear?.let { parts += it.toString() }
        Album?.takeIf { it.isNotBlank() }?.let { parts += it }
        Artists?.takeIf { it.isNotEmpty() }?.let { parts += it.joinToString(", ") }
        Container?.takeIf { it.isNotBlank() }?.let { parts += it.uppercase() }
        return parts.joinToString(" · ")
    }

    fun isContainerItem(): Boolean = when (Type) {
        "Series", "Season", "MusicAlbum", "MusicArtist", "Folder", "BoxSet" -> true
        else -> false
    }

    /** 跳转参数用精简副本，避免把 MediaSources 等大对象塞进导航栈。 */
    fun forNavigation(): BaseItemDto = copy(
        Overview = null,
        Path = null,
        MediaSources = null,
        CanDownload = null,
        RunTimeTicks = null
    )

    private fun typeLabel(type: String): String = when (type) {
        "Movie" -> "电影"
        "Episode" -> "单集"
        "Series" -> "剧集"
        "Season" -> "季"
        "Audio" -> "音乐"
        "MusicAlbum" -> "专辑"
        "MusicArtist" -> "艺术家"
        else -> type
    }
}

data class MediaSourceInfo(
    val Id: String? = null,
    val Path: String? = null,
    val Container: String? = null,
    val Size: Long? = null,
    val Name: String? = null,
    val MediaStreams: List<MediaStreamInfo>? = null,
    val SupportsDirectStream: Boolean? = null,
    val SupportsTranscoding: Boolean? = null
)

data class MediaStreamInfo(
    val Index: Int? = null,
    val Type: String? = null,
    val Codec: String? = null,
    val Language: String? = null,
    val DisplayTitle: String? = null,
    val Title: String? = null,
    val IsDefault: Boolean? = null,
    val IsForced: Boolean? = null,
    val IsExternal: Boolean? = null,
    val Channels: Int? = null,
    val ChannelLayout: String? = null,
    val BitRate: Int? = null,
    val Width: Int? = null,
    val Height: Int? = null,
    val AverageFrameRate: Float? = null,
    val Profile: String? = null
) {
    fun trackLabel(): String {
        val parts = mutableListOf<String>()
        DisplayTitle?.takeIf { it.isNotBlank() }?.let { parts += it }
        if (parts.isEmpty()) {
            Language?.takeIf { it.isNotBlank() }?.let { parts += it }
            Title?.takeIf { it.isNotBlank() }?.let { parts += it }
            Codec?.takeIf { it.isNotBlank() }?.let { parts += it.uppercase() }
            when (Type) {
                "Video" -> {
                    if (Width != null && Height != null) parts += "${Width}x${Height}"
                }
                "Audio" -> {
                    Channels?.let { parts += "${it}ch" }
                }
                "Subtitle" -> {
                    if (IsForced == true) parts += "Forced"
                    if (IsExternal == true) parts += "外挂"
                }
            }
        }
        val idx = Index?.let { "#$it" }.orEmpty()
        return if (parts.isEmpty()) {
            idx.ifBlank { "未知轨" }
        } else {
            listOfNotNull(idx.takeIf { it.isNotBlank() }, parts.joinToString(" · "))
                .joinToString(" ")
        }
    }
}

data class PlaybackInfoResponse(
    val MediaSources: List<MediaSourceInfo>? = null,
    val PlaySessionId: String? = null
)

/**
 * 本地下载后按所选轨道混流（输出格式由设置决定：mkv / mp4）。
 * Emby 绝对流 Index 对应 ffmpeg `-map 0:N`。
 */
data class StreamTrackSelection(
    val mediaSourceId: String,
    val playSessionId: String? = null,
    val videoStreamIndex: Int,
    val audioStreamIndex: Int,
    val subtitleStreamIndex: Int? = null,
    val outputContainer: String = "mkv"
)

fun BaseItemDto.isMkvContainer(): Boolean {
    val c = Container
        ?: MediaSources?.firstOrNull()?.Container
        ?: Path?.substringAfterLast('.', "")
    return c.equals("mkv", ignoreCase = true) || c.equals("matroska", ignoreCase = true)
}

fun BaseItemDto.primaryMediaSource(): MediaSourceInfo? =
    MediaSources?.firstOrNull { !it.Id.isNullOrBlank() } ?: MediaSources?.firstOrNull()

enum class SearchMediaType(val label: String, val includeItemTypes: String) {
    MOVIE("影片", "Movie,Episode,Series"),
    MUSIC("音乐", "Audio,MusicAlbum")
}

data class SeasonOption(
    val season: BaseItemDto?,
    val label: String
) {
    companion object {
        fun all(): SeasonOption = SeasonOption(null, "全部季")

        fun from(season: BaseItemDto): SeasonOption {
            val index = season.IndexNumber
            val name = season.Name?.takeIf { it.isNotBlank() }
            val label = when {
                index != null && name != null && !name.contains("第") && name != "Season $index" ->
                    "第${index}季 · $name"
                index != null -> "第${index}季"
                name != null -> name
                else -> "未知季"
            }
            return SeasonOption(season, label)
        }
    }
}

enum class DownloadPhase {
    DOWNLOADING,
    REMUXING,
    SAVING_TO_DESTINATION
}

data class DownloadProgress(
    val itemIndex: Int,
    val itemCount: Int,
    val itemName: String,
    val downloadedBytes: Long,
    val totalBytes: Long?,
    val speedBytesPerSec: Long,
    val completed: Boolean = false,
    val phase: DownloadPhase = DownloadPhase.DOWNLOADING
)
