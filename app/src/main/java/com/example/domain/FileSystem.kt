package com.example.domain

/**
 * Pure filesystem + package-control abstraction so the entire TwinSpace engine
 * (switching, journal, recovery, trash, duplicate, migration, backup/restore)
 * is unit-testable without root or an Android device.
 */
interface FileSystem {

    enum class EntryKind { DIR, FILE, SYMLINK, OTHER }

    data class DirEntry(val name: String, val kind: EntryKind)

    data class Stat(
        val errno: Int,
        val dev: Long = 0L,
        val ino: Long = 0L,
        val mode: Int = 0,
        val uid: Int = 0,
        val gid: Int = 0,
        val size: Long = 0L,
        val isSymlink: Boolean = false
    ) {
        val exists: Boolean get() = errno == ERR_OK
        val isDir: Boolean get() = exists && !isSymlink && (mode and S_IFMT) == S_IFDIR
        val isFile: Boolean get() = exists && !isSymlink && (mode and S_IFMT) == S_IFREG
        fun toInode(): FileInode? = if (exists) FileInode(dev, ino) else null

        companion object {
            const val S_IFMT = 0b1111_000_000_000_000
            const val S_IFDIR = 0b0100_000_000_000_000
            const val S_IFREG = 0b1000_000_000_000_000
        }
    }

    data class StatFs(
        val errno: Int,
        val freeBytes: Long = 0L,
        val totalBytes: Long = 0L
    )

    companion object {
        const val ERR_OK = 0
        const val ERR_ENOENT = 2
        const val ERR_EEXIST = 17
        const val ERR_EXDEV = 18
        const val ERR_EINVAL = 22
        const val ERR_ENOSPC = 28
        const val ERR_ENOSYS = 38
        const val ERR_ENOTEMPTY = 39
        const val ERR_ELOOP = 40

        const val RENAME_NOREPLACE = 1 shl 0
        const val RENAME_EXCHANGE = 1 shl 1
    }

    fun errnoName(errno: Int): String
    fun lstat(path: String): Stat
    fun statFs(path: String): StatFs
    fun listDir(path: String): List<DirEntry>?
    fun countDirEntries(path: String): Int
    fun mkdirSingle(path: String, mode: Int = 0b111_000_000): Int
    fun mkdirsNoFollow(path: String, mode: Int = 0b111_000_000): Int {
        if (lstat(path).isDir) return ERR_OK
        val parts = path.trimStart('/').split('/').filter { it.isNotEmpty() }
        var current = ""
        for (part in parts) {
            current = "$current/$part"
            val st = lstat(current)
            if (st.isSymlink) return ERR_ELOOP
            if (!st.exists) {
                val rc = mkdirSingle(current, mode)
                if (rc != ERR_OK && rc != ERR_EEXIST) return rc
            }
        }
        return ERR_OK
    }

    fun rmdirEmpty(path: String): Int
    fun unlinkFile(path: String): Int
    fun renamePlain(src: String, dst: String): Int
    fun renameAt2(src: String, dst: String, flags: Int): Int

    fun readFileNoFollow(path: String, maxBytes: Int = 4 * 1024 * 1024): ByteArray?
    fun writeFileAtomic(path: String, data: ByteArray, mode: Int = 0b110_000_000): Int
    fun readFileChunkNoFollow(path: String, offset: Long, maxBytes: Int): ByteArray?
    fun writeFileChunkNoFollow(path: String, data: ByteArray, append: Boolean, mode: Int = 0b110_000_000): Int

    fun fsyncDir(path: String): Int
    fun fsyncFile(path: String): Int

    fun chmodNoFollow(path: String, mode: Int): Int
    fun lchownNoFollow(path: String, uid: Int, gid: Int): Int
    fun getSelinuxContext(path: String): String
    fun lsetSelinuxContext(path: String, ctx: String): Int
    fun readLink(path: String): String?
    fun createSymlink(target: String, linkPath: String): Int

    // Package control
    fun getPackageUid(packageName: String): Int
    fun isPackageEnabled(packageName: String): Boolean
    fun disablePackage(packageName: String): Boolean
    fun enablePackage(packageName: String): Boolean
    fun forceStopPackage(packageName: String): Boolean
    fun isProcessRunningForUid(uid: Int): Boolean
    fun launchPackage(packageName: String): Boolean

    // Mount namespace operations for Safe Bind-Mount mode
    fun bindMountNamespaces(
        src: String,
        target: String,
        includeDataAlias: Boolean = false,
        includeExtTargets: Boolean = false
    ): Int = ERR_ENOSYS

    fun unmountNamespaces(
        target: String,
        includeDataAlias: Boolean = false,
        includeExtTargets: Boolean = false
    ): Int = ERR_OK

    fun statInZygote(path: String): Stat = lstat(path)
}

/**
 * Shared recursive helpers built strictly on non-symlink-following [FileSystem] calls.
 */
object TreeOps {

