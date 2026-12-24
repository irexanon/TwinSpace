package com.example.domain

import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream

class RecoveryGuardTest {

    private val fullGate = ProbeGateState(
        cePassed = true,
        dePassed = true,
        extPassed = true,
        exchangeSupportedCe = true,
        exchangeSupportedDe = true,
        exchangeSupportedExt = true,
        rebootVerified = true,
        ceRebootOk = true,
        deRebootOk = true,
        extRebootOk = true,
        bindMountPassed = true,
        bindMountExtPassed = true,
        bindRebootOk = true
    )

    private data class Env(
        val fs: FakeFileSystem,
        val paths: VaultPaths,
        val lock: Mutex,
        val journal: JournalStore,
        val meta: MetadataStore,
        val trash: TrashManager,
        val recovery: RecoveryEngine,
        val machine: SwitchStateMachine,
        val duplicate: DuplicateEngine,
        val backup: BackupEngine,
        val migration: MigrationEngine
    )

    private val pkg = "com.guard.app"
    private val newPkg = "com.other.app"

    private fun createEnv(seedLegacyVault: Boolean = true): Env {
        val fs = FakeFileSystem()
        val paths = VaultPaths.DEFAULT
        val lock = Mutex()
        val journal = JournalStore(fs, paths)
        val meta = MetadataStore(fs, paths)
        val trash = TrashManager(fs, paths)
        val recovery = RecoveryEngine(fs, paths, journal, meta, trash)
        val gateProvider = { fullGate }
        val machine = SwitchStateMachine(fs, paths, lock, journal, meta, trash, recovery, gateProvider)
        val duplicate = DuplicateEngine(fs, paths, lock, journal, meta, recovery, gateProvider)
        val backup = BackupEngine(fs, paths, lock, journal, meta, recovery, gateProvider, kdfIterations = 1_000)
        val migration = MigrationEngine(fs, paths, lock, journal, meta, recovery, gateProvider)

        val uid = 10444
        fs.uids[pkg] = uid
        fs.enabled[pkg] = true
        fs.uids[newPkg] = 10445
        fs.enabled[newPkg] = true

        fs.seedFileText(paths.liveCe(pkg) + "/u.txt", "MAIN_CE", uid)
        fs.seedFileText(paths.liveDe(pkg) + "/d.txt", "MAIN_DE", uid)
        fs.seedFileText(paths.liveExt(pkg) + "/e.txt", "MAIN_EXT", uid)
        fs.seedFileText(paths.slotCe(pkg, "alt") + "/u.txt", "ALT_CE", uid)
        fs.seedFileText(paths.slotDe(pkg, "alt") + "/d.txt", "ALT_DE", uid)
        fs.seedFileText(paths.slotExt(pkg, "alt") + "/e.txt", "ALT_EXT", uid)

        fs.seedFileText(paths.liveCe(newPkg) + "/u.txt", "OTHER_CE", 10445)
        fs.seedFileText(paths.liveDe(newPkg) + "/d.txt", "OTHER_DE", 10445)

        val m = AppMetadata(
            packageName = pkg,
            activeSlotId = "main",
            includeExternalByDefault = true,
            slots = listOf(
                AccountSlot(
                    id = "main",
                    name = "Main",
                    isActive = true,
                    includeExternal = true,
                    lastKnownUid = uid,
                    ceInode = fs.lstat(paths.liveCe(pkg)).toInode(),
                    deInode = fs.lstat(paths.liveDe(pkg)).toInode(),
                    extInode = fs.lstat(paths.liveExt(pkg)).toInode()
                ),
                AccountSlot(
                    id = "alt",
                    name = "Alt",
                    isActive = false,
                    includeExternal = true,
                    lastKnownUid = uid,
                    ceInode = fs.lstat(paths.slotCe(pkg, "alt")).toInode(),
                    deInode = fs.lstat(paths.slotDe(pkg, "alt")).toInode(),
                    extInode = fs.lstat(paths.slotExt(pkg, "alt")).toInode()
                )
            )
        )
        assertEquals(FileSystem.ERR_OK, meta.write(m))

        if (seedLegacyVault) {
            fs.seedFileText(
                paths.legacyMetaFile("com.legacy.app"),
                """{"activeSlotId":"main","slots":[{"id":"main","name":"Main"}]}"""
            )
            fs.seedFileText(paths.legacySlotDir("com.legacy.app", "work") + "/ce/x.txt", "LEGACY")
        }
        return Env(fs, paths, lock, journal, meta, trash, recovery, machine, duplicate, backup, migration)
    }

