#include <jni.h>
#include <errno.h>
#include <fcntl.h>
#include <dirent.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/stat.h>
#include <sys/statfs.h>
#include <sys/syscall.h>
#include <sys/types.h>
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
