package com.example.root;

interface ITwinSpaceRoot {
    int getUid();
    String getAbiInfo();
    String getSelinuxEnforce();
    String getBootId();
    String getKernelVersion();
    String getMountSummary();
    String getErrnoName(int errnum);

    /** Returns [errno, st_dev, st_ino, st_mode, st_uid, st_gid, st_size, isSymlink]. */
    long[] lstat(String path);

    /** Returns [errno, f_type, f_bsize, f_blocks, f_bfree, f_bavail]. */
    long[] statFs(String path);

    String getSelinuxContext(String path);

    int renamePlain(String src, String dst);
    int renameAt2(String src, String dst, int flags);
    int mkdirSingle(String path, int mode);
    int chmodNoFollow(String path, int mode);
    int rmdirEmpty(String path);
    int unlinkFile(String path);
    int createFileExclusive(String path, in byte[] data, int mode);
    byte[] readFileNoFollow(String path, int maxBytes);
    int fsyncDir(String path);
    int fsyncFile(String path);
    /** Returns entry count excluding . and .., or negative errno on failure. */
    int countDirEntries(String path);
    /** Returns entries formatted as "<kind>|<name>" (d=dir, f=file, l=symlink, o=other), or null on error. */
    String[] listDir(String path);
    int lchownNoFollow(String path, int uid, int gid);
    int lsetSelinuxContext(String path, String ctx);
    int writeFileAtomic(String path, in byte[] data, int mode);
    byte[] readFileChunkNoFollow(String path, long offset, int maxBytes);
    int writeFileChunkNoFollow(String path, in byte[] data, boolean append, int mode);
    String readLink(String path);
    int createSymlink(String target, String linkPath);
    boolean isProcessRunningForUid(int uid);
    int bindMountNamespaces(String src, String target, boolean includeDataAlias, boolean includeExtTargets);
    int unmountNamespaces(String target, boolean includeDataAlias, boolean includeExtTargets);
    /** Returns [errno, st_dev, st_ino, st_mode, st_uid, st_gid, st_size, isSymlink] from Zygote mount namespace. */
    long[] statInZygote(String path);
}
