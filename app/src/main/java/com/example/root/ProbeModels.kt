package com.example.root

import androidx.compose.runtime.Immutable

@Immutable
data class StatSnapshot(
    val errno: Int,
    val errnoName: String,
    val dev: Long,
    val ino: Long,
    val modeOctal: String,
    val uid: Long,
    val gid: Long,
    val size: Long,
    val isSymlink: Boolean
) {
    val exists: Boolean get() = errno == NativeFs.ERRNO_OK
}

@Immutable
data class ParentInfo(
    val label: String,
    val path: String,
    val createdByProbe: Boolean,
    val stat: StatSnapshot,
    val fsType: String,
    val selinuxContext: String
)

enum class ProbeStatus {
    PASS,
    FAIL,
    STOPPED,
    SKIPPED
}

@Immutable
data class ProbeStepResult(
    val id: String,
    val title: String,
    val direction: String,
    val operation: String,
    val status: ProbeStatus,
    val errno: Int,
    val errnoName: String,
    val srcBeforeDev: Long? = null,
    val srcBeforeIno: Long? = null,
    val dstAfterDev: Long? = null,
    val dstAfterIno: Long? = null,
    val detail: String
)

@Immutable
data class ProbePairReport(
    val key: String,
    val title: String,
    val appParent: ParentInfo,
    val vaultParent: ParentInfo,
    val sameDevice: Boolean,
    val plainRenameOk: Boolean,
    val noReplaceOk: Boolean,
    val exchangeOk: Boolean,
    val cleanupOk: Boolean,
    val cleanupDetail: String,
    val overallStatus: ProbeStatus,
    val failureReason: String? = null,
    val steps: List<ProbeStepResult>
)

@Immutable
data class RebootSentinelEntry(
    val key: String,
    val label: String,
    val parentPath: String,
    val sentinelDirPath: String,
    val sentinelFilePath: String,
    val createdParent: Boolean,
    val dirDev: Long,
    val dirIno: Long,
    val fileDev: Long,
    val fileIno: Long,
    val nonce: String
)

@Immutable
data class RebootPersistenceState(
    val bootId: String,
    val createdAtMs: Long,
    val entries: List<RebootSentinelEntry>
)

@Immutable
data class RebootVerifyEntryResult(
    val key: String,
    val label: String,
    val sentinelDirPath: String,
    val status: ProbeStatus,
    val detail: String,
    val expectedDev: Long,
    val expectedIno: Long,
    val actualDev: Long?,
    val actualIno: Long?
)

@Immutable
data class RebootVerifyReport(
    val preparedBootId: String,
    val currentBootId: String,
    val didReboot: Boolean,
    val checkedAtMs: Long,
    val entries: List<RebootVerifyEntryResult>
) {
    val allPassed: Boolean
        get() = entries.isNotEmpty() && entries.all { it.status == ProbeStatus.PASS }
}

@Immutable
data class CompatibilityProbeReport(
    val timestampMs: Long,
    val rootProvider: String,
    val serviceUid: Int,
    val abiInfo: String,
    val androidVersion: String,
    val kernelVersion: String,
    val selinuxEnforce: String,
    val bootId: String,
    val mountSummary: String,
    val pairs: List<ProbePairReport>,
    val rebootVerify: RebootVerifyReport? = null,
    val bindMountPassed: Boolean = false,
    val bindMountExtPassed: Boolean = false
) {
    val renamePairsPassed: Boolean
        get() = pairs.filter { it.key in setOf("ce", "de") }
            .let { ceDe -> ceDe.size == 2 && ceDe.all { it.overallStatus == ProbeStatus.PASS } }

    val allPairsPassed: Boolean
        get() = bindMountPassed || renamePairsPassed
}
