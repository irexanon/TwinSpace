#include <jni.h>
#include <errno.h>
#include <fcntl.h>
#include <dirent.h>
#include <sched.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/mount.h>
#include <sys/stat.h>
#include <sys/statfs.h>
#include <sys/syscall.h>
#include <sys/types.h>
#include <sys/wait.h>
#include <sys/xattr.h>
#include <unistd.h>

#ifndef RENAME_NOREPLACE
#define RENAME_NOREPLACE (1 << 0)
#endif

#ifndef RENAME_EXCHANGE
#define RENAME_EXCHANGE (1 << 1)
#endif

#ifndef __NR_renameat2
#if defined(__aarch64__)
#define __NR_renameat2 276
#elif defined(__arm__)
#define __NR_renameat2 382
#elif defined(__x86_64__)
#define __NR_renameat2 316
#elif defined(__i386__)
#define __NR_renameat2 353
#endif
#endif

static int fsync_dir_internal(const char *path) {
    int fd = open(path, O_RDONLY | O_DIRECTORY | O_NOFOLLOW | O_CLOEXEC);
    if (fd < 0) {
        return errno;
    }
    int rc = fsync(fd);
    int saved_err = (rc == 0) ? 0 : errno;
    close(fd);
    return saved_err;
}

static int fsync_parent_of(const char *path) {
    if (path == NULL || path[0] != '/') {
        return EINVAL;
    }
    const char *slash = strrchr(path, '/');
    if (slash == NULL) {
        return EINVAL;
    }
    if (slash == path) {
        return fsync_dir_internal("/");
    }
    size_t len = (size_t)(slash - path);
    char *parent = (char *)malloc(len + 1);
    if (parent == NULL) {
        return ENOMEM;
    }
    memcpy(parent, path, len);
    parent[len] = '\0';
    int err = fsync_dir_internal(parent);
    free(parent);
    return err;
}

static const char *errno_macro_name(int err) {
    switch (err) {
        case 0: return "OK";
        case EPERM: return "EPERM";
        case ENOENT: return "ENOENT";
        case EIO: return "EIO";
        case EACCES: return "EACCES";
        case EBUSY: return "EBUSY";
        case EEXIST: return "EEXIST";
        case EXDEV: return "EXDEV";
        case ENOTDIR: return "ENOTDIR";
        case EISDIR: return "EISDIR";
        case EINVAL: return "EINVAL";
        case ENOSPC: return "ENOSPC";
        case EROFS: return "EROFS";
        case ELOOP: return "ELOOP";
        case ENAMETOOLONG: return "ENAMETOOLONG";
        case ENOSYS: return "ENOSYS";
        case ENOTEMPTY: return "ENOTEMPTY";
        case ENOTSUP: return "ENOTSUP";
        case EDQUOT: return "EDQUOT";
        default: return "ERRNO";
    }
}

JNIEXPORT jint JNICALL
Java_com_example_root_NativeFs_nativeRename(JNIEnv *env, jobject thiz, jstring jsrc, jstring jdst) {
    (void)thiz;
    if (jsrc == NULL || jdst == NULL) {
        return EINVAL;
    }
    const char *src = (*env)->GetStringUTFChars(env, jsrc, NULL);
    if (src == NULL) {
        return ENOMEM;
    }
    const char *dst = (*env)->GetStringUTFChars(env, jdst, NULL);
    if (dst == NULL) {
        (*env)->ReleaseStringUTFChars(env, jsrc, src);
        return ENOMEM;
    }

    int rc = rename(src, dst);
    int err = (rc == 0) ? 0 : errno;

    (*env)->ReleaseStringUTFChars(env, jsrc, src);
    (*env)->ReleaseStringUTFChars(env, jdst, dst);
    return err;
}

JNIEXPORT jint JNICALL
Java_com_example_root_NativeFs_nativeRenameAt2(
        JNIEnv *env, jobject thiz, jstring jsrc, jstring jdst, jint flags) {
    (void)thiz;
#if !defined(__NR_renameat2)
    (void)env;
    (void)jsrc;
    (void)jdst;
    (void)flags;
    return ENOSYS;
#else
    if (jsrc == NULL || jdst == NULL) {
        return EINVAL;
    }
    const char *src = (*env)->GetStringUTFChars(env, jsrc, NULL);
    if (src == NULL) {
        return ENOMEM;
    }
    const char *dst = (*env)->GetStringUTFChars(env, jdst, NULL);
    if (dst == NULL) {
        (*env)->ReleaseStringUTFChars(env, jsrc, src);
        return ENOMEM;
    }

    long rc = syscall(__NR_renameat2, AT_FDCWD, src, AT_FDCWD, dst, (unsigned int)flags);
    int err = (rc == 0) ? 0 : errno;

    (*env)->ReleaseStringUTFChars(env, jsrc, src);
    (*env)->ReleaseStringUTFChars(env, jdst, dst);
    return err;
#endif
}

JNIEXPORT jlongArray JNICALL
Java_com_example_root_NativeFs_nativeLstat(JNIEnv *env, jobject thiz, jstring jpath) {
    (void)thiz;
    jlong values[8] = {EINVAL, 0, 0, 0, 0, 0, 0, 0};
    if (jpath != NULL) {
        const char *path = (*env)->GetStringUTFChars(env, jpath, NULL);
        if (path != NULL) {
            struct stat st;
            memset(&st, 0, sizeof(st));
            if (lstat(path, &st) == 0) {
                values[0] = 0;
                values[1] = (jlong)st.st_dev;
                values[2] = (jlong)st.st_ino;
                values[3] = (jlong)st.st_mode;
                values[4] = (jlong)st.st_uid;
                values[5] = (jlong)st.st_gid;
                values[6] = (jlong)st.st_size;
                values[7] = S_ISLNK(st.st_mode) ? 1 : 0;
            } else {
                values[0] = errno;
            }
            (*env)->ReleaseStringUTFChars(env, jpath, path);
        } else {
            values[0] = ENOMEM;
        }
    }
    jlongArray out = (*env)->NewLongArray(env, 8);
    if (out != NULL) {
        (*env)->SetLongArrayRegion(env, out, 0, 8, values);
    }
    return out;
}

JNIEXPORT jint JNICALL
Java_com_example_root_NativeFs_nativeMkdir(JNIEnv *env, jobject thiz, jstring jpath, jint mode) {
    (void)thiz;
    if (jpath == NULL) {
        return EINVAL;
    }
    const char *path = (*env)->GetStringUTFChars(env, jpath, NULL);
    if (path == NULL) {
        return ENOMEM;
    }
    int rc = mkdir(path, (mode_t)mode);
    int err = (rc == 0) ? 0 : errno;
    (*env)->ReleaseStringUTFChars(env, jpath, path);
    return err;
}

