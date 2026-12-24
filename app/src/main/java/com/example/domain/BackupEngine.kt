package com.example.domain

import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.nio.ByteBuffer
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.UUID
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/**
 * Streamed encrypted backup and restore engine.
 *
 * Format (`TSBK` v1):
 * - Header (plaintext, authenticated as AAD for every chunk):
 *   - Magic: 4 bytes ("TSBK")
 *   - Version: 2 bytes (1)
 *   - KDF id length (1 byte) + UTF-8 id ("PBKDF2-HMAC-SHA256")
 *   - KDF iterations: 4 bytes (600,000)
 *   - Salt length (1 byte = 32) + random 32-byte salt
 *   - Base nonce: 12 bytes (chunk IV = baseNonce XOR bigEndian(chunkIndex))
 *   - Chunk size: 4 bytes (65,536)
 * - Body: sequence of `[cipherLen:4][isFinal:1][AES-256-GCM ciphertext + 16-byte tag]`
 *   - Plaintext stream inside encryption:
 *     - Entry records: `[kind:1 ('M'=manifest,'D'=dir,'F'=file,'L'=symlink,'E'=eof)][scopeLen:1][scope][pathLen:2][relPath][mode:4][sizeOrTargetLen:8][payload]`
 *
 * Safety guarantees:
 * - Includes CE, DE, and optional EXT; excludes `cache` and `code_cache`.
 * - Restore ALWAYS writes into a brand-new slot via `.part` staging + checksum verification.
 * - Rejects any archive entry whose relative path or symlink target escapes the target folder.
 */
