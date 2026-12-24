package com.example.domain

import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream

class BindMountModeTest {

    private val pkg = "com.whatsapp"
    private val uid = 10444

    private val bindOnlyGate = ProbeGateState(
        cePassed = false,
        dePassed = false,
        extPassed = false,
        rebootVerified = true,
        bindMountPassed = true,
        bindMountExtPassed = true,
        bindRebootOk = true,
        extRebootOk = true
    )

    private val fullDualGate = ProbeGateState(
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

    private data class Harness(
        val fs: FakeFileSystem,
        val paths: VaultPaths,
        val lock: Mutex,
        val journal: JournalStore,
        val meta: MetadataStore,
        val trash: TrashManager,
        val recovery: RecoveryEngine,
        val machine: SwitchStateMachine,
        val duplicate: DuplicateEngine,
        val backup: BackupEngine
    )

    private fun newHarness(
        gateProvider: () -> ProbeGateState = { bindOnlyGate },
        crashHook: (String) -> Unit = {}
    ): Harness {
        val fs = FakeFileSystem()
        val paths = VaultPaths.DEFAULT
        val lock = Mutex()
        val journal = JournalStore(fs, paths)
        val meta = MetadataStore(fs, paths)
        val trash = TrashManager(fs, paths)
        val recovery = RecoveryEngine(fs, paths, journal, meta, trash)
        val machine = SwitchStateMachine(
            fs = fs,
            paths = paths,
            globalLock = lock,
            journalStore = journal,
            metadataStore = meta,
            trashManager = trash,
            recoveryEngine = recovery,
            probeGateProvider = gateProvider,
            crashHook = crashHook
        )
        val duplicate = DuplicateEngine(
            fs = fs,
            paths = paths,
            globalLock = lock,
            journalStore = journal,
            metadataStore = meta,
            recoveryEngine = recovery,
            probeGateProvider = gateProvider,
            crashHook = crashHook
        )
        val backup = BackupEngine(
            fs = fs,
            paths = paths,
            globalLock = lock,
            journalStore = journal,
            metadataStore = meta,
            recoveryEngine = recovery,
            probeGateProvider = gateProvider,
            kdfIterations = 1_000,
            crashHook = crashHook,
            defaultSwitchModeProvider = { SwitchEngineMode.BIND_MOUNT }
        )
        return Harness(fs, paths, lock, journal, meta, trash, recovery, machine, duplicate, backup)
    }

    private fun seedBindMountApp(
        h: Harness,
        withAltSlot: Boolean = true,
        activeSlotId: String = "main"
    ): String {
        h.fs.uids[pkg] = uid
        h.fs.enabled[pkg] = true
        h.fs.seedFileText("${h.paths.liveCe(pkg)}/msgstore.db", "MAIN_CE", uid = uid)
        h.fs.seedFileText("${h.paths.liveDe(pkg)}/de.txt", "MAIN_DE", uid = uid)
        h.fs.seedFileText("${h.paths.liveExt(pkg)}/photo.jpg", "MAIN_EXT", uid = uid)

        runBlocking {
            val enrolled = h.machine.enrollApp(pkg, includeExternalDefault = true)
            assertTrue(enrolled is EngineResult.Ok)
            assertEquals(SwitchEngineMode.BIND_MOUNT, (enrolled as EngineResult.Ok).value.switchMode)
        }
        if (!withAltSlot) return "main"

        val altSlot = runBlocking {
            (h.machine.createFreshAccount(pkg, "Work", "green", includeExternal = true) as EngineResult.Ok).value
        }
        h.fs.seedFileText("${h.paths.bindSlotCe(pkg, altSlot.id)}/msgstore.db", "WORK_CE", uid = uid)
        h.fs.seedFileText("${h.paths.bindSlotDe(pkg, altSlot.id)}/de.txt", "WORK_DE", uid = uid)
        h.fs.seedFileText("${h.paths.bindSlotExt(pkg, altSlot.id)}/photo.jpg", "WORK_EXT", uid = uid)

        if (activeSlotId == "alt") {
            runBlocking {
                assertTrue(h.machine.switchAccount(pkg, altSlot.id, launchAfter = false) is EngineResult.Ok)
            }
        }
        return altSlot.id
    }

    @Test
    fun bindMountSwitch_neverMovesMain_mountsAndUnmountsZygote_andSetsPermissions() = runBlocking {
        val h = newHarness()
        val workId = seedBindMountApp(h, withAltSlot = true)
        val mainCeInode = h.fs.lstat(h.paths.liveCe(pkg)).toInode()!!
        val mainDeInode = h.fs.lstat(h.paths.liveDe(pkg)).toInode()!!
        val workCeInode = h.fs.lstat(h.paths.bindSlotCe(pkg, workId)).toInode()!!

        // Switch from Main -> Work
        val sw = h.machine.switchAccount(pkg, workId, launchAfter = true)
        assertTrue("Expected Ok, got $sw", sw is EngineResult.Ok)

        // Main data on disk NEVER moved and kept its exact inodes!
        assertEquals("MAIN_CE", h.fs.readTextOrNull("${h.paths.liveCe(pkg)}/msgstore.db"))
        assertEquals("MAIN_DE", h.fs.readTextOrNull("${h.paths.liveDe(pkg)}/de.txt"))
        assertEquals(mainCeInode, h.fs.lstat(h.paths.liveCe(pkg)).toInode())
        assertEquals(mainDeInode, h.fs.lstat(h.paths.liveDe(pkg)).toInode())

        // Zygote namespace sees Work folder's inode!
        assertEquals(workCeInode, h.fs.statInZygote(h.paths.liveCe(pkg)).toInode())
        assertEquals("WORK_CE", h.fs.readTextOrNull("${h.fs.zygoteMounts[h.paths.liveCe(pkg)]}/msgstore.db"))

        // Traversal directories have 0711 (rwx--x--x) owned by 0:0, while CE/DE have app UID
        val travStat = h.fs.lstat(h.paths.bindSlotRoot(pkg, workId))
        assertEquals(0, travStat.uid)
        assertEquals(0b111_001_001, travStat.mode and 0x1FF)
        assertEquals(uid, h.fs.lstat(h.paths.bindSlotCe(pkg, workId)).uid)
        assertEquals(uid, h.fs.lstat(h.paths.bindSlotDe(pkg, workId)).uid)
        assertTrue(h.fs.enabled[pkg] == true)
        assertEquals(1, h.fs.launchCalls.get())
        assertNull(h.journal.read())

        // Switch back to Main -> unmounts cleanly
        val back = h.machine.switchAccount(pkg, "main", launchAfter = false)
        assertTrue("Expected Ok back to main, got $back", back is EngineResult.Ok)
        assertEquals(mainCeInode, h.fs.statInZygote(h.paths.liveCe(pkg)).toInode())
        assertTrue(h.fs.zygoteMounts.isEmpty())
    }

    @Test
    fun rebootSimulation_reconcileBindMounts_resetsActiveToMain_andPreservesSecondarySlot() = runBlocking {
        val h = newHarness()
        val workId = seedBindMountApp(h, withAltSlot = true)
        assertTrue(h.machine.switchAccount(pkg, workId, launchAfter = false) is EngineResult.Ok)
        assertEquals(workId, h.meta.read(pkg)!!.activeSlotId)

        // Simulate device reboot: kernel mounts disappear, /data/local/.twinspace_vault & Main remain
        h.fs.simulateReboot()
        assertTrue(h.fs.zygoteMounts.isEmpty())

        val rec = h.machine.reconcileBindMounts()
        assertTrue(rec is EngineResult.Ok)
        assertEquals(listOf(pkg), (rec as EngineResult.Ok).value)
        // Fail-safe rule: never auto re-mounts after reboot!
        assertTrue(h.fs.zygoteMounts.isEmpty())

        // Idempotent on second reconcile: no duplicate reverted notice
        val recSecond = h.machine.reconcileBindMounts()
        assertTrue(recSecond is EngineResult.Ok)
        assertEquals(emptyList<String>(), (recSecond as EngineResult.Ok).value)

        val metaAfter = h.meta.read(pkg)!!
        assertEquals("main", metaAfter.activeSlotId)
        assertTrue(metaAfter.slots.first { it.id == "main" }.isActive)
        assertFalse(metaAfter.slots.first { it.id == workId }.isActive)
        assertEquals("MAIN_CE", h.fs.readTextOrNull("${h.paths.liveCe(pkg)}/msgstore.db"))
        assertEquals("WORK_CE", h.fs.readTextOrNull("${h.paths.bindSlotCe(pkg, workId)}/msgstore.db"))
    }

    @Test
    fun twinspaceUninstallSimulation_bindVaultSurvivesAndRebuilds() = runBlocking {
        val h = newHarness()
        val workId = seedBindMountApp(h, withAltSlot = true)

        // Simulate TwinSpace uninstall/clear data: /data/user/0/com.irexanon.twinspace vault wiped
        val ceDir = "${h.paths.ceVault}/apps"
        val deDir = "${h.paths.deVault}/apps"
        assertFalse(h.fs.lstat(ceDir).exists) // BIND_MOUNT never even wrote to ceVault/apps!
        assertFalse(h.fs.lstat(deDir).exists)

        // Metadata in bindVault still exists and rebuildFromFolders also works if meta.json is deleted
        assertNotNull(h.meta.read(pkg))
        h.fs.unlinkFile(h.paths.bindMetaFile(pkg))
        assertNull(h.meta.read(pkg))

        val rebuilt = h.meta.readOrRebuild(pkg)
        assertNotNull("rebuilt metadata must rediscover bindVault app", rebuilt)
        assertEquals(SwitchEngineMode.BIND_MOUNT, rebuilt!!.switchMode)
        assertTrue(rebuilt.slots.any { it.id == "main" })
        assertTrue(rebuilt.slots.any { it.id == workId })
        assertEquals("WORK_CE", h.fs.readTextOrNull("${h.paths.bindSlotCe(pkg, workId)}/msgstore.db"))
    }

    @Test
    fun duplicateBackupRestoreResetDeleteAndRemoveKeep_workInBindMountMode() = runBlocking {
        val h = newHarness()
        val workId = seedBindMountApp(h, withAltSlot = true)

        // 1. Duplicate Main -> new bindVault slot
        val dupRes = h.duplicate.duplicateAccount(pkg, "main", "Main Clone", "purple", includeExternal = true)
        assertTrue("Duplicate failed: $dupRes", dupRes is EngineResult.Ok)
        val cloneSlot = (dupRes as EngineResult.Ok).value
        assertEquals("MAIN_CE", h.fs.readTextOrNull("${h.paths.bindSlotCe(pkg, cloneSlot.id)}/msgstore.db"))
        assertEquals("MAIN_DE", h.fs.readTextOrNull("${h.paths.bindSlotDe(pkg, cloneSlot.id)}/de.txt"))
        assertEquals("MAIN_EXT", h.fs.readTextOrNull("${h.paths.bindSlotExt(pkg, cloneSlot.id)}/photo.jpg"))

        // 2. Backup Work & restore into a new BIND_MOUNT slot
        val baos = ByteArrayOutputStream()
        val exp = h.backup.exportBackup(pkg, workId, "pass1234".toCharArray(), baos)
        assertTrue("Backup export failed: $exp", exp is EngineResult.Ok)
        val rest = h.backup.restoreBackupToNewSlot("pass1234".toCharArray(), ByteArrayInputStream(baos.toByteArray()))
        assertTrue("Backup restore failed: $rest", rest is EngineResult.Ok)
        val restoredSlot = (rest as EngineResult.Ok).value.second
        assertEquals("WORK_CE", h.fs.readTextOrNull("${h.paths.bindSlotCe(pkg, restoredSlot.id)}/msgstore.db"))

        // 3. Delete parked clone -> Trash -> Undo restore back to bindVault
        assertTrue(h.machine.deleteParkedAccount(pkg, "main") is EngineResult.Err) // Main cannot be deleted
        val delRes = h.machine.deleteParkedAccount(pkg, cloneSlot.id)
        assertTrue("Delete failed: $delRes", delRes is EngineResult.Ok)
        val delItem = (delRes as EngineResult.Ok).value
        assertTrue(delItem.isBindVault)
        assertFalse(h.fs.lstat(h.paths.bindSlotRoot(pkg, cloneSlot.id)).exists)
        val undoRes = h.trash.restoreDeletedSlot(delItem, h.meta)
        assertTrue("Undo restore failed: $undoRes", undoRes is EngineResult.Ok)
        assertEquals("MAIN_CE", h.fs.readTextOrNull("${h.paths.bindSlotCe(pkg, cloneSlot.id)}/msgstore.db"))

        // 4. Reset active secondary slot -> unmounts back to main and trashes slot
        assertTrue(h.machine.switchAccount(pkg, cloneSlot.id, launchAfter = false) is EngineResult.Ok)
        val resetRes = h.machine.resetAccount(pkg, cloneSlot.id)
        assertTrue("Reset failed: $resetRes", resetRes is EngineResult.Ok)
        assertEquals("main", h.meta.read(pkg)!!.activeSlotId)
        assertTrue(h.fs.zygoteMounts.isEmpty())

        // 5. Remove app keeping Work -> Main trashed, Work promoted to live, bindVault trashed
        val remRes = h.machine.removeAppKeepAccount(pkg, workId)
        assertTrue("Remove failed: $remRes", remRes is EngineResult.Ok)
        assertEquals("WORK_CE", h.fs.readTextOrNull("${h.paths.liveCe(pkg)}/msgstore.db"))
        assertEquals("WORK_DE", h.fs.readTextOrNull("${h.paths.liveDe(pkg)}/de.txt"))
        assertFalse(h.fs.lstat(h.paths.bindAppDir(pkg)).exists)
    }

    @Test
    fun bindMountCrashMatrix_allOperationsRecoverSafelyWithoutDataLoss() = runBlocking {
        // Test crash at every mutation in SWITCH (main -> work)
        run {
            val dry = newHarness()
            val workId = seedBindMountApp(dry, withAltSlot = true)
            dry.fs.resetMutationCounter()
            assertTrue(dry.machine.switchAccount(pkg, workId, false) is EngineResult.Ok)
            val total = dry.fs.mutationCount
            assertTrue(total > 0)

            for (n in 1..total) {
                val h = newHarness()
                val wId = seedBindMountApp(h, withAltSlot = true)
                h.fs.resetMutationCounter()
                h.fs.crashAfterMutation = n
                val ex = runCatching { h.machine.switchAccount(pkg, wId, false) }.exceptionOrNull()
                assertTrue("n=$n expected crash, got $ex", ex is SimulatedCrashException)

                val rep = h.recovery.recoverIfNeeded()
                assertFalse("n=$n recovery must resolve cleanly: $rep", rep.recoveryNeeded)
                assertEquals("MAIN_CE", h.fs.readTextOrNull("${h.paths.liveCe(pkg)}/msgstore.db"))
                assertEquals("WORK_CE", h.fs.readTextOrNull("${h.paths.bindSlotCe(pkg, wId)}/msgstore.db"))
                assertTrue("n=$n app re-enabled", h.fs.enabled[pkg] == true)
            }
        }

        // Test crash after every mutation in DUPLICATE, RESTORE, RESET, DELETE_SLOT, REMOVE_APP (keep main)
        val backupBytes = run {
            val src = newHarness()
            val wId = seedBindMountApp(src, withAltSlot = true)
            val baos = ByteArrayOutputStream()
            assertTrue(src.backup.exportBackup(pkg, wId, "pw123456".toCharArray(), baos) is EngineResult.Ok)
            baos.toByteArray()
        }

        val ops: List<Pair<String, suspend (Harness, String) -> EngineResult<*>>> = listOf(
            "BIND_DUPLICATE" to { h, _ -> h.duplicate.duplicateAccount(pkg, "main", "Copy", "blue", true) },
            "BIND_RESTORE" to { h, _ -> h.backup.restoreBackupToNewSlot("pw123456".toCharArray(), ByteArrayInputStream(backupBytes)) },
            "BIND_RESET" to { h, wId -> h.machine.resetAccount(pkg, wId) },
            "BIND_DELETE" to { h, wId -> h.machine.deleteParkedAccount(pkg, wId) },
            "BIND_REMOVE" to { h, _ -> h.machine.removeAppKeepAccount(pkg, "main") }
        )

        for ((name, op) in ops) {
            val dry = newHarness()
            val dryW = seedBindMountApp(dry, withAltSlot = true)
            dry.fs.resetMutationCounter()
            assertTrue("[$name] dry run failed", op(dry, dryW) is EngineResult.Ok)
            val total = dry.fs.mutationCount
            assertTrue("[$name] expected mutations", total > 0)

            for (n in 1..total) {
                val h = newHarness()
                val wId = seedBindMountApp(h, withAltSlot = true)
                h.fs.resetMutationCounter()
                h.fs.crashAfterMutation = n
                val ex = runCatching { op(h, wId) }.exceptionOrNull()
                assertTrue("[$name n=$n] expected crash, got $ex", ex is SimulatedCrashException)

                val rep = h.recovery.recoverIfNeeded()
                assertFalse("[$name n=$n] recovery must complete: $rep", rep.recoveryNeeded)
                assertTrue("[$name n=$n] journal cleared", h.journal.inspect() is JournalStore.JournalReadResult.Absent)
                assertFalse("[$name n=$n] no leftover .part", h.fs.allPaths().any { it.endsWith(".part") })
                assertEquals("[$name n=$n] Main never lost", "MAIN_CE", h.fs.readTextOrNull("${h.paths.liveCe(pkg)}/msgstore.db"))
            }
        }
    }

    @Test
    fun probeGate_gatesBindMountAndRenameIndependently() {
        assertTrue(bindOnlyGate.canUseBindMount)
        assertFalse(bindOnlyGate.canMutateRename)
        assertTrue(bindOnlyGate.canMutateAccounts)
        assertNull(bindOnlyGate.blockReasonFor(SwitchEngineMode.BIND_MOUNT))
        assertNotNull(bindOnlyGate.blockReasonFor(SwitchEngineMode.RENAME))

        val renameOnlyGate = ProbeGateState(
            cePassed = true,
            dePassed = true,
            rebootVerified = true,
            ceRebootOk = true,
            deRebootOk = true,
            bindMountPassed = false,
            bindRebootOk = false
        )
        assertFalse(renameOnlyGate.canUseBindMount)
        assertTrue(renameOnlyGate.canMutateRename)
        assertNotNull(renameOnlyGate.blockReasonFor(SwitchEngineMode.BIND_MOUNT))
        assertNull(renameOnlyGate.blockReasonFor(SwitchEngineMode.RENAME))

        assertTrue(fullDualGate.canUseBindMount)
        assertTrue(fullDualGate.canMutateRename)
        assertTrue(fullDualGate.canIsolateExternalFor(SwitchEngineMode.BIND_MOUNT))
        assertTrue(fullDualGate.canIsolateExternalFor(SwitchEngineMode.RENAME))
    }

    @Test
    fun pid1SharedNamespace_reconcileSwitchAndMainGuardsWorkSafely() = runBlocking {
        val h = newHarness()
        h.fs.mirrorMountsInHostNs = true
        val workId = seedBindMountApp(h, withAltSlot = true)
        val personalSlot = (h.machine.createFreshAccount(pkg, "Personal", "orange", includeExternal = false) as EngineResult.Ok).value
        h.fs.seedFileText("${h.paths.bindSlotCe(pkg, personalSlot.id)}/msgstore.db", "PERSONAL_CE", uid = uid)
        h.fs.seedFileText("${h.paths.bindSlotDe(pkg, personalSlot.id)}/de.txt", "PERSONAL_DE", uid = uid)

        val mainCeInode = h.fs.lstat(h.paths.liveCe(pkg)).toInode()!!
        val workCeInode = h.fs.lstat(h.paths.bindSlotCe(pkg, workId)).toInode()!!
        val personalCeInode = h.fs.lstat(h.paths.bindSlotCe(pkg, personalSlot.id)).toInode()!!

        // Switch Main -> Work (PID 1 host namespace ALSO now sees workCeInode at liveCe!)
        assertTrue(h.machine.switchAccount(pkg, workId, launchAfter = false) is EngineResult.Ok)
        assertEquals(workCeInode, h.fs.lstat(h.paths.liveCe(pkg)).toInode())
        assertEquals(workCeInode, h.fs.statInZygote(h.paths.liveCe(pkg)).toInode())

        // Reconcile must NOT falsely revert activeSlotId to "main" even though lstat(liveCe) == statInZygote(liveCe)!
        val rec = h.machine.reconcileBindMounts()
        assertTrue(rec is EngineResult.Ok)
        assertEquals(emptyList<String>(), (rec as EngineResult.Ok).value)
        assertEquals(workId, h.meta.read(pkg)!!.activeSlotId)

        // Operations targeting Main while Work is mounted must be safely blocked (never read/reset Work as Main!)
        val dupMain = h.duplicate.duplicateAccount(pkg, "main", "Main Copy", "blue", false)
        assertTrue("Expected Err duplicating hidden Main, got $dupMain", dupMain is EngineResult.Err)
        val resetMain = h.machine.resetAccount(pkg, "main")
        assertTrue("Expected Err resetting hidden Main, got $resetMain", resetMain is EngineResult.Err)
        val backupMain = h.backup.exportBackup(pkg, "main", "secret123".toCharArray(), ByteArrayOutputStream())
        assertTrue("Expected Err backing up hidden Main, got $backupMain", backupMain is EngineResult.Err)

        // Direct secondary -> secondary switch (Work -> Personal)
        assertTrue(h.machine.switchAccount(pkg, personalSlot.id, launchAfter = false) is EngineResult.Ok)
        assertEquals(personalCeInode, h.fs.statInZygote(h.paths.liveCe(pkg)).toInode())
        assertEquals(personalSlot.id, h.meta.read(pkg)!!.activeSlotId)

        // Switch Personal -> Main unmounts cleanly back to Main's real inode
        assertTrue(h.machine.switchAccount(pkg, "main", launchAfter = false) is EngineResult.Ok)
        assertEquals(mainCeInode, h.fs.statInZygote(h.paths.liveCe(pkg)).toInode())
        assertEquals(mainCeInode, h.fs.lstat(h.paths.liveCe(pkg)).toInode())
        assertEquals("main", h.meta.read(pkg)!!.activeSlotId)
    }

    @Test
    fun returnToMain_stopsApp_unmountsAllScopes_verifiesZygoteCeAndDe_neverAutoLaunches() = runBlocking {
        val h = newHarness()
        h.fs.mirrorMountsInHostNs = true
        val workId = seedBindMountApp(h, withAltSlot = true)
        val mainCeInode = h.fs.lstat(h.paths.liveCe(pkg)).toInode()!!
        val mainDeInode = h.fs.lstat(h.paths.liveDe(pkg)).toInode()!!

        assertTrue(h.machine.switchAccount(pkg, workId, launchAfter = false) is EngineResult.Ok)
        h.fs.runningUids += uid
        val stages = mutableListOf<SwitchStage>()
        val launchesBefore = h.fs.launchCalls.get()
        val forceStopsBefore = h.fs.forceStopCalls.get()

        val res = h.machine.returnToMain(pkg) { stages += it }
        assertTrue("returnToMain failed: $res", res is EngineResult.Ok)
        assertTrue("Must disable & force-stop target app", h.fs.forceStopCalls.get() > forceStopsBefore)
        assertFalse("Running UID must be stopped", h.fs.isProcessRunningForUid(uid))
        assertEquals("returnToMain must NOT auto-launch target app", launchesBefore, h.fs.launchCalls.get())
        assertTrue("All mounts must be removed", h.fs.zygoteMounts.isEmpty())
        assertEquals(mainCeInode, h.fs.statInZygote(h.paths.liveCe(pkg)).toInode())
        assertEquals(mainDeInode, h.fs.statInZygote(h.paths.liveDe(pkg)).toInode())
        assertEquals("main", h.meta.read(pkg)!!.activeSlotId)
        assertTrue(h.fs.enabled[pkg] == true)
        assertNull(h.journal.read())
        assertTrue(SwitchStage.VERIFIED in stages && SwitchStage.COMMITTED in stages)
    }

    @Test
    fun returnToMain_unmountsEvenWhenOnlyDeIsHalfMounted_andBlocksIfAppStuckRunning() = runBlocking {
        val h = newHarness()
        val workId = seedBindMountApp(h, withAltSlot = true)
        val mainDeInode = h.fs.lstat(h.paths.liveDe(pkg)).toInode()!!
        val workDePath = h.paths.bindSlotDe(pkg, workId)
        val workDeInode = h.fs.lstat(workDePath).toInode()!!

        // Simulate half-mounted state: activeSlotId == "main" and liveCe unmounted, but liveDe still mounted to Work
        h.fs.zygoteMounts[h.paths.liveDe(pkg)] = workDePath
        assertEquals(workDeInode, h.fs.statInZygote(h.paths.liveDe(pkg)).toInode())

        // If target app cannot be stopped, returnToMain refuses to unmount and re-enables app cleanly
        h.fs.runningUids += uid
        h.fs.forceProcessStuckRunning = true
        val stuckRes = h.machine.returnToMain(pkg)
        assertTrue("Expected Err when app stuck running", stuckRes is EngineResult.Err)
        assertEquals(workDeInode, h.fs.statInZygote(h.paths.liveDe(pkg)).toInode())
        assertTrue(h.fs.enabled[pkg] == true)
        assertNull(h.journal.read())

        // Once app can be stopped, returnToMain detects half-mounted DE and unmounts it cleanly
        h.fs.forceProcessStuckRunning = false
        val okRes = h.machine.returnToMain(pkg)
        assertTrue("Expected Ok unmounting half-mounted DE, got $okRes", okRes is EngineResult.Ok)
        assertEquals(mainDeInode, h.fs.statInZygote(h.paths.liveDe(pkg)).toInode())
        assertTrue(h.fs.zygoteMounts.isEmpty())
    }

    @Test
    fun returnToMain_crashAtEveryMutation_recoversSafelyWithoutDataLoss() = runBlocking {
        val dry = newHarness()
        val dryWorkId = seedBindMountApp(dry, withAltSlot = true, activeSlotId = "alt")
        dry.fs.resetMutationCounter()
        assertTrue(dry.machine.returnToMain(pkg) is EngineResult.Ok)
        val total = dry.fs.mutationCount
        assertTrue("Expected mutations during returnToMain", total > 0)

        for (n in 1..total) {
            val h = newHarness()
            val wId = seedBindMountApp(h, withAltSlot = true, activeSlotId = "alt")
            assertEquals(wId, h.meta.read(pkg)!!.activeSlotId)
            h.fs.resetMutationCounter()
            h.fs.crashAfterMutation = n
            val ex = runCatching { h.machine.returnToMain(pkg) }.exceptionOrNull()
            assertTrue("n=$n expected SimulatedCrashException, got $ex", ex is SimulatedCrashException)

            val rep = h.recovery.recoverIfNeeded()
            assertFalse("n=$n recovery must resolve cleanly: $rep", rep.recoveryNeeded)
            assertTrue("n=$n journal cleared", h.journal.inspect() is JournalStore.JournalReadResult.Absent)
            assertTrue("n=$n app re-enabled", h.fs.enabled[pkg] == true)
            assertEquals("n=$n Main intact", "MAIN_CE", h.fs.readTextOrNull("${h.paths.liveCe(pkg)}/msgstore.db"))
            assertEquals("n=$n Work intact", "WORK_CE", h.fs.readTextOrNull("${h.paths.bindSlotCe(pkg, wId)}/msgstore.db"))
        }
        assertEquals(dryWorkId.isNotBlank(), true)
    }
}
