package com.example.domain

import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

/**
 * In-memory POSIX-like [FileSystem] for deterministic unit and crash-injection tests.
 *
 * Models:
 * - Distinct `st_dev` and `st_ino` per directory/file/symlink
 * - Atomic `renamePlain`, `RENAME_NOREPLACE`, and `RENAME_EXCHANGE`
 * - Zero copy fallback on `EXDEV`
 * - Configurable failure injections (`forceExdev`, `forceEnosysExchange`, `freeBytes`, UID changes)
 * - Tracks `copyCount`, `forceStopCount`, `disableCount`, `enableCount`, `relabelCount`, `purgeCount`
 */
class FakeFileSystem : FileSystem {

    sealed class Node(val dev: Long, val ino: Long, var mode: Int, var uid: Int, var gid: Int, var ctx: String) {
        class Dir(dev: Long, ino: Long, mode: Int = 0b111_000_000, uid: Int = 0, gid: Int = 0, ctx: String = "u:object_r:app_data_file:s0:c100,c256") :
            Node(dev, ino, mode, uid, gid, ctx) {
            val children = linkedMapOf<String, Node>()
        }

        class RegFile(dev: Long, ino: Long, var content: ByteArray, mode: Int = 0b110_000_000, uid: Int = 0, gid: Int = 0, ctx: String = "u:object_r:app_data_file:s0:c100,c256") :
            Node(dev, ino, mode, uid, gid, ctx)

        class SymLink(dev: Long, ino: Long, val target: String, mode: Int = 0b111_111_111, uid: Int = 0, gid: Int = 0, ctx: String = "u:object_r:app_data_file:s0:c100,c256") :
            Node(dev, ino, mode, uid, gid, ctx)
    }

    private val nextIno = AtomicLong(1000L)
    private val root = Node.Dir(dev = 1L, ino = 1L, mode = 0b111_101_101)

    var freeBytes: Long = 8L * 1024L * 1024L * 1024L // 8 GB
    var totalBytes: Long = 64L * 1024L * 1024L * 1024L
    var forceExchangeEnosys: Boolean = false
    var forceExdevOnRenamePrefix: String? = null
    var forceExdevOnce: Boolean = false
    var forceProcessStuckRunning: Boolean = false
    var failMetaRenameCount: Int = 0
    var failJournalWriteAfterCount: Int? = null
    var journalWriteCount: Int = 0

    var mutationCount: Int = 0
    var crashAfterMutation: Int? = null
    var lastMutationOp: String = ""
    val unreadablePaths = mutableSetOf<String>()
    val zygoteMounts = linkedMapOf<String, String>()
    var forceBindMountErrno: Int = 0
    var mirrorMountsInHostNs: Boolean = false

    fun simulateReboot() {
        zygoteMounts.clear()
        runningUids.clear()
    }

    fun resetMutationCounter() {
        mutationCount = 0
        crashAfterMutation = null
        lastMutationOp = ""
    }

    private fun recordMutation(op: String) {
        mutationCount++
        lastMutationOp = op
        val target = crashAfterMutation
        if (target != null && mutationCount == target) {
            crashAfterMutation = null
            throw SimulatedCrashException("mutation#$target:$op")
        }
    }

    val uids = mutableMapOf<String, Int>()
    val enabled = mutableMapOf<String, Boolean>()
    val runningUids = mutableSetOf<Int>()

    val forceStopCalls = AtomicInteger(0)
    val disableCalls = AtomicInteger(0)
    val enableCalls = AtomicInteger(0)
    val launchCalls = AtomicInteger(0)
    val lchownCalls = AtomicInteger(0)
    val setCtxCalls = AtomicInteger(0)
    val renameCalls = AtomicInteger(0)
    val fsyncDirCalls = AtomicInteger(0)
    val shellEvents = mutableListOf<String>()

