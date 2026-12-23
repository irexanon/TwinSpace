package com.example.root

import android.content.Context
import android.content.pm.PackageManager
import com.example.domain.FileSystem
import com.example.domain.Validators
import com.topjohnwu.superuser.Shell

/**
 * Production [FileSystem] backed by `libsu` [TwinSpaceRootService] AIDL + JNI (`libtwinspace_fs.so`).
 * All filesystem operations execute via direct POSIX syscalls — zero shell parsing, zero `rm -rf`.
 * Package control (`pm`, `am`) uses `libsu`'s persistent root shell strictly with validated package names.
 */
class RealFileSystem(
    private val context: Context,
    private val service: ITwinSpaceRoot
) : FileSystem {

    private val pm: PackageManager = context.packageManager

    override fun errnoName(errno: Int): String = service.getErrnoName(errno)

    override fun lstat(path: String): FileSystem.Stat {
        val raw = service.lstat(path)
        val err = raw.getOrElse(0) { FileSystem.ERR_EINVAL.toLong() }.toInt()
        if (err != FileSystem.ERR_OK) return FileSystem.Stat(errno = err)
        return FileSystem.Stat(
            errno = err,
            dev = raw.getOrElse(1) { 0L },
            ino = raw.getOrElse(2) { 0L },
            mode = raw.getOrElse(3) { 0L }.toInt(),
            uid = raw.getOrElse(4) { 0L }.toInt(),
            gid = raw.getOrElse(5) { 0L }.toInt(),
            size = raw.getOrElse(6) { 0L },
            isSymlink = raw.getOrElse(7) { 0L } == 1L
        )
    }

    override fun statFs(path: String): FileSystem.StatFs {
        val raw = service.statFs(path)
        val err = raw.getOrElse(0) { FileSystem.ERR_EINVAL.toLong() }.toInt()
        if (err != FileSystem.ERR_OK) return FileSystem.StatFs(errno = err)
        val bsize = raw.getOrElse(2) { 0L }
        val blocks = raw.getOrElse(3) { 0L }
        val avail = raw.getOrElse(5) { 0L }
        return FileSystem.StatFs(
            errno = FileSystem.ERR_OK,
            freeBytes = bsize * avail,
            totalBytes = bsize * blocks
        )
    }

    override fun listDir(path: String): List<FileSystem.DirEntry>? {
        val raw = service.listDir(path) ?: return null
        return raw.mapNotNull { encoded ->
            val sep = encoded.indexOf('|')
            if (sep != 1) return@mapNotNull null
            val kind = when (encoded[0]) {
                'd' -> FileSystem.EntryKind.DIR
                'f' -> FileSystem.EntryKind.FILE
                'l' -> FileSystem.EntryKind.SYMLINK
                else -> FileSystem.EntryKind.OTHER
            }
            FileSystem.DirEntry(encoded.substring(2), kind)
        }
    }

    override fun countDirEntries(path: String): Int = service.countDirEntries(path)

    override fun mkdirSingle(path: String, mode: Int): Int = service.mkdirSingle(path, mode)

    override fun rmdirEmpty(path: String): Int = service.rmdirEmpty(path)

    override fun unlinkFile(path: String): Int = service.unlinkFile(path)

    override fun renamePlain(src: String, dst: String): Int = service.renamePlain(src, dst)

    override fun renameAt2(src: String, dst: String, flags: Int): Int =
        service.renameAt2(src, dst, flags)

    override fun readFileNoFollow(path: String, maxBytes: Int): ByteArray? =
        service.readFileNoFollow(path, maxBytes)

    override fun writeFileAtomic(path: String, data: ByteArray, mode: Int): Int =
        service.writeFileAtomic(path, data, mode)

    override fun readFileChunkNoFollow(path: String, offset: Long, maxBytes: Int): ByteArray? =
        service.readFileChunkNoFollow(path, offset, maxBytes)

    override fun writeFileChunkNoFollow(path: String, data: ByteArray, append: Boolean, mode: Int): Int =
        service.writeFileChunkNoFollow(path, data, append, mode)

    override fun fsyncDir(path: String): Int = service.fsyncDir(path)

    override fun fsyncFile(path: String): Int = service.fsyncFile(path)

    override fun chmodNoFollow(path: String, mode: Int): Int = service.chmodNoFollow(path, mode)

    override fun lchownNoFollow(path: String, uid: Int, gid: Int): Int =
        service.lchownNoFollow(path, uid, gid)

    override fun getSelinuxContext(path: String): String = service.getSelinuxContext(path)

    override fun lsetSelinuxContext(path: String, ctx: String): Int =
        service.lsetSelinuxContext(path, ctx)

    override fun readLink(path: String): String? = service.readLink(path)

    override fun createSymlink(target: String, linkPath: String): Int =
        service.createSymlink(target, linkPath)

    override fun getPackageUid(packageName: String): Int {
        val safePkg = runCatching { Validators.validatePackageName(packageName) }.getOrNull() ?: return -1
        return runCatching { pm.getApplicationInfo(safePkg, 0).uid }.getOrDefault(-1)
    }

    override fun isPackageEnabled(packageName: String): Boolean {
        val safePkg = runCatching { Validators.validatePackageName(packageName) }.getOrNull() ?: return false
        return runCatching {
            val state = pm.getApplicationEnabledSetting(safePkg)
            state == PackageManager.COMPONENT_ENABLED_STATE_DEFAULT ||
                state == PackageManager.COMPONENT_ENABLED_STATE_ENABLED
        }.getOrDefault(true)
    }

    override fun disablePackage(packageName: String): Boolean {
        val safePkg = Validators.validatePackageName(packageName)
        return Shell.cmd("pm disable-user --user 0 $safePkg").exec().isSuccess
    }

    override fun enablePackage(packageName: String): Boolean {
        val safePkg = Validators.validatePackageName(packageName)
        return Shell.cmd("pm enable --user 0 $safePkg").exec().isSuccess
    }

    override fun forceStopPackage(packageName: String): Boolean {
        val safePkg = Validators.validatePackageName(packageName)
        return Shell.cmd("am force-stop $safePkg").exec().isSuccess
    }

    override fun isProcessRunningForUid(uid: Int): Boolean =
        service.isProcessRunningForUid(uid)

    override fun launchPackage(packageName: String): Boolean {
        val safePkg = Validators.validatePackageName(packageName)
        val launchIntent = pm.getLaunchIntentForPackage(safePkg)
        if (launchIntent != null) {
            launchIntent.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
            val started = runCatching { context.startActivity(launchIntent); true }.getOrDefault(false)
            if (started) return true
        }
        return Shell.cmd("monkey -p $safePkg -c android.intent.category.LAUNCHER 1").exec().isSuccess
    }

    override fun bindMountNamespaces(
        src: String,
        target: String,
        includeDataAlias: Boolean,
        includeExtTargets: Boolean
    ): Int = service.bindMountNamespaces(src, target, includeDataAlias, includeExtTargets)

    override fun unmountNamespaces(
        target: String,
        includeDataAlias: Boolean,
        includeExtTargets: Boolean
    ): Int = service.unmountNamespaces(target, includeDataAlias, includeExtTargets)

    override fun statInZygote(path: String): FileSystem.Stat {
        val raw = service.statInZygote(path)
        val err = raw.getOrElse(0) { FileSystem.ERR_EINVAL.toLong() }.toInt()
        if (err != FileSystem.ERR_OK) return FileSystem.Stat(errno = err)
        return FileSystem.Stat(
            errno = err,
            dev = raw.getOrElse(1) { 0L },
            ino = raw.getOrElse(2) { 0L },
            mode = raw.getOrElse(3) { 0L }.toInt(),
            uid = raw.getOrElse(4) { 0L }.toInt(),
            gid = raw.getOrElse(5) { 0L }.toInt(),
            size = raw.getOrElse(6) { 0L },
            isSymlink = raw.getOrElse(7) { 0L } == 1L
        )
    }
}