    /**
     * Strictly validated recursive delete used ONLY for explicit Trash purging or
     * cleaning up failed `.part` staging directories. Never follows symlinks.
     */
    fun purgeTrashOrPart(fs: FileSystem, path: String, paths: VaultPaths): Int {
        require(Validators.isPurgeableTrashOrPartPath(path, paths)) {
            "Refusing to recursively remove non-trash/non-part path: $path"
        }
        return deleteTreeNoFollow(fs, path)
    }

    private fun deleteTreeNoFollow(fs: FileSystem, path: String): Int {
        val st = fs.lstat(path)
        if (!st.exists) return FileSystem.ERR_OK
        if (st.isSymlink || !st.isDir) {
            return fs.unlinkFile(path)
        }
        val entries = fs.listDir(path) ?: return FileSystem.ERR_EINVAL
        for (entry in entries) {
            val child = "$path/${entry.name}"
            val rc = if (entry.kind == FileSystem.EntryKind.DIR) {
                deleteTreeNoFollow(fs, child)
            } else {
                fs.unlinkFile(child)
            }
            if (rc != FileSystem.ERR_OK && rc != FileSystem.ERR_ENOENT) return rc
        }
        return fs.rmdirEmpty(path)
    }

    fun computeDirSize(fs: FileSystem, root: String, excludeTopLevelCaches: Boolean = false): Long {
        var total = 0L
        walk(fs, root, "", excludeTopLevelCaches) { _, st ->
            if (st.isFile) total += st.size
        }
        return total
    }

    fun countFilesAndBytes(
        fs: FileSystem,
        root: String,
        excludeTopLevelCaches: Boolean = false
    ): Pair<Int, Long> {
        var files = 0
        var bytes = 0L
        walk(fs, root, "", excludeTopLevelCaches) { _, st ->
            if (st.isFile) {
                files++
                bytes += st.size
            }
        }
        return files to bytes
    }

    fun walk(
        fs: FileSystem,
        root: String,
        rel: String,
        excludeTopLevelCaches: Boolean,
        visitor: (relPath: String, stat: FileSystem.Stat) -> Unit
    ) {
        val abs = if (rel.isEmpty()) root else "$root/$rel"
        val st = fs.lstat(abs)
        if (!st.exists) return
        if (rel.isNotEmpty()) visitor(rel, st)
        if (!st.isDir) return
        val entries = fs.listDir(abs)?.sortedBy { it.name } ?: return
        for (entry in entries) {
            if (excludeTopLevelCaches && rel.isEmpty() && (entry.name == "cache" || entry.name == "code_cache")) {
                continue
            }
            val childRel = if (rel.isEmpty()) entry.name else "$rel/${entry.name}"
            walk(fs, root, childRel, excludeTopLevelCaches, visitor)
        }
    }

    fun relabelRecursive(
        fs: FileSystem,
        root: String,
        uid: Int,
        gid: Int,
        selinuxContext: String
    ): Int {
        val rootSt = fs.lstat(root)
        if (!rootSt.exists || rootSt.isSymlink) return FileSystem.ERR_OK
        var rc = fs.lchownNoFollow(root, uid, gid)
        if (rc != FileSystem.ERR_OK) return rc
        if (selinuxContext.isNotBlank()) {
            fs.lsetSelinuxContext(root, selinuxContext)
        }
        if (!rootSt.isDir) return FileSystem.ERR_OK
        val entries = fs.listDir(root) ?: return FileSystem.ERR_OK
        for (entry in entries) {
            val child = "$root/${entry.name}"
            if (entry.kind == FileSystem.EntryKind.SYMLINK) {
                fs.lchownNoFollow(child, uid, gid)
                if (selinuxContext.isNotBlank()) fs.lsetSelinuxContext(child, selinuxContext)
            } else if (entry.kind == FileSystem.EntryKind.DIR) {
                rc = relabelRecursive(fs, child, uid, gid, selinuxContext)
                if (rc != FileSystem.ERR_OK) return rc
            } else if (entry.kind == FileSystem.EntryKind.FILE) {
                fs.lchownNoFollow(child, uid, gid)
                if (selinuxContext.isNotBlank()) fs.lsetSelinuxContext(child, selinuxContext)
            }
        }
        return FileSystem.ERR_OK
    }

    fun isDirectoryEffectivelyEmpty(fs: FileSystem, path: String): Boolean {
        val st = fs.lstat(path)
        if (!st.exists) return true
        if (!st.isDir) return false
        return fs.countDirEntries(path) == 0
    }