JNIEXPORT jint JNICALL
Java_com_example_root_NativeFs_nativeChmodNoFollow(JNIEnv *env, jobject thiz, jstring jpath, jint mode) {
    (void)thiz;
    if (jpath == NULL) {
        return EINVAL;
    }
    const char *path = (*env)->GetStringUTFChars(env, jpath, NULL);
    if (path == NULL) {
        return ENOMEM;
    }
    struct stat st;
    if (lstat(path, &st) != 0) {
        int err = errno;
        (*env)->ReleaseStringUTFChars(env, jpath, path);
        return err;
    }
    if (S_ISLNK(st.st_mode)) {
        (*env)->ReleaseStringUTFChars(env, jpath, path);
        return ELOOP;
    }
    int rc = chmod(path, (mode_t)mode);
    int err = (rc == 0) ? 0 : errno;
    (*env)->ReleaseStringUTFChars(env, jpath, path);
    return err;
}

JNIEXPORT jint JNICALL
Java_com_example_root_NativeFs_nativeRmdir(JNIEnv *env, jobject thiz, jstring jpath) {
    (void)thiz;
    if (jpath == NULL) {
        return EINVAL;
    }
    const char *path = (*env)->GetStringUTFChars(env, jpath, NULL);
    if (path == NULL) {
        return ENOMEM;
    }
    int rc = rmdir(path);
    int err = (rc == 0) ? 0 : errno;
    (*env)->ReleaseStringUTFChars(env, jpath, path);
    return err;
}

JNIEXPORT jint JNICALL
Java_com_example_root_NativeFs_nativeUnlink(JNIEnv *env, jobject thiz, jstring jpath) {
    (void)thiz;
    if (jpath == NULL) {
        return EINVAL;
    }
    const char *path = (*env)->GetStringUTFChars(env, jpath, NULL);
    if (path == NULL) {
        return ENOMEM;
    }
    int rc = unlink(path);
    int err = (rc == 0) ? 0 : errno;
    (*env)->ReleaseStringUTFChars(env, jpath, path);
    return err;
}

JNIEXPORT jint JNICALL
Java_com_example_root_NativeFs_nativeCreateFileExclusive(
        JNIEnv *env, jobject thiz, jstring jpath, jbyteArray jdata, jint mode) {
    (void)thiz;
    if (jpath == NULL) {
        return EINVAL;
    }
    const char *path = (*env)->GetStringUTFChars(env, jpath, NULL);
    if (path == NULL) {
        return ENOMEM;
    }

    int fd = open(path, O_WRONLY | O_CREAT | O_EXCL | O_NOFOLLOW | O_CLOEXEC, (mode_t)mode);
    if (fd < 0) {
        int err = errno;
        (*env)->ReleaseStringUTFChars(env, jpath, path);
        return err;
    }

    int err = 0;
    if (jdata != NULL) {
        jsize total = (*env)->GetArrayLength(env, jdata);
        if (total > 0) {
            jbyte *buf = (*env)->GetByteArrayElements(env, jdata, NULL);
            if (buf == NULL) {
                err = ENOMEM;
            } else {
                jsize offset = 0;
                while (offset < total) {
                    ssize_t written = write(fd, buf + offset, (size_t)(total - offset));
                    if (written < 0) {
                        if (errno == EINTR) {
                            continue;
                        }
                        err = errno;
                        break;
                    }
                    offset += (jsize)written;
                }
                (*env)->ReleaseByteArrayElements(env, jdata, buf, JNI_ABORT);
            }
        }
    }

    if (err == 0 && fsync(fd) != 0) {
        err = errno;
    }
    if (close(fd) != 0 && err == 0) {
        err = errno;
    }
    if (err == 0) {
        err = fsync_parent_of(path);
    }

    (*env)->ReleaseStringUTFChars(env, jpath, path);
    return err;
}

JNIEXPORT jbyteArray JNICALL
Java_com_example_root_NativeFs_nativeReadFileNoFollow(
        JNIEnv *env, jobject thiz, jstring jpath, jint maxBytes) {
    (void)thiz;
    if (jpath == NULL || maxBytes <= 0) {
        return NULL;
    }
    const char *path = (*env)->GetStringUTFChars(env, jpath, NULL);
    if (path == NULL) {
        return NULL;
    }

    int fd = open(path, O_RDONLY | O_NOFOLLOW | O_CLOEXEC);
    (*env)->ReleaseStringUTFChars(env, jpath, path);
    if (fd < 0) {
        return NULL;
    }

    struct stat st;
    if (fstat(fd, &st) != 0 || !S_ISREG(st.st_mode) || st.st_size < 0) {
        close(fd);
        return NULL;
    }

    size_t to_read = (size_t)st.st_size;
    if (to_read > (size_t)maxBytes) {
        to_read = (size_t)maxBytes;
    }

    jbyte *tmp = (jbyte *)malloc(to_read > 0 ? to_read : 1);
    if (tmp == NULL) {
        close(fd);
        return NULL;
    }

    size_t offset = 0;
    while (offset < to_read) {
        ssize_t n = read(fd, tmp + offset, to_read - offset);
        if (n < 0) {
            if (errno == EINTR) {
                continue;
            }
            free(tmp);
            close(fd);
            return NULL;
        }
        if (n == 0) {
            break;
        }
        offset += (size_t)n;
    }
    close(fd);

    jbyteArray out = (*env)->NewByteArray(env, (jsize)offset);
    if (out != NULL && offset > 0) {
        (*env)->SetByteArrayRegion(env, out, 0, (jsize)offset, tmp);
    }
    free(tmp);
    return out;
}

JNIEXPORT jint JNICALL
Java_com_example_root_NativeFs_nativeFsyncDir(JNIEnv *env, jobject thiz, jstring jpath) {
    (void)thiz;
    if (jpath == NULL) {
        return EINVAL;
    }
    const char *path = (*env)->GetStringUTFChars(env, jpath, NULL);
    if (path == NULL) {
        return ENOMEM;
    }
    int err = fsync_dir_internal(path);
    (*env)->ReleaseStringUTFChars(env, jpath, path);
    return err;
}

JNIEXPORT jint JNICALL
Java_com_example_root_NativeFs_nativeCountDirEntries(JNIEnv *env, jobject thiz, jstring jpath) {
    (void)thiz;
    if (jpath == NULL) {
        return -EINVAL;
    }
    const char *path = (*env)->GetStringUTFChars(env, jpath, NULL);
    if (path == NULL) {
        return -ENOMEM;
    }
    struct stat st;
    if (lstat(path, &st) != 0) {
        int err = errno;
        (*env)->ReleaseStringUTFChars(env, jpath, path);
        return -err;
    }
    if (S_ISLNK(st.st_mode) || !S_ISDIR(st.st_mode)) {
        (*env)->ReleaseStringUTFChars(env, jpath, path);
        return -ENOTDIR;
    }
    DIR *dir = opendir(path);
    if (dir == NULL) {
        int err = errno;
        (*env)->ReleaseStringUTFChars(env, jpath, path);
        return -err;
    }
    int count = 0;
    struct dirent *entry;
    while ((entry = readdir(dir)) != NULL) {
        if (strcmp(entry->d_name, ".") == 0 || strcmp(entry->d_name, "..") == 0) {
            continue;
        }
        count++;
        if (count > 1000) {
            break;
        }
    }
    closedir(dir);
    (*env)->ReleaseStringUTFChars(env, jpath, path);
    return count;
}