    private fun seedTrashItem(env: Env, trashId: String = "trash_1000_deadbeef"): TrashItem {
        val item = TrashItem(
            trashId = trashId,
            origin = TrashOrigin.DELETED_ACCOUNT,
            packageName = pkg,
            slotId = "old_slot",
            displayName = "Old Slot",
            hasCe = true,
            hasDe = true,
            hasExt = false,
            sizeBytes = 64L,
            createdAtMs = 1_000L,
            expiresAtMs = 2_000L
        )
        env.fs.seedFileText("${env.paths.trashDirCe(trashId)}/data/u.txt", "TRASH_CE", 10444)
        env.fs.seedFileText("${env.paths.trashDirDe(trashId)}/data/d.txt", "TRASH_DE", 10444)
        assertEquals(FileSystem.ERR_OK, env.trash.writeTrashManifest(item))
        return item
    }

    private fun seedPausedSwitchJournal(env: Env): ByteArray {
        val ceLiveIno = env.fs.lstat(env.paths.liveCe(pkg)).toInode()
        val deLiveIno = env.fs.lstat(env.paths.liveDe(pkg)).toInode()
        val extLiveIno = env.fs.lstat(env.paths.liveExt(pkg)).toInode()
        val ceAltIno = env.fs.lstat(env.paths.slotCe(pkg, "alt")).toInode()
        val deAltIno = env.fs.lstat(env.paths.slotDe(pkg, "alt")).toInode()
        val extAltIno = env.fs.lstat(env.paths.slotExt(pkg, "alt")).toInode()

        val entry = JournalEntry(
            opId = "paused_sw_001",
            operation = JournalOperation.SWITCH,
            packageName = pkg,
            fromSlotId = "main",
            toSlotId = "alt",
            phase = "PARKED",
            wasEnabledBefore = true,
            swapExt = true,
            exchangeSupported = true,
            capturedUid = 10444,
            liveCeInodeBefore = ceLiveIno,
            liveDeInodeBefore = deLiveIno,
            liveExtInodeBefore = extLiveIno,
            targetCeInodeBefore = ceAltIno,
            targetDeInodeBefore = deAltIno,
            targetExtInodeBefore = extAltIno
        )
        assertEquals(FileSystem.ERR_OK, env.journal.write(entry))
        // Inject conflict: parkedFrom ALSO exists alongside live -> ScopeState.UNKNOWN -> recovery pauses & preserves journal.
        env.fs.seedFileText(env.paths.slotCe(pkg, "main") + "/conflict.txt", "CONFLICT", 10444)
        return env.fs.readFileNoFollow(env.paths.journalFile())!!
    }

    private fun seedCorruptJournal(env: Env, bytes: ByteArray = "{corrupt-truncated-json".toByteArray()): ByteArray {
        assertEquals(FileSystem.ERR_OK, env.fs.mkdirsNoFollow(env.paths.ceVault, 0b111_000_000))
        assertEquals(FileSystem.ERR_OK, env.fs.writeFileAtomic(env.paths.journalFile(), bytes, 0b110_000_000))
        return bytes
    }

