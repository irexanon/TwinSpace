package com.example.root

import android.content.Context
import android.os.Build
import com.example.domain.ProbeGateState
import com.example.domain.VaultPaths
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID

/**
 * First-run compatibility probe (Milestone 2).
 *
 * SAFETY GUARANTEES:
 * - Never touches real app data directories or `/data/adb/twinspace`.
 * - Uses only unique `.twinspace_probe_<nonce>` dummy folders and files it creates itself.
 * - Never calls `rm -rf`; cleans up only exact files via `unlink` and empty dirs via `rmdir`.
 * - Never follows symlinks (`lstat`, `O_NOFOLLOW`).
 * - Stops on failure and reports exact `errno`, `st_dev`, and `st_ino`; never falls back to copy
 *   or silently switches to another vault location.
 */
object CompatibilityProbe {

    private data class CandidatePair(
        val key: String,
        val title: String,
        val appParent: String,
        val vaultParent: String,
        val chmodVaultPrivate: Boolean
    )

    private val CANDIDATE_PAIRS = listOf(
        CandidatePair(
            key = "ce",
            title = "CE data (${VaultPaths.DEFAULT.liveCeRoot} ↔ ${VaultPaths.DEFAULT.ceVault})",
            appParent = VaultPaths.DEFAULT.liveCeRoot,
            vaultParent = VaultPaths.DEFAULT.ceVault,
            chmodVaultPrivate = true
        ),
        CandidatePair(
            key = "de",
            title = "DE data (${VaultPaths.DEFAULT.liveDeRoot} ↔ ${VaultPaths.DEFAULT.deVault})",
            appParent = VaultPaths.DEFAULT.liveDeRoot,
            vaultParent = VaultPaths.DEFAULT.deVault,
            chmodVaultPrivate = true
        ),
        CandidatePair(
            key = "ext",
            title = "External (${VaultPaths.DEFAULT.liveExtRoot} ↔ ${VaultPaths.DEFAULT.extVault})",
            appParent = VaultPaths.DEFAULT.liveExtRoot,
            vaultParent = VaultPaths.DEFAULT.extVault,
            chmodVaultPrivate = true
        )
    )

    private fun ensureAppNoBackupParents(context: Context) {
        runCatching { context.noBackupFilesDir.mkdirs() }
        runCatching { context.createDeviceProtectedStorageContext().noBackupFilesDir.mkdirs() }
    }

    private const val PERSIST_FILE_NAME = "probe_persist.json"
    private const val PROBE_GATE_FILE_NAME = "probe_gate.json"

    suspend fun runFullProbe(
        context: Context,
        service: ITwinSpaceRoot,
        rootProvider: String
    ): CompatibilityProbeReport = withContext(Dispatchers.IO) {
        ensureAppNoBackupParents(context)
        val uid = service.uid
        val abiInfo = service.abiInfo
        val selinux = service.selinuxEnforce
        val bootId = service.bootId
        val kernel = service.kernelVersion
        val mounts = service.mountSummary
        val androidVer = "Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})"

        val renamePairReports = CANDIDATE_PAIRS.map { pair ->
            probePair(service, pair)
        }
        val (bindPairReport, bindExtPassed) = probeBindMountPair(context, service)
        val pairReports = listOf(bindPairReport) + renamePairReports

        val existingRebootVerify = loadRebootState(context)?.let { state ->
            verifyRebootCheckInternal(service, state)
        }

        val bindMountPassed = bindPairReport.overallStatus == ProbeStatus.PASS

        val report = CompatibilityProbeReport(
            timestampMs = System.currentTimeMillis(),
            rootProvider = rootProvider,
            serviceUid = uid,
            abiInfo = abiInfo,
            androidVersion = androidVer,
            kernelVersion = kernel,
            selinuxEnforce = selinux,
            bootId = bootId,
            mountSummary = mounts,
            pairs = pairReports,
            rebootVerify = existingRebootVerify,
            bindMountPassed = bindMountPassed,
            bindMountExtPassed = bindExtPassed
        )
        saveProbeGateFromReport(context, report)
        report
    }

    private fun statOf(service: ITwinSpaceRoot, path: String): StatSnapshot {
        val raw = service.lstat(path)
        val err = raw.getOrElse(0) { NativeFs.ERRNO_EINVAL.toLong() }.toInt()
        val mode = raw.getOrElse(3) { 0L }
        return StatSnapshot(
            errno = err,
            errnoName = service.getErrnoName(err),
            dev = raw.getOrElse(1) { 0L },
            ino = raw.getOrElse(2) { 0L },
            modeOctal = if (err == 0) (mode and 0xFFFL).toString(8).padStart(4, '0') else "----",
            uid = raw.getOrElse(4) { 0L },
            gid = raw.getOrElse(5) { 0L },
            size = raw.getOrElse(6) { 0L },
            isSymlink = raw.getOrElse(7) { 0L } == 1L
        )
    }

    private fun fsTypeOf(service: ITwinSpaceRoot, path: String): String {
        val sf = service.statFs(path)
        val err = sf.getOrElse(0) { NativeFs.ERRNO_EINVAL.toLong() }.toInt()
        if (err != 0) return "error:${service.getErrnoName(err)}"
        return NativeFs.fsTypeName(sf.getOrElse(1) { 0L })
    }

