package com.example.domain

import android.content.Intent
import com.example.data.BackdropStyle
import com.example.data.SpacePreferences
import com.example.ui.components.IntroRule
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AppLockGuardTest {

    @Test
    fun coldStartShortcut_beforePrefsLoad_waitsForUnlockWhenLockEnabled() {
        val guard = AppLockGuard()

        // Shortcut arrives on cold start before DataStore emits preferences.
        val early = guard.onShortcutIntent("com.example.chat", "work")
        assertNull(early)
        assertNotNull(guard.pendingShortcut)

        // Preferences load with app lock ENABLED -> must stay locked, shortcut must NOT run yet.
        val afterPrefs = guard.onPreferencesLoaded(biometricLockEnabled = true)
        assertNull(afterPrefs)
        assertTrue(guard.isLocked)
        assertNotNull(guard.pendingShortcut)

        // User completes biometric unlock -> queued shortcut runs exactly once.
        val afterUnlock = guard.onUnlocked()
        assertEquals(PendingShortcut("com.example.chat", "work"), afterUnlock)
        assertFalse(guard.isLocked)
        assertNull(guard.pendingShortcut)
        assertNull(guard.onUnlocked())
    }

    @Test
    fun coldStartShortcut_beforePrefsLoad_runsWhenLockDisabled() {
        val guard = AppLockGuard()
        assertNull(guard.onShortcutIntent("com.example.chat", "alt"))

        val allowed = guard.onPreferencesLoaded(biometricLockEnabled = false)
        assertEquals(PendingShortcut("com.example.chat", "alt"), allowed)
        assertFalse(guard.isLocked)
        assertNull(guard.pendingShortcut)
    }

    @Test
    fun shortcutWhileLocked_isBlockedUntilAuthenticated() {
        val guard = AppLockGuard()
        guard.onPreferencesLoaded(biometricLockEnabled = true)
        assertTrue(guard.isLocked)

        assertNull(guard.onShortcutIntent("com.example.chat", "slot2"))
        assertTrue(guard.isLocked)

        assertEquals(PendingShortcut("com.example.chat", "slot2"), guard.onUnlocked())
    }

    @Test
    fun background_relocksOnlyWhenLockEnabled() {
        val guard = AppLockGuard()
        guard.onPreferencesLoaded(biometricLockEnabled = true)
        guard.onUnlocked()
        assertFalse(guard.isLocked)

        guard.onBackgrounded()
        assertTrue(guard.isLocked)

        // Disabling lock prevents background re-lock.
        guard.onPreferencesLoaded(biometricLockEnabled = false)
        assertFalse(guard.isLocked)
        guard.onBackgrounded()
        assertFalse(guard.isLocked)
    }

    @Test
    fun authUnavailable_neverSilentlyUnlocks() {
        val guard = AppLockGuard()
        guard.onPreferencesLoaded(biometricLockEnabled = true)
        assertTrue(guard.isLocked)

        guard.onAuthUnavailable("No screen lock configured")
        assertTrue(guard.isLocked)
        assertEquals("No screen lock configured", guard.authUnavailableReason)

        // Shortcut must still be blocked while auth is unavailable.
        assertNull(guard.onShortcutIntent("com.example.chat", "work"))
        assertTrue(guard.isLocked)

        // Only explicit unlock clears the unavailable state.
        val req = guard.onUnlocked()
        assertFalse(guard.isLocked)
        assertNull(guard.authUnavailableReason)
        assertEquals(PendingShortcut("com.example.chat", "work"), req)
    }

    @Test
    fun invalidShortcutExtras_areRejectedImmediately() {
        val guard = AppLockGuard()
        guard.onPreferencesLoaded(biometricLockEnabled = false)
        assertNull(guard.onShortcutIntent("../evil", "main"))
        assertNull(guard.onShortcutIntent("com.example.ok", "../bad"))
        assertNull(guard.pendingShortcut)
    }

    @Test
    fun defaultPreferences_matchHollowSpaceDefaults() {
        val prefs = SpacePreferences()
        assertEquals("midnight", prefs.themePresetId)
        assertEquals(BackdropStyle.SPACE.key, prefs.backdropStyle)
        assertFalse(prefs.cardOutlines)
        assertFalse(prefs.hideInRecents)
    }

    @Test
    fun introRule_playsOnlyOnFreshLauncherStartWithAnimationsEnabled() {
        assertTrue(IntroRule.isLauncherStart(Intent.ACTION_MAIN, hasLauncherCategory = true, flags = 0))
        assertFalse(
            IntroRule.isLauncherStart(
                Intent.ACTION_MAIN,
                hasLauncherCategory = true,
                flags = Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY
            )
        )
        assertFalse(IntroRule.isLauncherStart("com.example.SHORTCUT", hasLauncherCategory = false, flags = 0))

        assertTrue(IntroRule.shouldPlay(recreated = false, animatorScale = 1f, launcherStart = true))
        assertFalse(IntroRule.shouldPlay(recreated = true, animatorScale = 1f, launcherStart = true))
        assertFalse(IntroRule.shouldPlay(recreated = false, animatorScale = 0f, launcherStart = true))
        assertFalse(IntroRule.shouldPlay(recreated = false, animatorScale = 1f, launcherStart = false))

        assertEquals(575, IntroRule.durationMs(baseDurationMs = 1150, animatorScale = 0.5f))
        assertEquals(1150, IntroRule.durationMs(baseDurationMs = 1150, animatorScale = 2.0f))
        assertEquals(0, IntroRule.durationMs(baseDurationMs = 1150, animatorScale = 0f))
    }
}
