package com.example.domain

import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream

/**
 * Injects [SimulatedCrashException] after EVERY stage of switch (both RENAME_EXCHANGE and
 * two-rename paths), duplicate, migration, and encrypted restore, then runs [RecoveryEngine]
 * and verifies zero data loss, zero mixed accounts, target re-enabled if it was enabled before,
 * and zero leftover `.part` directories.
 */
class CrashInjectionTest {

    private val fullGate = ProbeGateState(
        cePassed = true, dePassed = true, extPassed = true,
        exchangeSupportedCe = true, exchangeSupportedDe = true, exchangeSupportedExt = true,
        rebootVerified = true, ceRebootOk = true, deRebootOk = true, extRebootOk = true
    )

    private val noExchangeGate = fullGate.copy(
        exchangeSupportedCe = false,
        exchangeSupportedDe = false,
        exchangeSupportedExt = false
    )

    private fun seedApp(fs: FakeFileSystem, paths: VaultPaths, meta: MetadataStore, pkg: String = "com.demo.app", uid: Int = 10111) {
        fs.uids[pkg] = uid
        fs.enabled[pkg] = true
        fs.seedFileText(paths.liveCe(pkg) + "/token.txt", "MAIN_CE", uid)
        fs.seedFileText(paths.liveDe(pkg) + "/key.txt", "MAIN_DE", uid)
        fs.seedFileText(paths.liveExt(pkg) + "/media.txt", "MAIN_EXT", uid)
        fs.seedFileText(paths.slotCe(pkg, "alt") + "/token.txt", "ALT_CE", uid)
        fs.seedFileText(paths.slotDe(pkg, "alt") + "/key.txt", "ALT_DE", uid)
        fs.seedFileText(paths.slotExt(pkg, "alt") + "/media.txt", "ALT_EXT", uid)
        meta.write(
            AppMetadata(
                packageName = pkg,
                activeSlotId = "main",
                includeExternalByDefault = true,
                slots = listOf(
                    AccountSlot(
                        id = "main", name = "Main", isActive = true, includeExternal = true, lastKnownUid = uid,
                        ceInode = fs.lstat(paths.liveCe(pkg)).toInode(),
                        deInode = fs.lstat(paths.liveDe(pkg)).toInode(),
                        extInode = fs.lstat(paths.liveExt(pkg)).toInode()
                    ),
                    AccountSlot(
                        id = "alt", name = "Alt", isActive = false, includeExternal = true, lastKnownUid = uid,
                        ceInode = fs.lstat(paths.slotCe(pkg, "alt")).toInode(),
                        deInode = fs.lstat(paths.slotDe(pkg, "alt")).toInode(),
                        extInode = fs.lstat(paths.slotExt(pkg, "alt")).toInode()
                    )
                )
            )
        )
    }

    private fun assertConsistentAccountState(fs: FakeFileSystem, paths: VaultPaths, pkg: String) {
        val liveCe = fs.readTextOrNull(paths.liveCe(pkg) + "/token.txt")
        val liveDe = fs.readTextOrNull(paths.liveDe(pkg) + "/key.txt")
        val liveExt = fs.readTextOrNull(paths.liveExt(pkg) + "/media.txt")
        val isMainLive = liveCe == "MAIN_CE" && liveDe == "MAIN_DE" && liveExt == "MAIN_EXT" &&
            fs.readTextOrNull(paths.slotCe(pkg, "alt") + "/token.txt") == "ALT_CE" &&
            fs.readTextOrNull(paths.slotDe(pkg, "alt") + "/key.txt") == "ALT_DE" &&
            fs.readTextOrNull(paths.slotExt(pkg, "alt") + "/media.txt") == "ALT_EXT"
        val isAltLive = liveCe == "ALT_CE" && liveDe == "ALT_DE" && liveExt == "ALT_EXT" &&
            fs.readTextOrNull(paths.slotCe(pkg, "main") + "/token.txt") == "MAIN_CE" &&
            fs.readTextOrNull(paths.slotDe(pkg, "main") + "/key.txt") == "MAIN_DE" &&
            fs.readTextOrNull(paths.slotExt(pkg, "main") + "/media.txt") == "MAIN_EXT"
        assertTrue(
            "Mixed or lost account data! live=($liveCe,$liveDe,$liveExt)",
            isMainLive || isAltLive
        )
        assertTrue("Target app must be re-enabled after recovery!", fs.enabled[pkg] == true)
    }

