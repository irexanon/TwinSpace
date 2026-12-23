# Changelog

## 1.0.0-beta1

### Data Safety & Recovery
- Added a central post-recovery journal guard across every vault entry point: if a journal file still exists after `recoverIfNeeded()` (including unreadable, symlink, or corrupt journals), all operations abort without mutation and surface a `"Recovery needed"` state with a copyable diagnostic report.
- Hardened `JournalStore.write` so it refuses to overwrite an unreadable/corrupt journal or a different unfinished operation.
- Rewrote crash recovery for `SWITCH`, `RESET`, `DELETE_SLOT`, `REMOVE_APP`, `DUPLICATE`, `RESTORE`, and `MIGRATE` to verify actual filesystem layout (device/inode identity, symlink checks, `.part` absence, and Trash manifests) before modifying metadata or clearing journals.
- Fixed `REMOVE_APP` recovery so it never blindly clears its journal without verifying that the kept slot is live and all other slots were parked/trashed safely.
- Audited and enforced the global operation lock, compatibility probe gate, and recovery guard across all mutating entry points, including `updateAccountAppearance`, `removeAppKeepAccount` Step 2, Trash operations, and `AdvancedAppTools` mutations.
- Added exhaustive per-mutation crash-injection tests (including crashes during recovery itself) and paused/corrupt journal guard tests across all vault operations (53/53 JVM unit tests passing).

### UI & Accessibility Polish
- Switched default appearance to a clean single-accent theme with animated backdrop **off** by default and solid cards.
- Removed dead preview buttons in Appearance and unused navigation components.
- Improved light/dark contrast (including dark-mode FAB foreground and destructive buttons), 200% font scaling, TalkBack semantics (`ToggleRow`, color swatch descriptions, selection states, 48dp minimum touch targets), reduced motion compliance, and scrollable sheets/dialogs on small phones and tablets.
- Added loading states for installed apps and initial preferences, empty states in Advanced controls, and explicit lock banners in App Detail and Trash when the compatibility check has not passed.
- Restricted motion and haptics to reflect real engine stages and verified completion/failure only.
- Updated Onboarding and About & Limits to state honest limitations plainly: one account at a time, shared device identity, and ban/logout risk.

### Release Engineering
- Set application version to `1.0.0-beta1` (`versionCode = 1`).
- Enabled and verified R8 minification + resource shrinking with explicit keep rules verified in `seeds.txt` for `NativeFs` (JNI), `ITwinSpaceRoot` (AIDL), `TwinSpaceRootService` / `libsu` (`RootServerMain`, `RootService`), `RecoveryBootReceiver`, and `TwinSpaceQsTileService`.
- Removed unused `libsu-nio` dependency.
- Added `README.md`, `PRIVACY.md`, `THIRD_PARTY_NOTICES.md`, and `CHANGELOG.md`.