    private fun snapshotFs(fs: FakeFileSystem): Map<String, Pair<FileInode?, String?>> =
        fs.allPaths().associateWith { p -> fs.lstat(p).toInode() to fs.readTextOrNull(p) }

    private fun resetCallCounters(fs: FakeFileSystem) {
        fs.resetMutationCounter()
        fs.disableCalls.set(0)
        fs.enableCalls.set(0)
        fs.renameCalls.set(0)
        fs.lchownCalls.set(0)
        fs.setCtxCalls.set(0)
        fs.forceStopCalls.set(0)
    }

    private fun assertRecoveryNeededAbort(
        env: Env,
        expectedJournalBytes: ByteArray,
        beforeSnap: Map<String, Pair<FileInode?, String?>>,
        res: EngineResult<*>,
        label: String,
        allowForceStopFromRecoveryAttempt: Boolean
    ) {
        assertTrue("$label: expected EngineResult.Err, got $res", res is EngineResult.Err)
        val err = res as EngineResult.Err
        assertEquals("$label: wrong error title", "Recovery needed", err.title)
        assertNotNull("$label: diagnosticReport must be non-null", err.diagnosticReport)
        assertTrue(
            "$label: diagnosticReport must contain header: ${err.diagnosticReport}",
            err.diagnosticReport!!.contains("TwinSpace Recovery Diagnostic Report")
        )
        assertEquals("$label: expected zero fs mutations", 0, env.fs.mutationCount)
        assertEquals("$label: expected zero disableCalls", 0, env.fs.disableCalls.get())
        assertEquals("$label: expected zero enableCalls", 0, env.fs.enableCalls.get())
        assertEquals("$label: expected zero renameCalls", 0, env.fs.renameCalls.get())
        if (!allowForceStopFromRecoveryAttempt) {
            assertEquals("$label: expected zero forceStopCalls", 0, env.fs.forceStopCalls.get())
        }
        assertArrayEquals(
            "$label: journal bytes must remain untouched",
            expectedJournalBytes,
            env.fs.readFileNoFollow(env.paths.journalFile())
        )
        assertEquals("$label: filesystem snapshot must remain completely unchanged", beforeSnap, snapshotFs(env.fs))
    }

