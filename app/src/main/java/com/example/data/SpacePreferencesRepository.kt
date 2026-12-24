package com.example.data

import android.content.Context
import android.hardware.display.DisplayManager
import android.os.Build
import android.view.Display
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.twinSpaceDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "twinspace_prefs"
)

enum class AppThemeMode(val key: String, val label: String) {
    SYSTEM("SYSTEM", "System"),
    LIGHT("LIGHT", "Light"),
    DARK("DARK", "Dark");

    companion object {
        fun fromKey(key: String): AppThemeMode =
            entries.firstOrNull { it.key == key } ?: SYSTEM
    }
}

enum class BackdropStyle(val key: String, val label: String) {
    NONE("NONE", "Off"),
    AURORA("AURORA", "Aurora"),
    SPACE("SPACE", "Space"),
    PARTICLES("PARTICLES", "Particles"),
    ORBS("ORBS", "Orbs"),
    WAVES("WAVES", "Waves");

    companion object {
        fun fromKey(key: String): BackdropStyle =
            entries.firstOrNull { it.key == key } ?: SPACE
    }
}

data class SpacePreferences(
    val themeMode: String = AppThemeMode.SYSTEM.key,
    val themePresetId: String = "midnight",
    val backdropStyle: String = BackdropStyle.SPACE.key,
    val dynamicColor: Boolean = false,
    val pureBlack: Boolean = false,
    val glassCards: Boolean = false,
    val cardOutlines: Boolean = false,
    val floatingHeader: Boolean = false,
    val biometricLockEnabled: Boolean = false,
    val hideInRecents: Boolean = false,
    val autoLaunchOnSwitch: Boolean = true,
    val isolateExternalByDefault: Boolean = false,
    val showSystemApps: Boolean = false,
    val onboardingCompleted: Boolean = false,
    val lastSwitchDurationMs: Long = 0L,
    val revertedToMainPackages: Set<String> = emptySet()
)

class SpacePreferencesRepository(private val context: Context) {

