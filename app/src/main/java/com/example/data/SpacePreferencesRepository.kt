package com.example.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.rootSpaceDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "rootspace_prefs"
)

data class SpacePreferences(
    val themePresetId: String = "twinn",
    val themeMode: String = "DARK",
    val bgAnimation: String = "SPACE",
    val headerStyle: String = "GRADIENT",
    val glassCards: Boolean = true,
    val cardOutlines: Boolean = true,
    val pureBlack: Boolean = false,
    val autoTrimBloat: Boolean = true,
    val hideEssentialIcons: Boolean = true,
    val showSystemApps: Boolean = false,
    val autoFreezeKeys: Set<String> = emptySet(),
    val spaceNicknames: Map<Int, String> = emptyMap()
)

class SpacePreferencesRepository(private val context: Context) {

    companion object {
        private val KEY_THEME_PRESET = stringPreferencesKey("theme_preset_id")
        private val KEY_THEME_MODE = stringPreferencesKey("theme_mode")
        private val KEY_BG_ANIMATION = stringPreferencesKey("bg_animation")
        private val KEY_HEADER_STYLE = stringPreferencesKey("header_style")
        private val KEY_GLASS_CARDS = booleanPreferencesKey("glass_cards")
        private val KEY_CARD_OUTLINES = booleanPreferencesKey("card_outlines")
        private val KEY_PURE_BLACK = booleanPreferencesKey("pure_black")
        private val KEY_AUTO_TRIM_BLOAT = booleanPreferencesKey("auto_trim_bloat")
        private val KEY_HIDE_ESSENTIAL_ICONS = booleanPreferencesKey("hide_essential_icons")
        private val KEY_SHOW_SYSTEM = booleanPreferencesKey("show_system_apps")
        private val KEY_AUTO_FREEZE = stringSetPreferencesKey("auto_freeze_keys")
        private val KEY_NICKNAMES_RAW = stringPreferencesKey("space_nicknames_raw")
    }

    val preferencesFlow: Flow<SpacePreferences> = context.rootSpaceDataStore.data.map { prefs ->
        SpacePreferences(
            themePresetId = prefs[KEY_THEME_PRESET] ?: "twinn",
            themeMode = prefs[KEY_THEME_MODE] ?: "DARK",
            bgAnimation = prefs[KEY_BG_ANIMATION] ?: "SPACE",
            headerStyle = prefs[KEY_HEADER_STYLE] ?: "GRADIENT",
            glassCards = prefs[KEY_GLASS_CARDS] ?: true,
            cardOutlines = prefs[KEY_CARD_OUTLINES] ?: true,
            pureBlack = prefs[KEY_PURE_BLACK] ?: false,
            autoTrimBloat = prefs[KEY_AUTO_TRIM_BLOAT] ?: true,
            hideEssentialIcons = prefs[KEY_HIDE_ESSENTIAL_ICONS] ?: true,
            showSystemApps = prefs[KEY_SHOW_SYSTEM] ?: false,
            autoFreezeKeys = prefs[KEY_AUTO_FREEZE] ?: emptySet(),
            spaceNicknames = decodeNicknames(prefs[KEY_NICKNAMES_RAW].orEmpty())
        )
    }

    suspend fun setThemePreset(presetId: String) {
        context.rootSpaceDataStore.edit { it[KEY_THEME_PRESET] = presetId }
    }

    suspend fun setThemeMode(mode: String) {
        context.rootSpaceDataStore.edit { it[KEY_THEME_MODE] = mode }
    }

    suspend fun setBgAnimation(style: String) {
        context.rootSpaceDataStore.edit { it[KEY_BG_ANIMATION] = style }
    }

    suspend fun setHeaderStyle(style: String) {
        context.rootSpaceDataStore.edit { it[KEY_HEADER_STYLE] = style }
    }

    suspend fun setGlassCards(enabled: Boolean) {
        context.rootSpaceDataStore.edit { it[KEY_GLASS_CARDS] = enabled }
    }

    suspend fun setCardOutlines(enabled: Boolean) {
        context.rootSpaceDataStore.edit { it[KEY_CARD_OUTLINES] = enabled }
    }

    suspend fun setPureBlack(enabled: Boolean) {
        context.rootSpaceDataStore.edit { it[KEY_PURE_BLACK] = enabled }
    }

    suspend fun setAutoTrimBloat(enabled: Boolean) {
        context.rootSpaceDataStore.edit { it[KEY_AUTO_TRIM_BLOAT] = enabled }
    }

    suspend fun setHideEssentialIcons(enabled: Boolean) {
        context.rootSpaceDataStore.edit { it[KEY_HIDE_ESSENTIAL_ICONS] = enabled }
    }

    suspend fun setShowSystemApps(enabled: Boolean) {
        context.rootSpaceDataStore.edit { it[KEY_SHOW_SYSTEM] = enabled }
    }

    suspend fun toggleAutoFreeze(userId: Int, packageName: String, marked: Boolean) {
        val key = "$userId:$packageName"
        context.rootSpaceDataStore.edit { prefs ->
            val current = (prefs[KEY_AUTO_FREEZE] ?: emptySet()).toMutableSet()
            if (marked) current.add(key) else current.remove(key)
            prefs[KEY_AUTO_FREEZE] = current
        }
    }

    suspend fun setSpaceNickname(userId: Int, nickname: String) {
        context.rootSpaceDataStore.edit { prefs ->
            val map = decodeNicknames(prefs[KEY_NICKNAMES_RAW].orEmpty()).toMutableMap()
            val cleaned = nickname.trim().replace("|", "").replace("=", "")
            if (cleaned.isEmpty()) map.remove(userId) else map[userId] = cleaned
            prefs[KEY_NICKNAMES_RAW] = encodeNicknames(map)
        }
    }

    private fun decodeNicknames(raw: String): Map<Int, String> {
        if (raw.isBlank()) return emptyMap()
        return raw.split("|").mapNotNull { entry ->
            val idx = entry.indexOf('=')
            if (idx <= 0) null
            else {
                val id = entry.substring(0, idx).toIntOrNull()
                val value = entry.substring(idx + 1)
                if (id != null && value.isNotBlank()) id to value else null
            }
        }.toMap()
    }

    private fun encodeNicknames(map: Map<Int, String>): String =
        map.entries.joinToString("|") { "${it.key}=${it.value}" }
}