    private fun exerciseAllEntryPoints(setup: (Env) -> ByteArray, allowForceStopFromRecoveryAttempt: Boolean) = runBlocking {
        // Build a valid backup archive once in a clean env so restoreBackupToNewSlot has a real stream to pass.
        val validBackupBytes = run {
            val clean = createEnv(seedLegacyVault = false)
            val baos = ByteArrayOutputStream()
            val exp = clean.backup.exportBackup(pkg, "alt", "secret123".toCharArray(), baos)
            assertTrue(exp is EngineResult.Ok)
            baos.toByteArray()
        }

        // 0. SwitchStateMachine.recover() reports recoveryNeeded + diagnosticReport
        run {
            val env = createEnv()
            val expectedBytes = setup(env)
            val beforeSnap = snapshotFs(env.fs)
            resetCallCounters(env.fs)
            val r = env.machine.recover() as EngineResult.Ok
            assertFalse(r.value.didRecover)
            assertTrue("recover() must set recoveryNeeded=true", r.value.recoveryNeeded)
            assertNotNull("recover() must attach diagnosticReport", r.value.diagnosticReport)
            assertEquals(0, env.fs.mutationCount)
            assertEquals(beforeSnap, snapshotFs(env.fs))
            assertArrayEquals(expectedBytes, env.fs.readFileNoFollow(env.paths.journalFile()))
        }

        // 1. enrollApp
        run {
            val env = createEnv()
            val expectedBytes = setup(env)
            val beforeSnap = snapshotFs(env.fs)
            resetCallCounters(env.fs)
            val res = env.machine.enrollApp(newPkg, includeExternalDefault = false)
            assertRecoveryNeededAbort(env, expectedBytes, beforeSnap, res, "enrollApp", allowForceStopFromRecoveryAttempt)
        }

        // 2. createFreshAccount
        run {
            val env = createEnv()
            val expectedBytes = setup(env)
            val beforeSnap = snapshotFs(env.fs)
            resetCallCounters(env.fs)
            val res = env.machine.createFreshAccount(pkg, "Fresh", "green", false)
            assertRecoveryNeededAbort(env, expectedBytes, beforeSnap, res, "createFreshAccount", allowForceStopFromRecoveryAttempt)
        }

        // 3. updateAccountAppearance
        run {
            val env = createEnv()
            val expectedBytes = setup(env)
            val beforeSnap = snapshotFs(env.fs)
            resetCallCounters(env.fs)
            val res = env.machine.updateAccountAppearance(pkg, "alt", "Renamed", "pink")
            assertRecoveryNeededAbort(env, expectedBytes, beforeSnap, res, "updateAccountAppearance", allowForceStopFromRecoveryAttempt)
        }

        // 4. switchAccount
        run {
            val env = createEnv()
            val expectedBytes = setup(env)
            val beforeSnap = snapshotFs(env.fs)
            resetCallCounters(env.fs)
            val res = env.machine.switchAccount(pkg, "alt", launchAfter = false)
            assertRecoveryNeededAbort(env, expectedBytes, beforeSnap, res, "switchAccount", allowForceStopFromRecoveryAttempt)
        }

        // 4b. returnToMain
        run {
            val env = createEnv()
            val expectedBytes = setup(env)
            val beforeSnap = snapshotFs(env.fs)
            resetCallCounters(env.fs)
            val res = env.machine.returnToMain(pkg)
            assertRecoveryNeededAbort(env, expectedBytes, beforeSnap, res, "returnToMain", allowForceStopFromRecoveryAttempt)
        }

        // 5. resetAccount
        run {
            val env = createEnv()
            val expectedBytes = setup(env)
            val beforeSnap = snapshotFs(env.fs)
            resetCallCounters(env.fs)
            val res = env.machine.resetAccount(pkg, "alt")
            assertRecoveryNeededAbort(env, expectedBytes, beforeSnap, res, "resetAccount", allowForceStopFromRecoveryAttempt)
        }

        // 6. deleteParkedAccount
        run {
            val env = createEnv()
            val expectedBytes = setup(env)
            val beforeSnap = snapshotFs(env.fs)
            resetCallCounters(env.fs)
            val res = env.machine.deleteParkedAccount(pkg, "alt")
            assertRecoveryNeededAbort(env, expectedBytes, beforeSnap, res, "deleteParkedAccount", allowForceStopFromRecoveryAttempt)
        }

        // 7a. removeAppKeepAccount (keeping active slot -> skips switchAccount)
        run {
            val env = createEnv()
            val expectedBytes = setup(env)
            val beforeSnap = snapshotFs(env.fs)
            resetCallCounters(env.fs)
            val res = env.machine.removeAppKeepAccount(pkg, "main")
            assertRecoveryNeededAbort(env, expectedBytes, beforeSnap, res, "removeAppKeepAccount(active)", allowForceStopFromRecoveryAttempt)
        }

        // 7b. removeAppKeepAccount (keeping parked slot)
        run {
            val env = createEnv()
            val expectedBytes = setup(env)
            val beforeSnap = snapshotFs(env.fs)
            resetCallCounters(env.fs)
            val res = env.machine.removeAppKeepAccount(pkg, "alt")
            assertRecoveryNeededAbort(env, expectedBytes, beforeSnap, res, "removeAppKeepAccount(parked)", allowForceStopFromRecoveryAttempt)
        }

        // 8. DuplicateEngine.duplicateAccount
        run {
            val env = createEnv()
            val expectedBytes = setup(env)
            val beforeSnap = snapshotFs(env.fs)
            resetCallCounters(env.fs)
            val res = env.duplicate.duplicateAccount(pkg, "alt", "Clone", "teal", true)
            assertRecoveryNeededAbort(env, expectedBytes, beforeSnap, res, "duplicateAccount", allowForceStopFromRecoveryAttempt)
        }

        // 9. BackupEngine.exportBackup
        run {
            val env = createEnv()
            val expectedBytes = setup(env)
            val beforeSnap = snapshotFs(env.fs)
            resetCallCounters(env.fs)
            val pw = "secret123".toCharArray()
            val res = env.backup.exportBackup(pkg, "alt", pw, ByteArrayOutputStream())
            assertTrue("Password must be zeroed on abort", pw.all { it == '\u0000' })
            assertRecoveryNeededAbort(env, expectedBytes, beforeSnap, res, "exportBackup", allowForceStopFromRecoveryAttempt)
        }

        // 10. BackupEngine.restoreBackupToNewSlot
        run {
            val env = createEnv()
            val expectedBytes = setup(env)
            val beforeSnap = snapshotFs(env.fs)
            resetCallCounters(env.fs)
            val pw = "secret123".toCharArray()
            val res = env.backup.restoreBackupToNewSlot(pw, ByteArrayInputStream(validBackupBytes))
            assertTrue("Password must be zeroed on abort", pw.all { it == '\u0000' })
            assertRecoveryNeededAbort(env, expectedBytes, beforeSnap, res, "restoreBackupToNewSlot", allowForceStopFromRecoveryAttempt)
        }

        // 11. MigrationEngine.runManualMigration
        run {
            val env = createEnv()
            val expectedBytes = setup(env)
            val beforeSnap = snapshotFs(env.fs)
            resetCallCounters(env.fs)
            val res = env.migration.runManualMigration()
            assertRecoveryNeededAbort(env, expectedBytes, beforeSnap, res, "runManualMigration", allowForceStopFromRecoveryAttempt)
        }

        // 12. SwitchStateMachine.restoreTrashItem
        run {
            val env = createEnv()
            val item = seedTrashItem(env)
            val expectedBytes = setup(env)
            val beforeSnap = snapshotFs(env.fs)
            resetCallCounters(env.fs)
            val res = env.machine.restoreTrashItem(item)
            assertRecoveryNeededAbort(env, expectedBytes, beforeSnap, res, "restoreTrashItem", allowForceStopFromRecoveryAttempt)
        }

        // 13. SwitchStateMachine.deleteTrashForever
        run {
            val env = createEnv()
            val item = seedTrashItem(env)
            val expectedBytes = setup(env)
            val beforeSnap = snapshotFs(env.fs)
            resetCallCounters(env.fs)
            val res = env.machine.deleteTrashForever(item.trashId)
            assertRecoveryNeededAbort(env, expectedBytes, beforeSnap, res, "deleteTrashForever", allowForceStopFromRecoveryAttempt)
        }

        // 14. SwitchStateMachine.emptyTrash
        run {
            val env = createEnv()
            seedTrashItem(env)
            val expectedBytes = setup(env)
            val beforeSnap = snapshotFs(env.fs)
            resetCallCounters(env.fs)
            val res = env.machine.emptyTrash()
            assertRecoveryNeededAbort(env, expectedBytes, beforeSnap, res, "emptyTrash", allowForceStopFromRecoveryAttempt)
        }

        // 15. SwitchStateMachine.purgeExpiredTrashIfSafe
        run {
            val env = createEnv()
            seedTrashItem(env)
            val expectedBytes = setup(env)
            val beforeSnap = snapshotFs(env.fs)
            resetCallCounters(env.fs)
            val res = env.machine.purgeExpiredTrashIfSafe()
            assertRecoveryNeededAbort(env, expectedBytes, beforeSnap, res, "purgeExpiredTrashIfSafe", allowForceStopFromRecoveryAttempt)
        }
    }

