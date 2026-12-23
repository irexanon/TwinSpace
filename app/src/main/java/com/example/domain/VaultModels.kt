package com.example.domain

/**
 * Pure-Kotlin domain models for TwinSpace's safe multi-account engine.
 */
enum class AccountColor(val key: String, val label: String, val argb: Long) {
    BLUE("blue", "Blue", 0xFF007AFF),
    GREEN("green", "Green", 0xFF34C759),
    ORANGE("orange", "Orange", 0xFFFF9500),
    PURPLE("purple", "Purple", 0xFFAF52DE),
    RED("red", "Red", 0xFFFF3B30),
    TEAL("teal", "Teal", 0xFF30B0C7),
    INDIGO("indigo", "Indigo", 0xFF5856D6),
    PINK("pink", "Pink", 0xFFFF2D55);

    companion object {
        fun fromKey(key: String): AccountColor =
            entries.firstOrNull { it.key == key } ?: BLUE
    }
}

data class FileInode(
    val dev: Long,
    val ino: Long
)

data class AccountSlot(
    val id: String,
    val name: String,
    val colorKey: String = AccountColor.BLUE.key,
    val isActive: Boolean = false,
    val includeExternal: Boolean = false,
    val lastKnownUid: Int = -1,
    val lastCeContext: String = "",
    val lastDeContext: String = "",
    val lastExtContext: String = "",
    val ceInode: FileInode? = null,
    val deInode: FileInode? = null,
    val extInode: FileInode? = null,
    val cachedSizeBytes: Long = -1L,
    val createdAtMs: Long = 0L,
    val lastUsedAtMs: Long = 0L
)

enum class SwitchEngineMode {
    BIND_MOUNT,
    RENAME
}

data class AppMetadata(
    val version: Int = 2,
    val packageName: String,
    val activeSlotId: String,
    val includeExternalByDefault: Boolean,
    val slots: List<AccountSlot>,
    val switchMode: SwitchEngineMode = SwitchEngineMode.RENAME
)

data class ManagedAppRecord(
    val packageName: String,
    val label: String,
    val versionName: String,
    val uid: Int,
    val activeSlotId: String,
    val slots: List<AccountSlot>,
    val includeExternalByDefault: Boolean,
    val isFrozen: Boolean = false,
    val isRunning: Boolean = false,
    val isNetBlocked: Boolean = false,
    val switchMode: SwitchEngineMode = SwitchEngineMode.RENAME
) {
    val activeSlot: AccountSlot? get() = slots.firstOrNull { it.id == activeSlotId }
}

enum class SwitchStage(val label: String) {
    IDLE("Ready"),
    PREFLIGHT("Checking folders and device state"),
    LOCKED("Stopping app safely"),
    JOURNALED("Saving recovery record"),
    PARKED("Parking current account"),
    ACTIVATED("Activating selected account"),
    LABELED("Updating ownership and permissions"),
    VERIFIED("Verifying account integrity"),
    COMMITTED("Switch verified"),
    ROLLING_BACK("Restoring previous state"),
    FAILED("Switch stopped safely")
}

enum class JournalOperation {
    SWITCH,
    RESET,
    DELETE_SLOT,
    REMOVE_APP,
    DUPLICATE,
    MIGRATE,
    RESTORE
}

data class JournalEntry(
    val opId: String,
    val operation: JournalOperation,
    val packageName: String,
    val fromSlotId: String = "",
    val toSlotId: String = "",
    val phase: String,
    val wasEnabledBefore: Boolean = true,
    val swapExt: Boolean = false,
    val exchangeSupported: Boolean = false,
    val capturedUid: Int = -1,
    val capturedCeCtx: String = "",
    val capturedDeCtx: String = "",
    val capturedExtCtx: String = "",
    val trashId: String = "",
    val liveCeInodeBefore: FileInode? = null,
    val liveDeInodeBefore: FileInode? = null,
    val liveExtInodeBefore: FileInode? = null,
    val targetCeInodeBefore: FileInode? = null,
    val targetDeInodeBefore: FileInode? = null,
    val targetExtInodeBefore: FileInode? = null,
    val ceParked: Boolean = false,
    val deParked: Boolean = false,
    val extParked: Boolean = false,
    val ceActivated: Boolean = false,
    val deActivated: Boolean = false,
    val extActivated: Boolean = false,
    val quarantinedCeTrashId: String = "",
    val quarantinedDeTrashId: String = "",
    val quarantinedExtTrashId: String = "",
    val switchMode: SwitchEngineMode = SwitchEngineMode.RENAME,
    val startedAtMs: Long = 0L,
    val lastError: String = ""
)

enum class TrashOrigin(val label: String) {
    DELETED_ACCOUNT("Deleted account"),
    RESET_DATA("Reset account data"),
    REMOVED_APP("Removed app"),
    QUARANTINED_EMPTY("Empty recreated folder")
}

data class TrashItem(
    val trashId: String,
    val origin: TrashOrigin,
    val packageName: String,
    val slotId: String,
    val displayName: String,
    val hasCe: Boolean,
    val hasDe: Boolean,
    val hasExt: Boolean,
    val sizeBytes: Long,
    val createdAtMs: Long,
    val expiresAtMs: Long,
    val isBindVault: Boolean = false
) {
    val isExpired: Boolean get() = System.currentTimeMillis() >= expiresAtMs
}

