package com.example.root

import android.os.Build

enum class RootProvider(val displayName: String) {
    MAGISK("Magisk"),
    KERNEL_SU("KernelSU"),
    APATCH("APatch"),
    SUPER_SU("SuperSU"),
    GENERIC_SU("su Binary"),
    NONE("Not Rooted")
}

data class RootEnvironment(
    val isChecking: Boolean = true,
    val isRootGranted: Boolean = false,
    val provider: RootProvider = RootProvider.NONE,
    val suVersion: String = "Unavailable",
    val selinuxMode: String = "Unknown",
    val kernelVersion: String = System.getProperty("os.version").orEmpty().ifBlank { "Linux" },
    val maxUsers: Int = 4,
    val moduleCount: Int = 0,
    val androidVersion: String = "Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})",
    val primaryAbi: String = Build.SUPPORTED_ABIS.firstOrNull() ?: "unknown"
)

data class CommandResult(
    val command: String,
    val exitCode: Int,
    val stdout: String,
    val stderr: String,
    val durationMs: Long
) {
    val isSuccess: Boolean get() = exitCode == 0
    val combinedOutput: String
        get() = listOf(stdout.trim(), stderr.trim())
            .filter { it.isNotEmpty() }
            .joinToString("\n")
}

data class CommandLogEntry(
    val id: Long,
    val timestampMs: Long,
    val command: String,
    val exitCode: Int,
    val durationMs: Long,
    val outputPreview: String
) {
    val isSuccess: Boolean get() = exitCode == 0
}

/** One isolated data container (account slot) belonging to an app on User 0. */
data class ContainerSlot(
    val id: String,
    val name: String,
    val isActive: Boolean = false,
    val includeExternal: Boolean = false,
    val sizeDisplay: String = "",
    val createdAtMs: Long = System.currentTimeMillis(),
    val lastUsedAtMs: Long = System.currentTimeMillis()
)

/** An installed User-0 app managed by TwinSpace with 1..N unlimited data containers. */
data class ManagedApp(
    val packageName: String,
    val label: String,
    val versionName: String,
    val uid: Int,
    val activeSlotId: String,
    val slots: List<ContainerSlot>,
    val includeExternalByDefault: Boolean = false,
    val isFrozen: Boolean = false,
    val isRunning: Boolean = false,
    val isNetBlocked: Boolean = false
) {
    val activeSlot: ContainerSlot?
        get() = slots.firstOrNull { it.id == activeSlotId } ?: slots.firstOrNull()
}

/** Host installed app shown in the "Add App" picker. */
data class InstalledHostApp(
    val packageName: String,
    val label: String,
    val versionName: String,
    val isSystem: Boolean,
    val existingSlotCount: Int = 0
)

/** Per-app kernel & AppOps isolation state on User 0. */
data class AppIsolationState(
    val isNetBlocked: Boolean = false,
    val isNotifMuted: Boolean = false,
    val isBgRestricted: Boolean = false,
    val isClipboardBlocked: Boolean = false
)

/** Local compressed backup of a specific container slot. */
data class SlotBackup(
    val fileName: String,
    val packageName: String,
    val slotId: String,
    val sizeBytes: Long,
    val timestampMs: Long,
    val absolutePath: String
)