    fun seedDir(path: String, uid: Int = 0, ctx: String = "u:object_r:app_data_file:s0:c100,c256"): Node.Dir {
        val parts = splitPath(path)
        var cur: Node.Dir = root
        for (p in parts) {
            val existing = cur.children[p]
            cur = if (existing is Node.Dir) existing
            else {
                val created = Node.Dir(dev = devForPath(path), ino = nextIno.getAndIncrement(), uid = uid, gid = uid, ctx = ctx)
                cur.children[p] = created
                created
            }
        }
        cur.uid = uid
        cur.gid = uid
        cur.ctx = ctx
        return cur
    }

    fun seedFile(path: String, bytes: ByteArray, uid: Int = 0, ctx: String = "u:object_r:app_data_file:s0:c100,c256") {
        val parent = seedDir(parentOf(path), uid = uid, ctx = ctx)
        parent.children[nameOf(path)] = Node.RegFile(
            dev = devForPath(path),
            ino = nextIno.getAndIncrement(),
            content = bytes.copyOf(),
            uid = uid,
            gid = uid,
            ctx = ctx
        )
    }

    fun seedFileText(path: String, text: String, uid: Int = 0) =
        seedFile(path, text.toByteArray(Charsets.UTF_8), uid = uid)

    fun readTextOrNull(path: String): String? =
        (resolveNoFollow(path) as? Node.RegFile)?.content?.decodeToString()

    fun seedSymlink(path: String, target: String) {
        val parent = seedDir(parentOf(path))
        parent.children[nameOf(path)] = Node.SymLink(dev = devForPath(path), ino = nextIno.getAndIncrement(), target = target)
    }

    fun allPaths(): Set<String> {
        val out = sortedSetOf<String>()
        fun walk(dir: Node.Dir, prefix: String) {
            for ((k, v) in dir.children) {
                val full = "$prefix/$k"
                out += full
                if (v is Node.Dir) walk(v, full)
            }
        }
        walk(root, "")
        return out
    }

    private fun devForPath(path: String): Long =
        if (forceExdevOnRenamePrefix != null && path.startsWith(forceExdevOnRenamePrefix!!)) 99L else 1L

    private fun splitPath(path: String): List<String> =
        path.split('/').filter { it.isNotEmpty() }

    private fun parentOf(path: String): String {
        val norm = path.trimEnd('/')
        val idx = norm.lastIndexOf('/')
        return if (idx <= 0) "/" else norm.substring(0, idx)
    }

    private fun nameOf(path: String): String =
        path.trimEnd('/').substringAfterLast('/')

    private fun resolveNoFollow(path: String): Node? {
        val parts = splitPath(path)
        var cur: Node = root
        for (i in parts.indices) {
            val dir = cur as? Node.Dir ?: return null
            val child = dir.children[parts[i]] ?: return null
            if (i < parts.lastIndex && child is Node.SymLink) return null // refuse to traverse symlinks
            cur = child
        }
        return cur
    }

    private fun resolveParentDir(path: String): Pair<Node.Dir, String>? {
        val parts = splitPath(path)
        if (parts.isEmpty()) return null
        var cur: Node.Dir = root
        for (i in 0 until parts.lastIndex) {
            cur = cur.children[parts[i]] as? Node.Dir ?: return null
        }
        return cur to parts.last()
    }

    override fun errnoName(errno: Int): String = when (errno) {
        FileSystem.ERR_OK -> "OK"
        FileSystem.ERR_ENOENT -> "ENOENT"
        FileSystem.ERR_EEXIST -> "EEXIST"
        FileSystem.ERR_EXDEV -> "EXDEV"
        FileSystem.ERR_EINVAL -> "EINVAL"
        FileSystem.ERR_ENOSPC -> "ENOSPC"
        FileSystem.ERR_ENOSYS -> "ENOSYS"
        else -> "ERRNO_$errno"
    }