    private fun probePair(service: ITwinSpaceRoot, pair: CandidatePair): ProbePairReport {
        val nonce = UUID.randomUUID().toString().replace("-", "").take(10)
        val steps = mutableListOf<ProbeStepResult>()
        val createdFiles = mutableListOf<String>()
        val createdDirs = mutableListOf<String>()
        var createdVaultParent = false

        var appStat = statOf(service, pair.appParent)
        var vaultStat = statOf(service, pair.vaultParent)

        fun buildParentInfo(label: String, path: String, created: Boolean, stat: StatSnapshot): ParentInfo {
            val fs = if (stat.exists) fsTypeOf(service, path) else "unavailable"
            val ctx = if (stat.exists) service.getSelinuxContext(path).ifBlank { "(none)" } else "(none)"
            return ParentInfo(
                label = label,
                path = path,
                createdByProbe = created,
                stat = stat,
                fsType = fs,
                selinuxContext = ctx
            )
        }

        fun cleanupAndReport(): Pair<Boolean, String> {
            val issues = mutableListOf<String>()
            // Remove files we created first.
            for (f in createdFiles.asReversed()) {
                val st = statOf(service, f)
                if (st.exists) {
                    val rc = service.unlinkFile(f)
                    if (rc != 0) issues += "unlink $f: ${service.getErrnoName(rc)}"
                }
            }
            // Remove dummy dirs (only empty dirs via rmdir).
            for (d in createdDirs.asReversed()) {
                val st = statOf(service, d)
                if (st.exists) {
                    val rc = service.rmdirEmpty(d)
                    if (rc != 0) issues += "rmdir $d: ${service.getErrnoName(rc)}"
                }
            }
            // Remove vault parent ONLY if we created it AND it is empty.
            if (createdVaultParent) {
                val count = service.countDirEntries(pair.vaultParent)
                if (count == 0) {
                    val rc = service.rmdirEmpty(pair.vaultParent)
                    if (rc != 0) issues += "rmdir ${pair.vaultParent}: ${service.getErrnoName(rc)}"
                } else if (count > 0) {
                    issues += "left ${pair.vaultParent} (not empty: $count entries)"
                }
            }
            return if (issues.isEmpty()) true to "All dummy files and folders removed cleanly."
            else false to issues.joinToString("; ")
        }

        fun finishFailure(reason: String, plainOk: Boolean, noRepOk: Boolean, exchOk: Boolean): ProbePairReport {
            val (cleanOk, cleanDetail) = cleanupAndReport()
            return ProbePairReport(
                key = pair.key,
                title = pair.title,
                appParent = buildParentInfo("App parent", pair.appParent, false, appStat),
                vaultParent = buildParentInfo("Vault parent", pair.vaultParent, createdVaultParent, vaultStat),
                sameDevice = appStat.exists && vaultStat.exists && appStat.dev == vaultStat.dev,
                plainRenameOk = plainOk,
                noReplaceOk = noRepOk,
                exchangeOk = exchOk,
                cleanupOk = cleanOk,
                cleanupDetail = cleanDetail,
                overallStatus = ProbeStatus.FAIL,
                failureReason = reason,
                steps = steps
            )
        }

        // Preflight 1: app parent must exist and not be a symlink.
        if (!appStat.exists || appStat.isSymlink) {
            val reason = if (appStat.isSymlink) {
                "App parent is a symlink — refusing to proceed."
            } else {
                "App parent missing/inaccessible: ${appStat.errnoName}"
            }
            steps += ProbeStepResult(
                id = "${pair.key}_preflight_app",
                title = "Preflight app parent",
                direction = pair.appParent,
                operation = "lstat",
                status = ProbeStatus.FAIL,
                errno = appStat.errno,
                errnoName = appStat.errnoName,
                detail = reason
            )
            return finishFailure(reason, plainOk = false, noRepOk = false, exchOk = false)
        }

        // Preflight 2: ensure vault parent exists (create single dir with 0700 if missing).
        if (!vaultStat.exists) {
            val mkErr = service.mkdirSingle(pair.vaultParent, 0b111_000_000) // 0700
            if (mkErr != 0) {
                val reason = "Cannot create vault parent ${pair.vaultParent}: ${service.getErrnoName(mkErr)}"
                steps += ProbeStepResult(
                    id = "${pair.key}_mkdir_vault",
                    title = "Create dummy vault parent",
                    direction = pair.vaultParent,
                    operation = "mkdir(0700)",
                    status = ProbeStatus.FAIL,
                    errno = mkErr,
                    errnoName = service.getErrnoName(mkErr),
                    detail = reason
                )
                return finishFailure(reason, plainOk = false, noRepOk = false, exchOk = false)
            }
            createdVaultParent = true
            if (pair.chmodVaultPrivate) {
                service.chmodNoFollow(pair.vaultParent, 0b111_000_000) // best-effort check; mode reported in stat
            }
            service.fsyncDir(pair.vaultParent)
            vaultStat = statOf(service, pair.vaultParent)
        }

        if (vaultStat.isSymlink) {
            val reason = "Vault parent ${pair.vaultParent} is a symlink — refusing to proceed."
            steps += ProbeStepResult(
                id = "${pair.key}_preflight_vault",
                title = "Preflight vault parent",
                direction = pair.vaultParent,
                operation = "lstat",
                status = ProbeStatus.FAIL,
                errno = NativeFs.ERRNO_EINVAL,
                errnoName = "SYMLINK_REJECTED",
                detail = reason
            )
            return finishFailure(reason, plainOk = false, noRepOk = false, exchOk = false)
        }

        val sameDev = appStat.dev == vaultStat.dev
        steps += ProbeStepResult(
            id = "${pair.key}_preflight_dev",
            title = "Compare parent devices",
            direction = "${pair.appParent} ↔ ${pair.vaultParent}",
            operation = "lstat",
            status = if (sameDev) ProbeStatus.PASS else ProbeStatus.FAIL,
            errno = if (sameDev) 0 else NativeFs.ERRNO_EXDEV,
            errnoName = if (sameDev) "OK" else "DEV_MISMATCH",
            srcBeforeDev = appStat.dev,
            srcBeforeIno = appStat.ino,
            dstAfterDev = vaultStat.dev,
            dstAfterIno = vaultStat.ino,
            detail = "app dev=${appStat.dev} ino=${appStat.ino} mode=${appStat.modeOctal}; vault dev=${vaultStat.dev} ino=${vaultStat.ino} mode=${vaultStat.modeOctal}"
        )

        val appDummy = "${pair.appParent}/.twinspace_probe_$nonce"
        val vaultDummy = "${pair.vaultParent}/.twinspace_probe_$nonce"
        val appCollision = appDummy
        val appExchA = "${pair.appParent}/.twinspace_probe_exA_$nonce"
        val vaultExchB = "${pair.vaultParent}/.twinspace_probe_exB_$nonce"
        val markerA = "A_$nonce"
        val markerB = "B_$nonce"

        // Create primary dummy folder under app parent.
        val mkDummyErr = service.mkdirSingle(appDummy, 0b111_000_000)
        if (mkDummyErr != 0) {
            val reason = "Cannot create dummy folder in ${pair.appParent}: ${service.getErrnoName(mkDummyErr)}"
            steps += ProbeStepResult(
                id = "${pair.key}_mkdir_dummy",
                title = "Create dummy folder",
                direction = appDummy,
                operation = "mkdir(0700)",
                status = ProbeStatus.FAIL,
                errno = mkDummyErr,
                errnoName = service.getErrnoName(mkDummyErr),
                detail = reason
            )
            return finishFailure(reason, plainOk = false, noRepOk = false, exchOk = false)
        }
        createdDirs += appDummy
        createdDirs += vaultDummy // tracked in case rename leaves it at vaultDummy on error

        val initialDummyStat = statOf(service, appDummy)
        var plainOk = false
        var noReplaceOk = false
        var exchangeOk = false

        // --- 1. Plain rename(2): app -> vault ---
        val r1 = service.renamePlain(appDummy, vaultDummy)
        val r1After = statOf(service, vaultDummy)
        val r1Preserved = r1 == 0 && r1After.exists &&
            r1After.dev == initialDummyStat.dev && r1After.ino == initialDummyStat.ino
        steps += ProbeStepResult(
            id = "${pair.key}_plain_to_vault",
            title = "Plain rename → vault",
            direction = "app → vault",
            operation = "rename(2)",
            status = if (r1Preserved) ProbeStatus.PASS else ProbeStatus.FAIL,
            errno = r1,
            errnoName = service.getErrnoName(r1),
            srcBeforeDev = initialDummyStat.dev,
            srcBeforeIno = initialDummyStat.ino,
            dstAfterDev = if (r1After.exists) r1After.dev else null,
            dstAfterIno = if (r1After.exists) r1After.ino else null,
            detail = if (r1Preserved) "dev+inode preserved"
            else "Failed (errno=$r1 ${service.getErrnoName(r1)}, preserved=$r1Preserved)"
        )
        if (!r1Preserved) {
            // Stop immediately as instructed (condition 4).
            return finishFailure(
                "Plain rename app→vault failed: ${service.getErrnoName(r1)}",
                plainOk = false,
                noRepOk = false,
                exchOk = false
            )
        }

        // --- 2. Plain rename(2): vault -> app ---
        val r2 = service.renamePlain(vaultDummy, appDummy)
        val r2After = statOf(service, appDummy)
        val r2Preserved = r2 == 0 && r2After.exists &&
            r2After.dev == r1After.dev && r2After.ino == r1After.ino
        steps += ProbeStepResult(
            id = "${pair.key}_plain_to_app",
            title = "Plain rename → app",
            direction = "vault → app",
            operation = "rename(2)",
            status = if (r2Preserved) ProbeStatus.PASS else ProbeStatus.FAIL,
            errno = r2,
            errnoName = service.getErrnoName(r2),
            srcBeforeDev = r1After.dev,
            srcBeforeIno = r1After.ino,
            dstAfterDev = if (r2After.exists) r2After.dev else null,
            dstAfterIno = if (r2After.exists) r2After.ino else null,
            detail = if (r2Preserved) "dev+inode preserved"
            else "Failed (errno=$r2 ${service.getErrnoName(r2)}, preserved=$r2Preserved)"
        )
        if (!r2Preserved) {
            return finishFailure(
                "Plain rename vault→app failed: ${service.getErrnoName(r2)}",
                plainOk = false,
                noRepOk = false,
                exchOk = false
            )
        }
        plainOk = true

        // --- 3. RENAME_NOREPLACE: app -> vault ---
        val nr1 = service.renameAt2(appDummy, vaultDummy, NativeFs.RENAME_NOREPLACE)
        val nr1After = statOf(service, vaultDummy)
        val nr1Preserved = nr1 == 0 && nr1After.exists &&
            nr1After.dev == r2After.dev && nr1After.ino == r2After.ino
        steps += ProbeStepResult(
            id = "${pair.key}_noreplace_to_vault",
            title = "RENAME_NOREPLACE → vault",
            direction = "app → vault",
            operation = "renameat2(RENAME_NOREPLACE)",
            status = if (nr1Preserved) ProbeStatus.PASS else ProbeStatus.FAIL,
            errno = nr1,
            errnoName = service.getErrnoName(nr1),
            srcBeforeDev = r2After.dev,
            srcBeforeIno = r2After.ino,
            dstAfterDev = if (nr1After.exists) nr1After.dev else null,
            dstAfterIno = if (nr1After.exists) nr1After.ino else null,
            detail = if (nr1Preserved) "dev+inode preserved"
            else "Failed (errno=$nr1 ${service.getErrnoName(nr1)}, preserved=$nr1Preserved)"
        )

        var nrCollisionOk = false
        var nr2Ok = false
        if (nr1Preserved) {
            // --- 4. RENAME_NOREPLACE collision check: must return EEXIST ---
            val mkCol = service.mkdirSingle(appCollision, 0b111_000_000)
            if (mkCol == 0) {
                val colStat = statOf(service, appCollision)
                val nrCol = service.renameAt2(vaultDummy, appCollision, NativeFs.RENAME_NOREPLACE)
                val colAfter = statOf(service, appCollision)
                val srcAfter = statOf(service, vaultDummy)
                nrCollisionOk = nrCol == NativeFs.ERRNO_EEXIST &&
                    colAfter.ino == colStat.ino && srcAfter.ino == nr1After.ino
                steps += ProbeStepResult(
                    id = "${pair.key}_noreplace_collision",
                    title = "RENAME_NOREPLACE collision guard",
                    direction = "vault ↛ existing app",
                    operation = "renameat2(RENAME_NOREPLACE)",
                    status = if (nrCollisionOk) ProbeStatus.PASS else ProbeStatus.FAIL,
                    errno = nrCol,
                    errnoName = service.getErrnoName(nrCol),
                    srcBeforeDev = nr1After.dev,
                    srcBeforeIno = nr1After.ino,
                    dstAfterDev = if (colAfter.exists) colAfter.dev else null,
                    dstAfterIno = if (colAfter.exists) colAfter.ino else null,
                    detail = if (nrCollisionOk) "Rejected overwrite with EEXIST; both inodes untouched"
                    else "Expected EEXIST(17), got $nrCol (${service.getErrnoName(nrCol)})"
                )
                service.rmdirEmpty(appCollision)
            } else {
                steps += ProbeStepResult(
                    id = "${pair.key}_noreplace_collision",
                    title = "RENAME_NOREPLACE collision guard",
                    direction = "vault ↛ existing app",
                    operation = "mkdir(collision)",
                    status = ProbeStatus.FAIL,
                    errno = mkCol,
                    errnoName = service.getErrnoName(mkCol),
                    detail = "Could not create collision dummy: ${service.getErrnoName(mkCol)}"
                )
            }

            // --- 5. RENAME_NOREPLACE: vault -> app ---
            val nr2 = service.renameAt2(vaultDummy, appDummy, NativeFs.RENAME_NOREPLACE)
            val nr2After = statOf(service, appDummy)
            nr2Ok = nr2 == 0 && nr2After.exists &&
                nr2After.dev == nr1After.dev && nr2After.ino == nr1After.ino
            steps += ProbeStepResult(
                id = "${pair.key}_noreplace_to_app",
                title = "RENAME_NOREPLACE → app",
                direction = "vault → app",
                operation = "renameat2(RENAME_NOREPLACE)",
                status = if (nr2Ok) ProbeStatus.PASS else ProbeStatus.FAIL,
                errno = nr2,
                errnoName = service.getErrnoName(nr2),
                srcBeforeDev = nr1After.dev,
                srcBeforeIno = nr1After.ino,
                dstAfterDev = if (nr2After.exists) nr2After.dev else null,
                dstAfterIno = if (nr2After.exists) nr2After.ino else null,
                detail = if (nr2Ok) "dev+inode preserved"
                else "Failed (errno=$nr2 ${service.getErrnoName(nr2)}, preserved=$nr2Ok)"
            )
            noReplaceOk = nr1Preserved && nrCollisionOk && nr2Ok
        } else {
            steps += ProbeStepResult(
                id = "${pair.key}_noreplace_rest",
                title = "RENAME_NOREPLACE return/collision",
                direction = "vault → app",
                operation = "renameat2(RENAME_NOREPLACE)",
                status = ProbeStatus.STOPPED,
                errno = nr1,
                errnoName = service.getErrnoName(nr1),
                detail = "Stopped after RENAME_NOREPLACE app→vault failed"
            )
        }

        // Remove primary dummy before exchange test.
        service.rmdirEmpty(appDummy)
        service.rmdirEmpty(vaultDummy)

        // --- 6. RENAME_EXCHANGE swap test (independent pair of dummy dirs with marker files) ---
        val mkA = service.mkdirSingle(appExchA, 0b111_000_000)
        val mkB = service.mkdirSingle(vaultExchB, 0b111_000_000)
        if (mkA == 0) createdDirs += appExchA
        if (mkB == 0) createdDirs += vaultExchB

        val fileAInit = "$appExchA/marker.txt"
        val fileBInit = "$vaultExchB/marker.txt"
        val wA = if (mkA == 0) service.createFileExclusive(fileAInit, markerA.toByteArray(), 0b110_000_000) else mkA
        val wB = if (mkB == 0) service.createFileExclusive(fileBInit, markerB.toByteArray(), 0b110_000_000) else mkB
        if (wA == 0) createdFiles += fileAInit
        if (wB == 0) createdFiles += fileBInit

        if (mkA == 0 && mkB == 0 && wA == 0 && wB == 0) {
            val stA0 = statOf(service, appExchA)
            val stB0 = statOf(service, vaultExchB)
            val exErr = service.renameAt2(appExchA, vaultExchB, NativeFs.RENAME_EXCHANGE)
            if (exErr == 0) {
                val stA1 = statOf(service, appExchA)
                val stB1 = statOf(service, vaultExchB)
                val readAtA = service.readFileNoFollow(fileAInit, 128)?.decodeToString().orEmpty()
                val readAtB = service.readFileNoFollow(fileBInit, 128)?.decodeToString().orEmpty()
                val swappedOk = stA1.dev == stB0.dev && stA1.ino == stB0.ino &&
                    stB1.dev == stA0.dev && stB1.ino == stA0.ino &&
                    readAtA == markerB && readAtB == markerA

                steps += ProbeStepResult(
                    id = "${pair.key}_exchange_swap",
                    title = "RENAME_EXCHANGE swap",
                    direction = "app ↔ vault",
                    operation = "renameat2(RENAME_EXCHANGE)",
                    status = if (swappedOk) ProbeStatus.PASS else ProbeStatus.FAIL,
                    errno = exErr,
                    errnoName = service.getErrnoName(exErr),
                    srcBeforeDev = stA0.dev,
                    srcBeforeIno = stA0.ino,
                    dstAfterDev = stA1.dev,
                    dstAfterIno = stA1.ino,
                    detail = if (swappedOk) {
                        "Swapped inodes cleanly (A:${stA0.ino}→${stA1.ino}, B:${stB0.ino}→${stB1.ino}) & markers matched"
                    } else {
                        "Swap mismatch (A:${stA0.ino}→${stA1.ino}, B:${stB0.ino}→${stB1.ino}, markers=$readAtA/$readAtB)"
                    }
                )

                // Swap back and verify restoration.
                val exBack = service.renameAt2(appExchA, vaultExchB, NativeFs.RENAME_EXCHANGE)
                val stA2 = statOf(service, appExchA)
                val stB2 = statOf(service, vaultExchB)
                val backOk = exBack == 0 && stA2.ino == stA0.ino && stB2.ino == stB0.ino
                steps += ProbeStepResult(
                    id = "${pair.key}_exchange_swap_back",
                    title = "RENAME_EXCHANGE swap back",
                    direction = "vault ↔ app",
                    operation = "renameat2(RENAME_EXCHANGE)",
                    status = if (backOk) ProbeStatus.PASS else ProbeStatus.FAIL,
                    errno = exBack,
                    errnoName = service.getErrnoName(exBack),
                    srcBeforeDev = stA1.dev,
                    srcBeforeIno = stA1.ino,
                    dstAfterDev = stA2.dev,
                    dstAfterIno = stA2.ino,
                    detail = if (backOk) "Original inodes restored"
                    else "Swap back failed: ${service.getErrnoName(exBack)}"
                )
                exchangeOk = swappedOk && backOk
            } else {
                steps += ProbeStepResult(
                    id = "${pair.key}_exchange_swap",
                    title = "RENAME_EXCHANGE swap",
                    direction = "app ↔ vault",
                    operation = "renameat2(RENAME_EXCHANGE)",
                    status = ProbeStatus.FAIL,
                    errno = exErr,
                    errnoName = service.getErrnoName(exErr),
                    srcBeforeDev = stA0.dev,
                    srcBeforeIno = stA0.ino,
                    dstAfterDev = stB0.dev,
                    dstAfterIno = stB0.ino,
                    detail = "Not supported or failed: ${service.getErrnoName(exErr)}"
                )
            }
        } else {
            steps += ProbeStepResult(
                id = "${pair.key}_exchange_setup",
                title = "RENAME_EXCHANGE setup",
                direction = "app ↔ vault",
                operation = "mkdir/createFile",
                status = ProbeStatus.FAIL,
                errno = if (mkA != 0) mkA else if (mkB != 0) mkB else if (wA != 0) wA else wB,
                errnoName = "SETUP_FAILED",
                detail = "mkA=$mkA mkB=$mkB wA=$wA wB=$wB"
            )
        }

        val (cleanOk, cleanDetail) = cleanupAndReport()
        val overallPass = sameDev && plainOk && noReplaceOk && exchangeOk && cleanOk
        val failureReason = when {
            !sameDev -> "Different st_dev between app parent and vault parent"
            !plainOk -> "Plain rename(2) failed"
            !noReplaceOk -> "RENAME_NOREPLACE failed or did not return EEXIST on collision"
            !exchangeOk -> "RENAME_EXCHANGE failed or unsupported (errno reported above)"
            !cleanOk -> "Cleanup incomplete: $cleanDetail"
            else -> null
        }

        return ProbePairReport(
            key = pair.key,
            title = pair.title,
            appParent = buildParentInfo("App parent", pair.appParent, false, appStat),
            vaultParent = buildParentInfo("Vault parent", pair.vaultParent, createdVaultParent, vaultStat),
            sameDevice = sameDev,
            plainRenameOk = plainOk,
            noReplaceOk = noReplaceOk,
            exchangeOk = exchangeOk,
            cleanupOk = cleanOk,
            cleanupDetail = cleanDetail,
            overallStatus = if (overallPass) ProbeStatus.PASS else ProbeStatus.FAIL,
            failureReason = failureReason,
            steps = steps
        )
    }

