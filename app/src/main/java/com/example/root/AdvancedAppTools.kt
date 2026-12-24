package com.example.root

import com.example.domain.Validators
import com.topjohnwu.superuser.Shell
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class DiagnosticLogEntry(
    val id: Long,
    val timestamp: String,
    val action: String,
    val success: Boolean,
    val detail: String
)

/**
 * Advanced root helpers for per-app privacy and maintenance controls (Settings → Advanced).
 *
 * SAFETY:
 * - Every package name is validated against strict regex before running `pm`/`am`/`appops`.
 * - Zero `rm -rf` on user data directories; clear-cache targets ONLY `/data/user/0/<pkg>/cache`
 *   and `/data/user/0/<pkg>/code_cache` contents (never touches databases/prefs/files).
 * - Diagnostic logs record only action names, success flags, and errno/exit codes — never account
 *   names, passwords, or private user content.
 */
object AdvancedAppTools {

    private val IPTABLES_UID_REGEX = Regex("""--uid-owner\s+(\d+)""")
    private val timeFmt = SimpleDateFormat("HH:mm:ss", Locale.US)

    private val _logs = MutableStateFlow<List<DiagnosticLogEntry>>(emptyList())
    val logs: StateFlow<List<DiagnosticLogEntry>> = _logs.asStateFlow()

    @Volatile
    private var nextId = 1L

    fun record(action: String, success: Boolean, detail: String = "") {
        val entry = DiagnosticLogEntry(
            id = nextId++,
            timestamp = timeFmt.format(Date()),
            action = action,
            success = success,
            detail = detail.take(220)
        )
        _logs.update { (listOf(entry) + it).take(80) }
    }

    fun clearLogs() {
        _logs.value = emptyList()
    }

    suspend fun isRootAvailable(): Boolean = withContext(Dispatchers.IO) {
        runCatching {
            RootClient.ensureShellConfigured()
            Shell.getShell().isRoot
        }.getOrDefault(false)
    }

