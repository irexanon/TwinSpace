# TwinSpace (`1.0.0-beta1`)

TwinSpace is a root-powered Android account switcher (`com.irexanon.twinspace`) that lets you keep multiple separate logins for an app using its **original installed APK**. Instead of cloning or repackaging APKs, TwinSpace swaps app data folders atomically via direct Linux syscalls (`renameat2` / `rename`) in a privileged `libsu` root service.

> **Status:** `1.0.0-beta1` — unit-tested and R8-verified in JVM/build environments, **not yet verified end-to-end on physical devices**. Do not treat as production-ready until real-device testing completes.

---

## Requirements

- **Android:** 8.0+ (API 26 minimum, compiled against API 37).
- **Root:** Magisk, KernelSU, or APatch capable of running a `libsu` `RootService`.
- **Compatibility check:** Before any account mutation is enabled, TwinSpace runs a dummy-folder compatibility probe covering CE (`/data/user/0`), DE (`/data/user_de/0`), optional external storage (`/data/media/0/Android/data`), and a **real reboot persistence verification**.

---

## How Data Safety Works

- **No shell-parsing for filesystem moves:** All filesystem operations run over typed AIDL (`ITwinSpaceRoot`) backed by a C JNI library (`libtwinspace_fs.so`) using `lstat`, `O_NOFOLLOW`, `renameat2(RENAME_EXCHANGE | RENAME_NOREPLACE)`, `rename`, and `fsync`.
- **Write-ahead journal + inode verification:** Every mutating operation (`SWITCH`, `RESET`, `DELETE_SLOT`, `REMOVE_APP`, `DUPLICATE`, `RESTORE`, `MIGRATE`) records its intent and expected device/inode state before mutating live data.
- **Pause-on-uncertainty guard:** After `recoverIfNeeded()`, if a journal file still exists (including an unreadable or corrupt journal), **all mutating operations abort without touching folders** and display a `"Recovery needed"` state with a copyable diagnostic report.
- **7-day Trash:** Deleted or reset accounts move to a local Trash directory for 7 days before automatic purge.
- **Encrypted backups:** Export/restore uses streaming AES-256-GCM with PBKDF2-HMAC-SHA256 (600,000 iterations) and a unique random salt per file. Restoring always creates a brand-new account slot.

---

## Honest Limitations

- **One account at a time:** Only the currently active account for an app can run. Parked accounts stay inactive and cannot receive notifications or background updates.
- **Shared device identity:** Android ID, hardware identifiers, system accounts, and Android Keystore hardware-backed keys remain shared across accounts on the device.
- **Ban and logout risk:** Apps with anti-cheat, Play Integrity / banking checks, or server-side session binding may sign you out, link accounts, or suspend/ban your account. Use at your own risk.
- **No APK cloning:** TwinSpace does not run two instances of the same app simultaneously.

---

## Building & Signing Yourself

No release signing keys are created or committed in this repository.

### Debug Build & Unit Tests

```bash
./gradlew :app:testDebugUnitTest
./gradlew :app:assembleDebug
```

### Minified Release Build (Self-Signed)

1. Generate your own upload/release keystore locally (keep it **outside** the repository and back it up securely):

```bash
keytool -genkeypair -v \
  -keystore ~/twinspace-release.jks \
  -keyalg RSA -keysize 4096 -validity 10000 \
  -alias upload
```

2. Build the minified, resource-shrunk release APK or AAB by supplying your keystore via environment variables (never commit these values):

```bash
export KEYSTORE_PATH="$HOME/twinspace-release.jks"
export STORE_PASSWORD="<your-keystore-password>"
export KEY_PASSWORD="<your-key-password>"

./gradlew :app:assembleRelease
# or Android App Bundle:
./gradlew :app:bundleRelease
```

3. Verify the APK signature before installing:

```bash
apksigner verify --verbose app/build/outputs/apk/release/app-release.apk
```

---

## Documentation

- [Privacy Statement](PRIVACY.md)
- [Third-Party Notices](THIRD_PARTY_NOTICES.md)
- [Changelog](CHANGELOG.md)
- **License:** Pending project owner selection (no `LICENSE` file has been committed yet).
