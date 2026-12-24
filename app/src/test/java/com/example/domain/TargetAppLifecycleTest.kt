package com.example.domain

import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Investigative lifecycle tests modeling Android `installd` + `PackageManagerService` behavior
 * when the target app is:
 * 1. Cleared (`pm clear` / Settings -> Clear storage)
 * 2. Uninstalled (`pm uninstall` / Settings -> Uninstall)
 * 3. Updated (in-place APK upgrade, or uninstall + reinstall with a new UID)
 * while a secondary account is bind-mounted.
 *
 * These tests explicitly verify the real Linux/Android VFS consequence of mounting into PID 1 / `installd`:
 * - A writable bind-mount visible inside `installd`'s mount namespace IS traversed by
 *   `installd::clear_app_data()` and `installd::destroy_app_data()` (`delete_dir_contents`),
 *   which deletes the mounted secondary slot's contents BEFORE `rmdir` hits `EBUSY`.
 * - Main underneath and other unmounted secondary slots survive.
 * - Returning to Main (`returnToMain()`) beforehand—or isolating mounts out of `installd`'s
 *   namespace when the ROM separates `zygote` from `installd`—fully protects secondary slots.
 */
class TargetAppLifecycleTest {

    private val pkg = "com.whatsapp"
    private val initialUid = 10444

    private val bindGate = ProbeGateState(
        rebootVerified = true,
        bindMountPassed = true,
        bindMountExtPassed = true,
        bindRebootOk = true,
        extRebootOk = true
    )

    private data class Env(
        val fs: FakeFileSystem,
        val paths: VaultPaths,
        val machine: SwitchStateMachine,
        val meta: MetadataStore,
        val workId: String,
        val personalId: String
    )

    private fun setupMountedApp(installdSharesMounts: Boolean): Env = runBlocking {
        val fs = FakeFileSystem()
        fs.mirrorMountsInHostNs = installdSharesMounts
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
            probeGateProvider = { bindGate }
        )

        fs.uids[pkg] = initialUid
        fs.enabled[pkg] = true
        fs.seedFileText("${paths.liveCe(pkg)}/databases/msgstore.db", "MAIN_CE_DB", uid = initialUid)
        fs.seedFileText("${paths.liveCe(pkg)}/code_cache/compiled.oat", "MAIN_CODE_CACHE", uid = initialUid)
        fs.seedFileText("${paths.liveDe(pkg)}/shared_prefs/boot.xml", "MAIN_DE_PREFS", uid = initialUid)
        fs.seedFileText("${paths.liveExt(pkg)}/media/photo.jpg", "MAIN_EXT_PHOTO", uid = initialUid)

        assertTrue(machine.enrollApp(pkg, includeExternalDefault = true) is EngineResult.Ok)

        val work = (machine.createFreshAccount(pkg, "Work", "green", includeExternal = true) as EngineResult.Ok).value
        fs.seedFileText("${paths.bindSlotCe(pkg, work.id)}/databases/msgstore.db", "WORK_CE_DB", uid = initialUid)
        fs.seedFileText("${paths.bindSlotCe(pkg, work.id)}/code_cache/compiled.oat", "WORK_CODE_CACHE", uid = initialUid)
        fs.seedFileText("${paths.bindSlotDe(pkg, work.id)}/shared_prefs/boot.xml", "WORK_DE_PREFS", uid = initialUid)
        fs.seedFileText("${paths.bindSlotExt(pkg, work.id)}/media/photo.jpg", "WORK_EXT_PHOTO", uid = initialUid)

        val personal = (machine.createFreshAccount(pkg, "Personal", "orange", includeExternal = true) as EngineResult.Ok).value
        fs.seedFileText("${paths.bindSlotCe(pkg, personal.id)}/databases/msgstore.db", "PERSONAL_CE_DB", uid = initialUid)
        fs.seedFileText("${paths.bindSlotDe(pkg, personal.id)}/shared_prefs/boot.xml", "PERSONAL_DE_PREFS", uid = initialUid)
        fs.seedFileText("${paths.bindSlotExt(pkg, personal.id)}/media/photo.jpg", "PERSONAL_EXT_PHOTO", uid = initialUid)

