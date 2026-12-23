# ==============================================================================
# TwinSpace R8 / ProGuard rules
# Covers: JNI (libtwinspace_fs.so), AIDL (ITwinSpaceRoot), libsu RootService IPC,
# and Android system entry points.
# ==============================================================================

# 1. JNI — Preserve exact class name, singleton INSTANCE, and all native methods
#    called by libtwinspace_fs.so (Java_com_example_root_NativeFs_*).
-keep class com.example.root.NativeFs {
    public static final com.example.root.NativeFs INSTANCE;
    native <methods>;
    public *;
}
-keepclasseswithmembernames,includedescriptorclasses class * {
    native <methods>;
}

# 2. AIDL — Preserve ITwinSpaceRoot interface, Stub, Proxy, Default, and Binder plumbing
-keep interface com.example.root.ITwinSpaceRoot { *; }
-keep class com.example.root.ITwinSpaceRoot$* { *; }
-keep class * implements android.os.IInterface {
    public static final java.lang.String DESCRIPTOR;
    public static ** asInterface(android.os.IBinder);
    public android.os.IBinder asBinder();
}
-keepclassmembers class * extends android.os.Binder {
    public boolean onTransact(int, android.os.Parcel, android.os.Parcel, int);
}

# 3. libsu — Preserve RootService implementation, RootServerMain (loaded via app_process),
#    and internal IPC classes instantiated via reflection in the :root process.
-keep class com.example.root.TwinSpaceRootService {
    public <init>();
    public *;
}
-keep class * extends com.topjohnwu.superuser.ipc.RootService {
    public <init>();
    public android.os.IBinder onBind(android.content.Intent);
    public boolean onUnbind(android.content.Intent);
    public void onRebind(android.content.Intent);
    public void onCreate();
    public void onDestroy();
}
-keep class com.topjohnwu.superuser.internal.RootServerMain {
    public static void main(java.lang.String[]);
    *;
}
-keep class com.topjohnwu.superuser.internal.** { *; }
-keep class com.topjohnwu.superuser.ipc.** { *; }
-keep class com.topjohnwu.superuser.Shell$* { *; }

# 4. Android entry points (Application, Activity, BroadcastReceiver, QS TileService)
-keep class com.example.TwinSpaceApp {
    public <init>();
}
-keep class com.example.MainActivity {
    public <init>();
}
-keep class com.example.root.RecoveryBootReceiver {
    public <init>();
    public void onReceive(android.content.Context, android.content.Intent);
}
-keep class com.example.tile.TwinSpaceQsTileService {
    public <init>();
    public *;
}

# 5. AndroidX Biometric optional platform references
-dontwarn androidx.biometric.**

# 6. Keep stack trace line numbers with scrubbed source filenames
-keepattributes SourceFile,LineNumberTable
-renamesourcefileattribute SourceFile