    @Test
    fun switchCrashAfterEveryStage_renameExchangePath() = runBlocking {
        val stages = listOf(
            "SWITCH_LOCKED",
            "SWITCH_JOURNALED",
            "SWITCH_EXCHANGED_BEFORE_PARK",
            "SWITCH_PARKED",
            "SWITCH_ACTIVATED",
            "SWITCH_LABELED",
            "SWITCH_VERIFIED",
            "SWITCH_META_WRITTEN"
        )
        for (stage in stages) {
            val fs = FakeFileSystem()
            val paths = VaultPaths.DEFAULT
            val lock = Mutex()
            val journal = JournalStore(fs, paths)
            val meta = MetadataStore(fs, paths)
            val trash = TrashManager(fs, paths)
            val recovery = RecoveryEngine(fs, paths, journal, meta, trash)
            seedApp(fs, paths, meta)

            val machine = SwitchStateMachine(
                fs, paths, lock, journal, meta, trash, recovery, { fullGate },
                crashHook = { s -> if (s == stage) throw SimulatedCrashException(s) }
            )

            val crashed = runCatching { machine.switchAccount("com.demo.app", "alt", false) }.exceptionOrNull()
            assertTrue("Expected crash at $stage, got $crashed", crashed is SimulatedCrashException)

            val rec = recovery.recoverIfNeeded()
            if (stage != "SWITCH_LOCKED") {
                assertTrue("Recovery should clear/recover journal for $stage", rec.didRecover || journal.read() == null)
            }
            assertNull("Journal must be cleared after recovery at $stage", journal.read())
            assertConsistentAccountState(fs, paths, "com.demo.app")
        }
    }

    @Test
    fun switchCrashAfterEveryStage_twoRenamePath() = runBlocking {
        val stages = listOf(
            "SWITCH_JOURNALED",
            "SWITCH_TWO_RENAME_AFTER_PARK",
            "SWITCH_PARKED",
            "SWITCH_ACTIVATED",
            "SWITCH_LABELED",
            "SWITCH_VERIFIED"
        )
        for (stage in stages) {
            val fs = FakeFileSystem()
            fs.forceExchangeEnosys = true
            val paths = VaultPaths.DEFAULT
            val lock = Mutex()
            val journal = JournalStore(fs, paths)
            val meta = MetadataStore(fs, paths)
            val trash = TrashManager(fs, paths)
            val recovery = RecoveryEngine(fs, paths, journal, meta, trash)
            seedApp(fs, paths, meta)

            val machine = SwitchStateMachine(
                fs, paths, lock, journal, meta, trash, recovery, { noExchangeGate },
                crashHook = { s -> if (s == stage) throw SimulatedCrashException(s) }
            )

            val crashed = runCatching { machine.switchAccount("com.demo.app", "alt", false) }.exceptionOrNull()
            assertTrue("Expected crash at $stage, got $crashed", crashed is SimulatedCrashException)

            recovery.recoverIfNeeded()
            assertNull("Journal must be cleared after recovery at $stage", journal.read())
            assertConsistentAccountState(fs, paths, "com.demo.app")
        }
    }

    @Test
    fun duplicateCrashCleansUpPartDirsAndKeepsSourceIntact() = runBlocking {
        val stages = listOf("DUPLICATE_JOURNALED", "DUPLICATE_CE_COPIED", "DUPLICATE_DE_COPIED", "DUPLICATE_VERIFIED")
        for (stage in stages) {
            val fs = FakeFileSystem()
            val paths = VaultPaths.DEFAULT
            val lock = Mutex()
            val journal = JournalStore(fs, paths)
            val meta = MetadataStore(fs, paths)
            val trash = TrashManager(fs, paths)
            val recovery = RecoveryEngine(fs, paths, journal, meta, trash)
            seedApp(fs, paths, meta)

            val dup = DuplicateEngine(
                fs, paths, lock, journal, meta, recovery, { fullGate },
                crashHook = { s -> if (s == stage) throw SimulatedCrashException(s) }
            )
            val err = runCatching { dup.duplicateAccount("com.demo.app", "main", "Copy", "blue", true) }.exceptionOrNull()
            assertTrue("Expected crash at $stage", err is SimulatedCrashException)

            recovery.recoverIfNeeded()
            assertNull(journal.read())
            assertFalse("Leftover .part found after $stage", fs.allPaths().any { it.endsWith(".part") })
            assertEquals("MAIN_CE", fs.readTextOrNull(paths.liveCe("com.demo.app") + "/token.txt"))
        }
    }

