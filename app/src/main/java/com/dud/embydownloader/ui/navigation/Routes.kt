package com.dud.embydownloader.ui.navigation

object Routes {
    const val LOGIN = "login"
    const val HOME = "home"
    const val EPISODE = "episode/{itemJson}"
    const val TRANSFER = "transfer"
    const val SETTINGS = "settings"

    fun episode(itemJson: String): String = "episode/$itemJson"
}
