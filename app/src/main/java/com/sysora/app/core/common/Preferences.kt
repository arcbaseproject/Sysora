package com.sysora.app.core.common

import android.content.Context
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

enum class ThemeMode { SYSTEM, LIGHT, DARK }

data class AppSettings(
    val theme: ThemeMode = ThemeMode.SYSTEM,
    val dynamicColor: Boolean = true,
    val amoled: Boolean = false,
    val reduceMotion: Boolean = false,
    val refreshMs: Long = 2000,
    val fahrenheit: Boolean = false,
    val advancedMode: Boolean = false,
    val rootEnabled: Boolean = false,
)

private val Context.dataStore by preferencesDataStore("settings")

class SettingsRepository(private val context: Context) {
    private object K {
        val theme = stringPreferencesKey("theme")
        val dynamic = booleanPreferencesKey("dynamic_color")
        val amoled = booleanPreferencesKey("amoled")
        val reduceMotion = booleanPreferencesKey("reduce_motion")
        val refresh = longPreferencesKey("refresh_ms")
        val fahrenheit = booleanPreferencesKey("fahrenheit")
        val advanced = booleanPreferencesKey("advanced")
        val root = booleanPreferencesKey("root_enabled")
    }

    val settings: Flow<AppSettings> = context.dataStore.data.map { p ->
        AppSettings(
            theme = p[K.theme]?.let { runCatching { ThemeMode.valueOf(it) }.getOrNull() } ?: ThemeMode.SYSTEM,
            dynamicColor = p[K.dynamic] ?: true,
            amoled = p[K.amoled] ?: false,
            reduceMotion = p[K.reduceMotion] ?: false,
            refreshMs = (p[K.refresh] ?: 2000L).coerceIn(500L, 10_000L),
            fahrenheit = p[K.fahrenheit] ?: false,
            advancedMode = p[K.advanced] ?: false,
            rootEnabled = p[K.root] ?: false,
        )
    }

    private suspend fun <T> set(key: Preferences.Key<T>, value: T) { context.dataStore.edit { it[key] = value } }

    suspend fun setTheme(v: ThemeMode) = set(K.theme, v.name)
    suspend fun setDynamicColor(v: Boolean) = set(K.dynamic, v)
    suspend fun setAmoled(v: Boolean) = set(K.amoled, v)
    suspend fun setReduceMotion(v: Boolean) = set(K.reduceMotion, v)
    suspend fun setRefreshMs(v: Long) = set(K.refresh, v)
    suspend fun setFahrenheit(v: Boolean) = set(K.fahrenheit, v)
    suspend fun setAdvanced(v: Boolean) = set(K.advanced, v)
    suspend fun setRootEnabled(v: Boolean) = set(K.root, v)
}