    companion object {
        const val DEFAULT_THEME_PRESET_ID = "midnight"

        private val KEY_THEME_MODE = stringPreferencesKey("theme_mode")
        private val KEY_THEME_PRESET = stringPreferencesKey("theme_preset_id")
        private val KEY_BACKDROP_STYLE = stringPreferencesKey("backdrop_style")
        private val KEY_DYNAMIC_COLOR = booleanPreferencesKey("dynamic_color")
        private val KEY_PURE_BLACK = booleanPreferencesKey("pure_black")
        private val KEY_AMOLED_CHECKED = booleanPreferencesKey("amoled_auto_checked")
        private val KEY_GLASS_CARDS = booleanPreferencesKey("glass_cards")
        private val KEY_CARD_OUTLINES = booleanPreferencesKey("card_outlines")
        private val KEY_FLOATING_HEADER = booleanPreferencesKey("floating_header")
        private val KEY_BIOMETRIC_LOCK = booleanPreferencesKey("biometric_lock_enabled")
        private val KEY_HIDE_IN_RECENTS = booleanPreferencesKey("hide_in_recents")
        private val KEY_AUTO_LAUNCH = booleanPreferencesKey("auto_launch_on_switch")
        private val KEY_ISOLATE_EXT = booleanPreferencesKey("isolate_external_default")
        private val KEY_SHOW_SYSTEM = booleanPreferencesKey("show_system_apps")
        private val KEY_ONBOARDING_DONE = booleanPreferencesKey("onboarding_completed")
        private val KEY_LAST_SWITCH_MS = longPreferencesKey("last_switch_duration_ms")
        private val KEY_REVERTED_TO_MAIN_PKGS = stringSetPreferencesKey("reverted_to_main_packages")

        /**
         * Best-effort AMOLED/OLED display heuristic.
         *
         * Android does not expose an official public `isAmoled()` API, so we combine
         * HDR + wide-color-gamut capability checks (using [DisplayManager] per Android
         * guidelines) to identify likely OLED panels on first launch. Users can always
         * override Pure Black manually in Appearance settings.
         */
        fun isLikelyAmoledDisplay(context: Context): Boolean {
            return runCatching {
                val dm = context.getSystemService(DisplayManager::class.java) ?: return false
                val display = dm.getDisplay(Display.DEFAULT_DISPLAY) ?: return false
                val wideGamut = display.isWideColorGamut
                val hdr = display.isHdr
                val hasDolbyOrHdr10 = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                    val types = display.hdrCapabilities?.supportedHdrTypes ?: intArrayOf()
                    types.isNotEmpty()
                } else false
                wideGamut && (hdr || hasDolbyOrHdr10)
            }.getOrDefault(false)
        }
    }

    val preferencesFlow: Flow<SpacePreferences> = context.twinSpaceDataStore.data.map { prefs ->
        SpacePreferences(
            themeMode = prefs[KEY_THEME_MODE] ?: AppThemeMode.SYSTEM.key,
            themePresetId = prefs[KEY_THEME_PRESET] ?: DEFAULT_THEME_PRESET_ID,
            backdropStyle = prefs[KEY_BACKDROP_STYLE] ?: BackdropStyle.SPACE.key,
            dynamicColor = prefs[KEY_DYNAMIC_COLOR] ?: false,
            pureBlack = prefs[KEY_PURE_BLACK] ?: false,
            glassCards = prefs[KEY_GLASS_CARDS] ?: false,
            cardOutlines = prefs[KEY_CARD_OUTLINES] ?: false,
            floatingHeader = prefs[KEY_FLOATING_HEADER] ?: false,
            biometricLockEnabled = prefs[KEY_BIOMETRIC_LOCK] ?: false,
            hideInRecents = prefs[KEY_HIDE_IN_RECENTS] ?: false,
            autoLaunchOnSwitch = prefs[KEY_AUTO_LAUNCH] ?: true,
            isolateExternalByDefault = prefs[KEY_ISOLATE_EXT] ?: false,
            showSystemApps = prefs[KEY_SHOW_SYSTEM] ?: false,
            onboardingCompleted = prefs[KEY_ONBOARDING_DONE] ?: false,
            lastSwitchDurationMs = prefs[KEY_LAST_SWITCH_MS] ?: 0L,
            revertedToMainPackages = prefs[KEY_REVERTED_TO_MAIN_PKGS] ?: emptySet()
        )
    }

    /**
     * Runs once on first launch: if the user hasn't explicitly configured Pure Black yet
     * and the display appears to be OLED/AMOLED, enables Pure Black and disables card outlines.
     */
    suspend fun applyInitialAmoledDetectionIfNeeded() {
        val likelyAmoled = isLikelyAmoledDisplay(context)
        context.twinSpaceDataStore.edit { prefs ->
            if (prefs[KEY_AMOLED_CHECKED] == true) return@edit
            prefs[KEY_AMOLED_CHECKED] = true
            if (KEY_PURE_BLACK !in prefs && likelyAmoled) {
                prefs[KEY_PURE_BLACK] = true
            }
            if (KEY_CARD_OUTLINES !in prefs) {
                prefs[KEY_CARD_OUTLINES] = false
            }
        }
    }

    suspend fun setThemeMode(mode: AppThemeMode) {
        context.twinSpaceDataStore.edit { it[KEY_THEME_MODE] = mode.key }
    }

    suspend fun setThemePresetId(presetId: String) {
        context.twinSpaceDataStore.edit {
            it[KEY_THEME_PRESET] = presetId
            it[KEY_DYNAMIC_COLOR] = false
        }
    }

    suspend fun setBackdropStyle(style: BackdropStyle) {
        context.twinSpaceDataStore.edit { it[KEY_BACKDROP_STYLE] = style.key }
    }

    suspend fun setDynamicColor(enabled: Boolean) {
        context.twinSpaceDataStore.edit { it[KEY_DYNAMIC_COLOR] = enabled }
    }

    suspend fun setPureBlack(enabled: Boolean) {
        context.twinSpaceDataStore.edit { it[KEY_PURE_BLACK] = enabled }
    }

    suspend fun setGlassCards(enabled: Boolean) {
        context.twinSpaceDataStore.edit { it[KEY_GLASS_CARDS] = enabled }
    }

    suspend fun setCardOutlines(enabled: Boolean) {
        context.twinSpaceDataStore.edit { it[KEY_CARD_OUTLINES] = enabled }
    }

    suspend fun setFloatingHeader(enabled: Boolean) {
        context.twinSpaceDataStore.edit { it[KEY_FLOATING_HEADER] = enabled }
    }

    suspend fun setBiometricLockEnabled(enabled: Boolean) {
        context.twinSpaceDataStore.edit { it[KEY_BIOMETRIC_LOCK] = enabled }
    }

    suspend fun setHideInRecents(enabled: Boolean) {
        context.twinSpaceDataStore.edit { it[KEY_HIDE_IN_RECENTS] = enabled }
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

    suspend fun setOnboardingCompleted(completed: Boolean) {
        context.twinSpaceDataStore.edit { it[KEY_ONBOARDING_DONE] = completed }
    }

    suspend fun setLastSwitchDurationMs(durationMs: Long) {
        context.twinSpaceDataStore.edit { it[KEY_LAST_SWITCH_MS] = durationMs }
    }

    suspend fun addRevertedToMainPackages(packages: Collection<String>) {
        if (packages.isEmpty()) return
        context.twinSpaceDataStore.edit { prefs ->
            val current = prefs[KEY_REVERTED_TO_MAIN_PKGS] ?: emptySet()
            prefs[KEY_REVERTED_TO_MAIN_PKGS] = current + packages
        }
    }

    suspend fun clearRevertedToMainPackage(packageName: String) {
        context.twinSpaceDataStore.edit { prefs ->
            val current = prefs[KEY_REVERTED_TO_MAIN_PKGS] ?: emptySet()
            if (packageName in current) {
                prefs[KEY_REVERTED_TO_MAIN_PKGS] = current - packageName
            }
        }
    }

    suspend fun clearAllRevertedToMainPackages() {
        context.twinSpaceDataStore.edit { prefs ->
            prefs.remove(KEY_REVERTED_TO_MAIN_PKGS)
        }
    }
}