        // Mount Work active
        assertTrue(machine.switchAccount(pkg, work.id, launchAfter = false) is EngineResult.Ok)
        Env(fs, paths, machine, meta, work.id, personal.id)
    }

    /**
     * Models Android's `installd::delete_dir_contents(path)` running in `installd`'s mount namespace.
     * When `installdSharesMounts == true` (PID 1 mount propagation), `path` resolves to the bind-mounted
     * source directory in `/data/local/.twinspace_vault/...`.
     */
    private fun deleteDirContentsAsInstalld(fs: FakeFileSystem, path: String, installdSharesMounts: Boolean) {
        val effectiveDir = if (installdSharesMounts) fs.zygoteMounts[path] ?: path else path
        val entries = fs.listDir(effectiveDir) ?: return
        for (entry in entries) {
            val child = "$effectiveDir/${entry.name}"
            if (entry.kind == FileSystem.EntryKind.DIR) {
                deleteDirContentsAsInstalld(fs, child, installdSharesMounts = false)
                fs.rmdirEmpty(child)
            } else {
                fs.unlinkFile(child)
            }
        }
    }

    /** Models `pm clear <pkg>` / Settings -> Clear storage (`installd::clear_app_data`). */
    private fun simulateInstalldClearData(env: Env, installdSharesMounts: Boolean) {
        deleteDirContentsAsInstalld(env.fs, env.paths.liveCe(pkg), installdSharesMounts)
        deleteDirContentsAsInstalld(env.fs, env.paths.liveDe(pkg), installdSharesMounts)
        deleteDirContentsAsInstalld(env.fs, env.paths.liveExt(pkg), installdSharesMounts)
    }

    /**
     * Models `pm uninstall <pkg>` (`installd::destroy_app_data`):
     * First runs `delete_dir_contents()` on CE/DE/EXT, then attempts `rmdir(target)`.
     * Returns whether `rmdir` hit EBUSY because a mountpoint was active in `installd`.
     */
    private fun simulateInstalldUninstall(env: Env, installdSharesMounts: Boolean): Boolean {
        var hitMountpointEbusy = false
        for (target in listOf(env.paths.liveCe(pkg), env.paths.liveDe(pkg), env.paths.liveExt(pkg))) {
            deleteDirContentsAsInstalld(env.fs, target, installdSharesMounts)
            if (installdSharesMounts && target in env.fs.zygoteMounts) {
                // Kernel returns EBUSY on rmdir() of an active mountpoint AFTER contents were already deleted!
                hitMountpointEbusy = true
            } else {
                env.fs.rmdirEmpty(target)
            }
        }
        env.fs.uids.remove(pkg)
        return hitMountpointEbusy
    }

    /** Models an in-place APK update (`PackageManagerService` preserves UID & data, clears `code_cache`). */
    private fun simulateApkUpdate(env: Env, installdSharesMounts: Boolean) {
        val effectiveCe = if (installdSharesMounts) env.fs.zygoteMounts[env.paths.liveCe(pkg)] ?: env.paths.liveCe(pkg) else env.paths.liveCe(pkg)
        deleteDirContentsAsInstalld(env.fs, "$effectiveCe/code_cache", installdSharesMounts = false)
    }

    @Test
    fun clearDataWhileSecondaryMounted_inPid1InstalldNs_wipesMountedSecondarySlot_whileMainAndOtherSlotsSurvive() {
        val env = setupMountedApp(installdSharesMounts = true)

        simulateInstalldClearData(env, installdSharesMounts = true)

        // FINDING: The mounted secondary slot (Work) IS WIPED by installd::clear_app_data!
        assertNull(
            "Mounted Work CE DB is deleted when installd shares the bind-mount",
            env.fs.readTextOrNull("${env.paths.bindSlotCe(pkg, env.workId)}/databases/msgstore.db")
        )
        assertNull(
            "Mounted Work DE prefs are deleted when installd shares the bind-mount",
            env.fs.readTextOrNull("${env.paths.bindSlotDe(pkg, env.workId)}/shared_prefs/boot.xml")
        )
        assertNull(
            "Mounted Work EXT photo is deleted when installd shares the bind-mount",
            env.fs.readTextOrNull("${env.paths.bindSlotExt(pkg, env.workId)}/media/photo.jpg")
        )

        // Main (hidden underneath the mountpoint) and unmounted secondary slot (Personal) survive!
        assertEquals("MAIN_CE_DB", env.fs.readTextOrNull("${env.paths.liveCe(pkg)}/databases/msgstore.db"))
        assertEquals("MAIN_DE_PREFS", env.fs.readTextOrNull("${env.paths.liveDe(pkg)}/shared_prefs/boot.xml"))
        assertEquals("PERSONAL_CE_DB", env.fs.readTextOrNull("${env.paths.bindSlotCe(pkg, env.personalId)}/databases/msgstore.db"))
        assertEquals("PERSONAL_DE_PREFS", env.fs.readTextOrNull("${env.paths.bindSlotDe(pkg, env.personalId)}/shared_prefs/boot.xml"))
        assertEquals("PERSONAL_EXT_PHOTO", env.fs.readTextOrNull("${env.paths.bindSlotExt(pkg, env.personalId)}/media/photo.jpg"))
    }

    @Test
    fun uninstallWhileSecondaryMounted_inPid1InstalldNs_wipesMountedSecondaryBeforeEbusy_whileOtherSlotsSurvive() {
        val env = setupMountedApp(installdSharesMounts = true)

        val hitEbusy = simulateInstalldUninstall(env, installdSharesMounts = true)
        assertTrue("rmdir on active mountpoint hits EBUSY only AFTER contents are wiped", hitEbusy)

        // FINDING: Even though rmdir hits EBUSY, installd already wiped all files inside Work!
        assertNull(env.fs.readTextOrNull("${env.paths.bindSlotCe(pkg, env.workId)}/databases/msgstore.db"))
        assertNull(env.fs.readTextOrNull("${env.paths.bindSlotDe(pkg, env.workId)}/shared_prefs/boot.xml"))
        assertNull(env.fs.readTextOrNull("${env.paths.bindSlotExt(pkg, env.workId)}/media/photo.jpg"))

        // Unmounted secondary slot (Personal) in /data/local/.twinspace_vault survives completely intact
        assertEquals("PERSONAL_CE_DB", env.fs.readTextOrNull("${env.paths.bindSlotCe(pkg, env.personalId)}/databases/msgstore.db"))
        assertEquals("PERSONAL_DE_PREFS", env.fs.readTextOrNull("${env.paths.bindSlotDe(pkg, env.personalId)}/shared_prefs/boot.xml"))
        assertEquals("PERSONAL_EXT_PHOTO", env.fs.readTextOrNull("${env.paths.bindSlotExt(pkg, env.personalId)}/media/photo.jpg"))
    }

    @Test
    fun returnToMainBeforeClearDataOrUninstall_protectsAllSecondarySlotsCompletely() = runBlocking {
        // Case A: Return to Main -> Clear Data
        run {
            val env = setupMountedApp(installdSharesMounts = true)
            assertTrue(env.machine.returnToMain(pkg) is EngineResult.Ok)
            assertTrue(env.fs.zygoteMounts.isEmpty())

            simulateInstalldClearData(env, installdSharesMounts = true)

            // Main was cleared (as user requested), BOTH secondary slots are 100% intact!
            assertNull(env.fs.readTextOrNull("${env.paths.liveCe(pkg)}/databases/msgstore.db"))
            assertEquals("WORK_CE_DB", env.fs.readTextOrNull("${env.paths.bindSlotCe(pkg, env.workId)}/databases/msgstore.db"))
            assertEquals("WORK_DE_PREFS", env.fs.readTextOrNull("${env.paths.bindSlotDe(pkg, env.workId)}/shared_prefs/boot.xml"))
            assertEquals("WORK_EXT_PHOTO", env.fs.readTextOrNull("${env.paths.bindSlotExt(pkg, env.workId)}/media/photo.jpg"))
            assertEquals("PERSONAL_CE_DB", env.fs.readTextOrNull("${env.paths.bindSlotCe(pkg, env.personalId)}/databases/msgstore.db"))
        }

        // Case B: Return to Main -> Uninstall
        run {
            val env = setupMountedApp(installdSharesMounts = true)
            assertTrue(env.machine.returnToMain(pkg) is EngineResult.Ok)
            assertTrue(env.fs.zygoteMounts.isEmpty())

            val hitEbusy = simulateInstalldUninstall(env, installdSharesMounts = true)
            assertFalse("Clean unmount means uninstall removes Main cleanly without EBUSY", hitEbusy)
            assertFalse(env.fs.lstat(env.paths.liveCe(pkg)).exists)

            // BOTH secondary slots survive uninstall completely intact!
            assertEquals("WORK_CE_DB", env.fs.readTextOrNull("${env.paths.bindSlotCe(pkg, env.workId)}/databases/msgstore.db"))
            assertEquals("PERSONAL_CE_DB", env.fs.readTextOrNull("${env.paths.bindSlotCe(pkg, env.personalId)}/databases/msgstore.db"))
        }
    }

    @Test
    fun clearDataAndUninstall_whenInstalldHasSeparateNamespaceFromZygote_protectMountedSecondarySlot() {
        // Demonstrates the proposed Zygote-only isolation fix: installd does NOT see the secondary bind-mount
        val env = setupMountedApp(installdSharesMounts = false)

        simulateInstalldClearData(env, installdSharesMounts = false)

        // installd cleared Main; mounted Work AND unmounted Personal BOTH survive 100%!
        assertNull(env.fs.readTextOrNull("${env.paths.liveCe(pkg)}/databases/msgstore.db"))
        assertEquals("WORK_CE_DB", env.fs.readTextOrNull("${env.paths.bindSlotCe(pkg, env.workId)}/databases/msgstore.db"))
        assertEquals("WORK_DE_PREFS", env.fs.readTextOrNull("${env.paths.bindSlotDe(pkg, env.workId)}/shared_prefs/boot.xml"))
        assertEquals("PERSONAL_CE_DB", env.fs.readTextOrNull("${env.paths.bindSlotCe(pkg, env.personalId)}/databases/msgstore.db"))
    }

    @Test
    fun apkUpdateWhileSecondaryMounted_preservesAllAccounts_andReinstallNewUidRelabelsOnSwitch() = runBlocking {
        val env = setupMountedApp(installdSharesMounts = true)

        // 1. In-place APK update: only code_cache cleared; mounted Work, hidden Main, and Personal all survive
        simulateApkUpdate(env, installdSharesMounts = true)
        assertNull(env.fs.readTextOrNull("${env.paths.bindSlotCe(pkg, env.workId)}/code_cache/compiled.oat"))
        assertEquals("WORK_CE_DB", env.fs.readTextOrNull("${env.paths.bindSlotCe(pkg, env.workId)}/databases/msgstore.db"))
        assertEquals("MAIN_CE_DB", env.fs.readTextOrNull("${env.paths.liveCe(pkg)}/databases/msgstore.db"))
        assertEquals("PERSONAL_CE_DB", env.fs.readTextOrNull("${env.paths.bindSlotCe(pkg, env.personalId)}/databases/msgstore.db"))

        // 2. Return to Main -> Uninstall -> Reinstall with a brand-new UID -> Switch to Work relabels ownership automatically
        assertTrue(env.machine.returnToMain(pkg) is EngineResult.Ok)
        simulateInstalldUninstall(env, installdSharesMounts = true)

        val newUid = initialUid + 77
        val newCtx = "u:object_r:app_data_file:s0:c200,c256"
        env.fs.uids[pkg] = newUid
        env.fs.enabled[pkg] = true
        env.fs.seedDir(env.paths.liveCe(pkg), uid = newUid, ctx = newCtx)
        env.fs.seedDir(env.paths.liveDe(pkg), uid = newUid, ctx = newCtx)
        env.fs.seedDir(env.paths.liveExt(pkg), uid = newUid, ctx = "u:object_r:media_rw_data_file:s0")

        val swBack = env.machine.switchAccount(pkg, env.workId, launchAfter = false)
        assertTrue("Switching back to Work after reinstall with new UID failed: $swBack", swBack is EngineResult.Ok)
        assertEquals(newUid, env.fs.lstat(env.paths.bindSlotCe(pkg, env.workId)).uid)
        assertEquals(newUid, env.fs.lstat("${env.paths.bindSlotCe(pkg, env.workId)}/databases/msgstore.db").uid)
        assertEquals(newCtx, env.fs.getSelinuxContext(env.paths.bindSlotCe(pkg, env.workId)))
        assertEquals("WORK_CE_DB", env.fs.readTextOrNull("${env.paths.bindSlotCe(pkg, env.workId)}/databases/msgstore.db"))
    }
}