JNIEXPORT jlongArray JNICALL
Java_com_example_root_NativeFs_nativeStatFs(JNIEnv *env, jobject thiz, jstring jpath) {
    (void)thiz;
    jlong values[6] = {EINVAL, 0, 0, 0, 0, 0};
    if (jpath != NULL) {
        const char *path = (*env)->GetStringUTFChars(env, jpath, NULL);
        if (path != NULL) {
            struct statfs sf;
            memset(&sf, 0, sizeof(sf));
            if (statfs(path, &sf) == 0) {
                values[0] = 0;
                values[1] = (jlong)sf.f_type;
                values[2] = (jlong)sf.f_bsize;
                values[3] = (jlong)sf.f_blocks;
                values[4] = (jlong)sf.f_bfree;
                values[5] = (jlong)sf.f_bavail;
            } else {
                values[0] = errno;
            }
            (*env)->ReleaseStringUTFChars(env, jpath, path);
        } else {
            values[0] = ENOMEM;
        }
    }
    jlongArray out = (*env)->NewLongArray(env, 6);
    if (out != NULL) {
        (*env)->SetLongArrayRegion(env, out, 0, 6, values);
    }
    return out;
}

JNIEXPORT jstring JNICALL
Java_com_example_root_NativeFs_nativeGetSelinuxContext(JNIEnv *env, jobject thiz, jstring jpath) {
    (void)thiz;
    if (jpath == NULL) {
        return (*env)->NewStringUTF(env, "");
    }
    const char *path = (*env)->GetStringUTFChars(env, jpath, NULL);
    if (path == NULL) {
        return (*env)->NewStringUTF(env, "");
    }
    char buf[256];
    memset(buf, 0, sizeof(buf));
    ssize_t n = lgetxattr(path, "security.selinux", buf, sizeof(buf) - 1);
    (*env)->ReleaseStringUTFChars(env, jpath, path);
    if (n <= 0) {
        return (*env)->NewStringUTF(env, "");
    }
    buf[n] = '\0';
    return (*env)->NewStringUTF(env, buf);
}

JNIEXPORT jstring JNICALL
Java_com_example_root_NativeFs_nativeErrnoName(JNIEnv *env, jobject thiz, jint errnum) {
    (void)thiz;
    char out[192];
    const char *macro = errno_macro_name(errnum);
    if (errnum == 0) {
        snprintf(out, sizeof(out), "OK");
    } else {
        snprintf(out, sizeof(out), "%s (%s)", macro, strerror(errnum));
    }
    return (*env)->NewStringUTF(env, out);
}

JNIEXPORT jint JNICALL
Java_com_example_root_NativeFs_nativeGetUid(JNIEnv *env, jobject thiz) {
    (void)env;
    (void)thiz;
    return (jint)geteuid();
}

JNIEXPORT jstring JNICALL
Java_com_example_root_NativeFs_nativeAbiInfo(JNIEnv *env, jobject thiz) {
    (void)thiz;
    char buf[128];
#if defined(__aarch64__)
    const char *abi = "arm64-v8a";
#elif defined(__arm__)
    const char *abi = "armeabi-v7a";
#elif defined(__x86_64__)
    const char *abi = "x86_64";
#elif defined(__i386__)
    const char *abi = "x86";
#else
    const char *abi = "unknown";
#endif
#if defined(__NR_renameat2)
    snprintf(buf, sizeof(buf), "%s (SYS_renameat2=%d)", abi, __NR_renameat2);
#else
    snprintf(buf, sizeof(buf), "%s (SYS_renameat2=unavailable)", abi);
#endif
    return (*env)->NewStringUTF(env, buf);
}

JNIEXPORT jint JNICALL
Java_com_example_root_NativeFs_nativeLchown(
        JNIEnv *env, jobject thiz, jstring jpath, jint uid, jint gid) {
    (void)thiz;
    if (jpath == NULL) return EINVAL;
    const char *path = (*env)->GetStringUTFChars(env, jpath, NULL);
    if (path == NULL) return ENOMEM;
    int rc = lchown(path, (uid_t)uid, (gid_t)gid);
    int err = (rc == 0) ? 0 : errno;
    (*env)->ReleaseStringUTFChars(env, jpath, path);
    return err;
}

JNIEXPORT jint JNICALL
Java_com_example_root_NativeFs_nativeLsetSelinuxContext(
        JNIEnv *env, jobject thiz, jstring jpath, jstring jctx) {
    (void)thiz;
    if (jpath == NULL || jctx == NULL) return EINVAL;
    const char *path = (*env)->GetStringUTFChars(env, jpath, NULL);
    if (path == NULL) return ENOMEM;
    const char *ctx = (*env)->GetStringUTFChars(env, jctx, NULL);
    if (ctx == NULL) {
        (*env)->ReleaseStringUTFChars(env, jpath, path);
        return ENOMEM;
    }
    int rc = lsetxattr(path, "security.selinux", ctx, strlen(ctx) + 1, 0);
    int err = (rc == 0) ? 0 : errno;
    (*env)->ReleaseStringUTFChars(env, jctx, ctx);
    (*env)->ReleaseStringUTFChars(env, jpath, path);
    return err;
}

JNIEXPORT jobjectArray JNICALL
Java_com_example_root_NativeFs_nativeListDir(JNIEnv *env, jobject thiz, jstring jpath) {
    (void)thiz;
    jclass strCls = (*env)->FindClass(env, "java/lang/String");
    if (strCls == NULL || jpath == NULL) return NULL;
    const char *path = (*env)->GetStringUTFChars(env, jpath, NULL);
    if (path == NULL) return NULL;

    struct stat st;
    if (lstat(path, &st) != 0 || S_ISLNK(st.st_mode) || !S_ISDIR(st.st_mode)) {
        (*env)->ReleaseStringUTFChars(env, jpath, path);
        return NULL;
    }

    DIR *dir = opendir(path);
    if (dir == NULL) {
        (*env)->ReleaseStringUTFChars(env, jpath, path);
        return NULL;
    }

    size_t cap = 32;
    size_t len = 0;
    char **items = (char **)malloc(cap * sizeof(char *));
    if (items == NULL) {
        closedir(dir);
        (*env)->ReleaseStringUTFChars(env, jpath, path);
        return NULL;
    }

    struct dirent *entry;
    while ((entry = readdir(dir)) != NULL) {
        if (strcmp(entry->d_name, ".") == 0 || strcmp(entry->d_name, "..") == 0) {
            continue;
        }
        if (len >= cap) {
            size_t newCap = cap * 2;
            char **next = (char **)realloc(items, newCap * sizeof(char *));
            if (next == NULL) break;
            items = next;
            cap = newCap;
        }
        char full[4096];
        int written = snprintf(full, sizeof(full), "%s/%s", path, entry->d_name);
        if (written < 0 || (size_t)written >= sizeof(full)) continue;
        struct stat est;
        char kind = 'o';
        if (lstat(full, &est) == 0) {
            if (S_ISLNK(est.st_mode)) kind = 'l';
            else if (S_ISDIR(est.st_mode)) kind = 'd';
            else if (S_ISREG(est.st_mode)) kind = 'f';
        }
        size_t itemLen = strlen(entry->d_name) + 3;
        char *encoded = (char *)malloc(itemLen);
        if (encoded == NULL) continue;
        snprintf(encoded, itemLen, "%c|%s", kind, entry->d_name);
        items[len++] = encoded;
    }

    closedir(dir);
    (*env)->ReleaseStringUTFChars(env, jpath, path);

    jobjectArray arr = (*env)->NewObjectArray(env, (jsize)len, strCls, NULL);
    for (size_t i = 0; i < len; i++) {
        jstring s = (*env)->NewStringUTF(env, items[i]);
        if (s != NULL && arr != NULL) {
            (*env)->SetObjectArrayElement(env, arr, (jsize)i, s);
            (*env)->DeleteLocalRef(env, s);
        }
        free(items[i]);
    }
    free(items);
    return arr;
}

