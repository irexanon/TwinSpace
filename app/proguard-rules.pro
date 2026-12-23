# Preserve JNI native methods and class name used by libtwinspace_fs.so
-keep class com.example.root.NativeFs {
    native <methods>;
    public *;
}

# Preserve libsu RootService implementation instantiated in the :root process
-keep class com.example.root.TwinSpaceRootService {
    public <init>();
    public *;
}
-keep class * extends com.topjohnwu.superuser.ipc.RootService {
    public <init>();
}

# Preserve AIDL stub/proxy
-keep class com.example.root.ITwinSpaceRoot { *; }
-keep class com.example.root.ITwinSpaceRoot$* { *; }

# Preserve BroadcastReceiver and Quick Settings TileService entry points
-keep class com.example.root.RecoveryBootReceiver {
    public <init>();
    public *;
}
-keep class com.example.tile.TwinSpaceQsTileService {
    public <init>();
    public *;
}

# Preserve AndroidX Biometric classes
-dontwarn androidx.biometric.**

-keepattributes SourceFile,LineNumberTable
-renamesourcefileattribute SourceFile
