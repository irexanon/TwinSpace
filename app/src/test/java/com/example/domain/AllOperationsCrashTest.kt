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

/**
 * Exhaustive per-mutation crash injection (during the operation AND during recovery itself)
 * and unverified/corrupt layout verification tests for:
 * RESET (active & parked), DELETE_SLOT, REMOVE_APP (keep active & keep parked),
 * DUPLICATE (active & parked), RESTORE, and MIGRATE.
 */
class AllOperationsCrashTest {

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
        extRebootOk = true
    )

    private val pkg = "com.ops.app"
    private val uid = 10555

    private data class Harness(
        val fs: FakeFileSystem,
        val paths: VaultPaths,
        val journal: JournalStore,
        val meta: MetadataStore,
        val trash: TrashManager,
        val recovery: RecoveryEngine,
        val machine: SwitchStateMachine,
        val duplicate: DuplicateEngine,
        val backup: BackupEngine,
        val migration: MigrationEngine
    )

    private fun newHarness(): Harness {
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
        return Harness(fs, paths, journal, meta, trash, recovery, machine, duplicate, backup, migration)
    }

    private fun seedManagedApp(h: Harness) {
        h.fs.uids[pkg] = uid
        h.fs.enabled[pkg] = true
        h.fs.seedFileText("${h.paths.liveCe(pkg)}/token.txt", "MAIN_CE", uid)
        h.fs.seedFileText("${h.paths.liveDe(pkg)}/key.txt", "MAIN_DE", uid)
        h.fs.seedFileText("${h.paths.liveExt(pkg)}/media.txt", "MAIN_EXT", uid)
        h.fs.seedFileText("${h.paths.slotCe(pkg, "alt")}/token.txt", "ALT_CE", uid)
        h.fs.seedFileText("${h.paths.slotDe(pkg, "alt")}/key.txt", "ALT_DE", uid)
        h.fs.seedFileText("${h.paths.slotExt(pkg, "alt")}/media.txt", "ALT_EXT", uid)
        h.fs.seedFileText("${h.paths.slotCe(pkg, "work")}/token.txt", "WORK_CE", uid)
        h.fs.seedFileText("${h.paths.slotDe(pkg, "work")}/key.txt", "WORK_DE", uid)
        h.fs.seedFileText("${h.paths.slotExt(pkg, "work")}/media.txt", "WORK_EXT", uid)

        assertEquals(
            FileSystem.ERR_OK,
            h.meta.write(
                AppMetadata(
                    packageName = pkg,
                    activeSlotId = "main",
                    includeExternalByDefault = true,
                    slots = listOf(
                        AccountSlot(
                            id = "main", name = "Main", isActive = true, includeExternal = true, lastKnownUid = uid,
                            ceInode = h.fs.lstat(h.paths.liveCe(pkg)).toInode(),
                            deInode = h.fs.lstat(h.paths.liveDe(pkg)).toInode(),
                            extInode = h.fs.lstat(h.paths.liveExt(pkg)).toInode()
                        ),
                        AccountSlot(
                            id = "alt", name = "Alt", isActive = false, includeExternal = true, lastKnownUid = uid,
                            ceInode = h.fs.lstat(h.paths.slotCe(pkg, "alt")).toInode(),
                            deInode = h.fs.lstat(h.paths.slotDe(pkg, "alt")).toInode(),
                            extInode = h.fs.lstat(h.paths.slotExt(pkg, "alt")).toInode()
                        ),
                        AccountSlot(
                            id = "work", name = "Work", isActive = false, includeExternal = true, lastKnownUid = uid,
                            ceInode = h.fs.lstat(h.paths.slotCe(pkg, "work")).toInode(),
                            deInode = h.fs.lstat(h.paths.slotDe(pkg, "work")).toInode(),
                            extInode = h.fs.lstat(h.paths.slotExt(pkg, "work")).toInode()
                        )
                    )
                )
            )
        )
    }

    private fun seedLegacyVault(h: Harness, legacyPkg: String = "com.legacy.app") {
        h.fs.uids[legacyPkg] = 10666
        h.fs.enabled[legacyPkg] = true
        h.fs.seedFileText("${h.paths.liveCe(legacyPkg)}/live.txt", "LIVE_CE", 10666)
        h.fs.seedFileText("${h.paths.liveDe(legacyPkg)}/live.txt", "LIVE_DE", 10666)
        h.fs.seedFileText(
            h.paths.legacyMetaFile(legacyPkg),
            """{"activeSlotId":"main","slots":[{"id":"main","name":"Main"},{"id":"old","name":"Old","includeExternal":true}]}"""
        )
        h.fs.seedFileText("${h.paths.legacySlotDir(legacyPkg, "old")}/ce/a.txt", "OLD_CE")
        h.fs.seedFileText("${h.paths.legacySlotDir(legacyPkg, "old")}/de/b.txt", "OLD_DE")
        h.fs.seedFileText("${h.paths.legacySlotDir(legacyPkg, "old")}/ext/c.txt", "OLD_EXT")
    }

    /**
     * Generic per-mutation crash harness:
     * 1. Dry-runs [action] to count total mutations N.
     * 2. For every n in 1..N: crashes right after mutation #n, then runs recovery and verifies [verify].
     * 3. If [crashDuringRecovery] is true: for every n in 1..N and every recovery mutation r in 1..R,
     *    crashes during recovery at #r, runs a second recovery, and verifies [verify].
     */
    private suspend fun runCrashMatrix(
        name: String,
        crashDuringRecovery: Boolean,
        setup: (Harness) -> Unit,
        action: suspend (Harness) -> EngineResult<*>,
        verify: (Harness, String) -> Unit
    ) {
        val dry = newHarness().also(setup)
        dry.fs.resetMutationCounter()
        val dryRes = action(dry)
        assertTrue("[$name] dry run must succeed, got $dryRes", dryRes is EngineResult.Ok)
        val totalOps = dry.fs.mutationCount
        assertTrue("[$name] expected > 0 mutations, got $totalOps", totalOps > 0)

        val failures = mutableListOf<String>()

        for (n in 1..totalOps) {
            suspend fun setupCrashed(): Pair<Harness, String> {
                val h = newHarness().also(setup)
                h.fs.resetMutationCounter()
                h.fs.crashAfterMutation = n
                val crashed = runCatching { action(h) }.exceptionOrNull()
                val op = h.fs.lastMutationOp
                assertTrue("[$name n=$n ($op)] expected SimulatedCrashException, got $crashed", crashed is SimulatedCrashException)
                return h to op
            }

            if (!crashDuringRecovery) {
                val (h, op) = setupCrashed()
                val ctx = "$name crash#$n[$op]"
                try {
                    val rep = h.recovery.recoverIfNeeded()
                    assertFalse("[$ctx] recoveryNeeded must be false: $rep", rep.recoveryNeeded)
                    assertTrue(
                        "[$ctx] journal must be absent after recovery",
                        h.journal.inspect() is JournalStore.JournalReadResult.Absent
                    )
                    verify(h, ctx)
                } catch (t: Throwable) {
                    failures += "$ctx -> ${t.message}"
                }
            } else {
                val (dryRecH, op) = setupCrashed()
                dryRecH.fs.resetMutationCounter()
                dryRecH.recovery.recoverIfNeeded()
                val totalRec = dryRecH.fs.mutationCount
                for (r in 1..totalRec) {
                    val (h, _) = setupCrashed()
                    h.fs.resetMutationCounter()
                    h.fs.crashAfterMutation = r
                    val recCrashed = runCatching { h.recovery.recoverIfNeeded() }.exceptionOrNull()
                    val recOp = h.fs.lastMutationOp
                    val ctx = "$name crash#$n[$op] recCrash#$r[$recOp]"
                    if (recCrashed !is SimulatedCrashException) {
                        failures += "$ctx -> expected recovery crash, got $recCrashed"
                        continue
                    }
                    try {
                        val rep = h.recovery.recoverIfNeeded()
                        assertFalse("[$ctx] second recovery must succeed: $rep", rep.recoveryNeeded)
                        assertTrue(
                            "[$ctx] journal must be absent after second recovery",
                            h.journal.inspect() is JournalStore.JournalReadResult.Absent
                        )
                        verify(h, ctx)
                    } catch (t: Throwable) {
                        failures += "$ctx -> ${t.message}"
                    }
                }
            }
        }

        assertTrue(
            "[$name crashDuringRecovery=$crashDuringRecovery] ${failures.size} failure(s):\n${failures.joinToString("\n")}",
            failures.isEmpty()
        )
    }

    // ---- 1. RESET (Active & Parked) ----

    @Test
    fun resetActiveAccount_crashAfterEveryMutation_andDuringRecovery() = runBlocking {
        fun verifyResetActive(h: Harness, ctx: String) {
            assertTrue("[$ctx] app must be re-enabled", h.fs.enabled[pkg] == true)
            assertEquals("[$ctx] alt slot untouched", "ALT_CE", h.fs.readTextOrNull("${h.paths.slotCe(pkg, "alt")}/token.txt"))
            val liveText = h.fs.readTextOrNull("${h.paths.liveCe(pkg)}/token.txt")
            val trashed = h.trash.listItems().filter { it.origin == TrashOrigin.RESET_DATA && it.slotId == "main" }
            if (liveText == "MAIN_CE") {
                // Crashed before journal was written: original state untouched.
                assertTrue("[$ctx] live DE intact", h.fs.readTextOrNull("${h.paths.liveDe(pkg)}/key.txt") == "MAIN_DE")
            } else {
                // Reset completed via recovery: old data preserved in Trash, fresh empty live CE/DE dirs exist.
                assertEquals("[$ctx] expected 1 reset trash item", 1, trashed.size)
                val tId = trashed.first().trashId
                assertEquals("[$ctx] CE preserved in trash", "MAIN_CE", h.fs.readTextOrNull("${h.paths.trashDirCe(tId)}/data/token.txt"))
                assertEquals("[$ctx] DE preserved in trash", "MAIN_DE", h.fs.readTextOrNull("${h.paths.trashDirDe(tId)}/data/key.txt"))
                assertEquals("[$ctx] EXT preserved in trash", "MAIN_EXT", h.fs.readTextOrNull("${h.paths.trashDirExt(tId)}/data/media.txt"))
                assertTrue("[$ctx] fresh live CE dir must exist", h.fs.lstat(h.paths.liveCe(pkg)).isDir)
                assertTrue("[$ctx] fresh live DE dir must exist", h.fs.lstat(h.paths.liveDe(pkg)).isDir)
            }
        }
        runCrashMatrix("RESET_ACTIVE", false, ::seedManagedApp, { it.machine.resetAccount(pkg, "main") }, ::verifyResetActive)
        runCrashMatrix("RESET_ACTIVE", true, ::seedManagedApp, { it.machine.resetAccount(pkg, "main") }, ::verifyResetActive)
    }

    @Test
    fun resetParkedAccount_crashAfterEveryMutation_andDuringRecovery() = runBlocking {
        fun verifyResetParked(h: Harness, ctx: String) {
            assertEquals("[$ctx] live main untouched", "MAIN_CE", h.fs.readTextOrNull("${h.paths.liveCe(pkg)}/token.txt"))
            val altExists = h.fs.lstat(h.paths.slotCe(pkg, "alt")).exists
            val trashed = h.trash.listItems().filter { it.origin == TrashOrigin.RESET_DATA && it.slotId == "alt" }
            if (altExists) {
                assertEquals("[$ctx] alt CE intact", "ALT_CE", h.fs.readTextOrNull("${h.paths.slotCe(pkg, "alt")}/token.txt"))
            } else {
                assertFalse("[$ctx] alt DE must be gone", h.fs.lstat(h.paths.slotDe(pkg, "alt")).exists)
                assertFalse("[$ctx] alt EXT must be gone", h.fs.lstat(h.paths.slotExt(pkg, "alt")).exists)
                assertEquals("[$ctx] expected 1 reset trash item", 1, trashed.size)
                val tId = trashed.first().trashId
                assertEquals("[$ctx] alt CE in trash", "ALT_CE", h.fs.readTextOrNull("${h.paths.trashDirCe(tId)}/data/token.txt"))
                assertEquals("[$ctx] alt DE in trash", "ALT_DE", h.fs.readTextOrNull("${h.paths.trashDirDe(tId)}/data/key.txt"))
                assertEquals("[$ctx] alt EXT in trash", "ALT_EXT", h.fs.readTextOrNull("${h.paths.trashDirExt(tId)}/data/media.txt"))
            }
        }
        runCrashMatrix("RESET_PARKED", false, ::seedManagedApp, { it.machine.resetAccount(pkg, "alt") }, ::verifyResetParked)
        runCrashMatrix("RESET_PARKED", true, ::seedManagedApp, { it.machine.resetAccount(pkg, "alt") }, ::verifyResetParked)
    }

    // ---- 2. DELETE_SLOT ----

    @Test
    fun deleteParkedSlot_crashAfterEveryMutation_andDuringRecovery() = runBlocking {
        fun verifyDelete(h: Harness, ctx: String) {
            assertEquals("[$ctx] live main untouched", "MAIN_CE", h.fs.readTextOrNull("${h.paths.liveCe(pkg)}/token.txt"))
            val meta = h.meta.read(pkg)!!
            val hasAltInMeta = meta.slots.any { it.id == "alt" }
            val trashed = h.trash.listItems().filter { it.origin == TrashOrigin.DELETED_ACCOUNT && it.slotId == "alt" }
            if (hasAltInMeta) {
                // Crashed before journal write: nothing moved.
                assertEquals("[$ctx] alt CE intact", "ALT_CE", h.fs.readTextOrNull("${h.paths.slotCe(pkg, "alt")}/token.txt"))
            } else {
                assertFalse("[$ctx] alt CE gone from vault", h.fs.lstat(h.paths.slotCe(pkg, "alt")).exists)
                assertFalse("[$ctx] alt DE gone from vault", h.fs.lstat(h.paths.slotDe(pkg, "alt")).exists)
                assertFalse("[$ctx] alt EXT gone from vault", h.fs.lstat(h.paths.slotExt(pkg, "alt")).exists)
                assertEquals("[$ctx] expected 1 deleted trash item", 1, trashed.size)
                val tId = trashed.first().trashId
                assertEquals("[$ctx] alt CE in trash", "ALT_CE", h.fs.readTextOrNull("${h.paths.trashDirCe(tId)}/data/token.txt"))
                assertEquals("[$ctx] alt DE in trash", "ALT_DE", h.fs.readTextOrNull("${h.paths.trashDirDe(tId)}/data/key.txt"))
                assertEquals("[$ctx] alt EXT in trash", "ALT_EXT", h.fs.readTextOrNull("${h.paths.trashDirExt(tId)}/data/media.txt"))
            }
        }
        runCrashMatrix("DELETE_SLOT", false, ::seedManagedApp, { it.machine.deleteParkedAccount(pkg, "alt") }, ::verifyDelete)
        runCrashMatrix("DELETE_SLOT", true, ::seedManagedApp, { it.machine.deleteParkedAccount(pkg, "alt") }, ::verifyDelete)
    }

    // ---- 3. REMOVE_APP ----

    @Test
    fun removeApp_keepActive_crashAfterEveryMutation_andDuringRecovery() = runBlocking {
        fun verifyRemoveKeepMain(h: Harness, ctx: String) {
            // Kept live account must NEVER be lost or disturbed.
            assertEquals("[$ctx] live CE must stay MAIN_CE", "MAIN_CE", h.fs.readTextOrNull("${h.paths.liveCe(pkg)}/token.txt"))
            assertEquals("[$ctx] live DE must stay MAIN_DE", "MAIN_DE", h.fs.readTextOrNull("${h.paths.liveDe(pkg)}/key.txt"))
            assertEquals("[$ctx] live EXT must stay MAIN_EXT", "MAIN_EXT", h.fs.readTextOrNull("${h.paths.liveExt(pkg)}/media.txt"))
            val appStillInVault = h.fs.lstat(h.paths.appDirCe(pkg)).exists
            if (appStillInVault) {
                // Crashed before journal write: untouched.
                assertEquals("[$ctx] alt still in vault", "ALT_CE", h.fs.readTextOrNull("${h.paths.slotCe(pkg, "alt")}/token.txt"))
                assertEquals("[$ctx] work still in vault", "WORK_CE", h.fs.readTextOrNull("${h.paths.slotCe(pkg, "work")}/token.txt"))
            } else {
                // Completed removal via recovery: appDir gone across CE/DE/EXT, both parked slots safely in Trash with manifests!
                assertFalse("[$ctx] appDirDe gone", h.fs.lstat(h.paths.appDirDe(pkg)).exists)
                assertFalse("[$ctx] appDirExt gone", h.fs.lstat(h.paths.appDirExt(pkg)).exists)
                val trashed = h.trash.listItems().filter { it.origin == TrashOrigin.REMOVED_APP && it.packageName == pkg }
                assertEquals("[$ctx] both parked slots must be in Trash", setOf("alt", "work"), trashed.map { it.slotId }.toSet())
                val altItem = trashed.first { it.slotId == "alt" }
                val workItem = trashed.first { it.slotId == "work" }
                assertEquals("ALT_CE", h.fs.readTextOrNull("${h.paths.trashDirCe(altItem.trashId)}/data/token.txt"))
                assertEquals("ALT_DE", h.fs.readTextOrNull("${h.paths.trashDirDe(altItem.trashId)}/data/key.txt"))
                assertEquals("ALT_EXT", h.fs.readTextOrNull("${h.paths.trashDirExt(altItem.trashId)}/data/media.txt"))
                assertEquals("WORK_CE", h.fs.readTextOrNull("${h.paths.trashDirCe(workItem.trashId)}/data/token.txt"))
                assertEquals("WORK_DE", h.fs.readTextOrNull("${h.paths.trashDirDe(workItem.trashId)}/data/key.txt"))
                assertEquals("WORK_EXT", h.fs.readTextOrNull("${h.paths.trashDirExt(workItem.trashId)}/data/media.txt"))
            }
        }
        runCrashMatrix("REMOVE_APP_KEEP_ACTIVE", false, ::seedManagedApp, { it.machine.removeAppKeepAccount(pkg, "main") }, ::verifyRemoveKeepMain)
        runCrashMatrix("REMOVE_APP_KEEP_ACTIVE", true, ::seedManagedApp, { it.machine.removeAppKeepAccount(pkg, "main") }, ::verifyRemoveKeepMain)
    }

    @Test
    fun removeApp_keepParked_crashAfterEveryMutation() = runBlocking {
        fun verifyRemoveKeepAlt(h: Harness, ctx: String) {
            assertTrue("[$ctx] app must be enabled", h.fs.enabled[pkg] == true)
            val appStillInVault = h.fs.lstat(h.paths.appDirCe(pkg)).exists
            if (appStillInVault) {
                // Crashed during step 1 (switch) or before step 2 journal write: state is consistent (either main or alt live).
                val live = h.fs.readTextOrNull("${h.paths.liveCe(pkg)}/token.txt")
                assertTrue("[$ctx] live must be MAIN_CE or ALT_CE, was $live", live == "MAIN_CE" || live == "ALT_CE")
            } else {
                // Removal finished: ALT is live, main & work are in Trash.
                assertEquals("[$ctx] live CE must be ALT_CE", "ALT_CE", h.fs.readTextOrNull("${h.paths.liveCe(pkg)}/token.txt"))
                assertEquals("[$ctx] live DE must be ALT_DE", "ALT_DE", h.fs.readTextOrNull("${h.paths.liveDe(pkg)}/key.txt"))
                assertEquals("[$ctx] live EXT must be ALT_EXT", "ALT_EXT", h.fs.readTextOrNull("${h.paths.liveExt(pkg)}/media.txt"))
                val trashed = h.trash.listItems().filter { it.origin == TrashOrigin.REMOVED_APP && it.packageName == pkg }
                assertEquals("[$ctx] main & work must be in Trash", setOf("main", "work"), trashed.map { it.slotId }.toSet())
            }
        }
        runCrashMatrix("REMOVE_APP_KEEP_PARKED", false, ::seedManagedApp, { it.machine.removeAppKeepAccount(pkg, "alt") }, ::verifyRemoveKeepAlt)
    }

    // ---- 4. DUPLICATE (Active & Parked) ----

    @Test
    fun duplicateActiveAccount_crashAfterEveryMutation_andDuringRecovery() = runBlocking {
        fun verifyDup(h: Harness, ctx: String) {
            assertTrue("[$ctx] active app must be re-enabled", h.fs.enabled[pkg] == true)
            assertFalse("[$ctx] no leftover .part folders", h.fs.allPaths().any { it.endsWith(".part") })
            assertEquals("[$ctx] source live CE intact", "MAIN_CE", h.fs.readTextOrNull("${h.paths.liveCe(pkg)}/token.txt"))
            assertEquals("[$ctx] source live DE intact", "MAIN_DE", h.fs.readTextOrNull("${h.paths.liveDe(pkg)}/key.txt"))
            assertEquals("[$ctx] source live EXT intact", "MAIN_EXT", h.fs.readTextOrNull("${h.paths.liveExt(pkg)}/media.txt"))
            val meta = h.meta.read(pkg)!!
            if (meta.slots.size == 4) {
                val copySlot = meta.slots.first { it.id !in setOf("main", "alt", "work") }
                assertEquals("[$ctx] copy CE verified", "MAIN_CE", h.fs.readTextOrNull("${h.paths.slotCe(pkg, copySlot.id)}/token.txt"))
                assertEquals("[$ctx] copy DE verified", "MAIN_DE", h.fs.readTextOrNull("${h.paths.slotDe(pkg, copySlot.id)}/key.txt"))
                assertEquals("[$ctx] copy EXT verified", "MAIN_EXT", h.fs.readTextOrNull("${h.paths.slotExt(pkg, copySlot.id)}/media.txt"))
            } else {
                assertEquals("[$ctx] expected original 3 slots on rollback", 3, meta.slots.size)
            }
        }
        runCrashMatrix("DUPLICATE_ACTIVE", false, ::seedManagedApp, { it.duplicate.duplicateAccount(pkg, "main", "Copy", "blue", true) }, ::verifyDup)
        runCrashMatrix("DUPLICATE_ACTIVE", true, ::seedManagedApp, { it.duplicate.duplicateAccount(pkg, "main", "Copy", "blue", true) }, ::verifyDup)
    }

    // ---- 5. RESTORE ----

    @Test
    fun restoreBackup_crashAfterEveryMutation_andDuringRecovery() = runBlocking {
        val backupBytes = run {
            val src = newHarness().also(::seedManagedApp)
            val baos = ByteArrayOutputStream()
            assertTrue(src.backup.exportBackup(pkg, "alt", "secret123".toCharArray(), baos) is EngineResult.Ok)
            baos.toByteArray()
        }
        fun verifyRestore(h: Harness, ctx: String) {
            assertFalse("[$ctx] no leftover .part folders", h.fs.allPaths().any { it.endsWith(".part") })
            assertEquals("[$ctx] existing live CE intact", "MAIN_CE", h.fs.readTextOrNull("${h.paths.liveCe(pkg)}/token.txt"))
            assertEquals("[$ctx] existing alt CE intact", "ALT_CE", h.fs.readTextOrNull("${h.paths.slotCe(pkg, "alt")}/token.txt"))
            val meta = h.meta.read(pkg)!!
            if (meta.slots.size == 4) {
                val restored = meta.slots.first { it.id !in setOf("main", "alt", "work") }
                assertEquals("[$ctx] restored CE intact", "ALT_CE", h.fs.readTextOrNull("${h.paths.slotCe(pkg, restored.id)}/token.txt"))
                assertEquals("[$ctx] restored DE intact", "ALT_DE", h.fs.readTextOrNull("${h.paths.slotDe(pkg, restored.id)}/key.txt"))
                assertEquals("[$ctx] restored EXT intact", "ALT_EXT", h.fs.readTextOrNull("${h.paths.slotExt(pkg, restored.id)}/media.txt"))
            } else {
                assertEquals("[$ctx] expected original 3 slots on rollback", 3, meta.slots.size)
            }
        }
        runCrashMatrix(
            "RESTORE", false, ::seedManagedApp,
            { it.backup.restoreBackupToNewSlot("secret123".toCharArray(), ByteArrayInputStream(backupBytes)) },
            ::verifyRestore
        )
        runCrashMatrix(
            "RESTORE", true, ::seedManagedApp,
            { it.backup.restoreBackupToNewSlot("secret123".toCharArray(), ByteArrayInputStream(backupBytes)) },
            ::verifyRestore
        )
    }

    // ---- 6. MIGRATE ----

    @Test
    fun migrate_crashAfterEveryMutation_andDuringRecovery_andResumes() = runBlocking {
        val legacyPkg = "com.legacy.app"
        fun verifyMigrate(h: Harness, ctx: String) {
            assertFalse("[$ctx] no leftover .part folders", h.fs.allPaths().any { it.endsWith(".part") })
            // Legacy vault must ALWAYS stay completely untouched.
            assertEquals("[$ctx] legacy CE untouched", "OLD_CE", h.fs.readTextOrNull("${h.paths.legacySlotDir(legacyPkg, "old")}/ce/a.txt"))
            assertEquals("[$ctx] legacy DE untouched", "OLD_DE", h.fs.readTextOrNull("${h.paths.legacySlotDir(legacyPkg, "old")}/de/b.txt"))
            assertEquals("[$ctx] legacy EXT untouched", "OLD_EXT", h.fs.readTextOrNull("${h.paths.legacySlotDir(legacyPkg, "old")}/ext/c.txt"))
            // Resuming migration after recovery must always complete cleanly.
            val resumed = runBlocking { h.migration.runManualMigration() }
            assertTrue("[$ctx] resumed migration must succeed, got $resumed", resumed is EngineResult.Ok)
            assertEquals("[$ctx] migrated CE present", "OLD_CE", h.fs.readTextOrNull("${h.paths.slotCe(legacyPkg, "old")}/a.txt"))
            assertEquals("[$ctx] migrated DE present", "OLD_DE", h.fs.readTextOrNull("${h.paths.slotDe(legacyPkg, "old")}/b.txt"))
            assertEquals("[$ctx] migrated EXT present", "OLD_EXT", h.fs.readTextOrNull("${h.paths.slotExt(legacyPkg, "old")}/c.txt"))
        }
        runCrashMatrix("MIGRATE", false, { seedLegacyVault(it, legacyPkg) }, { it.migration.runManualMigration() }, ::verifyMigrate)
        runCrashMatrix("MIGRATE", true, { seedLegacyVault(it, legacyPkg) }, { it.migration.runManualMigration() }, ::verifyMigrate)
    }

    // ---- 7. Unverified/Corrupt Layout Preservation for ALL 6 Operations ----

    @Test
    fun allNonSwitchOperations_neverClearJournalWhenLayoutIsUnverified() {
        // A. RESET with wrong inode -> must pause & preserve journal
        run {
            val h = newHarness().also(::seedManagedApp)
            assertEquals(
                FileSystem.ERR_OK,
                h.journal.write(
                    JournalEntry(
                        opId = "bad_reset",
                        operation = JournalOperation.RESET,
                        packageName = pkg,
                        fromSlotId = "alt",
                        phase = "RESET_PARKED",
                        trashId = "trash_1000_11111111",
                        liveCeInodeBefore = FileInode(99L, 999999L),
                        liveDeInodeBefore = h.fs.lstat(h.paths.slotDe(pkg, "alt")).toInode()
                    )
                )
            )
            val rep = h.recovery.recoverIfNeeded()
            assertTrue("RESET bad inode must pause: $rep", rep.recoveryNeeded)
            assertNotNull("RESET journal must be preserved", h.journal.read())
        }

        // B. DELETE_SLOT with conflicting data at both slot and Trash -> must pause & preserve journal
        run {
            val h = newHarness().also(::seedManagedApp)
            val tId = "trash_1000_22222222"
            h.fs.seedFileText("${h.paths.trashDirCe(tId)}/data/conflict.txt", "CONFLICT")
            assertEquals(
                FileSystem.ERR_OK,
                h.journal.write(
                    JournalEntry(
                        opId = "bad_delete",
                        operation = JournalOperation.DELETE_SLOT,
                        packageName = pkg,
                        fromSlotId = "alt",
                        phase = "JOURNALED",
                        trashId = tId,
                        liveCeInodeBefore = h.fs.lstat(h.paths.slotCe(pkg, "alt")).toInode(),
                        liveDeInodeBefore = h.fs.lstat(h.paths.slotDe(pkg, "alt")).toInode()
                    )
                )
            )
            val rep = h.recovery.recoverIfNeeded()
            assertTrue("DELETE_SLOT conflict must pause: $rep", rep.recoveryNeeded)
            assertNotNull("DELETE_SLOT journal must be preserved", h.journal.read())
        }

        // C. REMOVE_APP must NEVER blindly clear journal (missing trashId or wrong appDir inode pauses!)
        run {
            val h = newHarness().also(::seedManagedApp)
            assertEquals(
                FileSystem.ERR_OK,
                h.journal.write(
                    JournalEntry(
                        opId = "bad_remove_no_trash",
                        operation = JournalOperation.REMOVE_APP,
                        packageName = pkg,
                        fromSlotId = "main",
                        phase = "JOURNALED",
                        trashId = ""
                    )
                )
            )
            val rep1 = h.recovery.recoverIfNeeded()
            assertTrue("REMOVE_APP missing trashId must pause: $rep1", rep1.recoveryNeeded)
            assertNotNull("REMOVE_APP journal must NOT be blindly cleared", h.journal.read())
        }
        run {
            val h = newHarness().also(::seedManagedApp)
            assertEquals(
                FileSystem.ERR_OK,
                h.journal.write(
                    JournalEntry(
                        opId = "bad_remove_wrong_ino",
                        operation = JournalOperation.REMOVE_APP,
                        packageName = pkg,
                        fromSlotId = "main",
                        phase = "JOURNALED",
                        trashId = "trash_1000_33333333",
                        liveCeInodeBefore = FileInode(88L, 888888L),
                        targetCeInodeBefore = h.fs.lstat(h.paths.appDirCe(pkg)).toInode()
                    )
                )
            )
            val rep2 = h.recovery.recoverIfNeeded()
            assertTrue("REMOVE_APP wrong live inode must pause: $rep2", rep2.recoveryNeeded)
            assertNotNull("REMOVE_APP journal must be preserved", h.journal.read())
        }

        // D. DUPLICATE with symlink at `.part` -> must pause & preserve journal
        run {
            val h = newHarness().also(::seedManagedApp)
            h.fs.seedSymlink(h.paths.slotCePart(pkg, "slot_sym"), "/data/system")
            assertEquals(
                FileSystem.ERR_OK,
                h.journal.write(
                    JournalEntry(
                        opId = "bad_dup",
                        operation = JournalOperation.DUPLICATE,
                        packageName = pkg,
                        fromSlotId = "main",
                        toSlotId = "slot_sym",
                        phase = "COPYING"
                    )
                )
            )
            val rep = h.recovery.recoverIfNeeded()
            assertTrue("DUPLICATE symlink must pause: $rep", rep.recoveryNeeded)
            assertNotNull("DUPLICATE journal must be preserved", h.journal.read())
        }

        // E. RESTORE with committed slot metadata pointing to wrong inode -> must pause & preserve journal
        run {
            val h = newHarness().also(::seedManagedApp)
            val meta = h.meta.read(pkg)!!
            val bogusSlot = AccountSlot(
                id = "slot_bad",
                name = "Bad",
                isActive = false,
                ceInode = FileInode(77L, 777777L)
            )
            assertEquals(FileSystem.ERR_OK, h.meta.write(meta.copy(slots = meta.slots + bogusSlot)))
            h.fs.seedFileText("${h.paths.slotCe(pkg, "slot_bad")}/f.txt", "OTHER")
            assertEquals(
                FileSystem.ERR_OK,
                h.journal.write(
                    JournalEntry(
                        opId = "bad_restore",
                        operation = JournalOperation.RESTORE,
                        packageName = pkg,
                        toSlotId = "slot_bad",
                        phase = "EXTRACTING"
                    )
                )
            )
            val rep = h.recovery.recoverIfNeeded()
            assertTrue("RESTORE inode mismatch must pause: $rep", rep.recoveryNeeded)
            assertNotNull("RESTORE journal must be preserved", h.journal.read())
        }

        // F. MIGRATE with both `.part` and final directory present simultaneously -> must pause & preserve journal
        run {
            val h = newHarness()
            val legacyPkg = "com.legacy.app"
            seedLegacyVault(h, legacyPkg)
            h.fs.seedFileText("${h.paths.slotCePart(legacyPkg, "old")}/p.txt", "PART")
            h.fs.seedFileText("${h.paths.slotCe(legacyPkg, "old")}/f.txt", "FINAL")
            assertEquals(
                FileSystem.ERR_OK,
                h.journal.write(
                    JournalEntry(
                        opId = "bad_migrate",
                        operation = JournalOperation.MIGRATE,
                        packageName = legacyPkg,
                        toSlotId = "old",
                        phase = "COPYING"
                    )
                )
            )
            val rep = h.recovery.recoverIfNeeded()
            assertTrue("MIGRATE .part+final conflict must pause: $rep", rep.recoveryNeeded)
            assertNotNull("MIGRATE journal must be preserved", h.journal.read())
        }
    }
}