JNIEXPORT jint JNICALL
Java_com_example_root_NativeFs_nativeWriteFileAtomic(
        JNIEnv *env, jobject thiz, jstring jpath, jbyteArray jdata, jint mode) {
    (void)thiz;
    if (jpath == NULL) return EINVAL;
    const char *path = (*env)->GetStringUTFChars(env, jpath, NULL);
    if (path == NULL) return ENOMEM;

    size_t plen = strlen(path);
    char *tmp = (char *)malloc(plen + 32);
    if (tmp == NULL) {
        (*env)->ReleaseStringUTFChars(env, jpath, path);
        return ENOMEM;
    }
    snprintf(tmp, plen + 32, "%s.tmp.%ld", path, (long)getpid());
    unlink(tmp);

    int fd = open(tmp, O_WRONLY | O_CREAT | O_EXCL | O_NOFOLLOW | O_CLOEXEC, (mode_t)mode);
    if (fd < 0) {
        int err = errno;
        free(tmp);
        (*env)->ReleaseStringUTFChars(env, jpath, path);
        return err;
    }

    int err = 0;
    if (jdata != NULL) {
        jsize total = (*env)->GetArrayLength(env, jdata);
        if (total > 0) {
            jbyte *buf = (*env)->GetByteArrayElements(env, jdata, NULL);
            if (buf == NULL) {
                err = ENOMEM;
            } else {
                jsize offset = 0;
                while (offset < total) {
                    ssize_t w = write(fd, buf + offset, (size_t)(total - offset));
                    if (w < 0) {
                        if (errno == EINTR) continue;
                        err = errno;
                        break;
                    }
                    offset += (jsize)w;
                }
                (*env)->ReleaseByteArrayElements(env, jdata, buf, JNI_ABORT);
            }
        }
    }

    if (err == 0 && fsync(fd) != 0) err = errno;
    if (close(fd) != 0 && err == 0) err = errno;
    if (err == 0 && rename(tmp, path) != 0) err = errno;
    if (err == 0) err = fsync_parent_of(path);
    if (err != 0) unlink(tmp);

    free(tmp);
    (*env)->ReleaseStringUTFChars(env, jpath, path);
    return err;
}

JNIEXPORT jbyteArray JNICALL
Java_com_example_root_NativeFs_nativeReadFileChunkNoFollow(
        JNIEnv *env, jobject thiz, jstring jpath, jlong offset, jint maxBytes) {
    (void)thiz;
    if (jpath == NULL || offset < 0 || maxBytes <= 0) return NULL;
    const char *path = (*env)->GetStringUTFChars(env, jpath, NULL);
    if (path == NULL) return NULL;

    int fd = open(path, O_RDONLY | O_NOFOLLOW | O_CLOEXEC);
    (*env)->ReleaseStringUTFChars(env, jpath, path);
    if (fd < 0) return NULL;

    struct stat st;
    if (fstat(fd, &st) != 0 || !S_ISREG(st.st_mode)) {
        close(fd);
        return NULL;
    }

    if (lseek(fd, (off_t)offset, SEEK_SET) < 0) {
        close(fd);
        return NULL;
    }

    jbyte *tmp = (jbyte *)malloc((size_t)maxBytes);
    if (tmp == NULL) {
        close(fd);
        return NULL;
    }

    size_t got = 0;
    while (got < (size_t)maxBytes) {
        ssize_t n = read(fd, tmp + got, (size_t)maxBytes - got);
        if (n < 0) {
            if (errno == EINTR) continue;
            free(tmp);
            close(fd);
            return NULL;
        }
        if (n == 0) break;
        got += (size_t)n;
    }
    close(fd);

    jbyteArray out = (*env)->NewByteArray(env, (jsize)got);
    if (out != NULL && got > 0) {
        (*env)->SetByteArrayRegion(env, out, 0, (jsize)got, tmp);
    }
    free(tmp);
    return out;
}

JNIEXPORT jint JNICALL
Java_com_example_root_NativeFs_nativeWriteFileChunkNoFollow(
        JNIEnv *env, jobject thiz, jstring jpath, jbyteArray jdata, jboolean append, jint mode) {
    (void)thiz;
    if (jpath == NULL) return EINVAL;
    const char *path = (*env)->GetStringUTFChars(env, jpath, NULL);
    if (path == NULL) return ENOMEM;

    int flags = O_WRONLY | O_CREAT | O_NOFOLLOW | O_CLOEXEC | (append ? O_APPEND : O_TRUNC);
    int fd = open(path, flags, (mode_t)mode);
    if (fd < 0) {
        int err = errno;
        (*env)->ReleaseStringUTFChars(env, jpath, path);
        return err;
    }

    int err = 0;
    if (jdata != NULL) {
        jsize total = (*env)->GetArrayLength(env, jdata);
        if (total > 0) {
            jbyte *buf = (*env)->GetByteArrayElements(env, jdata, NULL);
            if (buf == NULL) {
                err = ENOMEM;
            } else {
                jsize off = 0;
                while (off < total) {
                    ssize_t w = write(fd, buf + off, (size_t)(total - off));
                    if (w < 0) {
                        if (errno == EINTR) continue;
                        err = errno;
                        break;
                    }
                    off += (jsize)w;
                }
                (*env)->ReleaseByteArrayElements(env, jdata, buf, JNI_ABORT);
            }
        }
    }

    if (close(fd) != 0 && err == 0) err = errno;
    (*env)->ReleaseStringUTFChars(env, jpath, path);
    return err;
}