class BackupEngine(
    private val fs: FileSystem,
    private val paths: VaultPaths,
    private val globalLock: Mutex,
    private val journalStore: JournalStore,
    private val metadataStore: MetadataStore,
    private val recoveryEngine: RecoveryEngine,
    private val probeGateProvider: () -> ProbeGateState,
    private val clockMs: () -> Long = { System.currentTimeMillis() },
    private val kdfIterations: Int = BackupManifest.DEFAULT_KDF_ITERATIONS,
    private val crashHook: (stage: String) -> Unit = {},
    private val defaultSwitchModeProvider: () -> SwitchEngineMode = { SwitchEngineMode.RENAME }
) {

    companion object {
        private val MAGIC = byteArrayOf('T'.code.toByte(), 'S'.code.toByte(), 'B'.code.toByte(), 'K'.code.toByte())
        private const val FORMAT_VERSION: Short = 1
        private const val CHUNK_SIZE = 64 * 1024
        private const val SALT_LEN = 32
        private const val NONCE_LEN = 12
        private const val GCM_TAG_BITS = 128
        const val MIN_NEW_PASSWORD_LENGTH = 8

        private const val REC_MANIFEST: Byte = 'M'.code.toByte()
        private const val REC_DIR: Byte = 'D'.code.toByte()
        private const val REC_FILE: Byte = 'F'.code.toByte()
        private const val REC_SYMLINK: Byte = 'L'.code.toByte()
        private const val REC_EOF: Byte = 'E'.code.toByte()
    }

    suspend fun exportBackup(
        packageName: String,
        slotId: String,
        password: CharArray,
        outputStream: OutputStream,
        onProgress: (VaultProgress) -> Unit = {}
    ): EngineResult<BackupManifest> = globalLock.withLock {
        if (password.size < MIN_NEW_PASSWORD_LENGTH) {
            password.fill('\u0000')
            return@withLock EngineResult.Err(
                "Password too short",
                "Use at least $MIN_NEW_PASSWORD_LENGTH characters to protect your backup.",
                "Choose a stronger password and try again."
            )
        }
        val safePkg = runCatching { Validators.validatePackageName(packageName) }
            .getOrElse { return@withLock EngineResult.Err("Invalid app ID", it.message.orEmpty(), "Pick a valid app.") }
        val safeSlot = runCatching { Validators.validateSlotId(slotId) }
            .getOrElse { return@withLock EngineResult.Err("Invalid account", it.message.orEmpty(), "Refresh the list.") }

        val guard = recoveryEngine.ensureSafeToProceed()
        if (guard is EngineResult.Err) {
            password.fill('\u0000')
            return@withLock guard
        }

        val meta = metadataStore.readOrRebuild(safePkg)
            ?: return@withLock EngineResult.Err("App not found", "$safePkg metadata is missing.", "Refresh the list.")
        val slot = meta.slots.firstOrNull { it.id == safeSlot }
            ?: return@withLock EngineResult.Err("Account not found", "Selected account no longer exists.", "Refresh the list.")

        if (meta.switchMode == SwitchEngineMode.BIND_MOUNT && safeSlot == "main" && meta.activeSlotId != "main") {
            password.fill('\u0000')
            return@withLock EngineResult.Err(
                "Switch to Main first",
                "Main is currently hidden beneath the active account mount.",
                "Switch to Main before backing up Main."
            )
        }

        val isActive = meta.activeSlotId == safeSlot
        val wasEnabledBefore = if (isActive) fs.isPackageEnabled(safePkg) else false
        if (isActive) {
            if (wasEnabledBefore) fs.disablePackage(safePkg)
            fs.forceStopPackage(safePkg)
        }

        val ceRoot = paths.cePathForSlot(meta, safeSlot)
        val deRoot = paths.dePathForSlot(meta, safeSlot)
        val extRoot = paths.extPathForSlot(meta, safeSlot)

        val includeCe = fs.lstat(ceRoot).isDir
        val includeDe = fs.lstat(deRoot).isDir
        val includeExt = slot.includeExternal && fs.lstat(extRoot).isDir

        try {
            val scopes = buildList {
                if (includeCe) add("ce" to ceRoot)
                if (includeDe) add("de" to deRoot)
                if (includeExt) add("ext" to extRoot)
            }
            if (scopes.isEmpty()) {
                return@withLock EngineResult.Err(
                    "Nothing to back up",
                    "This account has no saved data yet.",
                    "Open the app and sign in first."
                )
            }

            var totalFiles = 0
            var totalBytes = 0L
            val treeDigest = MessageDigest.getInstance("SHA-256")
            for ((scope, root) in scopes) {
                TreeOps.walk(fs, root, "", excludeTopLevelCaches = true) { rel, st ->
                    if (st.isDir) {
                        treeDigest.update("$scope:D:$rel\n".toByteArray(Charsets.UTF_8))
                    } else if (st.isSymlink) {
                        val t = fs.readLink("$root/$rel").orEmpty()
                        treeDigest.update("$scope:L:$rel->$t\n".toByteArray(Charsets.UTF_8))
                    } else if (st.isFile) {
                        totalFiles++
                        totalBytes += st.size
                        treeDigest.update("$scope:F:$rel:${st.size}\n".toByteArray(Charsets.UTF_8))
                        var off = 0L
                        while (off < st.size) {
                            val ch = fs.readFileChunkNoFollow("$root/$rel", off, CHUNK_SIZE) ?: break
                            if (ch.isEmpty()) break
                            treeDigest.update(ch)
                            off += ch.size
                        }
                    }
                }
            }
            val manifest = BackupManifest(
                formatVersion = FORMAT_VERSION.toInt(),
                kdfId = BackupManifest.KDF_PBKDF2_SHA256,
                kdfIterations = kdfIterations,
                packageName = safePkg,
                slotName = slot.name,
                includeCe = includeCe,
                includeDe = includeDe,
                includeExt = includeExt,
                fileCount = totalFiles,
                totalBytes = totalBytes,
                treeSha256 = treeDigest.digest().joinToString("") { "%02x".format(it) },
                createdAtMs = clockMs()
            )

            // Generate per-backup salt & nonce, derive 256-bit key.
            val rng = SecureRandom()
            val salt = ByteArray(SALT_LEN).also { rng.nextBytes(it) }
            val baseNonce = ByteArray(NONCE_LEN).also { rng.nextBytes(it) }
            val headerBytes = buildHeader(BackupManifest.KDF_PBKDF2_SHA256, kdfIterations, salt, baseNonce)
            val secretKey = deriveKey(password, salt, kdfIterations)

            // Write plaintext header first.
            outputStream.write(headerBytes)

            val chunkOut = ChunkedEncryptOutputStream(outputStream, secretKey, baseNonce, headerBytes)
            val dos = DataOutputStream(chunkOut)

            // Manifest record
            val manifestJson = serializeManifest(manifest).toByteArray(Charsets.UTF_8)
            dos.writeByte(REC_MANIFEST.toInt())
            dos.writeByte(0)
            dos.writeShort(0)
            dos.writeInt(0)
            dos.writeLong(manifestJson.size.toLong())
            dos.write(manifestJson)

            var doneFiles = 0
            var doneBytes = 0L
            for ((scope, root) in scopes) {
                val scopeBytes = scope.toByteArray(Charsets.UTF_8)
                TreeOps.walk(fs, root, "", excludeTopLevelCaches = true) { rel, st ->
                    val relBytes = rel.toByteArray(Charsets.UTF_8)
                    val mode = st.mode and 0x1FF
                    when {
                        st.isDir -> {
                            dos.writeByte(REC_DIR.toInt())
                            dos.writeByte(scopeBytes.size)
                            dos.write(scopeBytes)
                            dos.writeShort(relBytes.size)
                            dos.write(relBytes)
                            dos.writeInt(mode)
                            dos.writeLong(0L)
                        }
                        st.isSymlink -> {
                            val targetBytes = fs.readLink("$root/$rel").orEmpty().toByteArray(Charsets.UTF_8)
                            dos.writeByte(REC_SYMLINK.toInt())
                            dos.writeByte(scopeBytes.size)
                            dos.write(scopeBytes)
                            dos.writeShort(relBytes.size)
                            dos.write(relBytes)
                            dos.writeInt(mode)
                            dos.writeLong(targetBytes.size.toLong())
                            dos.write(targetBytes)
                        }
                        st.isFile -> {
                            dos.writeByte(REC_FILE.toInt())
                            dos.writeByte(scopeBytes.size)
                            dos.write(scopeBytes)
                            dos.writeShort(relBytes.size)
                            dos.write(relBytes)
                            dos.writeInt(mode)
                            dos.writeLong(st.size)
                            var off = 0L
                            while (off < st.size) {
                                val ch = fs.readFileChunkNoFollow("$root/$rel", off, CHUNK_SIZE)
                                    ?: throw IllegalStateException("Failed reading $rel")
                                if (ch.isEmpty()) break
                                dos.write(ch)
                                off += ch.size
                                doneBytes += ch.size
                                onProgress(VaultProgress("Encrypting backup…", doneFiles, totalFiles, doneBytes, totalBytes))
                            }
                            doneFiles++
                            onProgress(VaultProgress("Encrypting backup…", doneFiles, totalFiles, doneBytes, totalBytes))
                        }
                    }
                }
            }

            dos.writeByte(REC_EOF.toInt())
            dos.flush()
            chunkOut.finish()
            outputStream.flush()
            EngineResult.Ok(manifest)
        } catch (t: Throwable) {
            EngineResult.Err(
                title = "Backup failed",
                detail = t.message ?: "Could not create encrypted backup.",
                nextStep = "Check free space and destination folder, then try again."
            )
        } finally {
            password.fill('\u0000')
            if (isActive && wasEnabledBefore) fs.enablePackage(safePkg)
        }
    }

    /**
     * Always restores into a brand-new slot via `.part` staging.
     * Strictly rejects path traversal (`..`, absolute, `\`, NUL) and symlink escapes.
     */
    suspend fun restoreBackupToNewSlot(
        password: CharArray,
        inputStream: InputStream,
        overrideSlotName: String? = null,
        onProgress: (VaultProgress) -> Unit = {}
    ): EngineResult<Pair<String, AccountSlot>> = globalLock.withLock {
        val gate = probeGateProvider()
        gate.blockReason()?.let { reason ->
            password.fill('\u0000')
            return@withLock EngineResult.Err("Restore blocked", reason, "Run the compatibility check first.")
        }

        val guard = recoveryEngine.ensureSafeToProceed()
        if (guard is EngineResult.Err) {
            password.fill('\u0000')
            return@withLock guard
        }

        var targetPkg = ""
        var targetMode = SwitchEngineMode.RENAME
        var journalWritten = false
        val newSlotId = "slot_" + UUID.randomUUID().toString().replace("-", "").lowercase().take(10)

        fun cleanupPartsAndCheckAllClean(pkg: String): Boolean {
            if (pkg.isBlank() || !Validators.isValidPackageName(pkg)) return true
            val isBind = targetMode == SwitchEngineMode.BIND_MOUNT
            val partRoot = if (isBind) paths.bindSlotPartRoot(pkg, newSlotId) else null
            val parts = listOf(
                if (isBind) paths.bindSlotCePart(pkg, newSlotId) else paths.slotCePart(pkg, newSlotId),
                if (isBind) paths.bindSlotDePart(pkg, newSlotId) else paths.slotDePart(pkg, newSlotId),
                if (isBind) paths.bindSlotExtPart(pkg, newSlotId) else paths.slotExtPart(pkg, newSlotId)
            )
            parts.forEach { p -> if (fs.lstat(p).exists) TreeOps.purgeTrashOrPart(fs, p, paths) }
            if (partRoot != null && fs.lstat(partRoot).exists) TreeOps.purgeTrashOrPart(fs, partRoot, paths)
            val finals = listOf(
                if (isBind) paths.bindSlotCe(pkg, newSlotId) else paths.slotCe(pkg, newSlotId),
                if (isBind) paths.bindSlotDe(pkg, newSlotId) else paths.slotDe(pkg, newSlotId),
                if (isBind) paths.bindSlotExt(pkg, newSlotId) else paths.slotExt(pkg, newSlotId)
            )
            return parts.none { fs.lstat(it).exists } &&
                (partRoot == null || !fs.lstat(partRoot).exists) &&
                finals.none { fs.lstat(it).exists }
        }

        try {
            val header = readHeader(inputStream)
            require(header.kdfId == BackupManifest.KDF_PBKDF2_SHA256) { "Unsupported backup KDF: ${header.kdfId}" }
            require(header.kdfIterations in 1_000..5_000_000) { "Invalid backup KDF iterations" }
            val secretKey = deriveKey(password, header.salt, header.kdfIterations)
            val dis = DataInputStream(
                ChunkedDecryptInputStream(inputStream, secretKey, header.baseNonce, header.rawBytes)
            )

            // First record MUST be manifest.
            val firstKind = dis.readByte()
            require(firstKind == REC_MANIFEST) { "Backup archive is corrupted or missing manifest" }
            dis.readUnsignedByte() // scopeLen
            dis.readUnsignedShort() // pathLen
            dis.readInt() // mode
            val manifestLen = dis.readLong()
            require(manifestLen in 1..(1024 * 1024)) { "Invalid manifest size" }
            val manifestBytes = ByteArray(manifestLen.toInt())
            dis.readFully(manifestBytes)
            val manifest = parseManifest(manifestBytes.decodeToString())
                ?: throw IllegalArgumentException("Manifest could not be parsed")

            targetPkg = Validators.validatePackageName(manifest.packageName)
            val existingMetaBefore = metadataStore.readOrRebuild(targetPkg)
            targetMode = existingMetaBefore?.switchMode ?: defaultSwitchModeProvider()
            gate.blockReasonFor(targetMode)?.let { reason ->
                return@withLock EngineResult.Err("Restore blocked", reason, "Run the compatibility check first.")
            }
            val allowExt = gate.canIsolateExternalFor(targetMode)
            val isBind = targetMode == SwitchEngineMode.BIND_MOUNT

            val journal = JournalEntry(
                opId = UUID.randomUUID().toString().replace("-", "").take(12),
                operation = JournalOperation.RESTORE,
                packageName = targetPkg,
                toSlotId = newSlotId,
                phase = "EXTRACTING",
                wasEnabledBefore = false,
                swapExt = manifest.includeExt && allowExt,
                switchMode = targetMode,
                startedAtMs = clockMs()
            )
            val jRc = journalStore.write(journal)
            if (jRc != FileSystem.ERR_OK) {
                return@withLock EngineResult.Err(
                    "Could not save recovery record",
                    fs.errnoName(jRc),
                    "Restore stopped safely. No data was modified.",
                    jRc
                )
            }
            journalWritten = true
            crashHook("RESTORE_JOURNALED")

            val partRoot = if (isBind) paths.bindSlotPartRoot(targetPkg, newSlotId) else null
            val finalRoot = if (isBind) paths.bindSlotRoot(targetPkg, newSlotId) else null
            val cePart = if (isBind) paths.bindSlotCePart(targetPkg, newSlotId) else paths.slotCePart(targetPkg, newSlotId)
            val dePart = if (isBind) paths.bindSlotDePart(targetPkg, newSlotId) else paths.slotDePart(targetPkg, newSlotId)
            val extPart = if (isBind) paths.bindSlotExtPart(targetPkg, newSlotId) else paths.slotExtPart(targetPkg, newSlotId)
            val ceFinal = if (isBind) paths.bindSlotCe(targetPkg, newSlotId) else paths.slotCe(targetPkg, newSlotId)
            val deFinal = if (isBind) paths.bindSlotDe(targetPkg, newSlotId) else paths.slotDe(targetPkg, newSlotId)
            val extFinal = if (isBind) paths.bindSlotExt(targetPkg, newSlotId) else paths.slotExt(targetPkg, newSlotId)

            if (isBind && partRoot != null) {
                val travRc = metadataStore.ensureBindTraversalDirs(targetPkg)
                check(travRc == FileSystem.ERR_OK) { "Could not prepare bind vault folders: ${fs.errnoName(travRc)}" }
                val pRc = fs.mkdirsNoFollow(partRoot, 0b111_001_001)
                check(pRc == FileSystem.ERR_OK || fs.lstat(partRoot).isDir) {
                    "Could not create staging folder: ${fs.errnoName(pRc)}"
                }
            }

            var usedCe = false
            var usedDe = false
            var usedExt = false
            var restoredFiles = 0
            var restoredBytes = 0L

            while (true) {
                val kind = dis.readByte()
                if (kind == REC_EOF) break

                val scopeLen = dis.readUnsignedByte()
                require(scopeLen in 1..16) { "Invalid scope length" }
                val scopeBytes = ByteArray(scopeLen)
                dis.readFully(scopeBytes)
                val scope = scopeBytes.decodeToString()
                require(scope in setOf("ce", "de", "ext")) { "Unknown scope: $scope" }

                val pathLen = dis.readUnsignedShort()
                require(pathLen in 1..2048) { "Invalid path length" }
                val pathBytes = ByteArray(pathLen)
                dis.readFully(pathBytes)
                val rawRel = pathBytes.decodeToString()
                // STRICT path escape guard!
                val safeRel = Validators.validateRelativePath(rawRel)

                val mode = dis.readInt() and 0x1FF
                val sizeOrLen = dis.readLong()
                require(sizeOrLen >= 0L) { "Negative entry size" }

                val skipExt = scope == "ext" && !allowExt
                val baseDir = when (scope) {
                    "ce" -> { usedCe = true; cePart }
                    "de" -> { usedDe = true; dePart }
                    else -> { if (!skipExt) usedExt = true; extPart }
                }
                val dstPath = "$baseDir/$safeRel"

                when (kind) {
                    REC_DIR -> {
                        if (!skipExt) {
                            val rc = fs.mkdirsNoFollow(dstPath, mode.takeIf { it > 0 } ?: 0b111_000_000)
                            check(rc == FileSystem.ERR_OK) { "mkdir failed for $safeRel: ${fs.errnoName(rc)}" }
                        }
                    }
                    REC_SYMLINK -> {
                        require(sizeOrLen <= 4096L) { "Symlink target too long" }
                        val targetBytes = ByteArray(sizeOrLen.toInt())
                        dis.readFully(targetBytes)
                        val target = targetBytes.decodeToString()
                        // STRICT symlink escape guard!
                        require(Validators.isSafeSymlinkTarget(baseDir, safeRel, target)) {
                            "Rejected symlink escaping target directory: $safeRel -> $target"
                        }
                        if (!skipExt) {
                            val parent = dstPath.substringBeforeLast('/')
                            fs.mkdirsNoFollow(parent)
                            val rc = fs.createSymlink(target, dstPath)
                            check(rc == FileSystem.ERR_OK) { "symlink failed for $safeRel: ${fs.errnoName(rc)}" }
                        }
                    }
                    REC_FILE -> {
                        if (!skipExt) {
                            val parent = dstPath.substringBeforeLast('/')
                            fs.mkdirsNoFollow(parent)
                        }
                        var remaining = sizeOrLen
                        var first = true
                        while (remaining > 0L || first) {
                            val take = minOf(remaining, CHUNK_SIZE.toLong()).toInt()
                            val chunk = if (take > 0) ByteArray(take).also { dis.readFully(it) } else ByteArray(0)
                            if (!skipExt) {
                                val rc = fs.writeFileChunkNoFollow(
                                    dstPath,
                                    chunk,
                                    append = !first,
                                    mode = mode.takeIf { it > 0 } ?: 0b110_000_000
                                )
                                check(rc == FileSystem.ERR_OK) { "write failed for $safeRel: ${fs.errnoName(rc)}" }
                            }
                            first = false
                            remaining -= take
                            restoredBytes += take
                            onProgress(VaultProgress("Restoring backup…", restoredFiles, manifest.fileCount, restoredBytes, manifest.totalBytes))
                            if (take == 0) break
                        }
                        if (!skipExt) {
                            fs.fsyncFile(dstPath)
                        }
                        restoredFiles++
                    }
                    else -> throw IllegalArgumentException("Unknown archive entry type")
                }
            }
            crashHook("RESTORE_EXTRACTED")

            // Verify checksums when all original scopes were restored.
            if (!manifest.includeExt || allowExt) {
                val verifyDigest = MessageDigest.getInstance("SHA-256")
                val verifyScopes = buildList {
                    if (usedCe) add("ce" to cePart)
                    if (usedDe) add("de" to dePart)
                    if (usedExt) add("ext" to extPart)
                }
                for ((scope, root) in verifyScopes) {
                    TreeOps.walk(fs, root, "", excludeTopLevelCaches = false) { rel, st ->
                        if (st.isDir) {
                            verifyDigest.update("$scope:D:$rel\n".toByteArray(Charsets.UTF_8))
                        } else if (st.isSymlink) {
                            val t = fs.readLink("$root/$rel").orEmpty()
                            verifyDigest.update("$scope:L:$rel->$t\n".toByteArray(Charsets.UTF_8))
                        } else if (st.isFile) {
                            verifyDigest.update("$scope:F:$rel:${st.size}\n".toByteArray(Charsets.UTF_8))
                            var off = 0L
                            while (off < st.size) {
                                val ch = fs.readFileChunkNoFollow("$root/$rel", off, CHUNK_SIZE) ?: break
                                if (ch.isEmpty()) break
                                verifyDigest.update(ch)
                                off += ch.size
                            }
                        }
                    }
                }
                val actualHash = verifyDigest.digest().joinToString("") { "%02x".format(it) }
                check(actualHash == manifest.treeSha256) { "Backup integrity check failed (checksum mismatch)" }
            }
            crashHook("RESTORE_VERIFIED")

            // Atomically move `.part` → final new slot (never overwrites!).
            if (isBind && finalRoot != null) {
                val mkRootRc = fs.mkdirSingle(finalRoot, 0b111_001_001)
                check(mkRootRc == FileSystem.ERR_OK || fs.lstat(finalRoot).isDir) {
                    "Create bind slot root failed: ${fs.errnoName(mkRootRc)}"
                }
                fs.lchownNoFollow(finalRoot, 0, 0)
                fs.chmodNoFollow(finalRoot, 0b111_001_001)
            }
            if (usedCe) {
                val parent = if (isBind) finalRoot!! else paths.slotsDirCe(targetPkg)
                if (!isBind) fs.mkdirsNoFollow(parent)
                val rc = moveNoReplace(cePart, ceFinal)
                check(rc == FileSystem.ERR_OK) { "Finalize CE failed: ${fs.errnoName(rc)}" }
                fs.fsyncDir(parent)
            }
            if (usedDe) {
                val parent = if (isBind) finalRoot!! else paths.slotsDirDe(targetPkg)
                if (!isBind) fs.mkdirsNoFollow(parent)
                val rc = moveNoReplace(dePart, deFinal)
                check(rc == FileSystem.ERR_OK) { "Finalize DE failed: ${fs.errnoName(rc)}" }
                fs.fsyncDir(parent)
            }
            if (usedExt) {
                val parent = if (isBind) finalRoot!! else paths.slotsDirExt(targetPkg)
                if (!isBind) fs.mkdirsNoFollow(parent)
                val rc = moveNoReplace(extPart, extFinal)
                check(rc == FileSystem.ERR_OK) { "Finalize EXT failed: ${fs.errnoName(rc)}" }
                fs.fsyncDir(parent)
            }
            if (isBind && partRoot != null && fs.lstat(partRoot).exists) {
                TreeOps.purgeTrashOrPart(fs, partRoot, paths)
                fs.fsyncDir(paths.bindSlotsDir(targetPkg))
            }

            // Ensure app is registered in metadata without disturbing current live account.
            val existingMeta = metadataStore.readOrRebuild(targetPkg)
            val uid = fs.getPackageUid(targetPkg)
            val now = clockMs()
            val slotLabel = Validators.sanitizeDisplayName(
                overrideSlotName ?: "${manifest.slotName} (Restored)",
                "Restored"
            )
            val newSlot = AccountSlot(
                id = newSlotId,
                name = slotLabel,
                colorKey = AccountColor.TEAL.key,
                isActive = false,
                includeExternal = usedExt,
                lastKnownUid = -1,
                ceInode = fs.lstat(ceFinal).toInode(),
                deInode = fs.lstat(deFinal).toInode(),
                extInode = if (usedExt) fs.lstat(extFinal).toInode() else null,
                cachedSizeBytes = restoredBytes,
                createdAtMs = now,
                lastUsedAtMs = now
            )

            val updatedMeta = if (existingMeta != null) {
                existingMeta.copy(slots = existingMeta.slots + newSlot)
            } else {
                val mainSlot = AccountSlot(
                    id = "main",
                    name = "Main",
                    colorKey = AccountColor.BLUE.key,
                    isActive = true,
                    includeExternal = false,
                    lastKnownUid = if (uid > 10000) uid else -1,
                    ceInode = fs.lstat(paths.liveCe(targetPkg)).toInode(),
                    deInode = fs.lstat(paths.liveDe(targetPkg)).toInode(),
                    createdAtMs = now,
                    lastUsedAtMs = now
                )
                AppMetadata(
                    packageName = targetPkg,
                    activeSlotId = "main",
                    includeExternalByDefault = false,
                    slots = listOf(mainSlot, newSlot),
                    switchMode = targetMode
                )
            }
            val metaRc = metadataStore.write(updatedMeta)
            if (metaRc != FileSystem.ERR_OK) {
                return@withLock EngineResult.Err(
                    "Could not save account state",
                    fs.errnoName(metaRc),
                    "Run Recovery in Settings → Diagnostics.",
                    metaRc
                )
            }
            val clearRc = journalStore.clear()
            if (clearRc != FileSystem.ERR_OK) {
                return@withLock EngineResult.Err(
                    "Could not clear recovery record",
                    fs.errnoName(clearRc),
                    "Restore finished; run Recovery in Diagnostics to finish cleanup.",
                    clearRc
                )
            }

            val warning = if (manifest.includeExt && !allowExt) {
                "External files in the backup were skipped because external isolation is disabled on this device."
            } else null
            EngineResult.Ok(targetPkg to newSlot, warning = warning)
        } catch (sc: SimulatedCrashException) {
            throw sc
        } catch (t: Throwable) {
            if (journalWritten && cleanupPartsAndCheckAllClean(targetPkg)) {
                journalStore.clear()
            } else if (!journalWritten) {
                cleanupPartsAndCheckAllClean(targetPkg)
            }
            val detail = when {
                t is javax.crypto.AEADBadTagException -> "Wrong password or damaged backup file."
                else -> t.message ?: "Backup could not be restored."
            }
            EngineResult.Err(
                title = "Restore failed",
                detail = detail,
                nextStep = "No existing account was modified. Check your password and try again."
            )
        } finally {
            password.fill('\u0000')
        }
    }

    private fun deriveKey(password: CharArray, salt: ByteArray, iterations: Int): SecretKeySpec {
        val spec = PBEKeySpec(password, salt, iterations, 256)
        val factory = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
        val bytes = factory.generateSecret(spec).encoded
        spec.clearPassword()
        return SecretKeySpec(bytes, "AES")
    }

    private data class ParsedHeader(
        val kdfId: String,
        val kdfIterations: Int,
        val salt: ByteArray,
        val baseNonce: ByteArray,
        val rawBytes: ByteArray
    )

    private fun buildHeader(kdfId: String, iterations: Int, salt: ByteArray, baseNonce: ByteArray): ByteArray {
        val baos = ByteArrayOutputStream()
        val dos = DataOutputStream(baos)
        dos.write(MAGIC)
        dos.writeShort(FORMAT_VERSION.toInt())
        val kdfBytes = kdfId.toByteArray(Charsets.UTF_8)
        dos.writeByte(kdfBytes.size)
        dos.write(kdfBytes)
        dos.writeInt(iterations)
        dos.writeByte(salt.size)
        dos.write(salt)
        dos.write(baseNonce)
        dos.writeInt(CHUNK_SIZE)
        dos.flush()
        return baos.toByteArray()
    }

    private fun readHeader(input: InputStream): ParsedHeader {
        val dis = DataInputStream(input)
        val raw = ByteArrayOutputStream()
        fun readBytesExact(n: Int): ByteArray = ByteArray(n).also {
            dis.readFully(it)
            raw.write(it)
        }
        val magic = readBytesExact(4)
        require(magic.contentEquals(MAGIC)) { "Not a HollowSpace encrypted backup file" }
        val ver = ByteBuffer.wrap(readBytesExact(2)).short
        require(ver == FORMAT_VERSION) { "Unsupported backup format version: $ver" }
        val kdfLen = readBytesExact(1)[0].toInt() and 0xFF
        require(kdfLen in 1..64) { "Invalid KDF identifier" }
        val kdfId = readBytesExact(kdfLen).decodeToString()
        val iterations = ByteBuffer.wrap(readBytesExact(4)).int
        val saltLen = readBytesExact(1)[0].toInt() and 0xFF
        require(saltLen in 16..64) { "Invalid salt length" }
        val salt = readBytesExact(saltLen)
        val baseNonce = readBytesExact(NONCE_LEN)
        val chunkSize = ByteBuffer.wrap(readBytesExact(4)).int
        require(chunkSize == CHUNK_SIZE) { "Unsupported backup chunk size: $chunkSize" }
        return ParsedHeader(kdfId, iterations, salt, baseNonce, raw.toByteArray())
    }

    private fun deriveChunkIv(baseNonce: ByteArray, index: Long): ByteArray {
        val iv = baseNonce.copyOf()
        for (i in 0 until 8) {
            iv[iv.size - 1 - i] = (iv[iv.size - 1 - i].toInt() xor ((index ushr (i * 8)) and 0xFFL).toInt()).toByte()
        }
        return iv
    }

    private fun buildAad(headerBytes: ByteArray, index: Long, isFinal: Boolean): ByteArray {
        val bb = ByteBuffer.allocate(headerBytes.size + 9)
        bb.put(headerBytes)
        bb.putLong(index)
        bb.put(if (isFinal) 1.toByte() else 0.toByte())
        return bb.array()
    }

    private inner class ChunkedEncryptOutputStream(
        private val sink: OutputStream,
        private val key: SecretKeySpec,
        private val baseNonce: ByteArray,
        private val headerBytes: ByteArray
    ) : OutputStream() {
        private val out = DataOutputStream(sink)
        private val buffer = ByteArrayOutputStream(CHUNK_SIZE)
        private var chunkIndex = 0L

        override fun write(b: Int) {
            buffer.write(b)
            if (buffer.size() >= CHUNK_SIZE) flushChunk(isFinal = false)
        }

        override fun write(b: ByteArray, off: Int, len: Int) {
            var pos = off
            var rem = len
            while (rem > 0) {
                val room = CHUNK_SIZE - buffer.size()
                val n = minOf(rem, room)
                buffer.write(b, pos, n)
                pos += n
                rem -= n
                if (buffer.size() >= CHUNK_SIZE) flushChunk(isFinal = false)
            }
        }

        fun finish() {
            flushChunk(isFinal = true)
            out.flush()
        }

        private fun flushChunk(isFinal: Boolean) {
            val plain = buffer.toByteArray()
            buffer.reset()
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(GCM_TAG_BITS, deriveChunkIv(baseNonce, chunkIndex)))
            cipher.updateAAD(buildAad(headerBytes, chunkIndex, isFinal))
            val ct = cipher.doFinal(plain)
            out.writeInt(ct.size)
            out.writeBoolean(isFinal)
            out.write(ct)
            chunkIndex++
        }
    }

    private inner class ChunkedDecryptInputStream(
        source: InputStream,
        private val key: SecretKeySpec,
        private val baseNonce: ByteArray,
        private val headerBytes: ByteArray
    ) : InputStream() {
        private val inp = DataInputStream(source)
        private var chunkIndex = 0L
        private var current = ByteArray(0)
        private var pos = 0
        private var sawFinal = false

        override fun read(): Int {
            if (!ensureAvailable()) return -1
            return current[pos++].toInt() and 0xFF
        }

        override fun read(b: ByteArray, off: Int, len: Int): Int {
            if (len == 0) return 0
            if (!ensureAvailable()) return -1
            val n = minOf(len, current.size - pos)
            System.arraycopy(current, pos, b, off, n)
            pos += n
            return n
        }

        private fun ensureAvailable(): Boolean {
            if (pos < current.size) return true
            if (sawFinal) return false
            val ctLen = inp.readInt()
            require(ctLen in 16..(CHUNK_SIZE + 64)) { "Invalid encrypted chunk length" }
            val isFinal = inp.readBoolean()
            val ct = ByteArray(ctLen)
            inp.readFully(ct)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(GCM_TAG_BITS, deriveChunkIv(baseNonce, chunkIndex)))
            cipher.updateAAD(buildAad(headerBytes, chunkIndex, isFinal))
            current = cipher.doFinal(ct)
            pos = 0
            chunkIndex++
            sawFinal = isFinal
            return current.isNotEmpty() || ensureAvailable()
        }
    }

    private fun serializeManifest(m: BackupManifest): String = SimpleJson.stringify(
        linkedMapOf(
            "formatVersion" to m.formatVersion,
            "kdfId" to m.kdfId,
            "kdfIterations" to m.kdfIterations,
            "packageName" to m.packageName,
            "slotName" to m.slotName,
            "includeCe" to m.includeCe,
            "includeDe" to m.includeDe,
            "includeExt" to m.includeExt,
            "fileCount" to m.fileCount,
            "totalBytes" to m.totalBytes,
            "treeSha256" to m.treeSha256,
            "createdAtMs" to m.createdAtMs
        )
    )

    private fun parseManifest(raw: String): BackupManifest? {
        val obj = SimpleJson.parseObject(raw) ?: return null
        return runCatching {
            BackupManifest(
                formatVersion = obj.optInt("formatVersion", 1),
                kdfId = obj.optString("kdfId"),
                kdfIterations = obj.optInt("kdfIterations", BackupManifest.DEFAULT_KDF_ITERATIONS),
                packageName = obj.optString("packageName"),
                slotName = obj.optString("slotName", "Restored"),
                includeCe = obj.optBoolean("includeCe", true),
                includeDe = obj.optBoolean("includeDe", true),
                includeExt = obj.optBoolean("includeExt", false),
                fileCount = obj.optInt("fileCount", 0),
                totalBytes = obj.optLong("totalBytes", 0L),
                treeSha256 = obj.optString("treeSha256"),
                createdAtMs = obj.optLong("createdAtMs", 0L)
            )
        }.getOrNull()
    }

    private fun moveNoReplace(src: String, dst: String): Int {
        if (fs.lstat(dst).exists) return FileSystem.ERR_EEXIST
        val rc = fs.renameAt2(src, dst, FileSystem.RENAME_NOREPLACE)
        if (rc == FileSystem.ERR_ENOSYS || rc == FileSystem.ERR_EINVAL) {
            return fs.renamePlain(src, dst)
        }
        return rc
    }
}