    // ---- Reboot Persistence Check ----

    private fun persistFile(context: Context): File =
        File(context.noBackupFilesDir, PERSIST_FILE_NAME)

    fun loadRebootState(context: Context): RebootPersistenceState? {
        val f = persistFile(context)
        if (!f.exists()) return null
        return runCatching {
            val obj = JSONObject(f.readText())
            val arr = obj.getJSONArray("entries")
            val entries = (0 until arr.length()).map { i ->
                val e = arr.getJSONObject(i)
                RebootSentinelEntry(
                    key = e.getString("key"),
                    label = e.getString("label"),
                    parentPath = e.getString("parentPath"),
                    sentinelDirPath = e.getString("sentinelDirPath"),
                    sentinelFilePath = e.getString("sentinelFilePath"),
                    createdParent = e.getBoolean("createdParent"),
                    dirDev = e.getLong("dirDev"),
                    dirIno = e.getLong("dirIno"),
                    fileDev = e.getLong("fileDev"),
                    fileIno = e.getLong("fileIno"),
                    nonce = e.getString("nonce")
                )
            }
            val expectedParents = mapOf(
                "bind" to VaultPaths.DEFAULT.bindVault,
                "ce" to VaultPaths.DEFAULT.ceVault,
                "de" to VaultPaths.DEFAULT.deVault,
                "ext" to VaultPaths.DEFAULT.extVault
            )
            val allMatchCurrentVault = entries.isNotEmpty() && entries.all { e ->
                val expected = expectedParents[e.key]
                expected == null || e.parentPath == expected
            }
            if (!allMatchCurrentVault) return@runCatching null
            RebootPersistenceState(
                bootId = obj.getString("bootId"),
                createdAtMs = obj.getLong("createdAtMs"),
                entries = entries
            )
        }.getOrNull()
    }