    @Test
    fun allEntryPointsAbortWithoutMutationWhenRecoveryPausesAndPreservesJournal() {
        exerciseAllEntryPoints(
            setup = { env -> seedPausedSwitchJournal(env) },
            allowForceStopFromRecoveryAttempt = true
        )
    }

    @Test
    fun allEntryPointsAbortWithoutMutationWhenJournalIsCorrupt() {
        exerciseAllEntryPoints(
            setup = { env -> seedCorruptJournal(env) },
            allowForceStopFromRecoveryAttempt = false
        )
    }

    @Test
    fun unreadableAndSymlinkJournalsBlockOperationsAndReportRecoveryNeeded() = runBlocking {
        // 1. Unreadable regular journal file (e.g. read returns null despite lstat exists)
        run {
            val env = createEnv()
            val expectedBytes = seedCorruptJournal(env, "valid-shape-unreadable".toByteArray())
            env.fs.unreadablePaths += env.paths.journalFile()
            val beforeSnap = snapshotFs(env.fs)
            resetCallCounters(env.fs)

            val rec = env.machine.recover() as EngineResult.Ok
            assertTrue(rec.value.recoveryNeeded)
            assertNotNull(rec.value.diagnosticReport)

            val sw = env.machine.switchAccount(pkg, "alt", false)
            assertTrue(sw is EngineResult.Err)
            val err = sw as EngineResult.Err
            assertEquals("Recovery needed", err.title)
            assertNotNull(err.diagnosticReport)
            assertEquals(0, env.fs.mutationCount)
            assertEquals(beforeSnap, snapshotFs(env.fs))
            env.fs.unreadablePaths.remove(env.paths.journalFile())
            assertArrayEquals(expectedBytes, env.fs.readFileNoFollow(env.paths.journalFile()))
        }

        // 2. Journal missing required fields ("{}") is treated as corrupt, not absent
        run {
            val env = createEnv()
            val expectedBytes = seedCorruptJournal(env, "{}".toByteArray())
            val beforeSnap = snapshotFs(env.fs)
            resetCallCounters(env.fs)

            val sw = env.machine.switchAccount(pkg, "alt", false)
            assertRecoveryNeededAbort(env, expectedBytes, beforeSnap, sw, "emptyJsonJournal", allowForceStopFromRecoveryAttempt = false)
        }

        // 3. Symlink at journal path is treated as corrupt/unreadable
        run {
            val env = createEnv()
            assertEquals(FileSystem.ERR_OK, env.fs.mkdirsNoFollow(env.paths.ceVault, 0b111_000_000))
            env.fs.seedSymlink(env.paths.journalFile(), "/etc/hosts")
            val beforeSnap = snapshotFs(env.fs)
            resetCallCounters(env.fs)

            val res = env.duplicate.duplicateAccount(pkg, "alt", "Clone", "blue", false)
            assertTrue(res is EngineResult.Err)
            val err = res as EngineResult.Err
            assertEquals("Recovery needed", err.title)
            assertNotNull(err.diagnosticReport)
            assertTrue(err.diagnosticReport!!.contains("symlink=true"))
            assertEquals(0, env.fs.mutationCount)
            assertEquals(beforeSnap, snapshotFs(env.fs))
        }
    }

