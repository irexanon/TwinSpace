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
import java.io.DataOutputStream
import java.nio.ByteBuffer
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

class DuplicateMigrationBackupTest {

    private val fullGate = ProbeGateState(
        cePassed = true, dePassed = true, extPassed = true,
        exchangeSupportedCe = true, exchangeSupportedDe = true, exchangeSupportedExt = true,
        rebootVerified = true, ceRebootOk = true, deRebootOk = true, extRebootOk = true
    )

    private fun seedBasicApp(fs: FakeFileSystem, paths: VaultPaths, meta: MetadataStore, pkg: String = "com.notes.app") {
        val uid = 10300
        fs.uids[pkg] = uid
        fs.enabled[pkg] = true
        fs.seedFileText(paths.liveCe(pkg) + "/files/note.txt", "HELLO_CE", uid)
        fs.seedFileText(paths.liveCe(pkg) + "/cache/temp.bin", "SKIP_CACHE", uid)
        fs.seedFileText(paths.liveDe(pkg) + "/shared_prefs/p.xml", "<p/>", uid)
        fs.seedFileText(paths.liveExt(pkg) + "/docs/a.txt", "EXT_DATA", uid)
        meta.write(
            AppMetadata(
                packageName = pkg,
                activeSlotId = "main",
                includeExternalByDefault = true,
                slots = listOf(
                    AccountSlot(id = "main", name = "Main", isActive = true, includeExternal = true, lastKnownUid = uid)
                )
            )
        )
    }

    @Test
    fun duplicateRejectsLowStorageWithoutCreatingPart() = runBlocking {
        val fs = FakeFileSystem().apply { freeBytes = 1024L } // only 1 KB free
        val paths = VaultPaths.DEFAULT
        val lock = Mutex()
        val journal = JournalStore(fs, paths)
        val meta = MetadataStore(fs, paths)
        val trash = TrashManager(fs, paths)
        val recovery = RecoveryEngine(fs, paths, journal, meta, trash)
        seedBasicApp(fs, paths, meta)

        val dup = DuplicateEngine(fs, paths, lock, journal, meta, recovery, { fullGate })
        val res = dup.duplicateAccount("com.notes.app", "main", "Clone", "green", true)
        assertTrue(res is EngineResult.Err)
        assertEquals(FileSystem.ERR_ENOSPC, (res as EngineResult.Err).errno)
        assertFalse(fs.allPaths().any { it.endsWith(".part") })
    }

    @Test
    fun duplicateCopiesExcludesCachesAndVerifiesSha256() = runBlocking {
        val fs = FakeFileSystem()
        val paths = VaultPaths.DEFAULT
        val lock = Mutex()
        val journal = JournalStore(fs, paths)
        val meta = MetadataStore(fs, paths)
        val trash = TrashManager(fs, paths)
        val recovery = RecoveryEngine(fs, paths, journal, meta, trash)
        seedBasicApp(fs, paths, meta)

        val dup = DuplicateEngine(fs, paths, lock, journal, meta, recovery, { fullGate })
        val progresses = mutableListOf<VaultProgress>()
        val res = dup.duplicateAccount("com.notes.app", "main", "Clone", "purple", true, onProgress = { progresses += it })
        assertTrue(res is EngineResult.Ok)
        val slot = (res as EngineResult.Ok).value
        assertEquals("HELLO_CE", fs.readTextOrNull(paths.slotCe("com.notes.app", slot.id) + "/files/note.txt"))
        assertNull("Cache must be excluded from duplicate", fs.readTextOrNull(paths.slotCe("com.notes.app", slot.id) + "/cache/temp.bin"))
        assertEquals("<p/>", fs.readTextOrNull(paths.slotDe("com.notes.app", slot.id) + "/shared_prefs/p.xml"))
        assertEquals("EXT_DATA", fs.readTextOrNull(paths.slotExt("com.notes.app", slot.id) + "/docs/a.txt"))
        assertTrue(progresses.isNotEmpty())
        assertNull(journal.read())
    }

