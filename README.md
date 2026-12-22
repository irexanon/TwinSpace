# TwinSpace

**Zero-Profile Unlimited Root Containers for Android**

TwinSpace lets you run unlimited independent accounts per app directly on **User 0** — with **no Android Work Profiles, no Clone Profiles, no Private Space, and zero duplicate system apps**.

## How It Works

Instead of creating extra Android users (`pm create-user`) that duplicate system bloat and hit OS profile limits:
- Every app stays installed **once on User 0** with its original APK signature and intact Play Integrity / Google Sign-In.
- Each account lives in its own isolated container slot inside `/data/adb/twinspace/containers/<pkg>/slots/<slotId>/` on the same `/data` filesystem.
- Switching containers is an atomic `mv` inode rename of `/data/user/0/<pkg>`, `/data/user_de/0/<pkg>`, and optional `/data/media/0/Android/data/<pkg>`, paired with `chown -R` and `restorecon -RF`.

## Features

- **Unlimited Containers per App**: Create **Fresh Start** slots or **Duplicate Active** slots at any time, rename slots, reset a single slot, or delete parked slots.
- **Optional External Media Isolation**: Per-slot toggle to swap `/data/media/0/Android/data/<pkg>` alongside private app data.
- **Local `.tar.gz` Slot Backups**: Back up active or parked container slots locally and manage saved archives.
- **Kernel & AppOps Privacy Controls**: Per-app UID `iptables` internet block, AppOps notification mute, background restriction, clipboard read block, freeze/unfreeze, force stop, and cache cleaner.
- **Root Vault Diagnostics**: Live superuser telemetry (`Magisk`, `KernelSU`, `APatch`), vault permission verification, storage scan, and live `su` audit log.
- **Translucent Material 3 Expressive UI**: Animated canvas backgrounds, customizable color presets, AMOLED pure black mode, and a 3-tab floating capsule dock (**Containers · Add App · Root**).

## Requirements

- Rooted Android device (`Magisk`, `KernelSU`, or `APatch`)
- Android 7.0+ (API 24+)

## Building

```bash
./gradlew :app:assembleDebug
```
