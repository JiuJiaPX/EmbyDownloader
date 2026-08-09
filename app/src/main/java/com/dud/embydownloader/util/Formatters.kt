package com.dud.embydownloader.util

import android.util.Base64
import java.nio.charset.StandardCharsets

object JsonNav {
    fun encode(json: String): String =
        Base64.encodeToString(json.toByteArray(StandardCharsets.UTF_8), Base64.URL_SAFE or Base64.NO_WRAP)

    fun decode(encoded: String): String =
        String(Base64.decode(encoded, Base64.URL_SAFE or Base64.NO_WRAP), StandardCharsets.UTF_8)
}

fun formatBytes(bytes: Long): String {
    if (bytes < 0) return "—"
    val units = arrayOf("B", "KB", "MB", "GB", "TB")
    var value = bytes.toDouble()
    var idx = 0
    while (value >= 1024 && idx < units.lastIndex) {
        value /= 1024
        idx++
    }
    return if (idx == 0) "$bytes ${units[idx]}" else String.format("%.1f %s", value, units[idx])
}

fun formatSpeed(bytesPerSec: Long): String {
    if (bytesPerSec <= 0) return ""
    return "${formatBytes(bytesPerSec)}/s"
}
