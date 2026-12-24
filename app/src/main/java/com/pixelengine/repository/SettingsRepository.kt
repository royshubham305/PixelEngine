package com.pixelengine.repository

import android.content.Context
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

data class AppSettings(
    val theme: String = "dark",
    val defaultFormat: String = "KEEP",
    val jpegQuality: Int = 95,
    val memoryBudgetMb: Int = 384
) {
    /** Hard ceiling derived from the memory budget (pixels need ~8 bytes each in memory). */
    val maxPixels: Long
        get() = (memoryBudgetMb.toLong() * 1024L * 1024L / 8L).coerceIn(1_000_000L, 64_000_000L)
}

private val Context.dataStore by preferencesDataStore(name = "pixelengine_settings")

class SettingsRepository(private val context: Context) {

    private object Keys {
        val theme = stringPreferencesKey("theme")
        val format = stringPreferencesKey("default_format")
        val quality = intPreferencesKey("jpeg_quality")
        val memory = intPreferencesKey("memory_budget_mb")
    }

    val settings: Flow<AppSettings> = context.dataStore.data.map { prefs ->
        AppSettings(
            theme = prefs[Keys.theme] ?: "dark",
            defaultFormat = prefs[Keys.format] ?: "KEEP",
            jpegQuality = (prefs[Keys.quality] ?: 95).coerceIn(60, 100),
            memoryBudgetMb = (prefs[Keys.memory] ?: 384).coerceIn(128, 2048)
        )
    }

    suspend fun setTheme(value: String) = context.dataStore.edit { it[Keys.theme] = value }
    suspend fun setDefaultFormat(value: String) = context.dataStore.edit { it[Keys.format] = value }
    suspend fun setJpegQuality(value: Int) = context.dataStore.edit { it[Keys.quality] = value.coerceIn(60, 100) }
    suspend fun setMemoryBudget(value: Int) = context.dataStore.edit { it[Keys.memory] = value.coerceIn(128, 2048) }
}
