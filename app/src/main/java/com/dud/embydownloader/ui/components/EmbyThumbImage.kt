package com.dud.embydownloader.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import coil.compose.AsyncImage
import coil.request.CachePolicy
import coil.request.ImageRequest
import coil.size.Precision
import coil.size.Scale

/**
 * 列表/网格缩略图：强制按显示尺寸解码，避免把高清图塞进内存导致滚动与跳转卡顿。
 */
@Composable
fun EmbyThumbImage(
    url: String?,
    contentDescription: String?,
    modifier: Modifier = Modifier,
    decodeWidth: Dp,
    decodeHeight: Dp,
    contentScale: ContentScale = ContentScale.Crop
) {
    val context = LocalContext.current
    val density = LocalDensity.current
    val widthPx = with(density) { decodeWidth.roundToPx().coerceAtLeast(1) }
    val heightPx = with(density) { decodeHeight.roundToPx().coerceAtLeast(1) }
    val request = remember(url, widthPx, heightPx) {
        if (url.isNullOrBlank()) {
            null
        } else {
            ImageRequest.Builder(context)
                .data(url)
                .size(widthPx, heightPx)
                .precision(Precision.INEXACT)
                .scale(Scale.FILL)
                .crossfade(false)
                .allowHardware(true)
                .memoryCachePolicy(CachePolicy.ENABLED)
                .diskCachePolicy(CachePolicy.ENABLED)
                .build()
        }
    }
    Box(
        modifier = modifier.background(MaterialTheme.colorScheme.surfaceVariant)
    ) {
        if (request != null) {
            AsyncImage(
                model = request,
                contentDescription = contentDescription,
                modifier = Modifier.fillMaxSize(),
                contentScale = contentScale
            )
        }
    }
}