JNIEXPORT jstring JNICALL
Java_com_example_root_NativeFs_nativeReadLink(JNIEnv *env, jobject thiz, jstring jpath) {
    (void)thiz;
    if (jpath == NULL) return NULL;
    const char *path = (*env)->GetStringUTFChars(env, jpath, NULL);
    if (path == NULL) return NULL;
    char buf[4096];
    ssize_t n = readlink(path, buf, sizeof(buf) - 1);
    (*env)->ReleaseStringUTFChars(env, jpath, path);
    if (n < 0) return NULL;
    buf[n] = '\0';
    return (*env)->NewStringUTF(env, buf);
}

JNIEXPORT jint JNICALL
Java_com_example_root_NativeFs_nativeSymlink(
        JNIEnv *env, jobject thiz, jstring jtarget, jstring jlinkPath) {
    (void)thiz;
    if (jtarget == NULL || jlinkPath == NULL) return EINVAL;
    const char *target = (*env)->GetStringUTFChars(env, jtarget, NULL);
    if (target == NULL) return ENOMEM;
    const char *linkPath = (*env)->GetStringUTFChars(env, jlinkPath, NULL);
    if (linkPath == NULL) {
        (*env)->ReleaseStringUTFChars(env, jtarget, target);
        return ENOMEM;
    }
    int rc = symlink(target, linkPath);
    int err = (rc == 0) ? 0 : errno;
    (*env)->ReleaseStringUTFChars(env, jlinkPath, linkPath);
    (*env)->ReleaseStringUTFChars(env, jtarget, target);
    return err;
}

JNIEXPORT jboolean JNICALL
Java_com_example_root_NativeFs_nativeIsProcessRunningForUid(
        JNIEnv *env, jobject thiz, jint targetUid) {
    (void)env;
    (void)thiz;
    if (targetUid <= 0) return JNI_FALSE;
    DIR *proc = opendir("/proc");
    if (proc == NULL) return JNI_FALSE;

    struct dirent *entry;
    jboolean found = JNI_FALSE;
    while ((entry = readdir(proc)) != NULL) {
        const char *name = entry->d_name;
        if (name[0] < '0' || name[0] > '9') continue;
        char statusPath[64];
        snprintf(statusPath, sizeof(statusPath), "/proc/%s/status", name);
        FILE *fp = fopen(statusPath, "r");
        if (fp == NULL) continue;
        char line[256];
        while (fgets(line, sizeof(line), fp) != NULL) {
            if (strncmp(line, "Uid:\t", 5) == 0 || strncmp(line, "Uid: ", 5) == 0) {
                int ruid = -1;
                if (sscanf(line + 5, "%d", &ruid) == 1 && ruid == targetUid) {
                    found = JNI_TRUE;
                }
                break;
            }
        }
        fclose(fp);
        if (found) break;
    }
    closedir(proc);
    return found;
}

JNIEXPORT jint JNICALL
Java_com_example_root_NativeFs_nativeFsyncFile(JNIEnv *env, jobject thiz, jstring jpath) {
    (void)thiz;
    if (jpath == NULL) return EINVAL;
    const char *path = (*env)->GetStringUTFChars(env, jpath, NULL);
    if (path == NULL) return ENOMEM;
    int fd = open(path, O_RDONLY | O_NOFOLLOW | O_CLOEXEC);
    if (fd < 0) {
        int err = errno;
        (*env)->ReleaseStringUTFChars(env, jpath, path);
        return err;
    }
    int rc = fsync(fd);
    int err = (rc == 0) ? 0 : errno;
    close(fd);
    (*env)->ReleaseStringUTFChars(env, jpath, path);
    return err;
}

#ifndef MNT_DETACH
#define MNT_DETACH 2
#endif

#ifndef CLONE_NEWNS
#define CLONE_NEWNS 0x00020000
#endif

#ifndef __NR_setns
#if defined(__aarch64__)
#define __NR_setns 268
#elif defined(__arm__)
#define __NR_setns 375
#elif defined(__x86_64__)
#define __NR_setns 308
#elif defined(__i386__)
#define __NR_setns 346
#endif
#endif

#define MAX_NS_TARGETS 128
#define MAX_ALIAS_PATHS 10

typedef struct {
    char ns_path[64];
    int ephemeral;
} ns_target_t;

typedef struct {
    char paths[MAX_ALIAS_PATHS][4096];
    int count;
} alias_list_t;

static int read_small_proc_str(const char *path, char *out, size_t out_sz) {
    if (out_sz == 0) return 0;
    out[0] = '\0';
    int fd = open(path, O_RDONLY | O_CLOEXEC);
    if (fd < 0) return 0;
    ssize_t n = read(fd, out, out_sz - 1);
    close(fd);
    if (n <= 0) {
        out[0] = '\0';
        return 0;
    }
    out[n] = '\0';
    for (ssize_t i = 0; i < n; i++) {
        if (out[i] == '\0' || out[i] == '\n' || out[i] == '\r') {
            out[i] = '\0';
            break;
        }
    }
    return out[0] != '\0';
}

static const char *basename_of(const char *s) {
    const char *slash = strrchr(s, '/');
    return slash ? (slash + 1) : s;
}

static int classify_proc_target(const char *pid_str, int include_ext, int *is_zygote_primary, int *ephemeral_out) {
    *is_zygote_primary = 0;
    *ephemeral_out = 0;

    if (strcmp(pid_str, "1") == 0) {
        return 1;
    }

    char path[96];
    char cmd[256];
    char comm[128];

    snprintf(path, sizeof(path), "/proc/%s/cmdline", pid_str);
    read_small_proc_str(path, cmd, sizeof(cmd));

    snprintf(path, sizeof(path), "/proc/%s/comm", pid_str);
    read_small_proc_str(path, comm, sizeof(comm));

    const char *cmd_base = basename_of(cmd);
    const char *comm_base = basename_of(comm);

    if (strcmp(cmd_base, "zygote64") == 0 || strcmp(comm_base, "zygote64") == 0) {
        *is_zygote_primary = 1;
        return 1;
    }
    if (strcmp(cmd_base, "zygote") == 0 || strcmp(comm_base, "zygote") == 0) {
        *is_zygote_primary = 2;
        return 1;
    }
    if (strcmp(cmd_base, "installd") == 0 || strcmp(comm_base, "installd") == 0) {
        *ephemeral_out = 1;
        return 1;
    }
    if (strcmp(cmd_base, "usap64") == 0 || strcmp(comm_base, "usap64") == 0 ||
        strcmp(cmd_base, "usap32") == 0 || strcmp(comm_base, "usap32") == 0) {
        *is_zygote_primary = 3;
        *ephemeral_out = 1;
        return 1;
    }

    if (include_ext) {
        if (strcmp(cmd_base, "vold") == 0 || strcmp(comm_base, "vold") == 0 ||
            strcmp(cmd_base, "com.android.providers.media.module") == 0 ||
            strcmp(cmd_base, "com.google.android.providers.media.module") == 0 ||
            strcmp(cmd_base, "android.process.media") == 0 ||
            strcmp(cmd_base, "media.module") == 0) {
            *ephemeral_out = 1;
            return 1;
        }
    }

    return 0;
}