    private fun saveRebootStateAtomic(context: Context, state: RebootPersistenceState) {
        val dir = context.noBackupFilesDir
        if (!dir.exists()) dir.mkdirs()
        val json = JSONObject().apply {
            put("bootId", state.bootId)
            put("createdAtMs", state.createdAtMs)
            put("entries", JSONArray().apply {
                state.entries.forEach { e ->
                    put(
                        JSONObject()
                            .put("key", e.key)
                            .put("label", e.label)
                            .put("parentPath", e.parentPath)
                            .put("sentinelDirPath", e.sentinelDirPath)
                            .put("sentinelFilePath", e.sentinelFilePath)
                            .put("createdParent", e.createdParent)
                            .put("dirDev", e.dirDev)
                            .put("dirIno", e.dirIno)
                            .put("fileDev", e.fileDev)
                            .put("fileIno", e.fileIno)
                            .put("nonce", e.nonce)
                    )
                }
            })
        }.toString(2)

        val tmp = File(dir, "$PERSIST_FILE_NAME.tmp")
        val target = persistFile(context)
        FileOutputStream(tmp).use { fos ->
            fos.write(json.toByteArray(Charsets.UTF_8))
            fos.fd.sync()
        }
        check(tmp.renameTo(target)) { "Failed to atomically save reboot probe state" }
    }

    suspend fun prepareRebootCheck(
        context: Context,
        service: ITwinSpaceRoot
    ): Result<RebootPersistenceState> = withContext(Dispatchers.IO) {
        ensureAppNoBackupParents(context)
        // Avoid leaving orphaned sentinels if user re-prepares.
        loadRebootState(context)?.let { existing ->
            cleanupRebootSentinels(service, existing)
        }

        val nonce = UUID.randomUUID().toString().replace("-", "").take(12)
        val bootId = service.bootId
        val entries = mutableListOf<RebootSentinelEntry>()
        val errors = mutableListOf<String>()

        val rebootTargets = listOf(
            CandidatePair(
                key = "bind",
                title = "Safe Bind-Mount Vault (${VaultPaths.DEFAULT.bindVault})",
                appParent = VaultPaths.DEFAULT.liveCeRoot,
                vaultParent = VaultPaths.DEFAULT.bindVault,
                chmodVaultPrivate = false
            )
        ) + CANDIDATE_PAIRS

        for (pair in rebootTargets) {
            var createdParent = false
            val parentStat = statOf(service, pair.vaultParent)
            val parentMode = if (pair.chmodVaultPrivate) 0b111_000_000 else 0b111_001_001
            if (!parentStat.exists) {
                val mkParent = service.mkdirSingle(pair.vaultParent, parentMode)
                if (mkParent != 0) {
                    errors += "${pair.key}: mkdir ${pair.vaultParent} failed (${service.getErrnoName(mkParent)})"
                    continue
                }
                createdParent = true
                service.chmodNoFollow(pair.vaultParent, parentMode)
                service.fsyncDir(pair.vaultParent)
            } else if (parentStat.isSymlink) {
                errors += "${pair.key}: parent is a symlink"
                continue
            }

            val sentinelDir = "${pair.vaultParent}/.twinspace_persist_$nonce"
            val sentinelFile = "$sentinelDir/marker.txt"
            val mkDir = service.mkdirSingle(sentinelDir, 0b111_000_000)
            if (mkDir != 0) {
                if (createdParent && service.countDirEntries(pair.vaultParent) == 0) {
                    service.rmdirEmpty(pair.vaultParent)
                }
                errors += "${pair.key}: mkdir sentinel failed (${service.getErrnoName(mkDir)})"
                continue
            }
            val payload = "twinspace_persist_${pair.key}_$nonce".toByteArray(Charsets.UTF_8)
            val mkFile = service.createFileExclusive(sentinelFile, payload, 0b110_000_000)
            if (mkFile != 0) {
                service.rmdirEmpty(sentinelDir)
                if (createdParent && service.countDirEntries(pair.vaultParent) == 0) {
                    service.rmdirEmpty(pair.vaultParent)
                }
                errors += "${pair.key}: create sentinel file failed (${service.getErrnoName(mkFile)})"
                continue
            }
            service.fsyncDir(pair.vaultParent)

            val dirStat = statOf(service, sentinelDir)
            val fileStat = statOf(service, sentinelFile)
            entries += RebootSentinelEntry(
                key = pair.key,
                label = pair.key.uppercase(Locale.US),
                parentPath = pair.vaultParent,
                sentinelDirPath = sentinelDir,
                sentinelFilePath = sentinelFile,
                createdParent = createdParent,
                dirDev = dirStat.dev,
                dirIno = dirStat.ino,
                fileDev = fileStat.dev,
                fileIno = fileStat.ino,
                nonce = "twinspace_persist_${pair.key}_$nonce"
            )
        }

        if (entries.isEmpty()) {
            return@withContext Result.failure(
                IllegalStateException("Could not create any reboot sentinel: ${errors.joinToString("; ")}")
            )
        }

        val state = RebootPersistenceState(
            bootId = bootId,
            createdAtMs = System.currentTimeMillis(),
            entries = entries
        )
        saveRebootStateAtomic(context, state)
        Result.success(state)
    }