    @Test
    fun journalStoreWriteNeverReplacesDifferentUnfinishedOrCorruptOperation() {
        val env = createEnv()
        val j1 = JournalEntry(
            opId = "op_first",
            operation = JournalOperation.SWITCH,
            packageName = pkg,
            fromSlotId = "main",
            toSlotId = "alt",
            phase = "LOCKING"
        )
        assertEquals(FileSystem.ERR_OK, env.journal.write(j1))

        // Same operation phase update MUST succeed.
        assertEquals(FileSystem.ERR_OK, env.journal.write(j1.copy(phase = "PARKED", ceParked = true)))
        assertEquals("PARKED", env.journal.read()?.phase)

        // Different opId MUST fail with ERR_EEXIST and leave j1 intact.
        val diffOpId = j1.copy(opId = "op_second")
        assertEquals(FileSystem.ERR_EEXIST, env.journal.write(diffOpId))
        assertEquals("op_first", env.journal.read()?.opId)

        // Different operation type MUST fail with ERR_EEXIST.
        val diffType = j1.copy(operation = JournalOperation.RESET)
        assertEquals(FileSystem.ERR_EEXIST, env.journal.write(diffType))
        assertEquals(JournalOperation.SWITCH, env.journal.read()?.operation)

        // Different packageName MUST fail with ERR_EEXIST.
        val diffPkg = j1.copy(packageName = newPkg)
        assertEquals(FileSystem.ERR_EEXIST, env.journal.write(diffPkg))
        assertEquals(pkg, env.journal.read()?.packageName)

        // Corrupt journal MUST also refuse write.
        assertEquals(FileSystem.ERR_OK, env.journal.clear())
        val corruptBytes = seedCorruptJournal(env, "{corrupt".toByteArray())
        assertEquals(FileSystem.ERR_EEXIST, env.journal.write(j1))
        assertArrayEquals(corruptBytes, env.fs.readFileNoFollow(env.paths.journalFile()))
    }

