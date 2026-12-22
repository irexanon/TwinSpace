package com.example.root

import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.graphics.drawable.Drawable
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID

/**
 * TwinSpace Zero-Profile Unlimited Container Engine (`su`).
 *
 * ZERO Work Profiles. ZERO Clone Profiles. ZERO Android OS user limits. ZERO system bloat.
 *
 * Every app stays installed ONCE on User 0 with its original APK signature & Play Integrity intact.
 * Unlimited independent account containers live under `/data/adb/twinspace/containers/<pkg>/slots/<slotId>/`
 * (same `/data` filesystem) so switching containers is an atomic ~150ms `mv` rename of:
 *   - `/data/user/0/<pkg>` (Credential-Encrypted data)
 *   - `/data/user_de/0/<pkg>` (Device-Encrypted data)
 *   - `/data/media/0/Android/data/<pkg>` (optional external media/game data)
 * followed by exact `chown` + `restorecon` and instant launch.
 */
class ContainerEngine(
    private val context: Context,
    val shell: RootShell
) {
    private val pm: PackageManager = context.packageManager

    companion object {
        private val SLOT_ID_REGEX = Regex("^[a-zA-Z0-9_-]{1,40}$")
        private val IPTABLES_UID_REGEX = Regex("""--uid-owner\s+(\d+)""")

        private const val PRIMARY_VAULT = "/data/adb/twinspace/containers"
        private const val FALLBACK_VAULT = "/data/twinspace/containers"

        fun validateSlotId(slotId: String): String {
            require(SLOT_ID_REGEX.matches(slotId)) { "Invalid slot id: $slotId" }
            return slotId
        }
    }

    @Volatile
    private var resolvedVaultRoot: String? = null

    private suspend fun vaultRoot(): String {
        resolvedVaultRoot?.let { return it }
        val check = shell.exec(
            "if [ -d /data/adb ]; then mkdir -p $PRIMARY_VAULT && echo $PRIMARY_VAULT; else mkdir -p $FALLBACK_VAULT && echo $FALLBACK_VAULT; fi",
            timeoutSeconds = 6L,
            recordLog = false
        )
        val path = check.stdout.trim().takeIf { it.startsWith("/data/") } ?: PRIMARY_VAULT
        resolvedVaultRoot = path
        return path
    }

    suspend fun verifyVault(): CommandResult = withContext(Dispatchers.IO) {
        val root = vaultRoot()
        shell.exec(
            "mkdir -p $root && chmod 700 $root && echo 'Vault ready at $root'",
            timeoutSeconds = 8L
        )
    }

    suspend fun readVaultTotalSize(isRootGranted: Boolean): String = withContext(Dispatchers.IO) {
        if (!isRootGranted) return@withContext "—"
        val root = vaultRoot()
        val res = shell.exec("du -sh $root 2>/dev/null | cut -f1", timeoutSeconds = 8L, recordLog = false)
        res.stdout.trim().ifBlank { "0 B" }
    }

    suspend fun loadManagedApps(isRootGranted: Boolean): List<ManagedApp> = withContext(Dispatchers.IO) {
        if (!isRootGranted) return@withContext emptyList()
        val root = vaultRoot()
        val listRes = shell.exec("ls -1 $root 2>/dev/null", timeoutSeconds = 8L, recordLog = false)
        if (!listRes.isSuccess) return@withContext emptyList()

        val blockedUids = queryBlockedUids()
        val runningPkgs = queryRunningUser0Packages()
        val disabledPkgs = queryDisabledUser0Packages()

        val pkgs = listRes.stdout.lineSequence()
            .map { it.trim() }
            .filter { it.isNotBlank() && runCatching { RootShell.validatePackageName(it); true }.getOrDefault(false) }
            .toList()

        val apps = mutableListOf<ManagedApp>()
        for (pkg in pkgs) {
            val metaRaw = shell.exec("cat $root/$pkg/meta.json 2>/dev/null", timeoutSeconds = 6L, recordLog = false).stdout.trim()
            if (metaRaw.isBlank()) continue
            val meta = parseMeta(metaRaw) ?: continue

            val pkgInfo = runCatching { pm.getPackageInfo(pkg, 0) }.getOrNull()
            val appInfo = pkgInfo?.applicationInfo
            val label = appInfo?.let { runCatching { pm.getApplicationLabel(it).toString() }.getOrNull() } ?: pkg
            val uid = appInfo?.uid ?: -1

            // Read real disk size for each slot in one batched su call
            val sizeCmd = buildString {
                for (slot in meta.slots) {
                    val isActive = slot.id == meta.activeSlotId
                    val sizePath = if (isActive) "/data/user/0/$pkg" else "$root/$pkg/slots/${slot.id}/ce"
                    append("if [ -d '$sizePath' ]; then s=\$(du -sh '$sizePath' 2>/dev/null | cut -f1); else s=''; fi; echo '${slot.id}|'\"\$s\"; ")
                }
            }
            val sizeMap = if (sizeCmd.isNotBlank()) {
                shell.exec(sizeCmd, timeoutSeconds = 8L, recordLog = false).stdout
                    .lineSequence()
                    .mapNotNull { line ->
                        val sep = line.indexOf('|')
                        if (sep > 0) line.substring(0, sep) to line.substring(sep + 1).trim() else null
                    }
                    .toMap()
            } else emptyMap()

            val slotsWithSize = meta.slots.map { slot ->
                val isActive = slot.id == meta.activeSlotId
                slot.copy(isActive = isActive, sizeDisplay = sizeMap[slot.id].orEmpty())
            }

            apps += ManagedApp(
                packageName = pkg,
                label = label,
                versionName = pkgInfo?.versionName ?: "",
                uid = uid,
                activeSlotId = meta.activeSlotId,
                slots = slotsWithSize,
                includeExternalByDefault = meta.includeExternalByDefault,
                isFrozen = pkg in disabledPkgs,
                isRunning = pkg in runningPkgs,
                isNetBlocked = uid > 10000 && uid in blockedUids
            )
        }

        apps.sortedBy { it.label.lowercase() }
    }

    /**
     * Registers an installed app with TwinSpace.
     * Preserves the user's existing live account untouched as Slot 1 ("Main").
     */
    suspend fun enrollApp(
        packageName: String,
        includeExternalDefault: Boolean
    ): Result<ManagedApp> = withContext(Dispatchers.IO) {
        val pkg = RootShell.validatePackageName(packageName)
        val root = vaultRoot()
        val existingMeta = shell.exec("cat $root/$pkg/meta.json 2>/dev/null", timeoutSeconds = 5L, recordLog = false).stdout.trim()
        if (existingMeta.isNotBlank() && parseMeta(existingMeta) != null) {
            val loaded = loadManagedApps(true).firstOrNull { it.packageName == pkg }
            if (loaded != null) return@withContext Result.success(loaded)
        }

        val now = System.currentTimeMillis()
        val mainSlot = ContainerSlot(
            id = "main",
            name = "Main",
            isActive = true,
            includeExternal = includeExternalDefault,
            createdAtMs = now,
            lastUsedAtMs = now
        )
        val meta = AppVaultMeta(
            activeSlotId = mainSlot.id,
            includeExternalByDefault = includeExternalDefault,
            slots = listOf(mainSlot)
        )
        val writeRes = writeMeta(root, pkg, meta)
        if (!writeRes.isSuccess) {
            return@withContext Result.failure(IllegalStateException(writeRes.combinedOutput.ifBlank { "Failed to initialize container vault" }))
        }
        val managed = loadManagedApps(true).firstOrNull { it.packageName == pkg }
            ?: ManagedApp(
                packageName = pkg,
                label = pkg,
                versionName = "",
                uid = -1,
                activeSlotId = mainSlot.id,
                slots = listOf(mainSlot),
                includeExternalByDefault = includeExternalDefault
            )
        Result.success(managed)
    }

    /**
     * Adds a brand-new container slot to [packageName].
     * - [cloneActiveData] = false -> Fresh clean account slot (zero data until switched to).
     * - [cloneActiveData] = true  -> Duplicates current live `/data/user/0/<pkg>` via `cp -a`.
     */
    suspend fun createContainerSlot(
        packageName: String,
        slotName: String,
        cloneActiveData: Boolean,
        includeExternal: Boolean
    ): Result<ContainerSlot> = withContext(Dispatchers.IO) {
        val pkg = RootShell.validatePackageName(packageName)
        val root = vaultRoot()

        // Ensure enrolled first
        val enrolled = enrollApp(pkg, includeExternal)
        if (enrolled.isFailure) return@withContext Result.failure(enrolled.exceptionOrNull()!!)

        val currentMetaRaw = shell.exec("cat $root/$pkg/meta.json 2>/dev/null", timeoutSeconds = 5L, recordLog = false).stdout.trim()
        val meta = parseMeta(currentMetaRaw)
            ?: return@withContext Result.failure(IllegalStateException("Vault metadata missing for $pkg"))

        val slotId = "slot_" + UUID.randomUUID().toString().replace("-", "").take(10)
        val cleanName = slotName.trim().ifEmpty { "Container ${meta.slots.size + 1}" }.take(28)
        val now = System.currentTimeMillis()
        val newSlot = ContainerSlot(
            id = slotId,
            name = cleanName,
            isActive = false,
            includeExternal = includeExternal,
            sizeDisplay = if (cloneActiveData) "Cloned" else "Fresh",
            createdAtMs = now,
            lastUsedAtMs = now
        )

        if (cloneActiveData) {
            val copyScript = buildString {
                appendLine("set -e")
                appendLine("am force-stop $pkg")
                appendLine("mkdir -p '$root/$pkg/slots/$slotId'")
                appendLine("if [ -d '/data/user/0/$pkg' ]; then cp -a '/data/user/0/$pkg' '$root/$pkg/slots/$slotId/ce'; fi")
                appendLine("if [ -d '/data/user_de/0/$pkg' ]; then cp -a '/data/user_de/0/$pkg' '$root/$pkg/slots/$slotId/de'; fi")
                if (includeExternal) {
                    appendLine("if [ -d '/data/media/0/Android/data/$pkg' ]; then cp -a '/data/media/0/Android/data/$pkg' '$root/$pkg/slots/$slotId/ext'; fi")
                }
            }
            val copyRes = shell.exec(copyScript, timeoutSeconds = 60L)
            if (!copyRes.isSuccess) {
                shell.exec("rm -rf '$root/$pkg/slots/$slotId'", timeoutSeconds = 10L, recordLog = false)
                return@withContext Result.failure(IllegalStateException(copyRes.combinedOutput.ifBlank { "Clone failed" }))
            }
        } else {
            shell.exec("mkdir -p '$root/$pkg/slots/$slotId'", timeoutSeconds = 6L, recordLog = false)
        }

        val updatedMeta = meta.copy(slots = meta.slots + newSlot)
        val saveRes = writeMeta(root, pkg, updatedMeta)
        if (!saveRes.isSuccess) {
            return@withContext Result.failure(IllegalStateException(saveRes.combinedOutput.ifBlank { "Failed to save slot metadata" }))
        }
        Result.success(newSlot)
    }

    /**
     * Atomic zero-profile container switch (<200ms on same `/data` filesystem via `mv`).
     * Parks current live data into `slots/<activeSlotId>/` and activates `slots/<targetSlotId>/`,
     * restoring exact Linux UID:GID ownership & SELinux contexts.
     */
    suspend fun switchContainer(
        packageName: String,
        targetSlotId: String,
        autoLaunch: Boolean
    ): CommandResult = withContext(Dispatchers.IO) {
        val pkg = RootShell.validatePackageName(packageName)
        val tgtId = validateSlotId(targetSlotId)
        val root = vaultRoot()

        val metaRaw = shell.exec("cat $root/$pkg/meta.json 2>/dev/null", timeoutSeconds = 5L, recordLog = false).stdout.trim()
        val meta = parseMeta(metaRaw)
            ?: return@withContext CommandResult("switchContainer", 1, "", "Container metadata not found for $pkg", 0L)

        val targetSlot = meta.slots.firstOrNull { it.id == tgtId }
            ?: return@withContext CommandResult("switchContainer", 1, "", "Target container $tgtId not found", 0L)

        val curId = validateSlotId(meta.activeSlotId)
        if (curId == tgtId) {
            return@withContext if (autoLaunch) launchApp(pkg)
            else CommandResult("switchContainer", 0, "Already active", "", 0L)
        }

        val curSlot = meta.slots.firstOrNull { it.id == curId }
        val swapExt = (curSlot?.includeExternal == true) || targetSlot.includeExternal
        val knownUid = runCatching { pm.getApplicationInfo(pkg, 0).uid }.getOrDefault(-1)

        val swapScript = buildString {
            appendLine("set -e")
            appendLine("am force-stop $pkg")
            if (knownUid > 10000) {
                appendLine("OWNER='${knownUid}:${knownUid}'")
            } else {
                appendLine("OWNER=''")
            }
            appendLine("if [ -z \"\$OWNER\" ] && [ -d '/data/user/0/$pkg' ]; then")
            appendLine("  OWNER=\$(ls -nd '/data/user/0/$pkg' 2>/dev/null | awk '{print \$3\":\"\$4}')")
            appendLine("fi")
            appendLine("if [ -z \"\$OWNER\" ] && [ -d '/data/data/$pkg' ]; then")
            appendLine("  OWNER=\$(ls -nd '/data/data/$pkg' 2>/dev/null | awk '{print \$3\":\"\$4}')")
            appendLine("fi")
            appendLine("if [ -z \"\$OWNER\" ]; then")
            appendLine("  UID_NUM=\$(pm list packages -U $pkg 2>/dev/null | sed -n 's/.*uid:\\([0-9]*\\).*/\\1/p' | head -n1)")
            appendLine("  if [ -z \"\$UID_NUM\" ]; then")
            appendLine("    UID_NUM=\$(dumpsys package $pkg 2>/dev/null | grep -m1 -E 'appId=|userId=' | sed -E 's/.*(appId|userId)=([0-9]+).*/\\2/')")
            appendLine("  fi")
            appendLine("  if [ -n \"\$UID_NUM\" ]; then OWNER=\"\${UID_NUM}:\${UID_NUM}\"; fi")
            appendLine("fi")
            appendLine("if [ -z \"\$OWNER\" ]; then echo 'Unable to determine UID owner for $pkg'; exit 1; fi")

            // Capture original SELinux context (preserving MCS category :cX,cY) before moving
            appendLine("ORIG_CE_CTX=\$(ls -Zd '/data/user/0/$pkg' 2>/dev/null | awk '{print \$1}' | grep '^u:' || true)")
            appendLine("ORIG_DE_CTX=\$(ls -Zd '/data/user_de/0/$pkg' 2>/dev/null | awk '{print \$1}' | grep '^u:' || true)")

            // 1. Park currently live CE & DE directories atomically
            appendLine("mkdir -p '$root/$pkg/slots/$curId' '$root/$pkg/slots/$tgtId'")
            appendLine("if [ -d '/data/user/0/$pkg' ]; then")
            appendLine("  rm -rf '$root/$pkg/slots/$curId/ce'")
            appendLine("  mv '/data/user/0/$pkg' '$root/$pkg/slots/$curId/ce'")
            appendLine("fi")
            appendLine("if [ -d '/data/user_de/0/$pkg' ]; then")
            appendLine("  rm -rf '$root/$pkg/slots/$curId/de'")
            appendLine("  mv '/data/user_de/0/$pkg' '$root/$pkg/slots/$curId/de'")
            appendLine("fi")

            // Optional atomic park of /data/media/0/Android/data/<pkg> (same /data mount!)
            if (swapExt) {
                appendLine("if [ -d '/data/media/0/Android/data/$pkg' ]; then")
                appendLine("  rm -rf '$root/$pkg/slots/$curId/ext'")
                appendLine("  mv '/data/media/0/Android/data/$pkg' '$root/$pkg/slots/$curId/ext'")
                appendLine("fi")
            }

            // 2. Activate target slot CE & DE directories atomically (or initialize fresh)
            appendLine("if [ -d '$root/$pkg/slots/$tgtId/ce' ]; then")
            appendLine("  mv '$root/$pkg/slots/$tgtId/ce' '/data/user/0/$pkg'")
            appendLine("  chown -R \"\$OWNER\" '/data/user/0/$pkg'")
            appendLine("else")
            appendLine("  mkdir -p '/data/user/0/$pkg'")
            appendLine("  chmod 700 '/data/user/0/$pkg'")
            appendLine("  chown -R \"\$OWNER\" '/data/user/0/$pkg'")
            appendLine("  if [ -n \"\$ORIG_CE_CTX\" ]; then chcon -R \"\$ORIG_CE_CTX\" '/data/user/0/$pkg' 2>/dev/null || restorecon -RF '/data/user/0/$pkg' 2>/dev/null || true; else restorecon -RF '/data/user/0/$pkg' 2>/dev/null || true; fi")
            appendLine("fi")

            appendLine("if [ -d '$root/$pkg/slots/$tgtId/de' ]; then")
            appendLine("  mv '$root/$pkg/slots/$tgtId/de' '/data/user_de/0/$pkg'")
            appendLine("  chown -R \"\$OWNER\" '/data/user_de/0/$pkg'")
            appendLine("else")
            appendLine("  mkdir -p '/data/user_de/0/$pkg'")
            appendLine("  chmod 700 '/data/user_de/0/$pkg'")
            appendLine("  chown -R \"\$OWNER\" '/data/user_de/0/$pkg'")
            appendLine("  if [ -n \"\$ORIG_DE_CTX\" ]; then chcon -R \"\$ORIG_DE_CTX\" '/data/user_de/0/$pkg' 2>/dev/null || restorecon -RF '/data/user_de/0/$pkg' 2>/dev/null || true; else restorecon -RF '/data/user_de/0/$pkg' 2>/dev/null || true; fi")
            appendLine("fi")

            if (swapExt) {
                appendLine("if [ -d '$root/$pkg/slots/$tgtId/ext' ]; then")
                appendLine("  mkdir -p '/data/media/0/Android/data'")
                appendLine("  mv '$root/$pkg/slots/$tgtId/ext' '/data/media/0/Android/data/$pkg'")
                appendLine("  restorecon -RF '/data/media/0/Android/data/$pkg' 2>/dev/null || true")
                appendLine("fi")
            }
            appendLine("echo 'Swapped $pkg: $curId -> $tgtId (owner '\$OWNER')'")
        }

        val swapRes = shell.exec(swapScript, timeoutSeconds = 25L)
        if (!swapRes.isSuccess) return@withContext swapRes

        val now = System.currentTimeMillis()
        val updatedMeta = meta.copy(
            activeSlotId = tgtId,
            slots = meta.slots.map { s ->
                if (s.id == tgtId) s.copy(lastUsedAtMs = now) else s
            }
        )
        writeMeta(root, pkg, updatedMeta)

        if (autoLaunch) {
            launchApp(pkg)
        }
        swapRes
    }

    suspend fun renameSlot(packageName: String, slotId: String, newName: String): CommandResult = withContext(Dispatchers.IO) {
        val pkg = RootShell.validatePackageName(packageName)
        val safeSlotId = validateSlotId(slotId)
        val root = vaultRoot()
        val metaRaw = shell.exec("cat $root/$pkg/meta.json 2>/dev/null", timeoutSeconds = 5L, recordLog = false).stdout.trim()
        val meta = parseMeta(metaRaw)
            ?: return@withContext CommandResult("renameSlot", 1, "", "Metadata missing", 0L)
        val cleaned = newName.trim().take(28)
        if (cleaned.isEmpty()) return@withContext CommandResult("renameSlot", 1, "", "Name cannot be empty", 0L)
        val updated = meta.copy(
            slots = meta.slots.map { if (it.id == safeSlotId) it.copy(name = cleaned) else it }
        )
        writeMeta(root, pkg, updated)
    }

    suspend fun resetSlot(packageName: String, slotId: String): CommandResult = withContext(Dispatchers.IO) {
        val pkg = RootShell.validatePackageName(packageName)
        val safeSlotId = validateSlotId(slotId)
        val root = vaultRoot()
        val metaRaw = shell.exec("cat $root/$pkg/meta.json 2>/dev/null", timeoutSeconds = 5L, recordLog = false).stdout.trim()
        val meta = parseMeta(metaRaw)
            ?: return@withContext CommandResult("resetSlot", 1, "", "Metadata missing", 0L)

        if (meta.activeSlotId == safeSlotId) {
            shell.exec("pm clear $pkg", timeoutSeconds = 15L)
        } else {
            shell.exec("rm -rf '$root/$pkg/slots/$safeSlotId/ce' '$root/$pkg/slots/$safeSlotId/de' '$root/$pkg/slots/$safeSlotId/ext'", timeoutSeconds = 15L)
        }
    }

    suspend fun deleteParkedSlot(packageName: String, slotId: String): CommandResult = withContext(Dispatchers.IO) {
        val pkg = RootShell.validatePackageName(packageName)
        val safeSlotId = validateSlotId(slotId)
        val root = vaultRoot()
        val metaRaw = shell.exec("cat $root/$pkg/meta.json 2>/dev/null", timeoutSeconds = 5L, recordLog = false).stdout.trim()
        val meta = parseMeta(metaRaw)
            ?: return@withContext CommandResult("deleteSlot", 1, "", "Metadata missing", 0L)
        if (meta.activeSlotId == safeSlotId) {
            return@withContext CommandResult("deleteSlot", 1, "", "Switch to another container before deleting the active one", 0L)
        }
        shell.exec("rm -rf '$root/$pkg/slots/$safeSlotId'", timeoutSeconds = 15L)
        val updated = meta.copy(slots = meta.slots.filterNot { it.id == safeSlotId })
        writeMeta(root, pkg, updated)
    }

    /**
     * Unenrolls [packageName] from TwinSpace.
     * Leaves the currently active live `/data/user/0/<pkg>` completely untouched, and deletes parked vault slots.
     */
    suspend fun unenrollApp(packageName: String): CommandResult = withContext(Dispatchers.IO) {
        val pkg = RootShell.validatePackageName(packageName)
        val root = vaultRoot()
        shell.exec("rm -rf '$root/$pkg'", timeoutSeconds = 20L)
    }

    suspend fun launchApp(packageName: String): CommandResult = withContext(Dispatchers.IO) {
        val pkg = RootShell.validatePackageName(packageName)
        shell.exec("pm enable --user 0 $pkg", timeoutSeconds = 5L, recordLog = false)
        val resolve = shell.exec(
            "cmd package resolve-activity --brief --user 0 $pkg | tail -n 1",
            timeoutSeconds = 8L,
            recordLog = false
        )
        val component = resolve.stdout.trim()
        if (resolve.isSuccess && component.contains("/") && !component.contains("No activity")) {
            val safeComp = RootShell.validateComponentName(component)
            return@withContext shell.exec("am start -n $safeComp", timeoutSeconds = 10L)
        }
        shell.exec(
            "am start -a android.intent.action.MAIN -c android.intent.category.LAUNCHER $pkg",
            timeoutSeconds = 10L
        )
    }

    suspend fun forceStopApp(packageName: String): CommandResult {
        val pkg = RootShell.validatePackageName(packageName)
        return shell.exec("am force-stop $pkg", timeoutSeconds = 8L)
    }

    suspend fun stopAllManagedApps(packages: List<String>): Int = withContext(Dispatchers.IO) {
        val cmds = packages.mapNotNull { runCatching { RootShell.validatePackageName(it) }.getOrNull() }
            .joinToString("; ") { "am force-stop $it" }
        if (cmds.isEmpty()) return@withContext 0
        val res = shell.exec(cmds, timeoutSeconds = 15L)
        if (res.isSuccess) packages.size else 0
    }

    suspend fun setAppFrozen(packageName: String, freeze: Boolean): CommandResult {
        val pkg = RootShell.validatePackageName(packageName)
        return if (freeze) {
            shell.exec("pm disable-user --user 0 $pkg && am force-stop $pkg", timeoutSeconds = 10L)
        } else {
            shell.exec("pm enable --user 0 $pkg", timeoutSeconds = 10L)
        }
    }

    suspend fun clearCache(packageName: String): CommandResult {
        val pkg = RootShell.validatePackageName(packageName)
        return shell.exec(
            "rm -rf '/data/user/0/$pkg/cache/'* '/data/user/0/$pkg/code_cache/'*",
            timeoutSeconds = 12L
        )
    }

    suspend fun readAppIsolationState(packageName: String, uid: Int): AppIsolationState = withContext(Dispatchers.IO) {
        val pkg = RootShell.validatePackageName(packageName)
        val out = shell.exec("cmd appops get --user 0 $pkg", timeoutSeconds = 8L, recordLog = false).stdout
        val notifMuted = out.contains("POST_NOTIFICATION: ignore") || out.contains("POST_NOTIFICATION: deny")
        val bgRestricted = out.contains("RUN_ANY_IN_BACKGROUND: ignore") || out.contains("RUN_IN_BACKGROUND: ignore")
        val clipBlocked = out.contains("READ_CLIPBOARD: ignore") || out.contains("READ_CLIPBOARD: deny")
        val netBlocked = uid > 10000 && uid in queryBlockedUids()
        AppIsolationState(
            isNetBlocked = netBlocked,
            isNotifMuted = notifMuted,
            isBgRestricted = bgRestricted,
            isClipboardBlocked = clipBlocked
        )
    }

    suspend fun setNotificationMuted(packageName: String, muted: Boolean): CommandResult {
        val pkg = RootShell.validatePackageName(packageName)
        val mode = if (muted) "ignore" else "allow"
        return shell.exec("cmd appops set --user 0 $pkg POST_NOTIFICATION $mode", timeoutSeconds = 8L)
    }

    suspend fun setBackgroundRestricted(packageName: String, restricted: Boolean): CommandResult {
        val pkg = RootShell.validatePackageName(packageName)
        val mode = if (restricted) "ignore" else "allow"
        return shell.exec(
            "cmd appops set --user 0 $pkg RUN_IN_BACKGROUND $mode && cmd appops set --user 0 $pkg RUN_ANY_IN_BACKGROUND $mode",
            timeoutSeconds = 8L
        )
    }

    suspend fun setClipboardBlocked(packageName: String, blocked: Boolean): CommandResult {
        val pkg = RootShell.validatePackageName(packageName)
        val mode = if (blocked) "ignore" else "allow"
        return shell.exec("cmd appops set --user 0 $pkg READ_CLIPBOARD $mode", timeoutSeconds = 8L)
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

    // ---- Local compressed backups per container slot ----

    private fun backupsDir(): File =
        File(context.filesDir, "slot_backups").apply { if (!exists()) mkdirs() }

    suspend fun backupSlot(packageName: String, slotId: String, isActive: Boolean): Result<SlotBackup> =
        withContext(Dispatchers.IO) {
            val pkg = RootShell.validatePackageName(packageName)
            val safeSlot = validateSlotId(slotId)
            val root = vaultRoot()
            val ts = System.currentTimeMillis()
            val fileName = "${pkg}__${safeSlot}__${ts}.tar.gz"
            val outFile = File(backupsDir(), fileName)
            val quotedOut = RootShell.shellQuote(outFile.absolutePath)

            val cmd = if (isActive) {
                "am force-stop $pkg && tar --exclude=cache --exclude=code_cache -czf $quotedOut -C /data/user/0 $pkg && chmod 644 $quotedOut"
            } else {
                "if [ ! -d '$root/$pkg/slots/$safeSlot/ce' ]; then echo 'Slot is empty/fresh — nothing to back up'; exit 1; fi; " +
                    "tar --exclude=cache --exclude=code_cache -czf $quotedOut -C '$root/$pkg/slots/$safeSlot' ce && chmod 644 $quotedOut"
            }

            val res = shell.exec(cmd, timeoutSeconds = 60L)
            if (!res.isSuccess || !outFile.exists()) {
                outFile.delete()
                return@withContext Result.failure(IllegalStateException(res.combinedOutput.ifBlank { "Backup failed" }))
            }
            Result.success(
                SlotBackup(
                    fileName = fileName,
                    packageName = pkg,
                    slotId = safeSlot,
                    sizeBytes = outFile.length(),
                    timestampMs = ts,
                    absolutePath = outFile.absolutePath
                )
            )
        }

    fun listBackups(): List<SlotBackup> {
        val files = backupsDir().listFiles() ?: return emptyList()
        val regex = Regex("""^(.+)__([a-zA-Z0-9_-]+)__(\d+)\.tar\.gz$""")
        return files.mapNotNull { file ->
            val m = regex.matchEntire(file.name) ?: return@mapNotNull null
            SlotBackup(
                fileName = file.name,
                packageName = m.groupValues[1],
                slotId = m.groupValues[2],
                sizeBytes = file.length(),
                timestampMs = m.groupValues[3].toLongOrNull() ?: file.lastModified(),
                absolutePath = file.absolutePath
            )
        }.sortedByDescending { it.timestampMs }
    }

    fun deleteBackup(backup: SlotBackup): Boolean =
        runCatching { File(backup.absolutePath).delete() }.getOrDefault(false)

    // ---- Host installed app catalog ----

    suspend fun listHostApps(
        includeSystem: Boolean,
        managedCounts: Map<String, Int>
    ): List<InstalledHostApp> = withContext(Dispatchers.IO) {
        val selfPkg = context.packageName
        val packages = runCatching { pm.getInstalledPackages(0) }.getOrDefault(emptyList())
        packages.mapNotNull { pkgInfo ->
            val appInfo = pkgInfo.applicationInfo ?: return@mapNotNull null
            if (pkgInfo.packageName == selfPkg) return@mapNotNull null
            val isSystem = (appInfo.flags and ApplicationInfo.FLAG_SYSTEM) != 0
            if (!includeSystem && isSystem) return@mapNotNull null
            val label = runCatching { pm.getApplicationLabel(appInfo).toString() }.getOrDefault(pkgInfo.packageName)
            InstalledHostApp(
                packageName = pkgInfo.packageName,
                label = label,
                versionName = pkgInfo.versionName ?: "",
                isSystem = isSystem,
                existingSlotCount = managedCounts[pkgInfo.packageName] ?: 0
            )
        }.sortedWith(
            compareByDescending<InstalledHostApp> { it.existingSlotCount > 0 }
                .thenBy { it.isSystem }
                .thenBy { it.label.lowercase() }
        )
    }

    fun loadAppIcon(packageName: String): Drawable? =
        runCatching { pm.getApplicationIcon(packageName) }.getOrNull()

    // ---- Internal metadata JSON & telemetry helpers ----

    private data class AppVaultMeta(
        val activeSlotId: String,
        val includeExternalByDefault: Boolean,
        val slots: List<ContainerSlot>
    )

    private fun parseMeta(raw: String): AppVaultMeta? = runCatching {
        val obj = JSONObject(raw)
        val active = obj.getString("activeSlotId")
        val extDefault = obj.optBoolean("includeExternalByDefault", false)
        val arr = obj.getJSONArray("slots")
        val slots = (0 until arr.length()).map { i ->
            val s = arr.getJSONObject(i)
            ContainerSlot(
                id = s.getString("id"),
                name = s.getString("name"),
                isActive = s.getString("id") == active,
                includeExternal = s.optBoolean("includeExternal", false),
                createdAtMs = s.optLong("createdAtMs", System.currentTimeMillis()),
                lastUsedAtMs = s.optLong("lastUsedAtMs", System.currentTimeMillis())
            )
        }
        AppVaultMeta(active, extDefault, slots)
    }.getOrNull()

    private suspend fun writeMeta(vaultRoot: String, pkg: String, meta: AppVaultMeta): CommandResult {
        val json = JSONObject().apply {
            put("activeSlotId", meta.activeSlotId)
            put("includeExternalByDefault", meta.includeExternalByDefault)
            put("slots", JSONArray().apply {
                meta.slots.forEach { slot ->
                    put(
                        JSONObject()
                            .put("id", slot.id)
                            .put("name", slot.name)
                            .put("includeExternal", slot.includeExternal)
                            .put("createdAtMs", slot.createdAtMs)
                            .put("lastUsedAtMs", slot.lastUsedAtMs)
                    )
                }
            })
        }.toString()

        val quotedJson = RootShell.shellQuote(json)
        val cmd = "mkdir -p '$vaultRoot/$pkg/slots' && printf '%s' $quotedJson > '$vaultRoot/$pkg/meta.json.tmp' && mv '$vaultRoot/$pkg/meta.json.tmp' '$vaultRoot/$pkg/meta.json'"
        return shell.exec(cmd, timeoutSeconds = 8L, recordLog = false)
    }

    private suspend fun queryBlockedUids(): Set<Int> {
        val res = shell.exec("iptables -S OUTPUT 2>/dev/null | grep REJECT", timeoutSeconds = 5L, recordLog = false)
        if (!res.isSuccess) return emptySet()
        return IPTABLES_UID_REGEX.findAll(res.stdout)
            .mapNotNull { it.groupValues[1].toIntOrNull() }
            .toSet()
    }

    private suspend fun queryRunningUser0Packages(): Set<String> {
        val res = shell.exec("ps -A -o USER,NAME 2>/dev/null | grep '^u0_a'", timeoutSeconds = 5L, recordLog = false)
        if (!res.isSuccess) return emptySet()
        return res.stdout.lineSequence()
            .mapNotNull { line ->
                val parts = line.trim().split(Regex("\\s+"))
                parts.getOrNull(1)?.substringBefore(':')
            }
            .toSet()
    }

    private suspend fun queryDisabledUser0Packages(): Set<String> {
        val res = shell.exec("pm list packages -d --user 0", timeoutSeconds = 6L, recordLog = false)
        if (!res.isSuccess) return emptySet()
        return res.stdout.lineSequence()
            .mapNotNull { it.removePrefix("package:").trim().takeIf(String::isNotEmpty) }
            .toSet()
    }
}