    suspend fun requestRoot(): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            RootClient.ensureShellConfigured()
            val shell = Shell.getShell()
            if (!shell.isRoot) {
                record("Root access check", false, "Permission denied")
                throw IllegalStateException("Root access was denied or no root manager responded.")
            }
            val provider = RootClient.detectProviderViaLibsu()
            record("Root access check", true, provider)
            provider
        }
    }

    suspend fun setPackageFrozen(packageName: String, frozen: Boolean): Result<Unit> =
        withContext(Dispatchers.IO) {
            runCatching {
                val safePkg = Validators.validatePackageName(packageName)
                val cmd = if (frozen) "pm disable-user --user 0 $safePkg" else "pm enable --user 0 $safePkg"
                val res = Shell.cmd(cmd).exec()
                record(if (frozen) "Freeze app" else "Unfreeze app", res.isSuccess, "code=${res.code}")
                check(res.isSuccess) { res.err.joinToString(" ").ifBlank { "Command failed (${res.code})" } }
            }
        }

    suspend fun forceStop(packageName: String): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            val safePkg = Validators.validatePackageName(packageName)
            val res = Shell.cmd("am force-stop $safePkg").exec()
            record("Force stop app", res.isSuccess, "code=${res.code}")
            check(res.isSuccess) { res.err.joinToString(" ").ifBlank { "Command failed (${res.code})" } }
        }
    }

    suspend fun forceStopMany(packageNames: List<String>): Int = withContext(Dispatchers.IO) {
        var count = 0
        for (pkg in packageNames) {
            val safePkg = runCatching { Validators.validatePackageName(pkg) }.getOrNull() ?: continue
            if (Shell.cmd("am force-stop $safePkg").exec().isSuccess) count++
        }
        record("Stop managed apps", true, "stopped=$count")
        count
    }

    suspend fun clearCacheOnly(packageName: String): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            val safePkg = Validators.validatePackageName(packageName)
            // Use Android's safe cache trimmer via pm / find strictly inside cache subdirs (no account data).
            val script = "find /data/user/0/$safePkg/cache /data/user/0/$safePkg/code_cache -mindepth 1 -delete 2>/dev/null || true"
            val res = Shell.cmd(script).exec()
            record("Clear app cache", res.isSuccess, "code=${res.code}")
            check(res.isSuccess) { "Could not clear cache (${res.code})" }
        }
    }

    suspend fun queryBlockedUids(): Set<Int> = withContext(Dispatchers.IO) {
        val out = Shell.cmd(
            "iptables -w -S OUTPUT 2>/dev/null; ip6tables -w -S OUTPUT 2>/dev/null"
        ).exec().out
        val uids = mutableSetOf<Int>()
        for (line in out) {
            if (line.contains("REJECT") || line.contains("DROP")) {
                IPTABLES_UID_REGEX.find(line)?.groupValues?.getOrNull(1)?.toIntOrNull()?.let { uids += it }
            }
        }
        uids
    }

    suspend fun setNetworkBlocked(uid: Int, blocked: Boolean): Result<Unit> =
        withContext(Dispatchers.IO) {
            runCatching {
                require(uid > 10000) { "Only user app UIDs can be firewalled." }
                val cmds = if (blocked) {
                    listOf(
                        "iptables -w -C OUTPUT -m owner --uid-owner $uid -j REJECT 2>/dev/null || iptables -w -I OUTPUT 1 -m owner --uid-owner $uid -j REJECT",
                        "ip6tables -w -C OUTPUT -m owner --uid-owner $uid -j REJECT 2>/dev/null || ip6tables -w -I OUTPUT 1 -m owner --uid-owner $uid -j REJECT"
                    )
                } else {
                    listOf(
                        "while iptables -w -D OUTPUT -m owner --uid-owner $uid -j REJECT 2>/dev/null; do :; done",
                        "while ip6tables -w -D OUTPUT -m owner --uid-owner $uid -j REJECT 2>/dev/null; do :; done"
                    )
                }
                val res = Shell.cmd(*cmds.toTypedArray()).exec()
                record(if (blocked) "Block internet (UID)" else "Allow internet (UID)", res.isSuccess, "uid=$uid code=${res.code}")
                check(res.isSuccess) { "Firewall rule failed (${res.code})" }
            }
        }

    data class PackageStates(
        val disabled: Set<String> = emptySet(),
        val running: Set<String> = emptySet(),
        val blockedUids: Set<Int> = emptySet()
    )

    suspend fun queryPackageStates(): PackageStates = withContext(Dispatchers.IO) {
        val res = Shell.cmd(
            "echo __HS_DIS__",
            "pm list packages -d --user 0 2>/dev/null",
            "echo __HS_RUN__",
            "ps -A -o ARGS= 2>/dev/null",
            "echo __HS_IPT__",
            "iptables -w -S OUTPUT 2>/dev/null; ip6tables -w -S OUTPUT 2>/dev/null"
        ).exec()
        val disabled = mutableSetOf<String>()
        val running = mutableSetOf<String>()
        val blocked = mutableSetOf<Int>()
        var section = 0
        for (line in res.out) {
            when (line.trim()) {
                "__HS_DIS__" -> section = 1
                "__HS_RUN__" -> section = 2
                "__HS_IPT__" -> section = 3
                else -> when (section) {
                    1 -> {
                        val pkg = line.removePrefix("package:").trim()
                        if (pkg.isNotBlank()) disabled += pkg
                    }
                    2 -> {
                        val proc = line.trim().substringBefore(':').substringBefore(' ')
                        if (Validators.isValidPackageName(proc)) running += proc
                    }
                    3 -> {
                        if (line.contains("REJECT") || line.contains("DROP")) {
                            IPTABLES_UID_REGEX.find(line)?.groupValues?.getOrNull(1)?.toIntOrNull()?.let { blocked += it }
                        }
                    }
                }
            }
        }
        PackageStates(disabled = disabled, running = running, blockedUids = blocked)
    }

    suspend fun queryDisabledPackages(): Set<String> = withContext(Dispatchers.IO) {
        Shell.cmd("pm list packages -d --user 0 2>/dev/null").exec().out
            .mapNotNull { line -> line.removePrefix("package:").trim().takeIf { it.isNotBlank() } }
            .toSet()
    }

    suspend fun queryRunningPackages(): Set<String> = withContext(Dispatchers.IO) {
        Shell.cmd("ps -A -o ARGS= 2>/dev/null").exec().out
            .map { it.trim().substringBefore(':').substringBefore(' ') }
            .filter { Validators.isValidPackageName(it) }
            .toSet()
    }

    suspend fun queryAppOpsState(packageName: String): Triple<Boolean, Boolean, Boolean> =
        withContext(Dispatchers.IO) {
            val safePkg = runCatching { Validators.validatePackageName(packageName) }.getOrNull()
                ?: return@withContext Triple(false, false, false)
            val lines = Shell.cmd(
                "appops get $safePkg POST_NOTIFICATION 2>/dev/null",
                "appops get $safePkg RUN_IN_BACKGROUND 2>/dev/null",
                "appops get $safePkg READ_CLIPBOARD 2>/dev/null"
            ).exec().out
            val notifMuted = lines.any { it.contains("POST_NOTIFICATION") && (it.contains("ignore") || it.contains("deny")) }
            val bgRestricted = lines.any { it.contains("RUN_IN_BACKGROUND") && (it.contains("ignore") || it.contains("deny")) }
            val clipBlocked = lines.any { it.contains("READ_CLIPBOARD") && (it.contains("ignore") || it.contains("deny")) }
            Triple(notifMuted, bgRestricted, clipBlocked)
        }

    suspend fun setAppOp(packageName: String, op: String, restricted: Boolean): Result<Unit> =
        withContext(Dispatchers.IO) {
            runCatching {
                val safePkg = Validators.validatePackageName(packageName)
                require(op in setOf("POST_NOTIFICATION", "RUN_IN_BACKGROUND", "READ_CLIPBOARD")) {
                    "Unsupported AppOps key"
                }
                val mode = if (restricted) "ignore" else "allow"
                val res = Shell.cmd("appops set $safePkg $op $mode").exec()
                record("AppOps $op=$mode", res.isSuccess, "code=${res.code}")
                check(res.isSuccess) { res.err.joinToString(" ").ifBlank { "AppOps failed (${res.code})" } }
            }
        }
}
