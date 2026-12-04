LOCAL_PATH := $(call my-dir)

include $(CLEAR_VARS)
LOCAL_MODULE := bookwormabi
LOCAL_SRC_FILES := bookworm_abi.c
LOCAL_LDLIBS := -llog
include $(BUILD_SHARED_LIBRARY)
