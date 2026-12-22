package com.example.root

import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.graphics.drawable.Drawable
import android.net.Uri
import android.os.Build
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream

/**
 * TwinSpace OS-Level Multi-Profile & Isolation Engine powered by `su`.
 *
 * Uses verified AOSP primitives (`pm create-user --profileOf 0 --user-type`, `dumpsys user`,
 * launcher-intersection system debloating, Stealth Vault Lock, `cmd appops`, UID `iptables`,
 * and `/data/user/<userId>` snapshots) with original APK signatures preserved.
 */
class RootSpaceEngine(
    private val context: Context,
    val shell: RootShell
) {
    private val pm: PackageManager = context.packageManager

    companion object {
        private val USER_INFO_REGEX =
            Regex("""UserInfo\{(\d+):([^:]*):([0-9a-fA-F]+)\}(?:\s+(running))?""")
        private val PKG_UID_LINE_REGEX =
            Regex("""package:(\S+)\s+uid:(\d+)""")
        private val IPTABLES_UID_REGEX =
            Regex("""--uid-owner\s+(\d+)""")

        private const val FLAG_PRIMARY = 0x00000001
        private const val FLAG_MANAGED_PROFILE = 0x00000020
        private const val FLAG_PROFILE = 0x00001000

        /** Headless / core system services that MUST stay intact so cloned apps & Play Services work. */
        private val CRITICAL_CORE_KEEP = setOf(
            "android",
            "com.android.systemui",
            "com.google.android.gms",
            "com.google.android.gsf",
            "com.google.android.webview",
            "com.android.webview",
            "com.android.permissioncontroller",
            "com.google.android.permissioncontroller",
            "com.android.packageinstaller",
            "com.google.android.packageinstaller",
            "com.android.providers.media",
            "com.google.android.providers.media.module",
            "com.android.providers.downloads",
            "com.android.externalstorage",
            "com.google.android.inputmethod.latin",
            "com.android.inputmethod.latin",
            "com.samsung.android.honeyboard",
            "com.swiftkey.swiftkeyconfigurator",
            "com.touchtype.swiftkey"
        )

        /** Optional launcher-visible utilities kept ONLY when user disables "Hide Play Store & Settings icons". */
        private val OPTIONAL_LAUNCHER_KEEP = setOf(
            "com.android.vending",
            "com.android.settings",
            "com.google.android.documentsui",
            "com.android.documentsui"
        )
    }

    suspend fun readProfileQuotas(isRootGranted: Boolean): ProfileSlotQuota = withContext(Dispatchers.IO) {
        if (!isRootGranted) return@withContext ProfileSlotQuota()
        val dump = shell.exec("dumpsys user", timeoutSeconds = 10L, recordLog = false).stdout
        val moduleInstalled = MagiskModuleBuilder.isInstalled(shell)
        if (dump.isBlank()) return@withContext ProfileSlotQuota(moduleInstalled = moduleInstalled)

        val cloneMax = parseMaxPerParent(dump, SpaceCreationMode.CLONE_SPACE.aospUserType)
        val privateMax = parseMaxPerParent(dump, SpaceCreationMode.PRIVATE_VAULT.aospUserType)
        val managedMax = parseMaxPerParent(dump, SpaceCreationMode.WORK_SANDBOX.aospUserType)

        val cloneUsed = countUsersOfType(dump, SpaceCreationMode.CLONE_SPACE.aospUserType)
        val privateUsed = countUsersOfType(dump, SpaceCreationMode.PRIVATE_VAULT.aospUserType)
        val managedUsed = countUsersOfType(dump, SpaceCreationMode.WORK_SANDBOX.aospUserType)

        ProfileSlotQuota(
            cloneUsed = cloneUsed,
            cloneMax = cloneMax,
            privateUsed = privateUsed,
            privateMax = privateMax,
            managedUsed = managedUsed,
            managedMax = managedMax,
            moduleInstalled = moduleInstalled
        )
    }

    suspend fun listSpaces(
        isRootGranted: Boolean,
        nicknames: Map<Int, String>
    ): List<AndroidSpace> = withContext(Dispatchers.IO) {
        if (!isRootGranted) return@withContext emptyList()

        val result = shell.exec("pm list users", timeoutSeconds = 10L, recordLog = false)
        if (!result.isSuccess) return@withContext emptyList()

        val dump = shell.exec("dumpsys user", timeoutSeconds = 10L, recordLog = false).stdout
        val runningFromDump = parseRunningUserIds(dump)

        val spaces = mutableListOf<AndroidSpace>()
        for (line in result.stdout.lineSequence()) {
            val match = USER_INFO_REGEX.find(line) ?: continue
            val userId = match.groupValues[1].toIntOrNull() ?: continue
            if (userId == 0) continue

            val rawName = match.groupValues[2].trim()
            val flagsHex = match.groupValues[3]
            val flagsInt = flagsHex.toIntOrNull(16) ?: 0
            val running = match.groupValues[4].equals("running", ignoreCase = true) ||
                (runningFromDump != null && userId in runningFromDump)

            val dumpType = parseUserType(dump, userId)
            val type = when {
                dumpType == SpaceCreationMode.CLONE_SPACE.aospUserType -> SpaceType.CLONE_PROFILE
                dumpType == SpaceCreationMode.PRIVATE_VAULT.aospUserType -> SpaceType.PRIVATE_SPACE
                dumpType == SpaceCreationMode.WORK_SANDBOX.aospUserType -> SpaceType.WORK_PROFILE
                (flagsInt and FLAG_PRIMARY) != 0 -> SpaceType.PRIMARY
                (flagsInt and FLAG_MANAGED_PROFILE) != 0 -> SpaceType.WORK_PROFILE
                (flagsInt and FLAG_PROFILE) != 0 -> SpaceType.CLONE_PROFILE
                else -> SpaceType.SECONDARY_USER
            }

            spaces += AndroidSpace(
                userId = userId,
                systemName = rawName.ifBlank { "Space $userId" },
                nickname = nicknames[userId],
                flagsHex = flagsHex,
                type = type,
                isRunning = running
            )
        }

        spaces.sortedBy { it.userId }
    }

    suspend fun createSpace(
        name: String,
        mode: SpaceCreationMode,
        autoTrimBloat: Boolean,
        hideEssentialIcons: Boolean
    ): Result<SpaceCreateResult> = withContext(Dispatchers.IO) {
        if (mode == SpaceCreationMode.PRIVATE_VAULT && Build.VERSION.SDK_INT < 35) {
            return@withContext Result.failure(
                IllegalStateException("Private Vault requires Android 15 (API 35) or newer.")
            )
        }

        val cleanName = name.trim().ifEmpty { "TwinSpace" }
        val quotedName = RootShell.shellQuote(cleanName)

        shell.exec("setprop fw.max_users 32", timeoutSeconds = 5L, recordLog = false)

        val createCmd = "pm create-user --profileOf 0 --user-type ${mode.aospUserType} $quotedName"
        val createResult = shell.exec(createCmd, timeoutSeconds = 25L)

        if (!createResult.isSuccess) {
            val rawErr = createResult.combinedOutput.ifBlank { "pm create-user failed" }
            val friendly = if (rawErr.contains("limit", ignoreCase = true) || rawErr.contains("max", ignoreCase = true)) {
                "Android's ${mode.title} slot limit is reached. Try another profile mode (Private Vault / Work Sandbox) or install the TwinSpace Magisk/KernelSU module in the Root tab."
            } else rawErr
            return@withContext Result.failure(IllegalStateException(friendly))
        }

        val idMatch = Regex("""id\s+(\d+)""").find(createResult.stdout)
        val newUserId = idMatch?.groupValues?.getOrNull(1)?.toIntOrNull()
            ?: return@withContext Result.failure(
                IllegalStateException("Space created but user ID could not be parsed: ${createResult.stdout}")
            )

        shell.exec("am start-user -w $newUserId", timeoutSeconds = 20L)

        val trimResult = if (autoTrimBloat) {
            trimSystemBloat(
                userId = newUserId,
                keepUserPackages = emptySet(),
                hideOptionalLauncherIcons = hideEssentialIcons
            )
        } else {
            TrimResult(0)
        }

        Result.success(SpaceCreateResult(userId = newUserId, trimResult = trimResult))
    }

    /**
     * Strips duplicate launcher-visible system apps from [userId] via `pm uninstall --user <id>`.
     * Background headless services (GMS, WebView, Keyboard, PermissionController) have no launcher
     * icon and are explicitly protected, so cloned apps continue running natively with zero clutter.
     */
    suspend fun trimSystemBloat(
        userId: Int,
        keepUserPackages: Set<String> = emptySet(),
        hideOptionalLauncherIcons: Boolean = true
    ): TrimResult = withContext(Dispatchers.IO) {
        val safeId = RootShell.validateUserId(userId)
        require(safeId != 0) { "Refusing to trim Primary User 0" }

        val intentFlags = "-a android.intent.action.MAIN -c android.intent.category.LAUNCHER"
        var launcherOut = shell.exec(
            "cmd package query-activities --components --query-flags 786432 --user $safeId $intentFlags",
            timeoutSeconds = 12L,
            recordLog = false
        ).stdout
        if (!launcherOut.contains('/')) {
            launcherOut = shell.exec(
                "cmd package query-activities --components --user $safeId $intentFlags",
                timeoutSeconds = 12L,
                recordLog = false
            ).stdout
        }

        val sysOut = shell.exec("pm list packages -s --user $safeId", timeoutSeconds = 10L, recordLog = false).stdout
        val systemPackages = sysOut.lineSequence()
            .map { it.trim().removePrefix("package:") }
            .filter { it.isNotBlank() }
            .toSet()

        if (systemPackages.isEmpty()) return@withContext TrimResult(0)

        val launcherPackages = launcherOut.lineSequence()
            .map { it.trim() }
            .filter { it.contains('/') }
            .map { it.substringBefore('/') }
            .distinct()
            .toList()

        val protected = buildSet {
            addAll(CRITICAL_CORE_KEEP)
            addAll(keepUserPackages)
            add(context.packageName)
            if (!hideOptionalLauncherIcons) addAll(OPTIONAL_LAUNCHER_KEEP)
        }

        val toRemove = launcherPackages.filter { pkg ->
            pkg in systemPackages && pkg !in protected && runCatching {
                RootShell.validatePackageName(pkg)
                true
            }.getOrDefault(false)
        }

        if (toRemove.isEmpty()) return@withContext TrimResult(0)

        // Execute batched uninstall for speed and a single concise audit log entry
        val batchCmd = toRemove.joinToString("; ") { pkg ->
            "pm uninstall --user $safeId $pkg >/dev/null 2>&1 && echo OK:$pkg"
        }
        val res = shell.exec(batchCmd, timeoutSeconds = 45L)
        val removed = res.stdout.lineSequence()
            .filter { it.startsWith("OK:") }
            .map { it.removePrefix("OK:").trim() }
            .toList()

        TrimResult(removedCount = removed.size, removedPackages = removed)
    }

    suspend fun restorePlayStore(userId: Int): CommandResult {
        val safeId = RootShell.validateUserId(userId)
        require(safeId != 0)
        return shell.exec("pm install-existing --user $safeId com.android.vending", timeoutSeconds = 15L)
    }

    /**
     * Stealth Vault Lock: freezes all cloned user apps in [userId] and stops the profile so
     * zero icons appear in the launcher/Work tab and zero background RAM/battery is consumed.
     */
    suspend fun lockVaultSpace(userId: Int, packageNames: List<String>): CommandResult = withContext(Dispatchers.IO) {
        val safeId = RootShell.validateUserId(userId)
        require(safeId != 0)
        val freezeCmds = packageNames.mapNotNull { pkg ->
            runCatching { RootShell.validatePackageName(pkg) }.getOrNull()
        }.joinToString("; ") { "pm disable-user --user $safeId $it >/dev/null 2>&1" }

        val fullCmd = if (freezeCmds.isNotEmpty()) {
            "$freezeCmds; am stop-user -f $safeId"
        } else {
            "am stop-user -f $safeId"
        }
        shell.exec(fullCmd, timeoutSeconds = 25L)
    }

    /** Unlocks a Vault-Locked space: wakes profile and unfreezes cloned apps. */
    suspend fun unlockVaultSpace(userId: Int, packageNames: List<String>): CommandResult = withContext(Dispatchers.IO) {
        val safeId = RootShell.validateUserId(userId)
        require(safeId != 0)
        val enableCmds = packageNames.mapNotNull { pkg ->
            runCatching { RootShell.validatePackageName(pkg) }.getOrNull()
        }.joinToString("; ") { "pm enable --user $safeId $it >/dev/null 2>&1" }

        val fullCmd = if (enableCmds.isNotEmpty()) {
            "am start-user -w $safeId && ($enableCmds; true)"
        } else {
            "am start-user -w $safeId"
        }
        shell.exec(fullCmd, timeoutSeconds = 25L)
    }

    suspend fun startSpace(userId: Int): CommandResult {
        val safeId = RootShell.validateUserId(userId)
        return shell.exec("am start-user -w $safeId", timeoutSeconds = 20L)
    }

    suspend fun stopSpace(userId: Int): CommandResult {
        val safeId = RootShell.validateUserId(userId)
        require(safeId != 0) { "Cannot stop Primary User 0" }
        return shell.exec("am stop-user -f $safeId", timeoutSeconds = 15L)
    }

    suspend fun removeSpace(userId: Int): CommandResult {
        val safeId = RootShell.validateUserId(userId)
        require(safeId != 0) { "Cannot delete Primary User 0" }
        shell.exec("am stop-user -f $safeId", timeoutSeconds = 10L, recordLog = false)
        return shell.exec("pm remove-user $safeId", timeoutSeconds = 20L)
    }

    suspend fun boostMaxUsers(limit: Int = 32): CommandResult {
        val safeLimit = limit.coerceIn(4, 64)
        return shell.exec(
            "setprop fw.max_users $safeLimit && settings put global max_users $safeLimit",
            timeoutSeconds = 8L
        )
    }

    suspend fun installUnlockModule(): CommandResult = MagiskModuleBuilder.install(shell)

    suspend fun removeUnlockModule(): CommandResult = MagiskModuleBuilder.remove(shell)

    suspend fun listHostApps(
        includeSystem: Boolean,
        spacePackages: Map<Int, Set<String>>
    ): List<HostAppInfo> = withContext(Dispatchers.IO) {
        val selfPkg = context.packageName
        val packages = runCatching { pm.getInstalledPackages(0) }.getOrDefault(emptyList())
        packages.mapNotNull { pkgInfo ->
            val appInfo = pkgInfo.applicationInfo ?: return@mapNotNull null
            if (pkgInfo.packageName == selfPkg) return@mapNotNull null
            val isSystem = (appInfo.flags and ApplicationInfo.FLAG_SYSTEM) != 0
            if (!includeSystem && isSystem) return@mapNotNull null

            val label = runCatching { pm.getApplicationLabel(appInfo).toString() }
                .getOrDefault(pkgInfo.packageName)
            val clonedSpaces = spacePackages.entries
                .filter { (uid, pkgs) -> uid != 0 && pkgInfo.packageName in pkgs }
                .map { it.key }
                .toSet()

            HostAppInfo(
                packageName = pkgInfo.packageName,
                label = label,
                versionName = pkgInfo.versionName ?: "",
                sourceDir = appInfo.sourceDir.orEmpty(),
                isSystem = isSystem,
                splitCount = appInfo.splitSourceDirs?.size ?: 0,
                clonedInSpaceIds = clonedSpaces
            )
        }.sortedWith(compareBy<HostAppInfo> { it.isSystem }.thenBy { it.label.lowercase() })
    }

    suspend fun listAppsInSpace(
        userId: Int,
        isRootGranted: Boolean,
        includeSystem: Boolean,
        autoFreezeKeys: Set<String>
    ): List<SpaceApp> = withContext(Dispatchers.IO) {
        val safeId = RootShell.validateUserId(userId)
        if (!isRootGranted || safeId == 0) return@withContext emptyList()

        val flag = if (includeSystem) "" else "-3"
        val pkgResult = shell.exec("pm list packages $flag -U --user $safeId", timeoutSeconds = 12L, recordLog = false)
        if (!pkgResult.isSuccess) return@withContext emptyList()

        val disabledResult = shell.exec(
            "pm list packages -d --user $safeId",
            timeoutSeconds = 8L,
            recordLog = false
        )
        val disabledPkgs = disabledResult.stdout.lineSequence()
            .mapNotNull { it.removePrefix("package:").trim().takeIf(String::isNotEmpty) }
            .toSet()

        val blockedUids = queryBlockedUids()
        val runningPkgs = queryRunningPackagesForUser(safeId)

        val selfPkg = context.packageName
        val apps = mutableListOf<SpaceApp>()

        for (line in pkgResult.stdout.lineSequence()) {
            val match = PKG_UID_LINE_REGEX.find(line)
            val pkgName: String
            val rawUid: Int
            if (match != null) {
                pkgName = match.groupValues[1]
                rawUid = match.groupValues[2].toIntOrNull() ?: -1
            } else if (line.startsWith("package:")) {
                pkgName = line.removePrefix("package:").trim()
                rawUid = -1
            } else {
                continue
            }
            if (pkgName.isBlank() || pkgName == selfPkg) continue

            val pkgInfo = runCatching { pm.getPackageInfo(pkgName, 0) }.getOrNull()
            val appInfo = pkgInfo?.applicationInfo
            val isSystem = appInfo?.let { (it.flags and ApplicationInfo.FLAG_SYSTEM) != 0 } ?: false
            val label = appInfo?.let { runCatching { pm.getApplicationLabel(it).toString() }.getOrNull() }
                ?: pkgName
            val appId = when {
                rawUid >= 0 -> rawUid % 100000
                appInfo != null -> appInfo.uid % 100000
                else -> -1
            }
            val fullUid = if (appId >= 0) safeId * 100000 + appId else -1

            apps += SpaceApp(
                packageName = pkgName,
                label = label,
                versionName = pkgInfo?.versionName ?: "",
                userId = safeId,
                appId = appId,
                isSystem = isSystem,
                isFrozen = pkgName in disabledPkgs,
                isRunning = pkgName in runningPkgs,
                isNetBlocked = fullUid in blockedUids,
                isAutoFreezeMarked = "$safeId:$pkgName" in autoFreezeKeys,
                splitCount = appInfo?.splitSourceDirs?.size ?: 0
            )
        }

        apps.sortedWith(compareBy<SpaceApp> { it.isFrozen }.thenBy { it.label.lowercase() })
    }

    suspend fun cloneAppToSpace(packageName: String, userId: Int): CommandResult {
        val pkg = RootShell.validatePackageName(packageName)
        val safeId = RootShell.validateUserId(userId)
        shell.exec("am start-user -w $safeId", timeoutSeconds = 12L, recordLog = false)
        return shell.exec("pm install-existing --user $safeId $pkg", timeoutSeconds = 20L)
    }

    suspend fun installApkToSpace(apkUri: Uri, userId: Int): CommandResult = withContext(Dispatchers.IO) {
        val safeId = RootShell.validateUserId(userId)
        val stagedFile = File(context.cacheDir, "twinspace_staged_${System.currentTimeMillis()}.apk")
        try {
            context.contentResolver.openInputStream(apkUri)?.use { input ->
                FileOutputStream(stagedFile).use { output -> input.copyTo(output) }
            } ?: return@withContext CommandResult("pm install", -1, "", "Unable to read APK file", 0L)

            val quotedPath = RootShell.shellQuote(stagedFile.absolutePath)
            shell.exec("am start-user -w $safeId", timeoutSeconds = 12L, recordLog = false)
            shell.exec("pm install --user $safeId -r $quotedPath", timeoutSeconds = 60L)
        } finally {
            stagedFile.delete()
        }
    }

    suspend fun uninstallFromSpace(packageName: String, userId: Int): CommandResult {
        val pkg = RootShell.validatePackageName(packageName)
        val safeId = RootShell.validateUserId(userId)
        require(safeId != 0) { "Refusing to uninstall from Primary User 0" }
        return shell.exec("pm uninstall --user $safeId $pkg", timeoutSeconds = 20L)
    }

    suspend fun launchAppInSpace(packageName: String, userId: Int): CommandResult {
        val pkg = RootShell.validatePackageName(packageName)
        val safeId = RootShell.validateUserId(userId)

        if (safeId != 0) {
            shell.exec("am start-user -w $safeId", timeoutSeconds = 12L, recordLog = false)
        }
        // Smart-Wake: auto-unfreeze if vault-locked/frozen
        shell.exec("pm enable --user $safeId $pkg", timeoutSeconds = 6L, recordLog = false)

        val resolve = shell.exec(
            "cmd package resolve-activity --brief --user $safeId $pkg | tail -n 1",
            timeoutSeconds = 8L,
            recordLog = false
        )
        val component = resolve.stdout.trim()
        if (resolve.isSuccess && component.contains("/") && !component.contains("No activity")) {
            val safeComp = RootShell.validateComponentName(component)
            val res = shell.exec("am start --user $safeId -n $safeComp", timeoutSeconds = 10L)
            if (res.isSuccess) return res
            return shell.exec("cmd activity start-activity --user $safeId -n $safeComp", timeoutSeconds = 10L)
        }
        return shell.exec(
            "am start --user $safeId -a android.intent.action.MAIN -c android.intent.category.LAUNCHER $pkg",
            timeoutSeconds = 10L
        )
    }

    suspend fun setAppFrozen(packageName: String, userId: Int, freeze: Boolean): CommandResult {
        val pkg = RootShell.validatePackageName(packageName)
        val safeId = RootShell.validateUserId(userId)
        return if (freeze) {
            shell.exec("pm disable-user --user $safeId $pkg && am force-stop --user $safeId $pkg", timeoutSeconds = 10L)
        } else {
            shell.exec("pm enable --user $safeId $pkg", timeoutSeconds = 10L)
        }
    }

    suspend fun forceStopApp(packageName: String, userId: Int): CommandResult {
        val pkg = RootShell.validatePackageName(packageName)
        val safeId = RootShell.validateUserId(userId)
        return shell.exec("am force-stop --user $safeId $pkg", timeoutSeconds = 8L)
    }

    suspend fun killAllSpaceProcesses(userId: Int, packageNames: List<String>): Int {
        val safeId = RootShell.validateUserId(userId)
        if (packageNames.isEmpty()) return 0
        val commands = packageNames.mapNotNull { pkg ->
            runCatching { RootShell.validatePackageName(pkg) }.getOrNull()
        }.joinToString("; ") { "am force-stop --user $safeId $it" }
        if (commands.isEmpty()) return 0
        val res = shell.exec(commands, timeoutSeconds = 20L)
        return if (res.isSuccess) packageNames.size else 0
    }

    suspend fun clearCache(packageName: String, userId: Int): CommandResult {
        val pkg = RootShell.validatePackageName(packageName)
        val safeId = RootShell.validateUserId(userId)
        return shell.exec(
            "rm -rf /data/user/$safeId/$pkg/cache/* /data/user/$safeId/$pkg/code_cache/*",
            timeoutSeconds = 12L
        )
    }

    suspend fun clearData(packageName: String, userId: Int): CommandResult {
        val pkg = RootShell.validatePackageName(packageName)
        val safeId = RootShell.validateUserId(userId)
        return shell.exec("pm clear --user $safeId $pkg", timeoutSeconds = 15L)
    }

    suspend fun readAppIsolationState(
        packageName: String,
        userId: Int,
        uid: Int
    ): AppIsolationState = withContext(Dispatchers.IO) {
        val pkg = RootShell.validatePackageName(packageName)
        val safeId = RootShell.validateUserId(userId)

        val opsResult = shell.exec(
            "cmd appops get --user $safeId $pkg",
            timeoutSeconds = 8L,
            recordLog = false
        )
        val out = opsResult.stdout
        val notifMuted = out.contains("POST_NOTIFICATION: ignore") || out.contains("POST_NOTIFICATION: deny")
        val bgRestricted = out.contains("RUN_ANY_IN_BACKGROUND: ignore") || out.contains("RUN_IN_BACKGROUND: ignore")
        val clipBlocked = out.contains("READ_CLIPBOARD: ignore") || out.contains("READ_CLIPBOARD: deny")
        val netBlocked = uid > 0 && uid in queryBlockedUids()

        AppIsolationState(
            isNetBlocked = netBlocked,
            isNotifMuted = notifMuted,
            isBgRestricted = bgRestricted,
            isClipboardBlocked = clipBlocked
        )
    }

    suspend fun setNotificationMuted(packageName: String, userId: Int, muted: Boolean): CommandResult {
        val pkg = RootShell.validatePackageName(packageName)
        val safeId = RootShell.validateUserId(userId)
        val mode = if (muted) "ignore" else "allow"
        return shell.exec("cmd appops set --user $safeId $pkg POST_NOTIFICATION $mode", timeoutSeconds = 8L)
    }

    suspend fun setBackgroundRestricted(packageName: String, userId: Int, restricted: Boolean): CommandResult {
        val pkg = RootShell.validatePackageName(packageName)
        val safeId = RootShell.validateUserId(userId)
        val mode = if (restricted) "ignore" else "allow"
        return shell.exec(
            "cmd appops set --user $safeId $pkg RUN_IN_BACKGROUND $mode && " +
                "cmd appops set --user $safeId $pkg RUN_ANY_IN_BACKGROUND $mode",
            timeoutSeconds = 8L
        )
    }

    suspend fun setClipboardBlocked(packageName: String, userId: Int, blocked: Boolean): CommandResult {
        val pkg = RootShell.validatePackageName(packageName)
        val safeId = RootShell.validateUserId(userId)
        val mode = if (blocked) "ignore" else "allow"
        return shell.exec("cmd appops set --user $safeId $pkg READ_CLIPBOARD $mode", timeoutSeconds = 8L)
    }

    suspend fun setNetworkBlocked(uid: Int, blocked: Boolean): CommandResult {
        require(uid > 10000) { "Refusing to modify network policy for system UID $uid" }
        val cmd = if (blocked) {
            "(iptables -C OUTPUT -m owner --uid-owner $uid -j REJECT 2>/dev/null || " +
                "iptables -I OUTPUT -m owner --uid-owner $uid -j REJECT) && " +
                "(ip6tables -C OUTPUT -m owner --uid-owner $uid -j REJECT 2>/dev/null || " +
                "ip6tables -I OUTPUT -m owner --uid-owner $uid -j REJECT || true)"
        } else {
            "(iptables -D OUTPUT -m owner --uid-owner $uid -j REJECT 2>/dev/null || true) && " +
                "(ip6tables -D OUTPUT -m owner --uid-owner $uid -j REJECT 2>/dev/null || true)"
        }
        return shell.exec(cmd, timeoutSeconds = 10L)
    }

    private fun snapshotsDir(): File =
        File(context.filesDir, "snapshots").apply { if (!exists()) mkdirs() }

    suspend fun createDataSnapshot(packageName: String, userId: Int): Result<DataSnapshot> =
        withContext(Dispatchers.IO) {
            val pkg = RootShell.validatePackageName(packageName)
            val safeId = RootShell.validateUserId(userId)
            val ts = System.currentTimeMillis()
            val fileName = "${pkg}__u${safeId}__${ts}.tar.gz"
            val outFile = File(snapshotsDir(), fileName)
            val quotedOut = RootShell.shellQuote(outFile.absolutePath)

            shell.exec("am force-stop --user $safeId $pkg", timeoutSeconds = 8L, recordLog = false)
            val cmd = "tar --exclude=cache --exclude=code_cache -czf $quotedOut -C /data/user/$safeId $pkg && chmod 644 $quotedOut"
            val res = shell.exec(cmd, timeoutSeconds = 60L)
            if (!res.isSuccess || !outFile.exists()) {
                outFile.delete()
                return@withContext Result.failure(
                    IllegalStateException(res.combinedOutput.ifBlank { "Backup failed" })
                )
            }
            Result.success(
                DataSnapshot(
                    fileName = fileName,
                    packageName = pkg,
                    sourceUserId = safeId,
                    sizeBytes = outFile.length(),
                    timestampMs = ts,
                    absolutePath = outFile.absolutePath
                )
            )
        }

    suspend fun restoreDataSnapshot(snapshot: DataSnapshot, targetUserId: Int): CommandResult =
        withContext(Dispatchers.IO) {
            val pkg = RootShell.validatePackageName(snapshot.packageName)
            val safeId = RootShell.validateUserId(targetUserId)
            val quotedSrc = RootShell.shellQuote(snapshot.absolutePath)

            val cmd = """
                am force-stop --user $safeId $pkg
                OWNER=${'$'}(stat -c '%u:%g' /data/user/$safeId/$pkg 2>/dev/null)
                if [ -z "${'$'}OWNER" ]; then echo "Target app not installed in user $safeId"; exit 1; fi
                tar -xzf $quotedSrc -C /data/user/$safeId
                chown -R "${'$'}OWNER" /data/user/$safeId/$pkg
                restorecon -RF /data/user/$safeId/$pkg 2>/dev/null || true
            """.trimIndent()
            shell.exec(cmd, timeoutSeconds = 60L)
        }

    fun listSnapshots(): List<DataSnapshot> {
        val dir = snapshotsDir()
        val files = dir.listFiles() ?: return emptyList()
        val pattern = Regex("""^(.+)__u(\d+)__(\d+)\.tar\.gz$""")
        return files.mapNotNull { file ->
            val match = pattern.matchEntire(file.name) ?: return@mapNotNull null
            DataSnapshot(
                fileName = file.name,
                packageName = match.groupValues[1],
                sourceUserId = match.groupValues[2].toIntOrNull() ?: 0,
                sizeBytes = file.length(),
                timestampMs = match.groupValues[3].toLongOrNull() ?: file.lastModified(),
                absolutePath = file.absolutePath
            )
        }.sortedByDescending { it.timestampMs }
    }

    fun deleteSnapshot(snapshot: DataSnapshot): Boolean =
        runCatching { File(snapshot.absolutePath).delete() }.getOrDefault(false)

    fun loadAppIcon(packageName: String): Drawable? =
        runCatching { pm.getApplicationIcon(packageName) }.getOrNull()

    private fun parseMaxPerParent(dump: String, userType: String): Int {
        val start = dump.indexOf("mName: $userType")
        if (start < 0) return 0
        val end = dump.indexOf("mName: ", start + 1).let { if (it < 0) dump.length else it }
        val section = dump.substring(start, end)
        if (section.contains("mEnabled: false")) return 0
        return Regex("""mMaxAllowedPerParent:\s*(-?\d+)""").find(section)?.groupValues?.get(1)?.toIntOrNull() ?: 0
    }

    private fun countUsersOfType(dump: String, userType: String): Int =
        Regex("""Type:\s*${Regex.escape(userType)}""").findAll(dump).count()

    private fun parseUserType(dump: String, userId: Int): String? {
        val start = dump.indexOf("UserInfo{$userId:")
        if (start < 0) return null
        val end = dump.indexOf("UserInfo{", start + 1).let { if (it < 0) dump.length else it }
        val section = dump.substring(start, end)
        return Regex("""Type:\s*(\S+)""").find(section)?.groupValues?.get(1)
    }

    private fun parseRunningUserIds(dump: String): Set<Int>? {
        val inner = Regex("""Started users state:\s*[\[{]([^\]}]*)[\]}]""").find(dump)?.groupValues?.get(1)
            ?: return null
        return Regex("""(\d+)=([A-Z_]+)""").findAll(inner)
            .filter { it.groupValues[2] == "BOOTING" || it.groupValues[2].startsWith("RUNNING_") }
            .map { it.groupValues[1].toInt() }
            .toSet()
    }

    private suspend fun queryBlockedUids(): Set<Int> {
        val res = shell.exec("iptables -S OUTPUT 2>/dev/null | grep REJECT", timeoutSeconds = 5L, recordLog = false)
        if (!res.isSuccess) return emptySet()
        return IPTABLES_UID_REGEX.findAll(res.stdout)
            .mapNotNull { it.groupValues[1].toIntOrNull() }
            .toSet()
    }

    private suspend fun queryRunningPackagesForUser(userId: Int): Set<String> {
        val prefix = "u${userId}_a"
        val res = shell.exec("ps -A -o USER,NAME 2>/dev/null | grep '^$prefix'", timeoutSeconds = 5L, recordLog = false)
        if (!res.isSuccess) return emptySet()
        return res.stdout.lineSequence()
            .mapNotNull { line ->
                val parts = line.trim().split(Regex("\\s+"))
                parts.getOrNull(1)?.substringBefore(':')
            }
            .toSet()
    }
}