    suspend fun verifyRebootCheck(
        context: Context,
        service: ITwinSpaceRoot
    ): Result<RebootVerifyReport> = withContext(Dispatchers.IO) {
        val state = loadRebootState(context)
            ?: return@withContext Result.failure(
                IllegalStateException("No reboot check prepared yet. Tap Prepare Reboot Check first.")
            )
        val report = verifyRebootCheckInternal(service, state)
        updateProbeGateWithReboot(context, report)
        Result.success(report)
    }

    private fun verifyRebootCheckInternal(
        service: ITwinSpaceRoot,
        state: RebootPersistenceState
    ): RebootVerifyReport {
        val currentBootId = service.bootId
        val didReboot = state.bootId.isNotBlank() &&
            currentBootId.isNotBlank() &&
            state.bootId != "unknown" &&
            currentBootId != "unknown" &&
            state.bootId != currentBootId

        val results = state.entries.map { entry ->
            val dirStat = statOf(service, entry.sentinelDirPath)
            val fileStat = statOf(service, entry.sentinelFilePath)
            val actualContent = if (fileStat.exists && !fileStat.isSymlink) {
                service.readFileNoFollow(entry.sentinelFilePath, 256)?.decodeToString().orEmpty()
            } else {
                ""
            }
            val passed = dirStat.exists &&
                !dirStat.isSymlink &&
                fileStat.exists &&
                !fileStat.isSymlink &&
                dirStat.dev == entry.dirDev &&
                dirStat.ino == entry.dirIno &&
                fileStat.dev == entry.fileDev &&
                fileStat.ino == entry.fileIno &&
                actualContent == entry.nonce

            val detail = when {
                !dirStat.exists -> "Sentinel directory missing (${dirStat.errnoName})"
                dirStat.isSymlink -> "Sentinel directory replaced with symlink"
                !fileStat.exists -> "Sentinel file missing (${fileStat.errnoName})"
                dirStat.dev != entry.dirDev || dirStat.ino != entry.dirIno ->
                    "Dir dev/ino changed (${entry.dirDev}:${entry.dirIno} → ${dirStat.dev}:${dirStat.ino})"
                fileStat.dev != entry.fileDev || fileStat.ino != entry.fileIno ->
                    "File dev/ino changed (${entry.fileDev}:${entry.fileIno} → ${fileStat.dev}:${fileStat.ino})"
                actualContent != entry.nonce -> "Sentinel content mismatch"
                !didReboot -> "Sentinel intact (device has NOT rebooted yet)"
                else -> "Survived reboot with exact dev, inode, and content"
            }

            RebootVerifyEntryResult(
                key = entry.key,
                label = entry.label,
                sentinelDirPath = entry.sentinelDirPath,
                status = if (passed && didReboot) ProbeStatus.PASS
                else if (passed) ProbeStatus.SKIPPED
                else ProbeStatus.FAIL,
                detail = detail,
                expectedDev = entry.dirDev,
                expectedIno = entry.dirIno,
                actualDev = if (dirStat.exists) dirStat.dev else null,
                actualIno = if (dirStat.exists) dirStat.ino else null
            )
        }

        return RebootVerifyReport(
            preparedBootId = state.bootId,
            currentBootId = currentBootId,
            didReboot = didReboot,
            checkedAtMs = System.currentTimeMillis(),
            entries = results
        )
    }

    suspend fun cleanupRebootCheck(
        context: Context,
        service: ITwinSpaceRoot
    ): Result<String> = withContext(Dispatchers.IO) {
        val state = loadRebootState(context)
            ?: return@withContext Result.success("No sentinel to clean up.")
        val issues = cleanupRebootSentinels(service, state)
        persistFile(context).delete()
        if (issues.isEmpty()) Result.success("All reboot sentinels removed cleanly.")
        else Result.failure(IllegalStateException(issues.joinToString("; ")))
    }

    private fun cleanupRebootSentinels(
        service: ITwinSpaceRoot,
        state: RebootPersistenceState
    ): List<String> {
        val issues = mutableListOf<String>()
        for (entry in state.entries) {
            if (statOf(service, entry.sentinelFilePath).exists) {
                val rc = service.unlinkFile(entry.sentinelFilePath)
                if (rc != 0) issues += "${entry.key} unlink: ${service.getErrnoName(rc)}"
            }
            if (statOf(service, entry.sentinelDirPath).exists) {
                val rc = service.rmdirEmpty(entry.sentinelDirPath)
                if (rc != 0) issues += "${entry.key} rmdir: ${service.getErrnoName(rc)}"
            }
            if (entry.createdParent) {
                val count = service.countDirEntries(entry.parentPath)
                if (count == 0) {
                    val rc = service.rmdirEmpty(entry.parentPath)
                    if (rc != 0) issues += "${entry.key} rmdir parent: ${service.getErrnoName(rc)}"
                }
            }
        }
        return issues
    }

    // ---- Persistent Runtime Probe Gate ----

    private fun probeGateFile(context: Context): File =
        File(context.noBackupFilesDir, PROBE_GATE_FILE_NAME)

    fun loadProbeGate(context: Context): ProbeGateState {
        val f = probeGateFile(context)
        if (!f.exists()) return ProbeGateState()
        return runCatching {
            val obj = JSONObject(f.readText())
            // If CE or DE vault path changed, invalidate prior verification so the new
            // package-owned vault location is freshly probed and reboot-verified before switching.
            val storedCePath = obj.optString("ceVaultPath", "")
            val storedDePath = obj.optString("deVaultPath", "")
            val storedBindPath = obj.optString("bindVaultPath", "")
            val pathMatches = storedCePath == VaultPaths.DEFAULT.ceVault &&
                storedDePath == VaultPaths.DEFAULT.deVault
            val bindPathMatches = storedBindPath == VaultPaths.DEFAULT.bindVault
            if (!pathMatches) {
                return@runCatching ProbeGateState(
                    extPassed = obj.optBoolean("extPassed", false),
                    exchangeSupportedExt = obj.optBoolean("exchangeSupportedExt", false),
                    extRebootOk = obj.optBoolean("extRebootOk", false),
                    bindMountPassed = if (bindPathMatches) obj.optBoolean("bindMountPassed", false) else false,
                    bindMountExtPassed = if (bindPathMatches) obj.optBoolean("bindMountExtPassed", false) else false,
                    bindRebootOk = if (bindPathMatches) obj.optBoolean("bindRebootOk", false) else false,
                    failureSummary = "Vault storage moved inside TwinSpace's private folder so Android won't wipe it on reboot — run the check and reboot verify once."
                )
            }
            ProbeGateState(
                cePassed = obj.optBoolean("cePassed", false),
                dePassed = obj.optBoolean("dePassed", false),
                extPassed = obj.optBoolean("extPassed", false),
                exchangeSupportedCe = obj.optBoolean("exchangeSupportedCe", false),
                exchangeSupportedDe = obj.optBoolean("exchangeSupportedDe", false),
                exchangeSupportedExt = obj.optBoolean("exchangeSupportedExt", false),
                rebootVerified = obj.optBoolean("rebootVerified", false),
                ceRebootOk = obj.optBoolean("ceRebootOk", false),
                deRebootOk = obj.optBoolean("deRebootOk", false),
                extRebootOk = obj.optBoolean("extRebootOk", false),
                bindMountPassed = if (bindPathMatches) obj.optBoolean("bindMountPassed", false) else false,
                bindMountExtPassed = if (bindPathMatches) obj.optBoolean("bindMountExtPassed", false) else false,
                bindRebootOk = if (bindPathMatches) obj.optBoolean("bindRebootOk", false) else false,
                checkedAtMs = obj.optLong("checkedAtMs", 0L),
                failureSummary = obj.optString("failureSummary", "")
            )
        }.getOrDefault(ProbeGateState())
    }