    override fun lstat(path: String): FileSystem.Stat {
        val effective = if (mirrorMountsInHostNs) zygoteMounts[path] ?: path else path
        val node = resolveNoFollow(effective) ?: return FileSystem.Stat(FileSystem.ERR_ENOENT)
        return when (node) {
            is Node.Dir -> FileSystem.Stat(0, node.dev, node.ino, FileSystem.Stat.S_IFDIR or node.mode, node.uid, node.gid, 0L, false)
            is Node.RegFile -> FileSystem.Stat(0, node.dev, node.ino, FileSystem.Stat.S_IFREG or node.mode, node.uid, node.gid, node.content.size.toLong(), false)
            is Node.SymLink -> FileSystem.Stat(0, node.dev, node.ino, 0xA000 or node.mode, node.uid, node.gid, node.target.length.toLong(), true)
        }
    }

    override fun statFs(path: String): FileSystem.StatFs =
        FileSystem.StatFs(errno = FileSystem.ERR_OK, freeBytes = freeBytes, totalBytes = totalBytes)

    override fun listDir(path: String): List<FileSystem.DirEntry>? {
        val dir = resolveNoFollow(path) as? Node.Dir ?: return null
        return dir.children.entries.map { (name, node) ->
            val kind = when (node) {
                is Node.Dir -> FileSystem.EntryKind.DIR
                is Node.RegFile -> FileSystem.EntryKind.FILE
                is Node.SymLink -> FileSystem.EntryKind.SYMLINK
            }
            FileSystem.DirEntry(name, kind)
        }
    }

    override fun countDirEntries(path: String): Int =
        (resolveNoFollow(path) as? Node.Dir)?.children?.size ?: -1

    override fun mkdirSingle(path: String, mode: Int): Int {
        val (parent, name) = resolveParentDir(path) ?: return FileSystem.ERR_ENOENT
        if (name in parent.children) return FileSystem.ERR_EEXIST
        parent.children[name] = Node.Dir(dev = devForPath(path), ino = nextIno.getAndIncrement(), mode = mode)
        recordMutation("mkdirSingle($path)")
        return FileSystem.ERR_OK
    }

    override fun rmdirEmpty(path: String): Int {
        val (parent, name) = resolveParentDir(path) ?: return FileSystem.ERR_ENOENT
        val node = parent.children[name] as? Node.Dir ?: return FileSystem.ERR_ENOENT
        if (node.children.isNotEmpty()) return FileSystem.ERR_EINVAL
        parent.children.remove(name)
        recordMutation("rmdirEmpty($path)")
        return FileSystem.ERR_OK
    }

    override fun unlinkFile(path: String): Int {
        val (parent, name) = resolveParentDir(path) ?: return FileSystem.ERR_ENOENT
        val node = parent.children[name] ?: return FileSystem.ERR_ENOENT
        if (node is Node.Dir) return FileSystem.ERR_EINVAL
        parent.children.remove(name)
        recordMutation("unlinkFile($path)")
        return FileSystem.ERR_OK
    }

    override fun renamePlain(src: String, dst: String): Int {
        renameCalls.incrementAndGet()
        if (forceExdevOnce) {
            forceExdevOnce = false
            return FileSystem.ERR_EXDEV
        }
        val (srcP, srcN) = resolveParentDir(src) ?: return FileSystem.ERR_ENOENT
        val (dstP, dstN) = resolveParentDir(dst) ?: return FileSystem.ERR_ENOENT
        val srcNode = srcP.children[srcN] ?: return FileSystem.ERR_ENOENT
        if (devForPath(src) != devForPath(dst) || srcNode.dev != devForPath(dst)) return FileSystem.ERR_EXDEV
        if (dst.endsWith("meta.json") && failMetaRenameCount > 0) {
            failMetaRenameCount--
            return 5 // EIO
        }
        srcP.children.remove(srcN)
        dstP.children[dstN] = srcNode
        recordMutation("renamePlain($src->$dst)")
        return FileSystem.ERR_OK
    }

