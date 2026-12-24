package com.example.domain

import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.nio.ByteBuffer
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

class BackupSecurityTest {

    private val pkg = "com.notes.legacy"
    private val uid = 10420

    private fun makeEnv(): Triple<FakeFileSystem, VaultPaths, BackupEngine> {
        val fs = FakeFileSystem()
        val paths = VaultPaths.DEFAULT
        val lock = Mutex()
        val journal = JournalStore(fs, paths)
        val meta = MetadataStore(fs, paths)
        val trash = TrashManager(fs, paths)
        val recovery = RecoveryEngine(fs, paths, journal, meta, trash)
        val gate = {
            ProbeGateState(
                cePassed = true,
                dePassed = true,
                extPassed = true,
                rebootVerified = true,
                ceRebootOk = true,
                deRebootOk = true,
                extRebootOk = true,
                bindMountPassed = true,
                bindMountExtPassed = true,
                bindRebootOk = true
            )
        }
        fs.uids[pkg] = uid
        fs.enabled[pkg] = true
        fs.seedFileText("${paths.liveCe(pkg)}/note.txt", "hello-legacy", uid = uid)
        fs.seedFileText("${paths.liveDe(pkg)}/de.txt", "de-legacy", uid = uid)
        val backup = BackupEngine(
            fs = fs,
            paths = paths,
            globalLock = lock,
            journalStore = journal,
            metadataStore = meta,
            recoveryEngine = recovery,
            probeGateProvider = gate,
            kdfIterations = 1_000,
            defaultSwitchModeProvider = { SwitchEngineMode.BIND_MOUNT }
        )
        runBlocking {
            val sm = SwitchStateMachine(fs, paths, lock, journal, meta, trash, recovery, gate)
            assertTrue(sm.enrollApp(pkg, includeExternalDefault = false) is EngineResult.Ok)
        }
        return Triple(fs, paths, backup)
    }

    @Test
    fun exportBackup_rejectsPasswordsShorterThan8Chars() = runBlocking {
        val (_, _, backup) = makeEnv()
        val six = backup.exportBackup(pkg, "main", "123456".toCharArray(), ByteArrayOutputStream())
        assertTrue(six is EngineResult.Err)
        assertTrue((six as EngineResult.Err).detail.contains("8"))

        val seven = backup.exportBackup(pkg, "main", "1234567".toCharArray(), ByteArrayOutputStream())
        assertTrue(seven is EngineResult.Err)
    }

    @Test
    fun exportBackup_accepts8CharPassword() = runBlocking {
        val (_, _, backup) = makeEnv()
        val out = ByteArrayOutputStream()
        val ok = backup.exportBackup(pkg, "main", "12345678".toCharArray(), out)
        assertTrue("Expected Ok for 8-char password, got $ok", ok is EngineResult.Ok)
    }

    @Test
    fun restoreBackup_stillRestoresLegacy6CharPasswordArchive() = runBlocking {
        val (fs, paths, backup) = makeEnv()
        val archiveBytes = buildLegacyArchiveWithPassword(
            packageName = pkg,
            slotName = "Legacy Main",
            password = "oldpw6".toCharArray(),
            fileRelPath = "note.txt",
            fileContent = "LEGACY_OK".toByteArray()
        )
        val restored = backup.restoreBackupToNewSlot("oldpw6".toCharArray(), ByteArrayInputStream(archiveBytes))
        assertTrue("Legacy 6-char backup should still restore, got $restored", restored is EngineResult.Ok)
        val (_, slot) = (restored as EngineResult.Ok).value
        assertEquals("LEGACY_OK", fs.readTextOrNull("${paths.bindSlotCe(pkg, slot.id)}/note.txt"))
    }

    /** Constructs a valid v1 TSBK encrypted backup using a 6-char password to simulate an older backup file. */
    private fun buildLegacyArchiveWithPassword(
        packageName: String,
        slotName: String,
        password: CharArray,
        fileRelPath: String,
        fileContent: ByteArray
    ): ByteArray {
        val magic = byteArrayOf('T'.code.toByte(), 'S'.code.toByte(), 'B'.code.toByte(), 'K'.code.toByte())
        val version: Short = 1
        val kdfId = BackupManifest.KDF_PBKDF2_SHA256
        val iterations = 1_000
        val chunkSize = 64 * 1024
        val rng = SecureRandom()
        val salt = ByteArray(32).also { rng.nextBytes(it) }
        val baseNonce = ByteArray(12).also { rng.nextBytes(it) }

        val headerOut = ByteArrayOutputStream()
        DataOutputStream(headerOut).apply {
            write(magic)
            writeShort(version.toInt())
            val kdfBytes = kdfId.toByteArray(Charsets.UTF_8)
            writeByte(kdfBytes.size)
            write(kdfBytes)
            writeInt(iterations)
            writeByte(salt.size)
            write(salt)
            write(baseNonce)
            writeInt(chunkSize)
            flush()
        }
        val header = headerOut.toByteArray()

        val spec = PBEKeySpec(password, salt, iterations, 256)
        val keyBytes = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
        val key = SecretKeySpec(keyBytes, "AES")

        val digest = MessageDigest.getInstance("SHA-256")
        digest.update("ce:F:$fileRelPath:${fileContent.size}\n".toByteArray(Charsets.UTF_8))
        digest.update(fileContent)
        val treeSha = digest.digest().joinToString("") { "%02x".format(it) }

        val manifestJson = SimpleJson.stringify(
            linkedMapOf(
                "formatVersion" to 1,
                "kdfId" to kdfId,
                "kdfIterations" to iterations,
                "packageName" to packageName,
                "slotName" to slotName,
                "includeCe" to true,
                "includeDe" to false,
                "includeExt" to false,
                "fileCount" to 1,
                "totalBytes" to fileContent.size.toLong(),
                "treeSha256" to treeSha,
                "createdAtMs" to 1_700_000_000_000L
            )
        ).toByteArray(Charsets.UTF_8)

        val plainOut = ByteArrayOutputStream()
        val pdos = DataOutputStream(plainOut)

        // REC_MANIFEST
        pdos.writeByte('M'.code)
        pdos.writeByte(0)
        pdos.writeShort(0)
        pdos.writeInt(0)
        pdos.writeLong(manifestJson.size.toLong())
        pdos.write(manifestJson)

        // REC_FILE (ce)
        val scopeBytes = "ce".toByteArray(Charsets.UTF_8)
        val relBytes = fileRelPath.toByteArray(Charsets.UTF_8)
        pdos.writeByte('F'.code)
        pdos.writeByte(scopeBytes.size)
        pdos.write(scopeBytes)
        pdos.writeShort(relBytes.size)
        pdos.write(relBytes)
        pdos.writeInt(0x180)
        pdos.writeLong(fileContent.size.toLong())
        pdos.write(fileContent)

        // REC_EOF
        pdos.writeByte('E'.code)
        pdos.writeByte(0)
        pdos.writeShort(0)
        pdos.writeInt(0)
        pdos.writeLong(0L)
        pdos.flush()

        val plaintext = plainOut.toByteArray()
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        val aad = ByteBuffer.allocate(header.size + 9).put(header).putLong(0L).put(1.toByte()).array()
        cipher.init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(128, baseNonce))
        cipher.updateAAD(aad)
        val ciphertext = cipher.doFinal(plaintext)

        val out = ByteArrayOutputStream()
        out.write(header)
        DataOutputStream(out).apply {
            writeInt(ciphertext.size)
            writeBoolean(true)
            write(ciphertext)
            flush()
        }
        return out.toByteArray()
    }
}
