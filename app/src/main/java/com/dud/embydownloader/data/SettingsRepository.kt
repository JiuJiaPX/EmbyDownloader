package com.dud.embydownloader.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import java.nio.charset.StandardCharsets
import java.util.Base64

private val Context.dataStore: DataStore<Preferences> by preferencesDataStore(name = "settings")

enum class ThemeMode {
    SYSTEM,
    LIGHT,
    DARK;

    companion object {
        fun fromStorage(value: String?): ThemeMode =
            entries.firstOrNull { it.name == value } ?: SYSTEM
    }
}

/** 选择轨道下载完成后的本地混流输出格式 */
enum class RemuxOutputFormat(val container: String, val label: String, val hint: String) {
    MKV("mkv", "MKV（推荐）", "更易完整保留软字幕"),
    MP4("mp4", "MP4（可能丢失字幕）", "兼容性更好，部分字幕可能无法嵌入");

    companion object {
        fun fromStorage(value: String?): RemuxOutputFormat =
            entries.firstOrNull {
                it.name.equals(value, true) || it.container.equals(value, true)
            } ?: MKV
    }
}

data class SavedAccount(
    val serverUrl: String,
    val username: String,
    val passwordEncoded: String,
    val lastUsed: Long = System.currentTimeMillis()
) {
    fun displayLabel(): String = "$username  ·  $serverUrl"

    fun password(): String = decode(passwordEncoded)

    companion object {
        fun create(serverUrl: String, username: String, password: String): SavedAccount =
            SavedAccount(
                serverUrl = serverUrl.trim().removeSuffix("/"),
                username = username.trim(),
                passwordEncoded = encode(password),
                lastUsed = System.currentTimeMillis()
            )

        private fun encode(value: String): String =
            Base64.getEncoder().encodeToString(value.toByteArray(StandardCharsets.UTF_8))

        private fun decode(value: String): String =
            runCatching {
                String(Base64.getDecoder().decode(value), StandardCharsets.UTF_8)
            }.getOrDefault("")
    }
}

class SettingsRepository(private val context: Context) {
    private val gson = Gson()
    private val legacyDarkModeKey = booleanPreferencesKey("dark_mode")
    private val themeModeKey = stringPreferencesKey("theme_mode")
    private val accountsKey = stringPreferencesKey("saved_accounts")
    private val trackSelectDownloadKey = booleanPreferencesKey("track_select_download")
    private val remuxOutputFormatKey = stringPreferencesKey("remux_output_format")
    private val downloadTreeUriKey = stringPreferencesKey("download_tree_uri")

    val themeMode: Flow<ThemeMode> = context.dataStore.data.map { prefs ->
        val stored = prefs[themeModeKey]
        if (stored != null) {
            ThemeMode.fromStorage(stored)
        } else {
            // 兼容旧版仅有 dark_mode 开关
            when (prefs[legacyDarkModeKey]) {
                true -> ThemeMode.DARK
                false -> ThemeMode.LIGHT
                null -> ThemeMode.SYSTEM
            }
        }
    }

    /** 下载 MKV 时是否弹出轨道选择（关闭则整文件下载） */
    val trackSelectDownloadEnabled: Flow<Boolean> = context.dataStore.data.map { prefs ->
        prefs[trackSelectDownloadKey] ?: true
    }

    /** 本地混流输出格式（mkv / mp4） */
    val remuxOutputFormat: Flow<RemuxOutputFormat> = context.dataStore.data.map { prefs ->
        RemuxOutputFormat.fromStorage(prefs[remuxOutputFormatKey])
    }

    /** SAF 目录树 URI；null 表示使用默认 Download/EmbyDownload */
    val downloadTreeUri: Flow<String?> = context.dataStore.data.map { prefs ->
        prefs[downloadTreeUriKey]?.takeIf { it.isNotBlank() }
    }

    val savedAccounts: Flow<List<SavedAccount>> = context.dataStore.data.map { prefs ->
        val raw = prefs[accountsKey].orEmpty()
        if (raw.isBlank()) emptyList()
        else {
            val type = object : TypeToken<List<SavedAccount>>() {}.type
            runCatching {
                gson.fromJson<List<SavedAccount>>(raw, type)
                    ?.sortedByDescending { it.lastUsed }
                    .orEmpty()
            }.getOrDefault(emptyList())
        }
    }

    suspend fun setThemeMode(mode: ThemeMode) {
        context.dataStore.edit { prefs ->
            prefs[themeModeKey] = mode.name
            prefs.remove(legacyDarkModeKey)
        }
    }

    suspend fun setTrackSelectDownloadEnabled(enabled: Boolean) {
        context.dataStore.edit { prefs ->
            prefs[trackSelectDownloadKey] = enabled
        }
    }

    suspend fun setRemuxOutputFormat(format: RemuxOutputFormat) {
        context.dataStore.edit { prefs ->
            prefs[remuxOutputFormatKey] = format.name
        }
    }

    suspend fun currentRemuxOutputFormat(): RemuxOutputFormat =
        remuxOutputFormat.first()

    suspend fun setDownloadTreeUri(uri: String?) {
        context.dataStore.edit { prefs ->
            if (uri.isNullOrBlank()) {
                prefs.remove(downloadTreeUriKey)
            } else {
                prefs[downloadTreeUriKey] = uri
            }
        }
    }

    suspend fun currentDownloadTreeUri(): String? =
        downloadTreeUri.first()

    suspend fun rememberAccount(serverUrl: String, username: String, password: String) {
        val account = SavedAccount.create(serverUrl, username, password)
        context.dataStore.edit { prefs ->
            val current = prefs[accountsKey].orEmpty().let { raw ->
                if (raw.isBlank()) mutableListOf()
                else {
                    val type = object : TypeToken<MutableList<SavedAccount>>() {}.type
                    gson.fromJson<MutableList<SavedAccount>>(raw, type) ?: mutableListOf()
                }
            }
            current.removeAll {
                it.serverUrl.equals(account.serverUrl, true) &&
                    it.username.equals(account.username, true)
            }
            current.add(0, account)
            prefs[accountsKey] = gson.toJson(current.take(20))
        }
    }

    suspend fun removeAccount(account: SavedAccount) {
        context.dataStore.edit { prefs ->
            val current = prefs[accountsKey].orEmpty().let { raw ->
                if (raw.isBlank()) mutableListOf()
                else {
                    val type = object : TypeToken<MutableList<SavedAccount>>() {}.type
                    gson.fromJson<MutableList<SavedAccount>>(raw, type) ?: mutableListOf()
                }
            }
            current.removeAll {
                it.serverUrl.equals(account.serverUrl, true) &&
                    it.username.equals(account.username, true)
            }
            prefs[accountsKey] = gson.toJson(current)
        }
    }
}