    override fun renameAt2(src: String, dst: String, flags: Int): Int {
        if (flags == FileSystem.RENAME_EXCHANGE && forceExchangeEnosys) return FileSystem.ERR_ENOSYS
        if (forceExdevOnce) {
            forceExdevOnce = false
            return FileSystem.ERR_EXDEV
        }
        val (srcP, srcN) = resolveParentDir(src) ?: return FileSystem.ERR_ENOENT
        val (dstP, dstN) = resolveParentDir(dst) ?: return FileSystem.ERR_ENOENT
        val srcNode = srcP.children[srcN] ?: return FileSystem.ERR_ENOENT
        if (devForPath(src) != devForPath(dst) || srcNode.dev != devForPath(dst)) return FileSystem.ERR_EXDEV
        renameCalls.incrementAndGet()

        return when (flags) {
            FileSystem.RENAME_NOREPLACE -> {
                if (dstN in dstP.children) FileSystem.ERR_EEXIST
                else {
                    srcP.children.remove(srcN)
                    dstP.children[dstN] = srcNode
                    recordMutation("renameNoReplace($src->$dst)")
                    FileSystem.ERR_OK
                }
            }
            FileSystem.RENAME_EXCHANGE -> {
                val dstNode = dstP.children[dstN] ?: return FileSystem.ERR_ENOENT
                srcP.children[srcN] = dstNode
                dstP.children[dstN] = srcNode
                recordMutation("renameExchange($src<->$dst)")
                FileSystem.ERR_OK
            }
            else -> FileSystem.ERR_EINVAL
        }
    }

    override fun readFileNoFollow(path: String, maxBytes: Int): ByteArray? {
        if (path in unreadablePaths) return null
        val f = resolveNoFollow(path) as? Node.RegFile ?: return null
        return f.content.copyOf(minOf(f.content.size, maxBytes))
    }

    override fun writeFileAtomic(path: String, data: ByteArray, mode: Int): Int {
        val (parent, name) = resolveParentDir(path) ?: return FileSystem.ERR_ENOENT
        if (name == "meta.json" && failMetaRenameCount > 0) {
            failMetaRenameCount--
            return 5 // EIO
        }
        if (name == "journal.json") {
            journalWriteCount++
            val failAfter = failJournalWriteAfterCount
            if (failAfter != null && journalWriteCount >= failAfter) {
                return 5 // EIO
            }
        }
        val existing = parent.children[name]
        if (existing is Node.Dir) return FileSystem.ERR_EINVAL
        parent.children[name] = Node.RegFile(dev = devForPath(path), ino = nextIno.getAndIncrement(), content = data.copyOf(), mode = mode)
        recordMutation("writeFileAtomic($path)")
        return FileSystem.ERR_OK
    }

    override fun readFileChunkNoFollow(path: String, offset: Long, maxBytes: Int): ByteArray? {
        if (path in unreadablePaths) return null
        val f = resolveNoFollow(path) as? Node.RegFile ?: return null
        if (offset >= f.content.size) return ByteArray(0)
        val end = minOf(f.content.size.toLong(), offset + maxBytes).toInt()
        return f.content.copyOfRange(offset.toInt(), end)
    }

    override fun writeFileChunkNoFollow(path: String, data: ByteArray, append: Boolean, mode: Int): Int {
        val (parent, name) = resolveParentDir(path) ?: return FileSystem.ERR_ENOENT
        val existing = parent.children[name]
        if (existing is Node.SymLink || existing is Node.Dir) return FileSystem.ERR_EINVAL
        if (append && existing is Node.RegFile) {
            existing.content = existing.content + data
        } else {
            parent.children[name] = Node.RegFile(dev = devForPath(path), ino = nextIno.getAndIncrement(), content = data.copyOf(), mode = mode)
        }
        recordMutation("writeFileChunkNoFollow($path)")
        return FileSystem.ERR_OK
    }

    override fun fsyncDir(path: String): Int {
        fsyncDirCalls.incrementAndGet()
        return if (resolveNoFollow(path) is Node.Dir) FileSystem.ERR_OK else FileSystem.ERR_ENOENT
    }

    override fun fsyncFile(path: String): Int =
        if (resolveNoFollow(path) is Node.RegFile) FileSystem.ERR_OK else FileSystem.ERR_ENOENT

