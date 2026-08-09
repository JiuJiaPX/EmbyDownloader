package com.dud.embydownloader.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.dud.embydownloader.emby.EmbyClient
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import kotlinx.coroutines.flow.first

private val Context.interruptedDownloadStore: DataStore<Preferences> by preferencesDataStore(
    name = "interrupted_downloads"
)

data class InterruptedDownloadRecord(
    val id: String,
    val serverUrl: String,
    val userId: String,
    val username: String,
    val displayName: String,
    val fileName: String,
    val embyItemJson: String,
    val partContentUri: String?,
    val downloadedBytes: Long,
    val totalBytes: Long,
    val trackSelectionJson: String? = null,
    val updatedAt: Long = System.currentTimeMillis()
)

class InterruptedDownloadStore(private val context: Context) {
    private val gson = Gson()
    private val key = stringPreferencesKey("records")

    suspend fun getAll(): List<InterruptedDownloadRecord> {
        val raw = context.interruptedDownloadStore.data.first()[key].orEmpty()
        if (raw.isBlank()) return emptyList()
        val type = object : TypeToken<List<InterruptedDownloadRecord>>() {}.type
        return runCatching {
            gson.fromJson<List<InterruptedDownloadRecord>>(raw, type).orEmpty()
        }.getOrDefault(emptyList())
    }

    suspend fun getForAccount(serverUrl: String, userId: String): List<InterruptedDownloadRecord> {
        val normalized = EmbyClient.normalizeBaseUrl(serverUrl)
        return getAll().filter {
            EmbyClient.normalizeBaseUrl(it.serverUrl).equals(normalized, ignoreCase = true) &&
                it.userId == userId
        }.sortedByDescending { it.updatedAt }
    }

    suspend fun upsert(record: InterruptedDownloadRecord) {
        context.interruptedDownloadStore.edit { prefs ->
            val current = loadMutable(prefs[key])
            current.removeAll { it.id == record.id }
            current.add(record)
            prefs[key] = gson.toJson(current)
        }
    }

    suspend fun remove(id: String) {
        context.interruptedDownloadStore.edit { prefs ->
            val current = loadMutable(prefs[key])
            current.removeAll { it.id == id }
            prefs[key] = gson.toJson(current)
        }
    }

    suspend fun removeAll(ids: Collection<String>) {
        if (ids.isEmpty()) return
        val idSet = ids.toSet()
        context.interruptedDownloadStore.edit { prefs ->
            val current = loadMutable(prefs[key])
            current.removeAll { it.id in idSet }
            prefs[key] = gson.toJson(current)
        }
    }

    private fun loadMutable(raw: String?): MutableList<InterruptedDownloadRecord> {
        if (raw.isNullOrBlank()) return mutableListOf()
        val type = object : TypeToken<MutableList<InterruptedDownloadRecord>>() {}.type
        return runCatching {
            gson.fromJson<MutableList<InterruptedDownloadRecord>>(raw, type) ?: mutableListOf()
        }.getOrDefault(mutableListOf())
    }
}
