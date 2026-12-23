package com.example.root

import android.content.Intent
import android.os.IBinder
import com.topjohnwu.superuser.ipc.RootService
import java.io.File

/**
 * Privileged root IPC service managed by `libsu`.
 *
 * Exposes typed syscall operations via [ITwinSpaceRoot] backed by `libtwinspace_fs.so`.
 * Never spawns shell commands and never follows symlinks.
 */
class TwinSpaceRootService : RootService() {

    private val binder = object : ITwinSpaceRoot.Stub() {
        init {
            NativeFs.ensureLoaded()
        }

        override fun getUid(): Int = NativeFs.nativeGetUid()

        override fun getAbiInfo(): String = NativeFs.nativeAbiInfo()

        override fun getSelinuxEnforce(): String = runCatching {
            val v = File("/sys/fs/selinux/enforce").takeIf { it.canRead() }?.readText()?.trim()
            when (v) {
                "1" -> "Enforcing"
                "0" -> "Permissive"
                else -> "Unknown"
            }
        }.getOrDefault("Unknown")

        override fun getBootId(): String = runCatching {
            File("/proc/sys/kernel/random/boot_id").readText().trim()
        }.getOrDefault("unknown")

        override fun getKernelVersion(): String = runCatching {
            File("/proc/version").readText().trim().lineSequence().firstOrNull().orEmpty()
        }.getOrDefault("unknown")

        override fun getMountSummary(): String = runCatching {
            val lines = File("/proc/mounts").readLines()
            lines.filter { line ->
                val parts = line.split(' ')
                val mp = parts.getOrNull(1) ?: return@filter false
                mp == "/data" ||
                    mp == "/data/user/0" ||
                    mp == "/data/user_de/0" ||
                    mp == "/data/misc_ce/0" ||
                    mp == "/data/misc_de/0" ||
                    mp == "/data/media" ||
                    mp == "/storage/emulated"
            }.joinToString("\n")
        }.getOrDefault("")

        override fun getErrnoName(errnum: Int): String = NativeFs.nativeErrnoName(errnum)

        override fun lstat(path: String): LongArray = NativeFs.nativeLstat(path)

        override fun statFs(path: String): LongArray = NativeFs.nativeStatFs(path)

        override fun getSelinuxContext(path: String): String = NativeFs.nativeGetSelinuxContext(path)

        override fun renamePlain(src: String, dst: String): Int = NativeFs.nativeRename(src, dst)

        override fun renameAt2(src: String, dst: String, flags: Int): Int =
            NativeFs.nativeRenameAt2(src, dst, flags)

        override fun mkdirSingle(path: String, mode: Int): Int = NativeFs.nativeMkdir(path, mode)

        override fun chmodNoFollow(path: String, mode: Int): Int =
            NativeFs.nativeChmodNoFollow(path, mode)

        override fun rmdirEmpty(path: String): Int = NativeFs.nativeRmdir(path)

        override fun unlinkFile(path: String): Int = NativeFs.nativeUnlink(path)

        override fun createFileExclusive(path: String, data: ByteArray?, mode: Int): Int =
            NativeFs.nativeCreateFileExclusive(path, data ?: ByteArray(0), mode)

        override fun readFileNoFollow(path: String, maxBytes: Int): ByteArray? =
            NativeFs.nativeReadFileNoFollow(path, maxBytes)

        override fun fsyncDir(path: String): Int = NativeFs.nativeFsyncDir(path)

        override fun fsyncFile(path: String): Int = NativeFs.nativeFsyncFile(path)

        override fun countDirEntries(path: String): Int = NativeFs.nativeCountDirEntries(path)

        override fun listDir(path: String): Array<String>? = NativeFs.nativeListDir(path)

        override fun lchownNoFollow(path: String, uid: Int, gid: Int): Int =
            NativeFs.nativeLchown(path, uid, gid)

        override fun lsetSelinuxContext(path: String, ctx: String): Int =
            NativeFs.nativeLsetSelinuxContext(path, ctx)

        override fun writeFileAtomic(path: String, data: ByteArray?, mode: Int): Int =
            NativeFs.nativeWriteFileAtomic(path, data ?: ByteArray(0), mode)

        override fun readFileChunkNoFollow(path: String, offset: Long, maxBytes: Int): ByteArray? =
            NativeFs.nativeReadFileChunkNoFollow(path, offset, maxBytes)

        override fun writeFileChunkNoFollow(
            path: String,
            data: ByteArray?,
            append: Boolean,
            mode: Int
        ): Int = NativeFs.nativeWriteFileChunkNoFollow(path, data ?: ByteArray(0), append, mode)

        override fun readLink(path: String): String? = NativeFs.nativeReadLink(path)

        override fun createSymlink(target: String, linkPath: String): Int =
            NativeFs.nativeSymlink(target, linkPath)

        override fun isProcessRunningForUid(uid: Int): Boolean =
            NativeFs.nativeIsProcessRunningForUid(uid)

        override fun bindMountNamespaces(
            src: String,
            target: String,
            includeDataAlias: Boolean,
            includeExtTargets: Boolean
        ): Int = NativeFs.nativeBindMountNamespaces(src, target, includeDataAlias, includeExtTargets)

        override fun unmountNamespaces(
            target: String,
            includeDataAlias: Boolean,
            includeExtTargets: Boolean
        ): Int = NativeFs.nativeUnmountNamespaces(target, includeDataAlias, includeExtTargets)

        override fun statInZygote(path: String): LongArray =
            NativeFs.nativeStatInZygote(path)
    }

    override fun onBind(intent: Intent): IBinder = binder

    override fun onUnbind(intent: Intent): Boolean = false
}