    override fun chmodNoFollow(path: String, mode: Int): Int {
        val n = resolveNoFollow(path) ?: return FileSystem.ERR_ENOENT
        if (n is Node.SymLink) return FileSystem.ERR_EINVAL
        n.mode = mode
        recordMutation("chmodNoFollow($path)")
        return FileSystem.ERR_OK
    }

    override fun lchownNoFollow(path: String, uid: Int, gid: Int): Int {
        val n = resolveNoFollow(path) ?: return FileSystem.ERR_ENOENT
        n.uid = uid
        n.gid = gid
        lchownCalls.incrementAndGet()
        recordMutation("lchownNoFollow($path)")
        return FileSystem.ERR_OK
    }

    override fun getSelinuxContext(path: String): String =
        resolveNoFollow(path)?.ctx.orEmpty()

    override fun lsetSelinuxContext(path: String, ctx: String): Int {
        val n = resolveNoFollow(path) ?: return FileSystem.ERR_ENOENT
        n.ctx = ctx
        setCtxCalls.incrementAndGet()
        recordMutation("lsetSelinuxContext($path)")
        return FileSystem.ERR_OK
    }

    override fun readLink(path: String): String? =
        (resolveNoFollow(path) as? Node.SymLink)?.target

    override fun createSymlink(target: String, linkPath: String): Int {
        val (parent, name) = resolveParentDir(linkPath) ?: return FileSystem.ERR_ENOENT
        if (name in parent.children) return FileSystem.ERR_EEXIST
        parent.children[name] = Node.SymLink(dev = devForPath(linkPath), ino = nextIno.getAndIncrement(), target = target)
        recordMutation("createSymlink($linkPath)")
        return FileSystem.ERR_OK
    }

    override fun getPackageUid(packageName: String): Int = uids[packageName] ?: -1

    override fun isPackageEnabled(packageName: String): Boolean = enabled[packageName] ?: true

    override fun disablePackage(packageName: String): Boolean {
        disableCalls.incrementAndGet()
        shellEvents += "disable:$packageName"
        enabled[packageName] = false
        return true
    }

    override fun enablePackage(packageName: String): Boolean {
        enableCalls.incrementAndGet()
        shellEvents += "enable:$packageName"
        enabled[packageName] = true
        return true
    }

    override fun forceStopPackage(packageName: String): Boolean {
        forceStopCalls.incrementAndGet()
        shellEvents += "force-stop:$packageName"
        if (!forceProcessStuckRunning) {
            uids[packageName]?.let { runningUids.remove(it) }
        }
        return true
    }

    override fun isProcessRunningForUid(uid: Int): Boolean = uid in runningUids

    override fun launchPackage(packageName: String): Boolean {
        launchCalls.incrementAndGet()
        shellEvents += "launch:$packageName"
        return true
    }

    override fun bindMountNamespaces(
        src: String,
        target: String,
        includeDataAlias: Boolean,
        includeExtTargets: Boolean
    ): Int {
        if (forceBindMountErrno != 0) return forceBindMountErrno
        val srcSt = lstat(src)
        if (!srcSt.exists) return srcSt.errno
        if (srcSt.isSymlink) return FileSystem.ERR_ELOOP
        if (!srcSt.isDir) return FileSystem.ERR_EINVAL
        val tgtSt = lstat(target)
        if (!tgtSt.exists) return tgtSt.errno
        if (tgtSt.isSymlink) return FileSystem.ERR_ELOOP
        if (!tgtSt.isDir) return FileSystem.ERR_EINVAL
        zygoteMounts[target] = src
        recordMutation("bindMount($src->$target)")
        return FileSystem.ERR_OK
    }

    override fun unmountNamespaces(
        target: String,
        includeDataAlias: Boolean,
        includeExtTargets: Boolean
    ): Int {
        val removed = zygoteMounts.remove(target)
        if (removed != null) {
            recordMutation("unmount($target)")
        }
        return FileSystem.ERR_OK
    }

    override fun statInZygote(path: String): FileSystem.Stat {
        val effective = zygoteMounts[path] ?: path
        return lstat(effective)
    }
}
