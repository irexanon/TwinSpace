package com.example.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.twinSpaceDataStore: DataStore<Preferences> by preferencesDataStore(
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
    val autoLaunchOnSwitch: Boolean = true,
    val isolateExternalByDefault: Boolean = false,
    val showSystemApps: Boolean = false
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
        private val KEY_AUTO_LAUNCH = booleanPreferencesKey("auto_launch_on_switch")
        private val KEY_ISOLATE_EXT = booleanPreferencesKey("isolate_external_default")
        private val KEY_SHOW_SYSTEM = booleanPreferencesKey("show_system_apps")
    }

    val preferencesFlow: Flow<SpacePreferences> = context.twinSpaceDataStore.data.map { prefs ->
        SpacePreferences(
            themePresetId = prefs[KEY_THEME_PRESET] ?: "twinn",
            themeMode = prefs[KEY_THEME_MODE] ?: "DARK",
            bgAnimation = prefs[KEY_BG_ANIMATION] ?: "SPACE",
            headerStyle = prefs[KEY_HEADER_STYLE] ?: "GRADIENT",
            glassCards = prefs[KEY_GLASS_CARDS] ?: true,
            cardOutlines = prefs[KEY_CARD_OUTLINES] ?: true,
            pureBlack = prefs[KEY_PURE_BLACK] ?: false,
            autoLaunchOnSwitch = prefs[KEY_AUTO_LAUNCH] ?: true,
            isolateExternalByDefault = prefs[KEY_ISOLATE_EXT] ?: false,
            showSystemApps = prefs[KEY_SHOW_SYSTEM] ?: false
        )
    }

    suspend fun setThemePreset(presetId: String) {
        context.twinSpaceDataStore.edit { it[KEY_THEME_PRESET] = presetId }
    }

    suspend fun setThemeMode(mode: String) {
        context.twinSpaceDataStore.edit { it[KEY_THEME_MODE] = mode }
    }

    suspend fun setBgAnimation(style: String) {
        context.twinSpaceDataStore.edit { it[KEY_BG_ANIMATION] = style }
    }

    suspend fun setHeaderStyle(style: String) {
        context.twinSpaceDataStore.edit { it[KEY_HEADER_STYLE] = style }
    }

    suspend fun setGlassCards(enabled: Boolean) {
        context.twinSpaceDataStore.edit { it[KEY_GLASS_CARDS] = enabled }
    }

    suspend fun setCardOutlines(enabled: Boolean) {
        context.twinSpaceDataStore.edit { it[KEY_CARD_OUTLINES] = enabled }
    }

    suspend fun setPureBlack(enabled: Boolean) {
        context.twinSpaceDataStore.edit { it[KEY_PURE_BLACK] = enabled }
    }

    suspend fun setAutoLaunchOnSwitch(enabled: Boolean) {
        context.twinSpaceDataStore.edit { it[KEY_AUTO_LAUNCH] = enabled }
    }

    suspend fun setIsolateExternalByDefault(enabled: Boolean) {
        context.twinSpaceDataStore.edit { it[KEY_ISOLATE_EXT] = enabled }
    }

    suspend fun setShowSystemApps(enabled: Boolean) {
        context.twinSpaceDataStore.edit { it[KEY_SHOW_SYSTEM] = enabled }
    }
}
