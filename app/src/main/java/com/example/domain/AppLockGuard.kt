package com.example.domain

/**
 * Queued account-switch request from an exported shortcut intent.
 * Held until preferences finish loading AND (if app lock is enabled) authentication succeeds.
 */
data class PendingShortcut(
    val packageName: String,
    val slotId: String
)

/**
 * Pure Kotlin state guard enforcing app lock semantics:
 * 1. Never trusts shortcut intents before preferences load or while locked.
 * 2. Re-locks when the app moves to the background.
 * 3. Never unlocks silently when biometric/credential auth is unavailable.
 */
class AppLockGuard {

    var preferencesLoaded: Boolean = false
        private set
    var lockEnabled: Boolean = false
        private set
    var isUnlocked: Boolean = false
        private set
    var authUnavailableReason: String? = null
        private set
    var pendingShortcut: PendingShortcut? = null
        private set

    val isLocked: Boolean
        get() = preferencesLoaded && lockEnabled && !isUnlocked

    fun onPreferencesLoaded(biometricLockEnabled: Boolean): PendingShortcut? {
        if (!preferencesLoaded) {
            preferencesLoaded = true
            lockEnabled = biometricLockEnabled
            isUnlocked = !biometricLockEnabled
            authUnavailableReason = null
            return if (isUnlocked) consumePendingShortcut() else null
        }
        lockEnabled = biometricLockEnabled
        if (!biometricLockEnabled) {
            isUnlocked = true
            authUnavailableReason = null
            return consumePendingShortcut()
        }
        return null
    }

    /**
     * Handles an incoming shortcut intent. Returns the shortcut to execute immediately
     * ONLY when preferences have loaded and the app is not locked; otherwise queues it.
     */
    fun onShortcutIntent(packageName: String, slotId: String): PendingShortcut? {
        if (!Validators.isValidPackageName(packageName) || !Validators.isValidSlotId(slotId)) {
            return null
        }
        val req = PendingShortcut(packageName, slotId)
        if (!preferencesLoaded || isLocked) {
            pendingShortcut = req
            return null
        }
        return req
    }

    fun onUnlocked(): PendingShortcut? {
        isUnlocked = true
        authUnavailableReason = null
        return consumePendingShortcut()
    }

    fun onAuthUnavailable(reason: String) {
        if (lockEnabled) {
            isUnlocked = false
            authUnavailableReason = reason
        }
    }

    fun clearAuthUnavailable() {
        authUnavailableReason = null
    }

    fun onBackgrounded() {
        if (preferencesLoaded && lockEnabled) {
            isUnlocked = false
            authUnavailableReason = null
        }
    }

    fun clearPendingShortcut() {
        pendingShortcut = null
    }

    private fun consumePendingShortcut(): PendingShortcut? {
        val next = pendingShortcut
        pendingShortcut = null
        return next
    }
}