    @Test
    fun blockedProbeGateStopsEveryMutatingEntryPointWithoutMutation() = runBlocking {
        val blockedGate = ProbeGateState(cePassed = true, dePassed = true, rebootVerified = false)
        val env = createEnv()
        val item = seedTrashItem(env)
        val gateProvider = { blockedGate }
        val machine = SwitchStateMachine(env.fs, env.paths, env.lock, env.journal, env.meta, env.trash, env.recovery, gateProvider)
        val duplicate = DuplicateEngine(env.fs, env.paths, env.lock, env.journal, env.meta, env.recovery, gateProvider)
        val backup = BackupEngine(env.fs, env.paths, env.lock, env.journal, env.meta, env.recovery, gateProvider, kdfIterations = 1_000)
        val migration = MigrationEngine(env.fs, env.paths, env.lock, env.journal, env.meta, env.recovery, gateProvider)

        val beforeSnap = snapshotFs(env.fs)
        resetCallCounters(env.fs)

        val results = listOf(
            "enrollApp" to machine.enrollApp(newPkg, false),
            "createFreshAccount" to machine.createFreshAccount(pkg, "X", "blue", false),
            "updateAccountAppearance" to machine.updateAccountAppearance(pkg, "alt", "New", "teal"),
            "switchAccount" to machine.switchAccount(pkg, "alt", false),
            "returnToMain" to machine.returnToMain(pkg),
            "resetAccount" to machine.resetAccount(pkg, "alt"),
            "deleteParkedAccount" to machine.deleteParkedAccount(pkg, "alt"),
            "removeAppKeepAccount" to machine.removeAppKeepAccount(pkg, "main"),
            "restoreTrashItem" to machine.restoreTrashItem(item),
            "deleteTrashForever" to machine.deleteTrashForever(item.trashId),
            "emptyTrash" to machine.emptyTrash(),
            "purgeExpiredTrashIfSafe" to machine.purgeExpiredTrashIfSafe(),
            "duplicateAccount" to duplicate.duplicateAccount(pkg, "alt", "Dup", "blue", false),
            "restoreBackupToNewSlot" to backup.restoreBackupToNewSlot("secret123".toCharArray(), ByteArrayInputStream(ByteArray(0))),
            "runManualMigration" to migration.runManualMigration()
        )
        for ((name, res) in results) {
            assertTrue("$name must fail when probeGate is blocked, got $res", res is EngineResult.Err)
        }
        assertEquals("Blocked probeGate must cause zero filesystem mutations", 0, env.fs.mutationCount)
        assertEquals(beforeSnap, snapshotFs(env.fs))
    }
}
