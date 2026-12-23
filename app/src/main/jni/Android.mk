LOCAL_PATH := $(call my-dir)

include $(CLEAR_VARS)
LOCAL_MODULE := twinspace_fs
LOCAL_SRC_FILES := native_fs.c
LOCAL_CFLAGS := -Wall -Wextra -Werror -O2 -D_GNU_SOURCE
LOCAL_LDFLAGS := -Wl,-z,max-page-size=16384
LOCAL_LDLIBS := -llog
include $(BUILD_SHARED_LIBRARY)