data class ProbeGateState(
    val cePassed: Boolean = false,
    val dePassed: Boolean = false,
    val extPassed: Boolean = false,
    val exchangeSupportedCe: Boolean = false,
    val exchangeSupportedDe: Boolean = false,
    val exchangeSupportedExt: Boolean = false,
    val rebootVerified: Boolean = false,
    val ceRebootOk: Boolean = false,
    val deRebootOk: Boolean = false,
    val extRebootOk: Boolean = false,
    val bindMountPassed: Boolean = false,
    val bindMountExtPassed: Boolean = false,
    val bindRebootOk: Boolean = false,
    val checkedAtMs: Long = 0L,
    val failureSummary: String = ""
) {
    val canMutateRename: Boolean
        get() = cePassed && dePassed && rebootVerified && ceRebootOk && deRebootOk

    val canUseBindMount: Boolean
        get() = bindMountPassed && rebootVerified && bindRebootOk

    val canMutateAccounts: Boolean
        get() = canUseBindMount || canMutateRename

    val canIsolateExternalRename: Boolean
        get() = canMutateRename && extPassed && extRebootOk

    val canIsolateExternalBindMount: Boolean
        get() = canUseBindMount && bindMountExtPassed && extRebootOk

    val canIsolateExternal: Boolean
        get() = canIsolateExternalBindMount || canIsolateExternalRename

    fun canMutateFor(mode: SwitchEngineMode): Boolean = when (mode) {
        SwitchEngineMode.BIND_MOUNT -> canUseBindMount
        SwitchEngineMode.RENAME -> canMutateRename
    }

    fun canIsolateExternalFor(mode: SwitchEngineMode): Boolean = when (mode) {
        SwitchEngineMode.BIND_MOUNT -> canIsolateExternalBindMount
        SwitchEngineMode.RENAME -> canIsolateExternalRename
    }

    fun blockReasonFor(mode: SwitchEngineMode): String? = when (mode) {
        SwitchEngineMode.BIND_MOUNT -> when {
            canUseBindMount -> null
            !bindMountPassed ->
                "Safe Bind-Mount namespace check has not passed yet. Run the compatibility check before switching."
            !rebootVerified || !bindRebootOk ->
                "Reboot persistence check for Safe Bind-Mount storage is required before switching."
            else -> failureSummary.ifBlank { "Compatibility check required." }
        }
        SwitchEngineMode.RENAME -> when {
            canMutateRename -> null
            !cePassed && !dePassed ->
                "Compatibility check has not passed yet. Run the check and reboot test before making changes."
            !cePassed ->
                "Main app data location failed the rename check. Account switching stays blocked."
            !dePassed ->
                "Device-protected app data location failed the rename check. Account switching stays blocked."
            !rebootVerified || !ceRebootOk || !deRebootOk ->
                "Reboot persistence check is required before changing accounts."
            else -> failureSummary.ifBlank { "Compatibility check required." }
        }
    }

    fun blockReason(): String? = when {
        canMutateAccounts -> null
        !cePassed && !dePassed && !bindMountPassed ->
            "Compatibility check has not passed yet. Run the check and reboot test before making changes."
        bindMountPassed && (!rebootVerified || !bindRebootOk) ->
            "Reboot persistence check is required before changing accounts."
        !cePassed ->
            "Main app data location failed the rename check. Account switching stays blocked."
        !dePassed ->
            "Device-protected app data location failed the rename check. Account switching stays blocked."
        !rebootVerified || !ceRebootOk || !deRebootOk ->
            "Reboot persistence check is required before changing accounts."
        else -> failureSummary.ifBlank { "Compatibility check required." }
    }
}

sealed class EngineResult<out T> {
    data class Ok<T>(val value: T, val durationMs: Long = 0L, val warning: String? = null) : EngineResult<T>()
    data class Err(
        val title: String,
        val detail: String,
        val nextStep: String,
        val errno: Int = 0,
        val diagnosticReport: String? = null
    ) : EngineResult<Nothing>()
}

data class VaultProgress(
    val label: String,
    val processedFiles: Int = 0,
    val totalFiles: Int = 0,
    val processedBytes: Long = 0L,
    val totalBytes: Long = 0L
) {
    val fraction: Float?
        get() = when {
            totalBytes > 0L -> (processedBytes.toFloat() / totalBytes.toFloat()).coerceIn(0f, 1f)
            totalFiles > 0 -> (processedFiles.toFloat() / totalFiles.toFloat()).coerceIn(0f, 1f)
            else -> null
        }
}

data class MigrationItemState(
    val packageName: String,
    val slotId: String,
    val slotName: String,
    val isCompleted: Boolean,
    val verifiedFileCount: Int = 0,
    val verifiedBytes: Long = 0L,
    val verifiedHash: String = ""
)

data class MigrationState(
    val inProgress: Boolean = false,
    val completed: Boolean = false,
    val legacyVaultPresent: Boolean = false,
    val legacyRemovedByUser: Boolean = false,
    val items: List<MigrationItemState> = emptyList(),
    val lastError: String = ""
)

data class BackupManifest(
    val formatVersion: Int = 1,
    val kdfId: String = KDF_PBKDF2_SHA256,
    val kdfIterations: Int = DEFAULT_KDF_ITERATIONS,
    val packageName: String,
    val slotName: String,
    val includeCe: Boolean,
    val includeDe: Boolean,
    val includeExt: Boolean,
    val fileCount: Int,
    val totalBytes: Long,
    val treeSha256: String,
    val createdAtMs: Long
) {
    companion object {
        const val KDF_PBKDF2_SHA256 = "PBKDF2-HMAC-SHA256"
        const val DEFAULT_KDF_ITERATIONS = 600_000
    }
}

data class InstalledAppSummary(
    val packageName: String,
    val label: String,
    val versionName: String,
    val isSystem: Boolean,
    val managedAccountCount: Int
)

class SimulatedCrashException(val stage: String) : RuntimeException("Simulated crash at $stage")
