package com.bookwormdroid;

/** Binding to the tiny arm64-v8a shim library; pins the APK to the target architecture. */
public final class NativeAbi {
    static {
        System.loadLibrary("bookwormabi");
    }

    private NativeAbi() { }

    /** the ABI this APK was built for (arm64-v8a) */
    public static native String abi();

    /** 1 when the pak-loading entrypoint is compiled into the app */
    public static native int pakEntrypointPresent();
}