    private fun saveProbeGateAtomic(context: Context, gate: ProbeGateState) {
        val dir = context.noBackupFilesDir
        if (!dir.exists()) dir.mkdirs()
        val json = JSONObject().apply {
            put("ceVaultPath", VaultPaths.DEFAULT.ceVault)
            put("deVaultPath", VaultPaths.DEFAULT.deVault)
            put("bindVaultPath", VaultPaths.DEFAULT.bindVault)
            put("cePassed", gate.cePassed)
            put("dePassed", gate.dePassed)
            put("extPassed", gate.extPassed)
            put("exchangeSupportedCe", gate.exchangeSupportedCe)
            put("exchangeSupportedDe", gate.exchangeSupportedDe)
            put("exchangeSupportedExt", gate.exchangeSupportedExt)
            put("rebootVerified", gate.rebootVerified)
            put("ceRebootOk", gate.ceRebootOk)
            put("deRebootOk", gate.deRebootOk)
            put("extRebootOk", gate.extRebootOk)
            put("bindMountPassed", gate.bindMountPassed)
            put("bindMountExtPassed", gate.bindMountExtPassed)
            put("bindRebootOk", gate.bindRebootOk)
            put("checkedAtMs", gate.checkedAtMs)
            put("failureSummary", gate.failureSummary)
        }.toString(2)

        val tmp = File(dir, "$PROBE_GATE_FILE_NAME.tmp")
        val target = probeGateFile(context)
        FileOutputStream(tmp).use { fos ->
            fos.write(json.toByteArray(Charsets.UTF_8))
            fos.fd.sync()
        }
        check(tmp.renameTo(target)) { "Failed to atomically save probe gate" }
    }

    private fun saveProbeGateFromReport(context: Context, report: CompatibilityProbeReport) {
        val existing = loadProbeGate(context)
        val cePair = report.pairs.firstOrNull { it.key == "ce" }
        val dePair = report.pairs.firstOrNull { it.key == "de" }
        val extPair = report.pairs.firstOrNull { it.key == "ext" }
        val bindPair = report.pairs.firstOrNull { it.key == "bind" }

        val cePassed = cePair != null && cePair.sameDevice && cePair.plainRenameOk && cePair.noReplaceOk && cePair.cleanupOk
        val dePassed = dePair != null && dePair.sameDevice && dePair.plainRenameOk && dePair.noReplaceOk && dePair.cleanupOk
        val extPassed = extPair != null && extPair.sameDevice && extPair.plainRenameOk && extPair.noReplaceOk && extPair.cleanupOk
        val bindPassed = report.bindMountPassed
        val bindExtPassed = report.bindMountExtPassed

        val rv = report.rebootVerify
        val rebootVerified = if (rv != null && rv.didReboot) true else existing.rebootVerified
        val ceRebootOk = if (rv != null && rv.didReboot) {
            rv.entries.firstOrNull { it.key == "ce" }?.status == ProbeStatus.PASS
        } else {
            existing.ceRebootOk
        }
        val deRebootOk = if (rv != null && rv.didReboot) {
            rv.entries.firstOrNull { it.key == "de" }?.status == ProbeStatus.PASS
        } else {
            existing.deRebootOk
        }
        val extRebootOk = if (rv != null && rv.didReboot) {
            rv.entries.firstOrNull { it.key == "ext" }?.status == ProbeStatus.PASS
        } else {
            existing.extRebootOk
        }
        val bindRebootOk = if (rv != null && rv.didReboot) {
            rv.entries.firstOrNull { it.key == "bind" }?.status == ProbeStatus.PASS
        } else {
            existing.bindRebootOk
        }

        val failures = buildList {
            if (!bindPassed) add("BIND: ${bindPair?.failureReason ?: "failed"}")
            if (!cePassed) add("CE: ${cePair?.failureReason ?: "failed"}")
            if (!dePassed) add("DE: ${dePair?.failureReason ?: "failed"}")
            if (!extPassed) add("EXT: ${extPair?.failureReason ?: "failed"}")
        }.joinToString("; ")

        saveProbeGateAtomic(
            context,
            ProbeGateState(
                cePassed = cePassed,
                dePassed = dePassed,
                extPassed = extPassed,
                exchangeSupportedCe = cePair?.exchangeOk == true,
                exchangeSupportedDe = dePair?.exchangeOk == true,
                exchangeSupportedExt = extPair?.exchangeOk == true,
                rebootVerified = rebootVerified,
                ceRebootOk = ceRebootOk,
                deRebootOk = deRebootOk,
                extRebootOk = extRebootOk,
                bindMountPassed = bindPassed,
                bindMountExtPassed = bindExtPassed,
                bindRebootOk = bindRebootOk,
                checkedAtMs = report.timestampMs,
                failureSummary = failures
            )
        )
    }

    private fun updateProbeGateWithReboot(context: Context, rv: RebootVerifyReport) {
        val existing = loadProbeGate(context)
        if (!rv.didReboot) return
        val bindRebootOk = rv.entries.firstOrNull { it.key == "bind" }?.status == ProbeStatus.PASS
        val ceRebootOk = rv.entries.firstOrNull { it.key == "ce" }?.status == ProbeStatus.PASS
        val deRebootOk = rv.entries.firstOrNull { it.key == "de" }?.status == ProbeStatus.PASS
        val extRebootOk = rv.entries.firstOrNull { it.key == "ext" }?.status == ProbeStatus.PASS
        val failures = buildList {
            if (!bindRebootOk) add("BIND reboot: ${rv.entries.firstOrNull { it.key == "bind" }?.detail ?: "missing"}")
            if (!ceRebootOk) add("CE reboot: ${rv.entries.firstOrNull { it.key == "ce" }?.detail ?: "missing"}")
            if (!deRebootOk) add("DE reboot: ${rv.entries.firstOrNull { it.key == "de" }?.detail ?: "missing"}")
            if (!extRebootOk) add("EXT reboot: ${rv.entries.firstOrNull { it.key == "ext" }?.detail ?: "missing"}")
        }.joinToString("; ")

        saveProbeGateAtomic(
            context,
            existing.copy(
                rebootVerified = true,
                ceRebootOk = ceRebootOk,
                deRebootOk = deRebootOk,
                extRebootOk = extRebootOk,
                bindRebootOk = bindRebootOk,
                checkedAtMs = rv.checkedAtMs,
                failureSummary = failures.ifBlank { existing.failureSummary }
            )
        )
    }

