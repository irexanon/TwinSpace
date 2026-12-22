package com.example.root

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Generates and manages a clean systemless Magisk / KernelSU / APatch module at
 * `/data/adb/modules/twinspace_unlock`.
 *
 * What the module does on boot:
 *  1. Raises `fw.max_users=32` and enables multi-user UI (`system.prop` + `service.sh`).
 *  2. Adds an AOSP sysconfig overlay (`/system/etc/sysconfig/twinspace-clone-debloat.xml`)
 *     using `<do-not-install-in user-type="android.os.usertype.profile.CLONE" />` so newly
 *     created Clone Spaces are born without duplicate OEM/Google launcher apps at the OS level.
 */
object MagiskModuleBuilder {

    private const val MODULE_DIR = "/data/adb/modules/twinspace_unlock"

    suspend fun isInstalled(shell: RootShell): Boolean = withContext(Dispatchers.IO) {
        val res = shell.exec(
            "[ -f $MODULE_DIR/module.prop ] && [ ! -f $MODULE_DIR/remove ] && echo 1 || echo 0",
            timeoutSeconds = 5L,
            recordLog = false
        )
        res.isSuccess && res.stdout.trim() == "1"
    }

    suspend fun install(shell: RootShell): CommandResult = withContext(Dispatchers.IO) {
        val script = """
            if [ ! -d /data/adb/modules ]; then
              echo "No /data/adb/modules directory (Magisk, KernelSU, or APatch required)"
              exit 1
            fi
            mkdir -p $MODULE_DIR/system/etc/sysconfig
            rm -f $MODULE_DIR/remove $MODULE_DIR/disable

            cat <<'EOF' > $MODULE_DIR/module.prop
id=twinspace_unlock
name=TwinSpace Zero-Bloat & Profile Boost
version=v1.0
versionCode=1
author=TwinSpace
description=Raises Android max_users limit at boot and applies AOSP sysconfig do-not-install rules so Clone Spaces launch with zero system bloat.
EOF

            cat <<'EOF' > $MODULE_DIR/system.prop
fw.max_users=32
fw.show_multiuserui=1
persist.sys.max_profiles=8
EOF

            cat <<'EOF' > $MODULE_DIR/service.sh
#!/system/bin/sh
while [ "$(getprop sys.boot_completed)" != "1" ]; do sleep 2; done
setprop fw.max_users 32
setprop fw.show_multiuserui 1
settings put global max_users 32
EOF

            cat <<'EOF' > $MODULE_DIR/system/etc/sysconfig/twinspace-clone-debloat.xml
<?xml version="1.0" encoding="utf-8"?>
<config>
    <install-in-user-type package="com.android.chrome"><do-not-install-in user-type="android.os.usertype.profile.CLONE" /></install-in-user-type>
    <install-in-user-type package="com.google.android.youtube"><do-not-install-in user-type="android.os.usertype.profile.CLONE" /></install-in-user-type>
    <install-in-user-type package="com.google.android.apps.photos"><do-not-install-in user-type="android.os.usertype.profile.CLONE" /></install-in-user-type>
    <install-in-user-type package="com.google.android.gm"><do-not-install-in user-type="android.os.usertype.profile.CLONE" /></install-in-user-type>
    <install-in-user-type package="com.google.android.apps.maps"><do-not-install-in user-type="android.os.usertype.profile.CLONE" /></install-in-user-type>
    <install-in-user-type package="com.google.android.calendar"><do-not-install-in user-type="android.os.usertype.profile.CLONE" /></install-in-user-type>
    <install-in-user-type package="com.google.android.deskclock"><do-not-install-in user-type="android.os.usertype.profile.CLONE" /></install-in-user-type>
    <install-in-user-type package="com.google.android.calculator"><do-not-install-in user-type="android.os.usertype.profile.CLONE" /></install-in-user-type>
    <install-in-user-type package="com.google.android.contacts"><do-not-install-in user-type="android.os.usertype.profile.CLONE" /></install-in-user-type>
    <install-in-user-type package="com.google.android.dialer"><do-not-install-in user-type="android.os.usertype.profile.CLONE" /></install-in-user-type>
    <install-in-user-type package="com.android.camera"><do-not-install-in user-type="android.os.usertype.profile.CLONE" /></install-in-user-type>
    <install-in-user-type package="com.android.camera2"><do-not-install-in user-type="android.os.usertype.profile.CLONE" /></install-in-user-type>
    <install-in-user-type package="com.google.android.GoogleCamera"><do-not-install-in user-type="android.os.usertype.profile.CLONE" /></install-in-user-type>
    <install-in-user-type package="com.android.gallery3d"><do-not-install-in user-type="android.os.usertype.profile.CLONE" /></install-in-user-type>
    <install-in-user-type package="com.android.calendar"><do-not-install-in user-type="android.os.usertype.profile.CLONE" /></install-in-user-type>
    <install-in-user-type package="com.android.deskclock"><do-not-install-in user-type="android.os.usertype.profile.CLONE" /></install-in-user-type>
    <install-in-user-type package="com.android.contacts"><do-not-install-in user-type="android.os.usertype.profile.CLONE" /></install-in-user-type>
    <install-in-user-type package="com.android.dialer"><do-not-install-in user-type="android.os.usertype.profile.CLONE" /></install-in-user-type>
</config>
EOF

            chmod 755 $MODULE_DIR/service.sh
            chmod 644 $MODULE_DIR/module.prop $MODULE_DIR/system.prop $MODULE_DIR/system/etc/sysconfig/twinspace-clone-debloat.xml
            setprop fw.max_users 32
            echo "Installed TwinSpace module to $MODULE_DIR (reboot to activate sysconfig overlay)"
        """.trimIndent()
        shell.exec(script, timeoutSeconds = 15L)
    }

    suspend fun remove(shell: RootShell): CommandResult = withContext(Dispatchers.IO) {
        shell.exec(
            "if [ -d $MODULE_DIR ]; then touch $MODULE_DIR/remove && echo 'Marked for removal on next reboot'; else echo 'Module not installed'; fi",
            timeoutSeconds = 8L
        )
    }
}