    @Test
    fun migrationCrashLeavesLegacyVaultUntouchedAndResumesCleanly() = runBlocking {
        val stages = listOf("MIGRATE_CE_COPIED", "MIGRATE_CE_VERIFIED")
        for (stage in stages) {
            val fs = FakeFileSystem()
            val paths = VaultPaths.DEFAULT
            val lock = Mutex()
            val journal = JournalStore(fs, paths)
            val meta = MetadataStore(fs, paths)
            val trash = TrashManager(fs, paths)
            val recovery = RecoveryEngine(fs, paths, journal, meta, trash)

            val pkg = "com.legacy.app"
            fs.uids[pkg] = 10400
            fs.seedFileText(paths.legacyMetaFile(pkg), """{"activeSlotId":"main","slots":[{"id":"main","name":"Main"},{"id":"old","name":"Old"}]}""")
            fs.seedFileText(paths.legacySlotDir(pkg, "old") + "/ce/data.txt", "OLD_VAULT_DATA")
            fs.seedFileText(paths.liveCe(pkg) + "/live.txt", "LIVE_DATA")

            var shouldCrash = true
            val mig = MigrationEngine(
                fs, paths, lock, journal, meta, recovery, { fullGate },
                crashHook = { s -> if (shouldCrash && s == stage) throw SimulatedCrashException(s) }
            )

            val err = runCatching { mig.runManualMigration() }.exceptionOrNull()
            assertTrue("Expected crash at $stage", err is SimulatedCrashException)

            recovery.recoverIfNeeded()
            assertNull(journal.read())
            assertFalse("Leftover .part after $stage", fs.allPaths().any { it.endsWith(".part") })
            // Legacy vault must stay untouched!
            assertEquals("OLD_VAULT_DATA", fs.readTextOrNull(paths.legacySlotDir(pkg, "old") + "/ce/data.txt"))

            // Now resume migration cleanly without crashing!
            shouldCrash = false
            val res = mig.runManualMigration()
            assertTrue("Resume failed after $stage: $res", res is EngineResult.Ok)
            assertEquals("OLD_VAULT_DATA", fs.readTextOrNull(paths.slotCe(pkg, "old") + "/data.txt"))
            // Legacy vault STILL untouched until user confirms removal!
            assertEquals("OLD_VAULT_DATA", fs.readTextOrNull(paths.legacySlotDir(pkg, "old") + "/ce/data.txt"))
        }
    }

    @Test
    fun restoreCrashCleansUpPartDirsAndNeverTouchesExistingAccounts() = runBlocking {
        val stages = listOf("RESTORE_JOURNALED", "RESTORE_EXTRACTED", "RESTORE_VERIFIED")
        // Create one valid backup first
        val baseFs = FakeFileSystem()
        val paths = VaultPaths.DEFAULT
        val baseLock = Mutex()
        val baseJournal = JournalStore(baseFs, paths)
        val baseMeta = MetadataStore(baseFs, paths)
        val baseTrash = TrashManager(baseFs, paths)
        val baseRecovery = RecoveryEngine(baseFs, paths, baseJournal, baseMeta, baseTrash)
        seedApp(baseFs, paths, baseMeta)
        val exporter = BackupEngine(baseFs, paths, baseLock, baseJournal, baseMeta, baseRecovery, { fullGate }, kdfIterations = 1_000)
        val baos = ByteArrayOutputStream()
        assertTrue(exporter.exportBackup("com.demo.app", "alt", "secret123".toCharArray(), baos) is EngineResult.Ok)
        val backupBytes = baos.toByteArray()

        for (stage in stages) {
            val fs = FakeFileSystem()
            val lock = Mutex()
            val journal = JournalStore(fs, paths)
            val meta = MetadataStore(fs, paths)
            val trash = TrashManager(fs, paths)
            val recovery = RecoveryEngine(fs, paths, journal, meta, trash)
            seedApp(fs, paths, meta)

            val restorer = BackupEngine(
                fs, paths, lock, journal, meta, recovery, { fullGate },
                kdfIterations = 1_000,
                crashHook = { s -> if (s == stage) throw SimulatedCrashException(s) }
            )
            val err = runCatching {
                restorer.restoreBackupToNewSlot("secret123".toCharArray(), ByteArrayInputStream(backupBytes))
            }.exceptionOrNull()
            assertTrue("Expected crash at $stage", err is SimulatedCrashException)

            recovery.recoverIfNeeded()
            assertNull(journal.read())
            assertFalse("Leftover .part after $stage", fs.allPaths().any { it.endsWith(".part") })
            assertEquals("MAIN_CE", fs.readTextOrNull(paths.liveCe("com.demo.app") + "/token.txt"))
        }
    }
}