    fun computeTreeSha256(
        fs: FileSystem,
        root: String,
        excludeTopLevelCaches: Boolean = false
    ): String {
        val digest = java.security.MessageDigest.getInstance("SHA-256")
        walk(fs, root, "", excludeTopLevelCaches) { rel, st ->
            when {
                st.isDir -> {
                    digest.update("D:$rel\n".toByteArray(Charsets.UTF_8))
                }
                st.isSymlink -> {
                    val target = fs.readLink("$root/$rel").orEmpty()
                    digest.update("L:$rel->$target\n".toByteArray(Charsets.UTF_8))
                }
                st.isFile -> {
                    digest.update("F:$rel:${st.size}\n".toByteArray(Charsets.UTF_8))
                    var off = 0L
                    val bufSize = 64 * 1024
                    while (off < st.size) {
                        val chunk = fs.readFileChunkNoFollow("$root/$rel", off, bufSize) ?: break
                        if (chunk.isEmpty()) break
                        digest.update(chunk)
                        off += chunk.size
                    }
                }
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    fun copyTreeNoFollow(
        fs: FileSystem,
        srcRoot: String,
        dstRoot: String,
        excludeTopLevelCaches: Boolean = false,
        chunkSize: Int = 64 * 1024,
        onProgress: (files: Int, bytes: Long) -> Unit = { _, _ -> },
        checkCancelled: () -> Unit = {}
    ): Result<Pair<Int, Long>> {
        val srcSt = fs.lstat(srcRoot)
        if (!srcSt.exists || srcSt.isSymlink || !srcSt.isDir) {
            return Result.failure(IllegalStateException("Source missing or not a directory: $srcRoot"))
        }
        val mkRc = fs.mkdirsNoFollow(dstRoot, (srcSt.mode and 0x1FF).takeIf { it > 0 } ?: 0b111_000_000)
        if (mkRc != FileSystem.ERR_OK) {
            return Result.failure(IllegalStateException("mkdir $dstRoot failed: ${fs.errnoName(mkRc)}"))
        }
        fs.lchownNoFollow(dstRoot, srcSt.uid, srcSt.gid)
        val rootCtx = fs.getSelinuxContext(srcRoot)
        if (rootCtx.isNotBlank()) fs.lsetSelinuxContext(dstRoot, rootCtx)

        var filesCopied = 0
        var bytesCopied = 0L
        var copyError: String? = null

        walk(fs, srcRoot, "", excludeTopLevelCaches) { rel, st ->
            if (copyError != null) return@walk
            checkCancelled()
            val srcAbs = "$srcRoot/$rel"
            val dstAbs = "$dstRoot/$rel"
            when {
                st.isDir -> {
                    val rc = fs.mkdirSingle(dstAbs, (st.mode and 0x1FF).takeIf { it > 0 } ?: 0b111_000_000)
                    if (rc != FileSystem.ERR_OK && rc != FileSystem.ERR_EEXIST) {
                        copyError = "mkdir $rel: ${fs.errnoName(rc)}"
                        return@walk
                    }
                    fs.lchownNoFollow(dstAbs, st.uid, st.gid)
                    val ctx = fs.getSelinuxContext(srcAbs)
                    if (ctx.isNotBlank()) fs.lsetSelinuxContext(dstAbs, ctx)
                }
                st.isSymlink -> {
                    val target = fs.readLink(srcAbs)
                    if (target == null) {
                        copyError = "readlink failed: $rel"
                        return@walk
                    }
                    val rc = fs.createSymlink(target, dstAbs)
                    if (rc != FileSystem.ERR_OK) {
                        copyError = "symlink $rel: ${fs.errnoName(rc)}"
                        return@walk
                    }
                    fs.lchownNoFollow(dstAbs, st.uid, st.gid)
                }
                st.isFile -> {
                    val mode = (st.mode and 0x1FF).takeIf { it > 0 } ?: 0b110_000_000
                    var off = 0L
                    var first = true
                    while (true) {
                        checkCancelled()
                        val chunk = if (st.size == 0L) ByteArray(0)
                        else fs.readFileChunkNoFollow(srcAbs, off, chunkSize) ?: run {
                            copyError = "read failed: $rel"
                            return@walk
                        }
                        val wRc = fs.writeFileChunkNoFollow(dstAbs, chunk, append = !first, mode = mode)
                        if (wRc != FileSystem.ERR_OK) {
                            copyError = "write $rel: ${fs.errnoName(wRc)}"
                            return@walk
                        }
                        first = false
                        off += chunk.size
                        bytesCopied += chunk.size
                        onProgress(filesCopied, bytesCopied)
                        if (chunk.size < chunkSize || off >= st.size) break
                    }
                    fs.fsyncFile(dstAbs)
                    fs.lchownNoFollow(dstAbs, st.uid, st.gid)
                    fs.chmodNoFollow(dstAbs, mode)
                    val ctx = fs.getSelinuxContext(srcAbs)
                    if (ctx.isNotBlank()) fs.lsetSelinuxContext(dstAbs, ctx)
                    filesCopied++
                    onProgress(filesCopied, bytesCopied)
                }
            }
        }
        fs.fsyncDir(dstRoot)
        return if (copyError != null) Result.failure(IllegalStateException(copyError))
        else Result.success(filesCopied to bytesCopied)
    }
}
