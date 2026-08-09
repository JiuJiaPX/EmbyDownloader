package com.dud.embydownloader.emby

import com.dud.embydownloader.data.AppSession
import com.dud.embydownloader.emby.model.BaseItemDto
import java.net.URLEncoder
import java.nio.charset.StandardCharsets

object EmbyImages {
    fun primaryCoverUrl(
        item: BaseItemDto,
        maxHeight: Int = 240,
        maxWidth: Int? = null,
        quality: Int = 70
    ): String? {
        if (!AppSession.isLoggedIn) return null
        val (itemId, tag) = resolveImageTarget(item) ?: return null
        val base = AppSession.serverUrl.trimEnd('/')
        val token = URLEncoder.encode(AppSession.accessToken, StandardCharsets.UTF_8)
        val builder = StringBuilder()
            .append(base)
            .append("/Items/")
            .append(itemId)
            .append("/Images/Primary?maxHeight=")
            .append(maxHeight.coerceIn(48, 1080))
            .append("&quality=")
            .append(quality.coerceIn(40, 95))
            .append("&api_key=")
            .append(token)
        if (maxWidth != null && maxWidth > 0) {
            builder.append("&maxWidth=").append(maxWidth.coerceIn(48, 1080))
        }
        if (!tag.isNullOrBlank()) {
            builder.append("&tag=").append(URLEncoder.encode(tag, StandardCharsets.UTF_8))
        }
        return builder.toString()
    }

    private fun resolveImageTarget(item: BaseItemDto): Pair<String, String?>? {
        val primaryTag = item.ImageTags?.get("Primary")
        if (!item.Id.isNullOrBlank() && !primaryTag.isNullOrBlank()) {
            return item.Id to primaryTag
        }
        if (!item.SeriesPrimaryImageTag.isNullOrBlank() && !item.SeriesId.isNullOrBlank()) {
            return item.SeriesId to item.SeriesPrimaryImageTag
        }
        if (!item.AlbumPrimaryImageTag.isNullOrBlank() && !item.AlbumId.isNullOrBlank()) {
            return item.AlbumId to item.AlbumPrimaryImageTag
        }
        return item.Id?.takeIf { it.isNotBlank() }?.let { it to null }
    }
}