    private fun probeBindMountPair(context: Context, service: ITwinSpaceRoot): Pair<ProbePairReport, Boolean> {
        val nonce = UUID.randomUUID().toString().replace("-", "").take(10)
        val srcParent = VaultPaths.DEFAULT.bindVault
        val tgtParent = context.noBackupFilesDir.absolutePath
        val steps = mutableListOf<ProbeStepResult>()
        val createdFiles = mutableListOf<String>()
        val createdDirs = mutableListOf<String>()
        var createdSrcParent = false
        var createdExtParent = false

        var srcParentStat = statOf(service, srcParent)
        var tgtParentStat = statOf(service, tgtParent)

        fun buildParentInfo(label: String, path: String, created: Boolean, stat: StatSnapshot): ParentInfo {
            val fs = if (stat.exists) fsTypeOf(service, path) else "unavailable"
            val ctx = if (stat.exists) service.getSelinuxContext(path).ifBlank { "(none)" } else "(none)"
            return ParentInfo(
                label = label,
                path = path,
                createdByProbe = created,
                stat = stat,
                fsType = fs,
                selinuxContext = ctx
            )
        }

        fun cleanupAll(mountedTgt: String?, extMountedTgt: String?): Pair<Boolean, String> {
            val issues = mutableListOf<String>()
            if (mountedTgt != null) service.unmountNamespaces(mountedTgt, true, false)
            if (extMountedTgt != null) service.unmountNamespaces(extMountedTgt, false, true)
            for (f in createdFiles.asReversed()) {
                val st = statOf(service, f)
                if (st.exists) {
                    val rc = service.unlinkFile(f)
                    if (rc != 0) issues += "unlink $f: ${service.getErrnoName(rc)}"
                }
            }
            for (d in createdDirs.asReversed()) {
                val st = statOf(service, d)
                if (st.exists) {
                    val rc = service.rmdirEmpty(d)
                    if (rc != 0) issues += "rmdir $d: ${service.getErrnoName(rc)}"
                }
            }
            if (createdSrcParent && service.countDirEntries(srcParent) == 0) {
                val rc = service.rmdirEmpty(srcParent)
                if (rc != 0) issues += "rmdir $srcParent: ${service.getErrnoName(rc)}"
            }
            if (createdExtParent && service.countDirEntries(VaultPaths.DEFAULT.extVault) == 0) {
                val rc = service.rmdirEmpty(VaultPaths.DEFAULT.extVault)
                if (rc != 0) issues += "rmdir ${VaultPaths.DEFAULT.extVault}: ${service.getErrnoName(rc)}"
            }
            return if (issues.isEmpty()) true to "All bind-mount dummy folders unmounted and removed cleanly."
            else false to issues.joinToString("; ")
        }

        if (!srcParentStat.exists) {
            val mkErr = service.mkdirSingle(srcParent, 0b111_001_001)
            if (mkErr != 0) {
                val reason = "Cannot create bind vault $srcParent: ${service.getErrnoName(mkErr)}"
                steps += ProbeStepResult("bind_mkdir_parent", "Create bind vault parent", srcParent, "mkdir(0711)", ProbeStatus.FAIL, mkErr, service.getErrnoName(mkErr), detail = reason)
                val (cleanOk, cleanDetail) = cleanupAll(null, null)
                return ProbePairReport("bind", "Safe Bind-Mount ($srcParent → Zygote)", buildParentInfo("Bind target parent", tgtParent, false, tgtParentStat), buildParentInfo("Bind vault parent", srcParent, false, srcParentStat), sameDevice = false, plainRenameOk = false, noReplaceOk = false, exchangeOk = false, cleanupOk = cleanOk, cleanupDetail = cleanDetail, overallStatus = ProbeStatus.FAIL, failureReason = reason, steps = steps) to false
            }
            createdSrcParent = true
            service.lchownNoFollow(srcParent, 0, 0)
            service.chmodNoFollow(srcParent, 0b111_001_001)
            service.fsyncDir(srcParent)
            srcParentStat = statOf(service, srcParent)
        }
        tgtParentStat = statOf(service, tgtParent)

        if (srcParentStat.isSymlink || !tgtParentStat.exists || tgtParentStat.isSymlink) {
            val reason = "Bind vault or target parent invalid (symlink or missing)"
            val (cleanOk, cleanDetail) = cleanupAll(null, null)
            return ProbePairReport("bind", "Safe Bind-Mount ($srcParent → Zygote)", buildParentInfo("Bind target parent", tgtParent, false, tgtParentStat), buildParentInfo("Bind vault parent", srcParent, createdSrcParent, srcParentStat), sameDevice = false, plainRenameOk = false, noReplaceOk = false, exchangeOk = false, cleanupOk = cleanOk, cleanupDetail = cleanDetail, overallStatus = ProbeStatus.FAIL, failureReason = reason, steps = steps) to false
        }

        val srcDummy = "$srcParent/.twinspace_bind_src_$nonce"
        val tgtDummy = "$tgtParent/.twinspace_bind_tgt_$nonce"
        val srcFile = "$srcDummy/marker.txt"
        val tgtFile = "$tgtDummy/marker.txt"
        val mkSrc = service.mkdirSingle(srcDummy, 0b111_000_000)
        val mkTgt = service.mkdirSingle(tgtDummy, 0b111_000_000)
        if (mkSrc == 0) createdDirs += srcDummy
        if (mkTgt == 0) createdDirs += tgtDummy
        val wfSrc = if (mkSrc == 0) service.createFileExclusive(srcFile, "SRC_$nonce".toByteArray(), 0b110_000_000) else mkSrc
        val wfTgt = if (mkTgt == 0) service.createFileExclusive(tgtFile, "TGT_$nonce".toByteArray(), 0b110_000_000) else mkTgt
        if (wfSrc == 0) createdFiles += srcFile
        if (wfTgt == 0) createdFiles += tgtFile

        if (mkSrc != 0 || mkTgt != 0 || wfSrc != 0 || wfTgt != 0) {
            val reason = "Could not create bind dummy dirs/files (mkSrc=$mkSrc mkTgt=$mkTgt wfSrc=$wfSrc wfTgt=$wfTgt)"
            val (cleanOk, cleanDetail) = cleanupAll(null, null)
            return ProbePairReport("bind", "Safe Bind-Mount ($srcParent → Zygote)", buildParentInfo("Bind target parent", tgtParent, false, tgtParentStat), buildParentInfo("Bind vault parent", srcParent, createdSrcParent, srcParentStat), sameDevice = false, plainRenameOk = false, noReplaceOk = false, exchangeOk = false, cleanupOk = cleanOk, cleanupDetail = cleanDetail, overallStatus = ProbeStatus.FAIL, failureReason = reason, steps = steps) to false
        }

        val srcStat = statOf(service, srcDummy)
        val tgtStat = statOf(service, tgtDummy)
        val mRc = service.bindMountNamespaces(srcDummy, tgtDummy, true, false)
        val zygAfterMountRaw = service.statInZygote(tgtDummy)
        val zygMountErr = zygAfterMountRaw.getOrElse(0) { NativeFs.ERRNO_EINVAL.toLong() }.toInt()
        val zygMountDev = zygAfterMountRaw.getOrElse(1) { 0L }
        val zygMountIno = zygAfterMountRaw.getOrElse(2) { 0L }
        val mountOk = mRc == 0 && zygMountErr == 0 && zygMountDev == srcStat.dev && zygMountIno == srcStat.ino
        steps += ProbeStepResult(
            id = "bind_zygote_mount",
            title = "Bind-mount into Zygote namespaces",
            direction = "$srcParent → Zygote",
            operation = "setns + mount(MS_BIND)",
            status = if (mountOk) ProbeStatus.PASS else ProbeStatus.FAIL,
            errno = if (mRc != 0) mRc else zygMountErr,
            errnoName = if (mountOk) "OK" else service.getErrnoName(if (mRc != 0) mRc else zygMountErr),
            srcBeforeDev = srcStat.dev,
            srcBeforeIno = srcStat.ino,
            dstAfterDev = if (zygMountErr == 0) zygMountDev else null,
            dstAfterIno = if (zygMountErr == 0) zygMountIno else null,
            detail = if (mountOk) "Zygote namespace sees source dev+inode" else "Mount mismatch (mRc=$mRc, zygErr=$zygMountErr, zygIno=$zygMountIno expected=${srcStat.ino})"
        )

        val uRc = service.unmountNamespaces(tgtDummy, true, false)
        val zygAfterUnmountRaw = service.statInZygote(tgtDummy)
        val zygUnErr = zygAfterUnmountRaw.getOrElse(0) { NativeFs.ERRNO_EINVAL.toLong() }.toInt()
        val zygUnDev = zygAfterUnmountRaw.getOrElse(1) { 0L }
        val zygUnIno = zygAfterUnmountRaw.getOrElse(2) { 0L }
        val unmountOk = uRc == 0 && zygUnErr == 0 && zygUnDev == tgtStat.dev && zygUnIno == tgtStat.ino
        steps += ProbeStepResult(
            id = "bind_zygote_unmount",
            title = "Unmount back to original folder",
            direction = "Zygote → Main",
            operation = "setns + umount2",
            status = if (unmountOk) ProbeStatus.PASS else ProbeStatus.FAIL,
            errno = if (uRc != 0) uRc else zygUnErr,
            errnoName = if (unmountOk) "OK" else service.getErrnoName(if (uRc != 0) uRc else zygUnErr),
            srcBeforeDev = tgtStat.dev,
            srcBeforeIno = tgtStat.ino,
            dstAfterDev = if (zygUnErr == 0) zygUnDev else null,
            dstAfterIno = if (zygUnErr == 0) zygUnIno else null,
            detail = if (unmountOk) "Zygote reverted cleanly to original inode" else "Unmount mismatch (rc=$uRc, zygIno=$zygUnIno expected=${tgtStat.ino})"
        )

        // Optional external bind-mount check (Android/data)
        var bindExtOk = false
        val extLiveStat = statOf(service, VaultPaths.DEFAULT.liveExtRoot)
        if (extLiveStat.exists && !extLiveStat.isSymlink) {
            val extParentStat = statOf(service, VaultPaths.DEFAULT.extVault)
            if (!extParentStat.exists) {
                if (service.mkdirSingle(VaultPaths.DEFAULT.extVault, 0b111_000_000) == 0) {
                    createdExtParent = true
                }
            }
            val extSrc = "${VaultPaths.DEFAULT.extVault}/.twinspace_bind_ext_src_$nonce"
            val extTgt = "${VaultPaths.DEFAULT.liveExtRoot}/.twinspace_bind_ext_tgt_$nonce"
            if (service.mkdirSingle(extSrc, 0b111_111_001) == 0) createdDirs += extSrc
            if (service.mkdirSingle(extTgt, 0b111_111_001) == 0) createdDirs += extTgt
            val extSrcSt = statOf(service, extSrc)
            val extTgtSt = statOf(service, extTgt)
            if (extSrcSt.exists && !extSrcSt.isSymlink && extTgtSt.exists && !extTgtSt.isSymlink) {
                val emRc = service.bindMountNamespaces(extSrc, extTgt, false, true)
                val euRc = service.unmountNamespaces(extTgt, false, true)
                bindExtOk = emRc == 0 && euRc == 0
                steps += ProbeStepResult(
                    id = "bind_ext_mount",
                    title = "Optional external bind-mount (Android/data)",
                    direction = "extVault → MediaProvider/vold",
                    operation = "setns + mount(MS_BIND)",
                    status = if (bindExtOk) ProbeStatus.PASS else ProbeStatus.SKIPPED,
                    errno = emRc,
                    errnoName = service.getErrnoName(emRc),
                    detail = if (bindExtOk) "External bind-mount + unmount succeeded" else "External bind-mount unavailable (${service.getErrnoName(emRc)}); CE/DE switching still works"
                )
            }
        }

        val (cleanOk, cleanDetail) = cleanupAll(tgtDummy, "${VaultPaths.DEFAULT.liveExtRoot}/.twinspace_bind_ext_tgt_$nonce")
        val overallPass = mountOk && unmountOk && cleanOk
        val failureReason = when {
            !mountOk -> "Bind-mount did not propagate into Zygote namespaces"
            !unmountOk -> "Unmount did not revert Zygote namespaces cleanly"
            !cleanOk -> "Cleanup incomplete: $cleanDetail"
            else -> null
        }

        return ProbePairReport(
            key = "bind",
            title = "Safe Bind-Mount ($srcParent → Zygote)",
            appParent = buildParentInfo("App parent", tgtParent, false, tgtParentStat),
            vaultParent = buildParentInfo("Bind vault", srcParent, createdSrcParent, srcParentStat),
            sameDevice = true,
            plainRenameOk = mountOk,
            noReplaceOk = unmountOk,
            exchangeOk = bindExtOk,
            cleanupOk = cleanOk,
            cleanupDetail = cleanDetail,
            overallStatus = if (overallPass) ProbeStatus.PASS else ProbeStatus.FAIL,
            failureReason = failureReason,
            steps = steps
        ) to bindExtOk
    }

