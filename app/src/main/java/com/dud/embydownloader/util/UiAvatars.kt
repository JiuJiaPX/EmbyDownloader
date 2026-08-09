package com.dud.embydownloader.util

import java.net.URLEncoder
import java.nio.charset.StandardCharsets

object UiAvatars {
    fun url(name: String, size: Int = 128): String {
        val encoded = URLEncoder.encode(name.ifBlank { "User" }, StandardCharsets.UTF_8)
        return "https://ui-avatars.com/api/?name=$encoded&background=random&size=$size"
    }
}
