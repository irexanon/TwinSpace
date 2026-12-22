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

enum class SpaceType(val label: String) {
    PRIMARY("Primary"),
    CLONE_PROFILE("Clone Space"),
    PRIVATE_SPACE("Private Vault"),
    WORK_PROFILE("Work Sandbox"),
    SECONDARY_USER("Secondary User")
}

enum class SpaceCreationMode(
    val title: String,
    val subtitle: String,
    val aospUserType: String
) {
    CLONE_SPACE(
        title = "Clone Space",
        subtitle = "Native dual-app profile with shared gallery & side-by-side launch",
        aospUserType = "android.os.usertype.profile.CLONE"
    ),
    PRIVATE_VAULT(
        title = "Private Vault",
        subtitle = "Android 15+ Private Space — 100% separate from Work Profile tab",
        aospUserType = "android.os.usertype.profile.PRIVATE"
    ),
    WORK_SANDBOX(
        title = "Work Sandbox",
        subtitle = "Isolated Work profile with independent storage & accounts",
        aospUserType = "android.os.usertype.profile.MANAGED"
    )
}

/** Real AOSP UserTypeDetails quotas parsed from `dumpsys user` + companion Magisk/KSU module status. */
data class ProfileSlotQuota(
    val cloneUsed: Int = 0,
    val cloneMax: Int = 1,
    val privateUsed: Int = 0,
    val privateMax: Int = if (Build.VERSION.SDK_INT >= 35) 1 else 0,
    val managedUsed: Int = 0,
    val managedMax: Int = 1,
    val moduleInstalled: Boolean = false
) {
    val cloneAvailable: Boolean get() = cloneMax < 0 || cloneUsed < cloneMax
    val privateAvailable: Boolean get() = privateMax < 0 || privateUsed < privateMax
    val managedAvailable: Boolean get() = managedMax < 0 || managedUsed < managedMax

    fun isAvailable(mode: SpaceCreationMode): Boolean = when (mode) {
        SpaceCreationMode.CLONE_SPACE -> cloneAvailable
        SpaceCreationMode.PRIVATE_VAULT -> privateAvailable
        SpaceCreationMode.WORK_SANDBOX -> managedAvailable
    }

    fun quotaLabel(mode: SpaceCreationMode): String = when (mode) {
        SpaceCreationMode.CLONE_SPACE -> formatQuota(cloneUsed, cloneMax)
        SpaceCreationMode.PRIVATE_VAULT -> formatQuota(privateUsed, privateMax)
        SpaceCreationMode.WORK_SANDBOX -> formatQuota(managedUsed, managedMax)
    }

    val totalProfileSummary: String
        get() {
            val c = if (cloneMax < 0) "$cloneUsed/∞" else "$cloneUsed/$cloneMax"
            return "Clone $c · Work $managedUsed/${if (managedMax < 0) "∞" else managedMax}"
        }

    private fun formatQuota(used: Int, max: Int): String = when {
        max == 0 -> "Unsupported"
        max < 0 -> "$used / Unlimited"
        else -> "$used / $max"
    }
}

data class TrimResult(
    val removedCount: Int,
    val removedPackages: List<String> = emptyList()
)

data class SpaceCreateResult(
    val userId: Int,
    val trimResult: TrimResult
)

data class AndroidSpace(
    val userId: Int,
    val systemName: String,
    val nickname: String? = null,
    val flagsHex: String = "0",
    val type: SpaceType = SpaceType.CLONE_PROFILE,
    val isRunning: Boolean = false,
    val isVaultLocked: Boolean = false,
    val appCount: Int = 0,
    val frozenCount: Int = 0
) {
    val displayName: String
        get() = nickname?.takeIf { it.isNotBlank() }
            ?: if (userId == 0) "Primary" else systemName.ifBlank { "Space $userId" }
}

data class SpaceApp(
    val packageName: String,
    val label: String,
    val versionName: String,
    val userId: Int,
    val appId: Int,
    val isSystem: Boolean,
    val isFrozen: Boolean = false,
    val isRunning: Boolean = false,
    val isNetBlocked: Boolean = false,
    val isNotifMuted: Boolean = false,
    val isBgRestricted: Boolean = false,
    val isClipboardBlocked: Boolean = false,
    val isAutoFreezeMarked: Boolean = false,
    val splitCount: Int = 0
) {
    val uid: Int get() = if (appId > 0) userId * 100000 + appId else -1
}

data class HostAppInfo(
    val packageName: String,
    val label: String,
    val versionName: String,
    val sourceDir: String,
    val isSystem: Boolean,
    val splitCount: Int,
    val clonedInSpaceIds: Set<Int> = emptySet()
)

data class AppIsolationState(
    val isNetBlocked: Boolean = false,
    val isNotifMuted: Boolean = false,
    val isBgRestricted: Boolean = false,
    val isClipboardBlocked: Boolean = false
)

data class DataSnapshot(
    val fileName: String,
    val packageName: String,
    val sourceUserId: Int,
    val sizeBytes: Long,
    val timestampMs: Long,
    val absolutePath: String
)
