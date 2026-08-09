package com.dud.embydownloader.data

import com.dud.embydownloader.emby.EmbyClient
import com.dud.embydownloader.emby.model.UserDto

object AppSession {
    var serverUrl: String = ""
        private set
    var accessToken: String = ""
        private set
    var user: UserDto? = null
        private set
    var serverId: String? = null
        private set
    /** 登录时填写的用户名（用于中断任务归属匹配辅助） */
    var username: String = ""
        private set

    val isLoggedIn: Boolean
        get() = accessToken.isNotBlank() && user?.Id != null

    fun login(
        serverUrl: String,
        accessToken: String,
        user: UserDto,
        serverId: String?,
        username: String = user.Name.orEmpty()
    ) {
        this.serverUrl = EmbyClient.normalizeBaseUrl(serverUrl)
        this.accessToken = accessToken
        this.user = user
        this.serverId = serverId
        this.username = username.trim().ifBlank { user.Name.orEmpty() }
    }

    fun logout() {
        serverUrl = ""
        accessToken = ""
        user = null
        serverId = null
        username = ""
    }

    fun createClient(): EmbyClient {
        check(isLoggedIn) { "当前未登录" }
        return EmbyClient(serverUrl, accessToken, user!!.Id)
    }
}
