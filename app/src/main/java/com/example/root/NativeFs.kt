package com.example.root

/**
 * Direct JNI wrapper around `libtwinspace_fs.so`.
 *
 * Loaded inside the `:root` [TwinSpaceRootService] process so all filesystem syscalls
 * (`rename`, `renameat2`, `lstat`, `O_NOFOLLOW`, `fsync`, `lgetxattr`) execute without
 * spawning shells or parsing command output.
 */
object NativeFs {
    const val RENAME_NOREPLACE: Int = 1 shl 0
    const val RENAME_EXCHANGE: Int = 1 shl 1

    const val ERRNO_OK: Int = 0
    const val ERRNO_ENOENT: Int = 2
    const val ERRNO_EEXIST: Int = 17
    const val ERRNO_EXDEV: Int = 18
    const val ERRNO_EINVAL: Int = 22
    const val ERRNO_ENOSYS: Int = 38

    @Volatile
    private var loaded: Boolean = false

    fun ensureLoaded() {
        if (!loaded) {
            synchronized(this) {
                if (!loaded) {
                    System.loadLibrary("twinspace_fs")
                    loaded = true
                }
            }
        }
    }

    external fun nativeRename(src: String, dst: String): Int
    external fun nativeRenameAt2(src: String, dst: String, flags: Int): Int
    external fun nativeLstat(path: String): LongArray
    external fun nativeMkdir(path: String, mode: Int): Int
    external fun nativeChmodNoFollow(path: String, mode: Int): Int
    external fun nativeRmdir(path: String): Int
    external fun nativeUnlink(path: String): Int
    external fun nativeCreateFileExclusive(path: String, data: ByteArray, mode: Int): Int
    external fun nativeReadFileNoFollow(path: String, maxBytes: Int): ByteArray?
    external fun nativeFsyncDir(path: String): Int
    external fun nativeCountDirEntries(path: String): Int
    external fun nativeStatFs(path: String): LongArray
    external fun nativeGetSelinuxContext(path: String): String
    external fun nativeErrnoName(errnum: Int): String
    external fun nativeGetUid(): Int
    external fun nativeAbiInfo(): String
    external fun nativeLchown(path: String, uid: Int, gid: Int): Int
    external fun nativeLsetSelinuxContext(path: String, ctx: String): Int
    external fun nativeListDir(path: String): Array<String>?
    external fun nativeWriteFileAtomic(path: String, data: ByteArray, mode: Int): Int
    external fun nativeReadFileChunkNoFollow(path: String, offset: Long, maxBytes: Int): ByteArray?
    external fun nativeWriteFileChunkNoFollow(path: String, data: ByteArray, append: Boolean, mode: Int): Int
    external fun nativeReadLink(path: String): String?
    external fun nativeSymlink(target: String, linkPath: String): Int
    external fun nativeIsProcessRunningForUid(uid: Int): Boolean
    external fun nativeFsyncFile(path: String): Int
    external fun nativeBindMountNamespaces(
        src: String,
        tgt: String,
        includeDataAlias: Boolean,
        includeExtTargets: Boolean
    ): Int
    external fun nativeUnmountNamespaces(
        tgt: String,
        includeDataAlias: Boolean,
        includeExtTargets: Boolean
    ): Int
    external fun nativeStatInZygote(path: String): LongArray

    fun fsTypeName(fType: Long): String = when (fType and 0xFFFFFFFFL) {
        0xEF53L -> "ext2/ext3/ext4"
        0xF2F52010L -> "f2fs"
        0x65735546L -> "fuse"
        0x5A3C69F0L -> "sdcardfs"
        0x01021994L -> "tmpfs"
        0x9123683EL -> "btrfs"
        0x794C7630L -> "overlayfs"
        0x6969L -> "nfs"
        else -> "0x${(fType and 0xFFFFFFFFL).toString(16)}"
    }
}