static int collect_ns_targets(int include_ext, ns_target_t *out, int max_out) {
    char seen_ns[MAX_NS_TARGETS][128];
    int count = 0;

    /* 1. Always add PID 1 (init) FIRST so master:N propagation reaches child namespaces. */
    if (max_out > 0) {
        char ns1_id[128];
        ssize_t n1 = readlink("/proc/1/ns/mnt", ns1_id, sizeof(ns1_id) - 1);
        if (n1 > 0) {
            ns1_id[n1] = '\0';
            snprintf(seen_ns[0], sizeof(seen_ns[0]), "%s", ns1_id);
            snprintf(out[0].ns_path, sizeof(out[0].ns_path), "/proc/1/ns/mnt");
            out[0].ephemeral = 0;
            count = 1;
        }
    }

    /* 2. Add any remaining distinct mount namespaces for zygote/usap/installd/storage daemons. */
    DIR *proc = opendir("/proc");
    if (proc == NULL) return count;

    struct dirent *entry;
    while ((entry = readdir(proc)) != NULL && count < max_out) {
        const char *name = entry->d_name;
        if (name[0] < '0' || name[0] > '9') continue;
        if (strcmp(name, "1") == 0) continue;
        int is_num = 1;
        for (const char *p = name; *p; p++) {
            if (*p < '0' || *p > '9') {
                is_num = 0;
                break;
            }
        }
        if (!is_num) continue;

        int zygote_prio = 0;
        int eph = 0;
        if (!classify_proc_target(name, include_ext, &zygote_prio, &eph)) continue;

        char ns_path[64];
        snprintf(ns_path, sizeof(ns_path), "/proc/%s/ns/mnt", name);
        char ns_id[128];
        ssize_t n = readlink(ns_path, ns_id, sizeof(ns_id) - 1);
        if (n <= 0) continue;
        ns_id[n] = '\0';

        int dup = 0;
        for (int i = 0; i < count; i++) {
            if (strcmp(seen_ns[i], ns_id) == 0) {
                dup = 1;
                break;
            }
        }
        if (dup) continue;

        snprintf(seen_ns[count], sizeof(seen_ns[count]), "%s", ns_id);
        snprintf(out[count].ns_path, sizeof(out[count].ns_path), "%s", ns_path);
        out[count].ephemeral = eph;
        count++;
    }

    closedir(proc);
    return count;
}

static void decode_mountinfo_field(const char *src, char *dst, size_t dst_sz) {
    size_t j = 0;
    for (size_t i = 0; src[i] != '\0' && j + 1 < dst_sz; i++) {
        if (src[i] == '\\' &&
            src[i + 1] >= '0' && src[i + 1] <= '7' &&
            src[i + 2] >= '0' && src[i + 2] <= '7' &&
            src[i + 3] >= '0' && src[i + 3] <= '7') {
            unsigned int val = ((unsigned int)(src[i + 1] - '0') << 6) |
                               ((unsigned int)(src[i + 2] - '0') << 3) |
                               (unsigned int)(src[i + 3] - '0');
            dst[j++] = (char)val;
            i += 3;
        } else {
            dst[j++] = src[i];
        }
    }
    dst[j] = '\0';
}

/* Async-signal-safe exact mountpoint check reading /proc/self/mountinfo via raw syscalls. */
static int is_exact_mountpoint_safe(const char *target) {
    int fd = open("/proc/self/mountinfo", O_RDONLY | O_CLOEXEC);
    if (fd < 0) return 0;

    char line[4096];
    size_t line_len = 0;
    char buf[2048];
    int found = 0;

    for (;;) {
        ssize_t n = read(fd, buf, sizeof(buf));
        if (n < 0) {
            if (errno == EINTR) continue;
            break;
        }
        if (n == 0) break;

        for (ssize_t i = 0; i < n; i++) {
            char ch = buf[i];
            if (ch == '\n' || line_len + 1 >= sizeof(line)) {
                line[line_len] = '\0';
                /* Extract 5th space-delimited field (index 4). */
                char *p = line;
                int field = 0;
                char *mp_raw = NULL;
                while (*p != '\0') {
                    while (*p == ' ') p++;
                    if (*p == '\0') break;
                    char *start = p;
                    while (*p != '\0' && *p != ' ') p++;
                    if (*p == ' ') {
                        *p = '\0';
                        p++;
                    }
                    if (field == 4) {
                        mp_raw = start;
                        break;
                    }
                    field++;
                }
                if (mp_raw != NULL) {
                    char decoded[4096];
                    decode_mountinfo_field(mp_raw, decoded, sizeof(decoded));
                    if (strcmp(decoded, target) == 0) {
                        found = 1;
                        break;
                    }
                }
                line_len = 0;
            } else {
                line[line_len++] = ch;
            }
        }
        if (found) break;
    }

    close(fd);
    return found;
}

static void unmount_exact_safe(const char *target) {
    for (int iter = 0; iter < 16; iter++) {
        if (!is_exact_mountpoint_safe(target)) break;
        /* Try clean synchronous unmount first; fall back to MNT_DETACH only if busy. */
        if (umount2(target, 0) == 0) continue;
        int e = errno;
        if (e == EINVAL || e == ENOENT) break;
        if (umount2(target, MNT_DETACH) != 0) break;
    }
}

/*
 * Propagation-aware bind-mount inside an already-entered mount namespace.
 * If [target] already resolves to (src_dev, src_ino) via PID 1 master:N propagation,
 * skips without unmounting so shared peer groups are never disturbed.
 */
static int bind_mount_if_needed_safe(const char *src, dev_t src_dev, ino_t src_ino, const char *target) {
    struct stat st;
    if (lstat(target, &st) != 0) {
        return errno;
    }
    if (S_ISLNK(st.st_mode)) {
        return ELOOP;
    }
    if (!S_ISDIR(st.st_mode)) {
        return ENOTDIR;
    }
    if (st.st_dev == src_dev && st.st_ino == src_ino) {
        return 0;
    }
    if (is_exact_mountpoint_safe(target)) {
        unmount_exact_safe(target);
    }
    if (mount(src, target, NULL, MS_BIND | MS_REC, NULL) != 0) {
        return errno;
    }
    return 0;
}

static int invoke_setns(int fd) {
#if defined(__NR_setns)
    return (int)syscall(__NR_setns, fd, CLONE_NEWNS);
#else
    return setns(fd, CLONE_NEWNS);
#endif
}

static void add_alias_if_real_dir(alias_list_t *list, const char *candidate) {
    if (list->count >= MAX_ALIAS_PATHS) return;
    struct stat st;
    if (lstat(candidate, &st) == 0 && S_ISDIR(st.st_mode) && !S_ISLNK(st.st_mode)) {
        snprintf(list->paths[list->count], sizeof(list->paths[list->count]), "%s", candidate);
        list->count++;
    }
}

