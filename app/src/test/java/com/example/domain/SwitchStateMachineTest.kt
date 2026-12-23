package com.example.domain

import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SwitchStateMachineTest {

    private data class Harness(
        val fs: FakeFileSystem,
        val paths: VaultPaths,
        val lock: Mutex,
        val journal: JournalStore,
        val meta: MetadataStore,
        val trash: TrashManager,
        val recovery: RecoveryEngine,
        val machine: SwitchStateMachine,
        var gate: ProbeGateState
    )

    private fun createHarness(
        gate: ProbeGateState = ProbeGateState(
            cePassed = true,
            dePassed = true,
            extPassed = true,
            exchangeSupportedCe = true,
            exchangeSupportedDe = true,
            exchangeSupportedExt = true,
            rebootVerified = true,
            ceRebootOk = true,
            deRebootOk = true,
            extRebootOk = true
        ),
        crashHook: (String) -> Unit = {}
    ): Harness {
        val fs = FakeFileSystem()
        val paths = VaultPaths.DEFAULT
        val lock = Mutex()
        val journal = JournalStore(fs, paths)
        val meta = MetadataStore(fs, paths)
        val trash = TrashManager(fs, paths)
        val recovery = RecoveryEngine(fs, paths, journal, meta, trash)
        var currentGate = gate
        val machine = SwitchStateMachine(
            fs = fs,
            paths = paths,
            globalLock = lock,
            journalStore = journal,
            metadataStore = meta,
            trashManager = trash,
            recoveryEngine = recovery,
            probeGateProvider = { currentGate },
            crashHook = crashHook
        )
        return Harness(fs, paths, lock, journal, meta, trash, recovery, machine, currentGate)
    }

    private fun seedTwoAccounts(
        h: Harness,
        pkg: String = "com.chat.app",
        uid: Int = 10200,
        includeExt: Boolean = true
    ) {
        h.fs.uids[pkg] = uid
        h.fs.enabled[pkg] = true
        h.fs.seedFileText(h.paths.liveCe(pkg) + "/user.txt", "MAIN_CE", uid = uid)
        h.fs.seedFileText(h.paths.liveDe(pkg) + "/de.txt", "MAIN_DE", uid = uid)
        if (includeExt) {
            h.fs.seedFileText(h.paths.liveExt(pkg) + "/ext.txt", "MAIN_EXT", uid = uid)
        }
        h.fs.seedFileText(h.paths.slotCe(pkg, "work") + "/user.txt", "WORK_CE", uid = uid)
        h.fs.seedFileText(h.paths.slotDe(pkg, "work") + "/de.txt", "WORK_DE", uid = uid)
        if (includeExt) {
            h.fs.seedFileText(h.paths.slotExt(pkg, "work") + "/ext.txt", "WORK_EXT", uid = uid)
        }

        val m = AppMetadata(
            packageName = pkg,
            activeSlotId = "main",
            includeExternalByDefault = includeExt,
            slots = listOf(
                AccountSlot(
                    id = "main", name = "Main", isActive = true, includeExternal = includeExt,
                    lastKnownUid = uid,
                    ceInode = h.fs.lstat(h.paths.liveCe(pkg)).toInode(),
                    deInode = h.fs.lstat(h.paths.liveDe(pkg)).toInode(),
                    extInode = if (includeExt) h.fs.lstat(h.paths.liveExt(pkg)).toInode() else null
                ),
                AccountSlot(
                    id = "work", name = "Work", isActive = false, includeExternal = includeExt,
                    lastKnownUid = uid,
                    ceInode = h.fs.lstat(h.paths.slotCe(pkg, "work")).toInode(),
                    deInode = h.fs.lstat(h.paths.slotDe(pkg, "work")).toInode(),
                    extInode = if (includeExt) h.fs.lstat(h.paths.slotExt(pkg, "work")).toInode() else null
                )
            )
        )
        assertEquals(0, h.meta.write(m))
    }

    @Test
    fun switchWithRenameExchangePreservesInodesAndSwapsAllScopes() = runBlocking {
        val h = createHarness()
        val pkg = "com.chat.app"
        seedTwoAccounts(h, pkg)

        val mainCeIno = h.fs.lstat(h.paths.liveCe(pkg)).ino
        val workCeIno = h.fs.lstat(h.paths.slotCe(pkg, "work")).ino
        val stages = mutableListOf<SwitchStage>()

        val res = h.machine.switchAccount(pkg, "work", launchAfter = true) { stages += it }
        assertTrue(res is EngineResult.Ok)
        assertEquals("WORK_CE", h.fs.readTextOrNull(h.paths.liveCe(pkg) + "/user.txt"))
        assertEquals("WORK_DE", h.fs.readTextOrNull(h.paths.liveDe(pkg) + "/de.txt"))
        assertEquals("WORK_EXT", h.fs.readTextOrNull(h.paths.liveExt(pkg) + "/ext.txt"))
        assertEquals("MAIN_CE", h.fs.readTextOrNull(h.paths.slotCe(pkg, "main") + "/user.txt"))
        assertEquals("MAIN_DE", h.fs.readTextOrNull(h.paths.slotDe(pkg, "main") + "/de.txt"))
        assertEquals("MAIN_EXT", h.fs.readTextOrNull(h.paths.slotExt(pkg, "main") + "/ext.txt"))
        assertEquals(workCeIno, h.fs.lstat(h.paths.liveCe(pkg)).ino)
        assertEquals(mainCeIno, h.fs.lstat(h.paths.slotCe(pkg, "main")).ino)
        assertNull(h.journal.read())
        assertTrue(h.fs.enabled[pkg] == true)
        assertEquals(1, h.fs.launchCalls.get())
        assertTrue(stages.contains(SwitchStage.COMMITTED))
        // UID unchanged -> NO recursive relabel!
        assertEquals(0, h.fs.lchownCalls.get())
    }

    @Test
    fun switchWithoutExchangeUsesJournaledTwoRenamePath() = runBlocking {
        val h = createHarness(
            gate = ProbeGateState(
                cePassed = true, dePassed = true, extPassed = true,
                exchangeSupportedCe = false, exchangeSupportedDe = false, exchangeSupportedExt = false,
                rebootVerified = true, ceRebootOk = true, deRebootOk = true, extRebootOk = true
            )
        )
        h.fs.forceExchangeEnosys = true
        val pkg = "com.chat.app"
        seedTwoAccounts(h, pkg)

        val res = h.machine.switchAccount(pkg, "work", launchAfter = false)
        assertTrue(res is EngineResult.Ok)
        assertEquals("WORK_CE", h.fs.readTextOrNull(h.paths.liveCe(pkg) + "/user.txt"))
        assertEquals("MAIN_CE", h.fs.readTextOrNull(h.paths.slotCe(pkg, "main") + "/user.txt"))
        assertNull(h.journal.read())
    }

    @Test
    fun switchTriggersRecursiveRelabelOnlyWhenUidChanges() = runBlocking {
        val h = createHarness()
        val pkg = "com.chat.app"
        seedTwoAccounts(h, pkg, uid = 10200)
        // Simulate target reinstall with new UID!
        h.fs.uids[pkg] = 10355

        val res = h.machine.switchAccount(pkg, "work", launchAfter = false)
        assertTrue(res is EngineResult.Ok)
        assertEquals(10355, h.fs.lstat(h.paths.liveCe(pkg)).uid)
        assertEquals(10355, h.fs.lstat(h.paths.liveCe(pkg) + "/user.txt").uid)
        assertTrue(h.fs.lchownCalls.get() >= 4)
    }

    @Test
    fun probeGateBlocksMutationsWhenUnverifiedOrCeDeFailed() = runBlocking {
        val unverified = createHarness(gate = ProbeGateState())
        seedTwoAccounts(unverified, "com.chat.app")
        assertTrue(unverified.machine.switchAccount("com.chat.app", "work", false) is EngineResult.Err)
        assertTrue(unverified.machine.resetAccount("com.chat.app", "main") is EngineResult.Err)
        assertTrue(unverified.machine.deleteParkedAccount("com.chat.app", "work") is EngineResult.Err)

        val noReboot = createHarness(
            gate = ProbeGateState(cePassed = true, dePassed = true, rebootVerified = false)
        )
        seedTwoAccounts(noReboot, "com.chat.app")
        assertTrue(noReboot.machine.switchAccount("com.chat.app", "work", false) is EngineResult.Err)
    }

    @Test
    fun externalOnlyFailureDisablesExternalIsolationWithWarning() = runBlocking {
        val h = createHarness(
            gate = ProbeGateState(
                cePassed = true, dePassed = true, extPassed = false,
                exchangeSupportedCe = true, exchangeSupportedDe = true, exchangeSupportedExt = false,
                rebootVerified = true, ceRebootOk = true, deRebootOk = true, extRebootOk = false
            )
        )
        val pkg = "com.chat.app"
        seedTwoAccounts(h, pkg, includeExt = true)

        val res = h.machine.switchAccount(pkg, "work", launchAfter = false) as EngineResult.Ok
        assertNotNull(res.warning)
        assertEquals("WORK_CE", h.fs.readTextOrNull(h.paths.liveCe(pkg) + "/user.txt"))
        // External stays untouched!
        assertEquals("MAIN_EXT", h.fs.readTextOrNull(h.paths.liveExt(pkg) + "/ext.txt"))
    }

    @Test
    fun exdevFailureStopsSafelyWithoutCopyOrDataLoss() = runBlocking {
        val h = createHarness()
        val pkg = "com.chat.app"
        seedTwoAccounts(h, pkg)
        h.fs.forceExdevOnce = true

        val res = h.machine.switchAccount(pkg, "work", launchAfter = false)
        assertTrue(res is EngineResult.Err)
        assertEquals(FileSystem.ERR_EXDEV, (res as EngineResult.Err).errno)
        assertEquals("MAIN_CE", h.fs.readTextOrNull(h.paths.liveCe(pkg) + "/user.txt"))
        assertEquals("WORK_CE", h.fs.readTextOrNull(h.paths.slotCe(pkg, "work") + "/user.txt"))
        assertTrue(h.fs.enabled[pkg] == true)
    }

    @Test
    fun existingDestinationRefusesOverwrite() = runBlocking {
        val h = createHarness()
        val pkg = "com.chat.app"
        seedTwoAccounts(h, pkg)
        // Corrupt state: parked folder for currently-active `main` already exists!
        h.fs.seedFileText(h.paths.slotCe(pkg, "main") + "/stale.txt", "DO_NOT_DELETE")

        val res = h.machine.switchAccount(pkg, "work", launchAfter = false)
        assertTrue(res is EngineResult.Err)
        assertEquals("DO_NOT_DELETE", h.fs.readTextOrNull(h.paths.slotCe(pkg, "main") + "/stale.txt"))
        assertEquals("MAIN_CE", h.fs.readTextOrNull(h.paths.liveCe(pkg) + "/user.txt"))
    }

    @Test
    fun emptyRecreatedLiveFolderAfterRebootIsQuarantinedNotTreatedAsData() = runBlocking {
        val h = createHarness()
        val pkg = "com.chat.app"
        seedTwoAccounts(h, pkg)

        // Simulate Android recreating a brand new empty directory with a DIFFERENT inode.
        h.fs.unlinkFile(h.paths.liveCe(pkg) + "/user.txt")
        h.fs.rmdirEmpty(h.paths.liveCe(pkg))
        h.fs.seedDir(h.paths.liveCe(pkg), uid = 10200)

        val res = h.machine.switchAccount(pkg, "work", launchAfter = false)
        assertTrue(res is EngineResult.Ok)
        assertEquals("WORK_CE", h.fs.readTextOrNull(h.paths.liveCe(pkg) + "/user.txt"))
        // Empty recreated folder was quarantined into Trash!
        val trashItems = h.trash.listItems()
        assertTrue(trashItems.any { it.origin == TrashOrigin.QUARANTINED_EMPTY })
    }

    @Test
    fun resetMovesToTrashWithoutPmClearAndDeleteUndoRestores() = runBlocking {
        val h = createHarness()
        val pkg = "com.chat.app"
        seedTwoAccounts(h, pkg)

        // Reset active account -> NO pm clear, data moved to Trash, empty live folder created.
        val resetRes = h.machine.resetAccount(pkg, "main") as EngineResult.Ok
        assertNotNull(resetRes.value)
        assertFalse(h.fs.shellEvents.any { it.contains("pm clear") })
        assertNull(h.fs.readTextOrNull(h.paths.liveCe(pkg) + "/user.txt"))
        assertTrue(h.fs.lstat(h.paths.liveCe(pkg)).isDir)

        // Delete parked account -> moved to Trash -> Undo restores cleanly!
        val delRes = h.machine.deleteParkedAccount(pkg, "work") as EngineResult.Ok
        assertFalse(h.fs.lstat(h.paths.slotCe(pkg, "work")).exists)
        val restored = h.trash.restoreDeletedSlot(delRes.value, h.meta)
        assertTrue(restored is EngineResult.Ok)
        assertEquals("WORK_CE", h.fs.readTextOrNull(h.paths.slotCe(pkg, "work") + "/user.txt"))
    }

    @Test
    fun removeAppKeepsChosenAccountLiveAndMovesOthersToTrash() = runBlocking {
        val h = createHarness()
        val pkg = "com.chat.app"
        seedTwoAccounts(h, pkg)

        // Choose "work" (not currently active) to stay live!
        val rem = h.machine.removeAppKeepAccount(pkg, "work")
        assertTrue(rem is EngineResult.Ok)
        assertEquals("WORK_CE", h.fs.readTextOrNull(h.paths.liveCe(pkg) + "/user.txt"))
        assertFalse(h.fs.lstat(h.paths.slotCe(pkg, "main")).exists)
        assertTrue(h.trash.listItems().any { it.origin == TrashOrigin.REMOVED_APP && it.slotId == "main" })
    }

    @Test
    fun concurrentDoubleTapIsSerializedByGlobalLock() = runBlocking {
        val h = createHarness()
        val pkg = "com.chat.app"
        seedTwoAccounts(h, pkg)

        val d1 = async { h.machine.switchAccount(pkg, "work", false) }
        delay(5)
        val d2 = async { h.machine.switchAccount(pkg, "work", false) }

        val r1 = d1.await()
        val r2 = d2.await()
        assertTrue(r1 is EngineResult.Ok)
        assertTrue(r2 is EngineResult.Ok)
        assertEquals("WORK_CE", h.fs.readTextOrNull(h.paths.liveCe(pkg) + "/user.txt"))
        assertEquals("MAIN_CE", h.fs.readTextOrNull(h.paths.slotCe(pkg, "main") + "/user.txt"))
    }
}
