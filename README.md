# TwinSpace

**Zero-bloat, root-powered Android Multi-Space Manager & OS-level App Cloner.**

TwinSpace creates real Android OS user profiles (`CLONE`, Android 15+ `PRIVATE`, and `MANAGED` Work Sandboxes) via root (`su`) so cloned apps keep their **original APK signatures**, separate kernel UIDs, and independent `/data/user/<id>` storage — without OEM bloat or launcher drawer clutter.

## Key Features
- **Zero-Bloat Auto-Trim:** Automatically strips duplicate OEM & Google launcher system apps (`pm uninstall --user <id>`) the moment a space is created, while protecting background essentials (Play Services/GMS, WebView, Keyboard, PermissionController).
- **1-Tap Stealth Vault Lock:** Freezes all cloned apps and stops the space (`pm disable-user` + `am stop-user -f`) so **zero icons appear in your launcher or Work Profile tab** and **0% background battery** is used. Tapping any app inside TwinSpace automatically wakes and launches it.
- **Multi-Profile Architecture:** Live AOSP `dumpsys user` slot awareness across **Clone Space**, **Private Vault (Android 15+)**, and **Work Sandbox**.
- **Magisk / KernelSU / APatch Systemless Module Builder:** One-tap generation of `/data/adb/modules/twinspace_unlock` with boot-time `fw.max_users=32` and AOSP `sysconfig` `<do-not-install-in>` rules for Clone Spaces.
- **Per-App Kernel & Privacy Controls:** UID-level `iptables` internet blocker, `AppOps` notification mute, background restriction, clipboard block, local `/data/user` backup & restore, and live `su` audit log.
- **Expressive Translucent UI:** Clean 3-tab floating pill dock (**Spaces · Add · Root**), 8 theme presets, animated canvas backdrops, and AMOLED pure black mode.

## Requirements
- Android 7.0+ (Android 12+ for native Clone Spaces; Android 15+ for native Private Vaults)
- Root access via **Magisk**, **KernelSU**, or **APatch**

## Download
Grab the latest APK from the [Releases](https://github.com/irexanon/TwinSpace/releases) page.