static void compute_aliases(
        const char *target,
        int include_data_alias,
        int include_ext_targets,
        alias_list_t *out) {
    out->count = 0;
    struct stat st;
    if (strncmp(target, "/data/user/0/", 13) == 0) {
        const char *tail = target + 13;
        if (include_data_alias && lstat("/data/data", &st) == 0 && S_ISDIR(st.st_mode) && !S_ISLNK(st.st_mode)) {
            char candidate[4096];
            snprintf(candidate, sizeof(candidate), "/data/data/%s", tail);
            add_alias_if_real_dir(out, candidate);
        }
        /*
         * Android 11+ Zygote IsolateAppData mounts a fresh tmpfs over /data/user/0 and
         * bind-mounts each app's CE folder from /data_mirror/data_ce/null/0/<pkg>.
         * Always queue the mirror path so bind_mount_if_needed_safe checks it inside PID 1 / Zygote.
         */
        if (out->count < MAX_ALIAS_PATHS) {
            snprintf(out->paths[out->count], sizeof(out->paths[out->count]), "/data_mirror/data_ce/null/0/%s", tail);
            out->count++;
        }
    } else if (strncmp(target, "/data/user_de/0/", 16) == 0) {
        const char *tail = target + 16;
        if (out->count < MAX_ALIAS_PATHS) {
            snprintf(out->paths[out->count], sizeof(out->paths[out->count]), "/data_mirror/data_de/null/0/%s", tail);
            out->count++;
        }
    } else if (include_ext_targets && strncmp(target, "/data/media/0/Android/data/", 27) == 0) {
        static const char *EXT_BASES[] = {
            "/mnt/pass_through/0/emulated/0/Android/data",
            "/mnt/runtime/default/emulated/0/Android/data",
            "/mnt/runtime/read/emulated/0/Android/data",
            "/mnt/runtime/write/emulated/0/Android/data",
            "/mnt/runtime/full/emulated/0/Android/data",
            "/mnt/androidwritable/0/emulated/0/Android/data",
            "/mnt/installer/0/emulated/0/Android/data",
            "/storage/emulated/0/Android/data"
        };
        const char *pkg_tail = target + 27;
        for (size_t i = 0; i < sizeof(EXT_BASES) / sizeof(EXT_BASES[0]); i++) {
            char candidate[4096];
            snprintf(candidate, sizeof(candidate), "%s/%s", EXT_BASES[i], pkg_tail);
            add_alias_if_real_dir(out, candidate);
        }
    }
}

JNIEXPORT jint JNICALL
Java_com_example_root_NativeFs_nativeBindMountNamespaces(
        JNIEnv *env,
        jobject thiz,
        jstring jsrc,
        jstring jtgt,
        jboolean includeDataAlias,
        jboolean includeExtTargets) {
    (void)thiz;
    if (jsrc == NULL || jtgt == NULL) return EINVAL;
    const char *src = (*env)->GetStringUTFChars(env, jsrc, NULL);
    if (src == NULL) return ENOMEM;
    const char *tgt = (*env)->GetStringUTFChars(env, jtgt, NULL);
    if (tgt == NULL) {
        (*env)->ReleaseStringUTFChars(env, jsrc, src);
        return ENOMEM;
    }

    struct stat st_src, st_tgt;
    if (lstat(src, &st_src) != 0) {
        int e = errno;
        (*env)->ReleaseStringUTFChars(env, jsrc, src);
        (*env)->ReleaseStringUTFChars(env, jtgt, tgt);
        return e;
    }
    if (S_ISLNK(st_src.st_mode) || !S_ISDIR(st_src.st_mode)) {
        (*env)->ReleaseStringUTFChars(env, jsrc, src);
        (*env)->ReleaseStringUTFChars(env, jtgt, tgt);
        return S_ISLNK(st_src.st_mode) ? ELOOP : ENOTDIR;
    }
    if (lstat(tgt, &st_tgt) != 0) {
        int e = errno;
        (*env)->ReleaseStringUTFChars(env, jsrc, src);
        (*env)->ReleaseStringUTFChars(env, jtgt, tgt);
        return e;
    }
    if (S_ISLNK(st_tgt.st_mode) || !S_ISDIR(st_tgt.st_mode)) {
        (*env)->ReleaseStringUTFChars(env, jsrc, src);
        (*env)->ReleaseStringUTFChars(env, jtgt, tgt);
        return S_ISLNK(st_tgt.st_mode) ? ELOOP : ENOTDIR;
    }

    dev_t src_dev = st_src.st_dev;
    ino_t src_ino = st_src.st_ino;

    alias_list_t aliases;
    compute_aliases(tgt, includeDataAlias ? 1 : 0, includeExtTargets ? 1 : 0, &aliases);

    ns_target_t targets[MAX_NS_TARGETS];
    int count = collect_ns_targets(includeExtTargets ? 1 : 0, targets, MAX_NS_TARGETS);
    if (count <= 0) {
        (*env)->ReleaseStringUTFChars(env, jsrc, src);
        (*env)->ReleaseStringUTFChars(env, jtgt, tgt);
        return ESRCH;
    }

    int pfd[2];
    if (pipe(pfd) != 0) {
        int e = errno;
        (*env)->ReleaseStringUTFChars(env, jsrc, src);
        (*env)->ReleaseStringUTFChars(env, jtgt, tgt);
        return e;
    }

    pid_t pid = fork();
    if (pid < 0) {
        int e = errno;
        close(pfd[0]);
        close(pfd[1]);
        (*env)->ReleaseStringUTFChars(env, jsrc, src);
        (*env)->ReleaseStringUTFChars(env, jtgt, tgt);
        return e;
    }

    if (pid == 0) {
        close(pfd[0]);
        int mounted = 0;
        int first_err = 0;

        for (int i = 0; i < count; i++) {
            int ns_fd = open(targets[i].ns_path, O_RDONLY | O_CLOEXEC);
            if (ns_fd < 0) {
                int e = errno;
                if (!targets[i].ephemeral && first_err == 0) first_err = e;
                continue;
            }
            if (invoke_setns(ns_fd) != 0) {
                int e = errno;
                close(ns_fd);
                if (!targets[i].ephemeral && first_err == 0) first_err = e;
                continue;
            }
            close(ns_fd);

            int mrc = bind_mount_if_needed_safe(src, src_dev, src_ino, tgt);
            if (mrc != 0) {
                if (!targets[i].ephemeral && first_err == 0) first_err = mrc;
            } else {
                mounted++;
            }

            for (int a = 0; a < aliases.count; a++) {
                (void)bind_mount_if_needed_safe(src, src_dev, src_ino, aliases.paths[a]);
            }
        }

        int final_rc = 0;
        if (first_err != 0) {
            final_rc = first_err;
        } else if (mounted == 0) {
            final_rc = ESRCH;
        }
        (void)write(pfd[1], &final_rc, sizeof(final_rc));
        close(pfd[1]);
        _exit(0);
    }

    close(pfd[1]);
    int child_rc = EIO;
    ssize_t rn = read(pfd[0], &child_rc, sizeof(child_rc));
    close(pfd[0]);
    int status = 0;
    while (waitpid(pid, &status, 0) < 0 && errno == EINTR) {}
    if (rn != (ssize_t)sizeof(child_rc)) {
        child_rc = EIO;
    }

    (*env)->ReleaseStringUTFChars(env, jsrc, src);
    (*env)->ReleaseStringUTFChars(env, jtgt, tgt);
    return child_rc;
}