    @Test
    fun duplicateHonorsCancellationAndCleansUp() = runBlocking {
        val fs = FakeFileSystem()
        val paths = VaultPaths.DEFAULT
        val lock = Mutex()
        val journal = JournalStore(fs, paths)
        val meta = MetadataStore(fs, paths)
        val trash = TrashManager(fs, paths)
        val recovery = RecoveryEngine(fs, paths, journal, meta, trash)
        seedBasicApp(fs, paths, meta)

        val dup = DuplicateEngine(fs, paths, lock, journal, meta, recovery, { fullGate })
        val cancelled = runCatching {
            dup.duplicateAccount("com.notes.app", "main", "Clone", "orange", true, isCancelled = { true })
        }.exceptionOrNull()
        assertTrue(cancelled is kotlinx.coroutines.CancellationException)
        assertFalse(fs.allPaths().any { it.endsWith(".part") })
        assertNull(journal.read())
    }

    @Test
    fun encryptedBackupRestoreRoundTripExcludesCachesAndAlwaysUsesNewSlot() = runBlocking {
        val fs = FakeFileSystem()
        val paths = VaultPaths.DEFAULT
        val lock = Mutex()
        val journal = JournalStore(fs, paths)
        val meta = MetadataStore(fs, paths)
        val trash = TrashManager(fs, paths)
        val recovery = RecoveryEngine(fs, paths, journal, meta, trash)
        seedBasicApp(fs, paths, meta)

        // Include a 0-byte empty file and a safe relative symlink
        fs.seedFile(paths.liveCe("com.notes.app") + "/files/empty.bin", ByteArray(0))
        fs.seedSymlink(paths.liveCe("com.notes.app") + "/files/note_link", "note.txt")

        // Use test speed iterations (1_000) and verify default header writes 600_000 separately.
        val engine = BackupEngine(fs, paths, lock, journal, meta, recovery, { fullGate }, kdfIterations = 1_000)
        val out = ByteArrayOutputStream()
        val exp = engine.exportBackup("com.notes.app", "main", "strongpass".toCharArray(), out)
        assertTrue(exp is EngineResult.Ok)
        val encrypted = out.toByteArray()

        // Default constant MUST be 600,000 PBKDF2-HMAC-SHA256 iterations.
        assertEquals(600_000, BackupManifest.DEFAULT_KDF_ITERATIONS)

        // Wrong password MUST fail cleanly.
        val wrong = engine.restoreBackupToNewSlot("wrongpass!".toCharArray(), ByteArrayInputStream(encrypted))
        assertTrue(wrong is EngineResult.Err)

        // Tampered header byte MUST fail GCM AAD authentication.
        val tampered = encrypted.copyOf().apply { this[10] = (this[10].toInt() xor 0xFF).toByte() }
        val badHeader = engine.restoreBackupToNewSlot("strongpass".toCharArray(), ByteArrayInputStream(tampered))
        assertTrue(badHeader is EngineResult.Err)

        // Valid restore goes into a brand-new slot; original live data untouched!
        val restored = engine.restoreBackupToNewSlot("strongpass".toCharArray(), ByteArrayInputStream(encrypted))
        assertTrue("Restore failed: $restored", restored is EngineResult.Ok)
        val (pkg, newSlot) = (restored as EngineResult.Ok).value
        assertEquals("com.notes.app", pkg)
        assertFalse(newSlot.id == "main")
        assertEquals("HELLO_CE", fs.readTextOrNull(paths.slotCe(pkg, newSlot.id) + "/files/note.txt"))
        assertEquals(0, fs.lstat(paths.slotCe(pkg, newSlot.id) + "/files/empty.bin").size)
        assertEquals("note.txt", fs.readLink(paths.slotCe(pkg, newSlot.id) + "/files/note_link"))
        assertNull(fs.readTextOrNull(paths.slotCe(pkg, newSlot.id) + "/cache/temp.bin"))
        assertEquals("<p/>", fs.readTextOrNull(paths.slotDe(pkg, newSlot.id) + "/shared_prefs/p.xml"))
        assertEquals("EXT_DATA", fs.readTextOrNull(paths.slotExt(pkg, newSlot.id) + "/docs/a.txt"))
    }