    // ---- Plain-text Copyable Report ----

    fun formatReport(report: CompatibilityProbeReport): String = buildString {
        val fmt = SimpleDateFormat("yyyy-MM-dd HH:mm:ss z", Locale.US)
        appendLine("=== TwinSpace Milestone 2 Compatibility Probe ===")
        appendLine("Timestamp: ${fmt.format(Date(report.timestampMs))}")
        appendLine("Overall: ${if (report.allPairsPassed) "PASS" else "FAIL — DO NOT ENABLE SWITCHING"}")
        appendLine("Safety: Dummy folders only. Real app data and /data/adb/twinspace were NOT touched.")
        appendLine()
        appendLine("[Environment]")
        appendLine("Android: ${report.androidVersion}")
        appendLine("Root: ${report.rootProvider} (RootService euid=${report.serviceUid})")
        appendLine("ABI: ${report.abiInfo}")
        appendLine("SELinux: ${report.selinuxEnforce}")
        appendLine("Kernel: ${report.kernelVersion}")
        appendLine("Boot ID: ${report.bootId}")
        if (report.mountSummary.isNotBlank()) {
            appendLine()
            appendLine("[Mounts (/data & /data/media)]")
            appendLine(report.mountSummary)
        }
        appendLine()

        for (pair in report.pairs) {
            appendLine("[${pair.key.uppercase(Locale.US)}] ${pair.title}")
            appendLine("  Status: ${pair.overallStatus}")
            pair.failureReason?.let { appendLine("  Reason: $it") }
            appendLine("  App parent:   ${pair.appParent.path} | dev=${pair.appParent.stat.dev} ino=${pair.appParent.stat.ino} mode=${pair.appParent.stat.modeOctal} uid=${pair.appParent.stat.uid}:${pair.appParent.stat.gid} fs=${pair.appParent.fsType} ctx=${pair.appParent.selinuxContext}")
            appendLine("  Vault parent: ${pair.vaultParent.path} | dev=${pair.vaultParent.stat.dev} ino=${pair.vaultParent.stat.ino} mode=${pair.vaultParent.stat.modeOctal} uid=${pair.vaultParent.stat.uid}:${pair.vaultParent.stat.gid} fs=${pair.vaultParent.fsType} ctx=${pair.vaultParent.selinuxContext} (createdByProbe=${pair.vaultParent.createdByProbe})")
            if (pair.key == "bind") {
                appendLine("  Flags: mountZygote=${pair.plainRenameOk} unmountZygote=${pair.noReplaceOk} extBind=${pair.exchangeOk} cleanup=${pair.cleanupOk}")
            } else {
                appendLine("  Flags: sameDev=${pair.sameDevice} plain=${pair.plainRenameOk} noReplace=${pair.noReplaceOk} exchange=${pair.exchangeOk} cleanup=${pair.cleanupOk}")
            }
            for (s in pair.steps) {
                val devIno = buildString {
                    if (s.srcBeforeDev != null && s.srcBeforeIno != null) {
                        append(" before=(dev=${s.srcBeforeDev},ino=${s.srcBeforeIno})")
                    }
                    if (s.dstAfterDev != null && s.dstAfterIno != null) {
                        append(" after=(dev=${s.dstAfterDev},ino=${s.dstAfterIno})")
                    }
                }
                appendLine("    - [${s.status}] ${s.title} | ${s.direction} | ${s.operation} | errno=${s.errno} (${s.errnoName})$devIno | ${s.detail}")
            }
            appendLine("  Cleanup: ${pair.cleanupDetail}")
            appendLine()
        }

        report.rebootVerify?.let { rv ->
            appendLine("[Reboot Persistence Check]")
            appendLine("  Prepared Boot ID: ${rv.preparedBootId}")
            appendLine("  Current  Boot ID: ${rv.currentBootId}")
            appendLine("  Device rebooted:  ${rv.didReboot}")
            for (e in rv.entries) {
                appendLine("    - [${e.status}] ${e.label} (${e.sentinelDirPath}) | expected=(dev=${e.expectedDev},ino=${e.expectedIno}) actual=(dev=${e.actualDev},ino=${e.actualIno}) | ${e.detail}")
            }
        } ?: run {
            appendLine("[Reboot Persistence Check]")
            appendLine("  Not prepared yet.")
        }
    }
}