JNIEXPORT jint JNICALL
Java_com_example_root_NativeFs_nativeUnmountNamespaces(
        JNIEnv *env,
        jobject thiz,
        jstring jtgt,
        jboolean includeDataAlias,
        jboolean includeExtTargets) {
    (void)thiz;
    if (jtgt == NULL) return EINVAL;
    const char *tgt = (*env)->GetStringUTFChars(env, jtgt, NULL);
    if (tgt == NULL) return ENOMEM;

    alias_list_t aliases;
    compute_aliases(tgt, includeDataAlias ? 1 : 0, includeExtTargets ? 1 : 0, &aliases);

    ns_target_t targets[MAX_NS_TARGETS];
    int count = collect_ns_targets(includeExtTargets ? 1 : 0, targets, MAX_NS_TARGETS);
    if (count <= 0) {
        (*env)->ReleaseStringUTFChars(env, jtgt, tgt);
        return 0;
    }

    int pfd[2];
    if (pipe(pfd) != 0) {
        int e = errno;
        (*env)->ReleaseStringUTFChars(env, jtgt, tgt);
        return e;
    }

    pid_t pid = fork();
    if (pid < 0) {
        int e = errno;
        close(pfd[0]);
        close(pfd[1]);
        (*env)->ReleaseStringUTFChars(env, jtgt, tgt);
        return e;
    }

    if (pid == 0) {
        close(pfd[0]);
        int first_err = 0;
        for (int i = 0; i < count; i++) {
            int ns_fd = open(targets[i].ns_path, O_RDONLY | O_CLOEXEC);
            if (ns_fd < 0) continue;
            if (invoke_setns(ns_fd) != 0) {
                int e = errno;
                close(ns_fd);
                if (!targets[i].ephemeral && first_err == 0) first_err = e;
                continue;
            }
            close(ns_fd);
            unmount_exact_safe(tgt);
            for (int a = 0; a < aliases.count; a++) {
                unmount_exact_safe(aliases.paths[a]);
            }
        }
        (void)write(pfd[1], &first_err, sizeof(first_err));
        close(pfd[1]);
        _exit(0);
    }

    close(pfd[1]);
    int child_rc = 0;
    ssize_t rn = read(pfd[0], &child_rc, sizeof(child_rc));
    close(pfd[0]);
    int status = 0;
    while (waitpid(pid, &status, 0) < 0 && errno == EINTR) {}
    if (rn != (ssize_t)sizeof(child_rc)) {
        child_rc = EIO;
    }

    (*env)->ReleaseStringUTFChars(env, jtgt, tgt);
    return child_rc;
}

static int find_primary_zygote_ns(char *ns_path_out, size_t out_sz) {
    DIR *proc = opendir("/proc");
    if (proc == NULL) return 0;

    int best_prio = 999;
    char best_ns[64] = {0};

    struct dirent *entry;
    while ((entry = readdir(proc)) != NULL) {
        const char *name = entry->d_name;
        if (name[0] < '0' || name[0] > '9') continue;
        int is_num = 1;
        for (const char *p = name; *p; p++) {
            if (*p < '0' || *p > '9') {
                is_num = 0;
                break;
            }
        }
        if (!is_num) continue;

        int prio = 0;
        int eph = 0;
        if (!classify_proc_target(name, 0, &prio, &eph) || prio == 0) continue;
        if (prio < best_prio) {
            best_prio = prio;
            snprintf(best_ns, sizeof(best_ns), "/proc/%s/ns/mnt", name);
            if (best_prio == 1) break;
        }
    }

    closedir(proc);
    if (best_ns[0] == '\0') return 0;
    snprintf(ns_path_out, out_sz, "%s", best_ns);
    return 1;
}

JNIEXPORT jlongArray JNICALL
Java_com_example_root_NativeFs_nativeStatInZygote(JNIEnv *env, jobject thiz, jstring jpath) {
    (void)thiz;
    jlong values[8] = {EINVAL, 0, 0, 0, 0, 0, 0, 0};
    if (jpath != NULL) {
        const char *path = (*env)->GetStringUTFChars(env, jpath, NULL);
        if (path != NULL) {
            char ns_path[64];
            if (!find_primary_zygote_ns(ns_path, sizeof(ns_path))) {
                values[0] = ESRCH;
            } else {
                int pfd[2];
                if (pipe(pfd) != 0) {
                    values[0] = errno;
                } else {
                    pid_t pid = fork();
                    if (pid < 0) {
                        values[0] = errno;
                        close(pfd[0]);
                        close(pfd[1]);
                    } else if (pid == 0) {
                        close(pfd[0]);
                        jlong out_vals[8] = {0, 0, 0, 0, 0, 0, 0, 0};
                        int ns_fd = open(ns_path, O_RDONLY | O_CLOEXEC);
                        if (ns_fd < 0) {
                            out_vals[0] = errno;
                        } else if (invoke_setns(ns_fd) != 0) {
                            out_vals[0] = errno;
                            close(ns_fd);
                        } else {
                            close(ns_fd);
                            struct stat st;
                            memset(&st, 0, sizeof(st));
                            if (lstat(path, &st) == 0) {
                                out_vals[0] = 0;
                                out_vals[1] = (jlong)st.st_dev;
                                out_vals[2] = (jlong)st.st_ino;
                                out_vals[3] = (jlong)st.st_mode;
                                out_vals[4] = (jlong)st.st_uid;
                                out_vals[5] = (jlong)st.st_gid;
                                out_vals[6] = (jlong)st.st_size;
                                out_vals[7] = S_ISLNK(st.st_mode) ? 1 : 0;
                            } else {
                                out_vals[0] = errno;
                            }
                        }
                        (void)write(pfd[1], out_vals, sizeof(out_vals));
                        close(pfd[1]);
                        _exit(0);
                    } else {
                        close(pfd[1]);
                        ssize_t rn = read(pfd[0], values, sizeof(values));
                        close(pfd[0]);
                        int status = 0;
                        while (waitpid(pid, &status, 0) < 0 && errno == EINTR) {}
                        if (rn != (ssize_t)sizeof(values)) {
                            values[0] = EIO;
                        }
                    }
                }
            }
            (*env)->ReleaseStringUTFChars(env, jpath, path);
        } else {
            values[0] = ENOMEM;
        }
    }
    jlongArray out = (*env)->NewLongArray(env, 8);
    if (out != NULL) {
        (*env)->SetLongArrayRegion(env, out, 0, 8, values);
    }
    return out;
}