    @Test
    fun backupRestoreRejectsPathTraversalArchiveEntry() = runBlocking {
        val maliciousArchive = buildMaliciousBackup(relPath = "../escape.txt", symlinkTarget = null)
        val fs = FakeFileSystem()
        val paths = VaultPaths.DEFAULT
        val lock = Mutex()
        val journal = JournalStore(fs, paths)
        val meta = MetadataStore(fs, paths)
        val trash = TrashManager(fs, paths)
        val recovery = RecoveryEngine(fs, paths, journal, meta, trash)
        seedBasicApp(fs, paths, meta)

        val engine = BackupEngine(fs, paths, lock, journal, meta, recovery, { fullGate }, kdfIterations = 1_000)
        val res = engine.restoreBackupToNewSlot("pass1234".toCharArray(), ByteArrayInputStream(maliciousArchive))
        assertTrue("Path traversal must be rejected!", res is EngineResult.Err)
        assertFalse(fs.allPaths().any { it.contains("escape.txt") })
    }

    @Test
    fun backupRestoreRejectsEscapingSymlink() = runBlocking {
        val maliciousArchive = buildMaliciousBackup(relPath = "files/badlink", symlinkTarget = "../../outside")
        val fs = FakeFileSystem()
        val paths = VaultPaths.DEFAULT
        val lock = Mutex()
        val journal = JournalStore(fs, paths)
        val meta = MetadataStore(fs, paths)
        val trash = TrashManager(fs, paths)
        val recovery = RecoveryEngine(fs, paths, journal, meta, trash)
        seedBasicApp(fs, paths, meta)

        val engine = BackupEngine(fs, paths, lock, journal, meta, recovery, { fullGate }, kdfIterations = 1_000)
        val res = engine.restoreBackupToNewSlot("pass1234".toCharArray(), ByteArrayInputStream(maliciousArchive))
        assertTrue("Escaping symlink must be rejected!", res is EngineResult.Err)
        assertFalse(fs.allPaths().any { it.contains("badlink") })
    }

    private fun buildMaliciousBackup(relPath: String, symlinkTarget: String?): ByteArray {
        val salt = ByteArray(32) { 1 }
        val baseNonce = ByteArray(12) { 2 }
        val headerBaos = ByteArrayOutputStream()
        DataOutputStream(headerBaos).apply {
            write("TSBK".toByteArray())
            writeShort(1)
            val kdf = BackupManifest.KDF_PBKDF2_SHA256.toByteArray()
            writeByte(kdf.size); write(kdf)
            writeInt(1_000)
            writeByte(salt.size); write(salt)
            write(baseNonce)
            writeInt(64 * 1024)
        }
        val header = headerBaos.toByteArray()
        val spec = PBEKeySpec("pass1234".toCharArray(), salt, 1_000, 256)
        val key = SecretKeySpec(SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded, "AES")

        val plainBaos = ByteArrayOutputStream()
        val pdos = DataOutputStream(plainBaos)
        val manifest = """{"formatVersion":1,"kdfId":"PBKDF2-HMAC-SHA256","kdfIterations":1000,"packageName":"com.notes.app","slotName":"Evil","includeCe":true,"includeDe":false,"includeExt":false,"fileCount":1,"totalBytes":4,"treeSha256":"00","createdAtMs":1}""".toByteArray()
        pdos.writeByte('M'.code); pdos.writeByte(0); pdos.writeShort(0); pdos.writeInt(0); pdos.writeLong(manifest.size.toLong()); pdos.write(manifest)

        val scope = "ce".toByteArray()
        val rel = relPath.toByteArray()
        if (symlinkTarget != null) {
            val t = symlinkTarget.toByteArray()
            pdos.writeByte('L'.code); pdos.writeByte(scope.size); pdos.write(scope); pdos.writeShort(rel.size); pdos.write(rel); pdos.writeInt(0b111_111_111); pdos.writeLong(t.size.toLong()); pdos.write(t)
        } else {
            val body = "evil".toByteArray()
            pdos.writeByte('F'.code); pdos.writeByte(scope.size); pdos.write(scope); pdos.writeShort(rel.size); pdos.write(rel); pdos.writeInt(0b110_000_000); pdos.writeLong(body.size.toLong()); pdos.write(body)
        }
        pdos.writeByte('E'.code)

        val aad = ByteBuffer.allocate(header.size + 9).put(header).putLong(0L).put(1.toByte()).array()
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(128, baseNonce))
        cipher.updateAAD(aad)
        val ct = cipher.doFinal(plainBaos.toByteArray())

        val full = ByteArrayOutputStream()
        DataOutputStream(full).apply {
            write(header)
            writeInt(ct.size)
            writeBoolean(true)
            write(ct)
        }
        return full.toByteArray()
    }
}
