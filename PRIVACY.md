# Privacy Statement

TwinSpace (`com.irexanon.twinspace`) is a **strictly local, offline-only** Android utility.

## Data Collection & Network Access

- **No Internet permission:** TwinSpace does not declare `android.permission.INTERNET` and makes zero network requests.
- **No analytics or telemetry:** No usage analytics, crash uploaders, advertising SDKs, or third-party trackers are included.
- **No cloud backup:** Android Auto Backup is disabled (`android:allowBackup="false"`) so app metadata and preferences are never uploaded to cloud backup services.

## Local Data Stored on Device

- **Preferences:** UI preferences, theme settings, and onboarding state are stored locally in AndroidX DataStore.
- **Vault metadata & recovery journal:** Managed app records, account labels, and write-ahead recovery journals are stored locally in root-protected directories on the device.
- **Redacted diagnostic logs:** Local diagnostic logs record operation names, timestamps, and errno codes only. They never record account passwords, backup passphrases, or private app file contents.
- **User-initiated encrypted backups:** When you explicitly export a backup, TwinSpace writes an AES-256-GCM encrypted file to the location you choose via Android's Storage Access Framework (SAF). TwinSpace does not store or transmit your backup password; if lost, the backup cannot be decrypted.

## Permissions Used

- `QUERY_ALL_PACKAGES`: Used locally to display installed apps so you can select which apps to manage and resolve their UIDs and icons.
- `USE_BIOMETRIC`: Used locally when you opt into locking TwinSpace with your device's fingerprint or screen lock.
- **Root access (Magisk / KernelSU / APatch):** Requested via `libsu` solely to inspect compatibility paths, move managed app data directories locally, and apply optional per-app controls (freeze, firewall, app-ops) when you trigger them.
