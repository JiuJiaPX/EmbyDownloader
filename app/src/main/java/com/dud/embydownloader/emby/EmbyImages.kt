package com.dud.embydownloader.emby

import com.dud.embydownloader.data.AppSession
import com.dud.embydownloader.emby.model.BaseItemDto
import java.net.URLEncoder
import java.nio.charset.StandardCharsets

object EmbyImages {
    fun primaryCoverUrl(item: BaseItemDto, maxHeight: Int = 240): String? {
        if (!AppSession.isLoggedIn) return null
        val (itemId, tag) = resolveImageTarget(item) ?: return null
        val base = AppSession.serverUrl.trimEnd('/')
        val token = URLEncoder.encode(AppSession.accessToken, StandardCharsets.UTF_8)
        val builder = StringBuilder()
            .append(base)
            .append("/Items/")
            .append(itemId)
            .append("/Images/Primary?maxHeight=")
            .append(maxHeight)
            .append("&quality=80&api_key=")
            .append(token)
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
