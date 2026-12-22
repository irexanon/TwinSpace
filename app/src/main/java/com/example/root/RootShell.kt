package com.example.root

import android.os.Build
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext
import java.io.BufferedReader
import java.io.File
import java.io.InputStreamReader
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong

/**
 * Real Android root command runner (`su -c`) with strict input sanitization,
 * timeout enforcement, root provider detection (Magisk / KernelSU / APatch),
 * and an observable live audit log.
 */
class RootShell {

    private val nextLogId = AtomicLong(1L)
    private val _commandLog = MutableStateFlow<List<CommandLogEntry>>(emptyList())
    val commandLog: StateFlow<List<CommandLogEntry>> = _commandLog.asStateFlow()

    companion object {
        private const val MAX_LOG_ENTRIES = 120
        private val PACKAGE_REGEX = Regex("^[a-zA-Z0-9._-]+$")
        private val SAFE_COMPONENT_REGEX = Regex("^[a-zA-Z0-9._$/-]+$")

        fun validatePackageName(pkg: String): String {
            require(PACKAGE_REGEX.matches(pkg)) { "Invalid package name: $pkg" }
            return pkg
        }

        fun validateComponentName(component: String): String {
            require(SAFE_COMPONENT_REGEX.matches(component)) { "Invalid component: $component" }
            return component
        }

        fun validateUserId(userId: Int): Int {
            require(userId in 0..9999) { "Invalid Android userId: $userId" }
            return userId
        }

        fun shellQuote(raw: String): String =
            "'" + raw.replace("'", "'\\''") + "'"
    }

    fun clearLog() {
        _commandLog.value = emptyList()
    }

    suspend fun exec(
        command: String,
        timeoutSeconds: Long = 15L,
        recordLog: Boolean = true
    ): CommandResult = withContext(Dispatchers.IO) {
        val start = System.currentTimeMillis()
        var process: Process? = null
        try {
            process = ProcessBuilder("su", "-c", command).start()
            val stdoutBuilder = StringBuilder()
            val stderrBuilder = StringBuilder()

            val outThread = Thread {
                BufferedReader(InputStreamReader(process.inputStream)).use { reader ->
                    var line: String?
                    while (reader.readLine().also { line = it } != null) {
                        if (stdoutBuilder.isNotEmpty()) stdoutBuilder.append('\n')
                        stdoutBuilder.append(line)
                    }
                }
            }
            val errThread = Thread {
                BufferedReader(InputStreamReader(process.errorStream)).use { reader ->
                    var line: String?
                    while (reader.readLine().also { line = it } != null) {
                        if (stderrBuilder.isNotEmpty()) stderrBuilder.append('\n')
                        stderrBuilder.append(line)
                    }
                }
            }
            outThread.start()
            errThread.start()

            val finished = process.waitFor(timeoutSeconds, TimeUnit.SECONDS)
            val exitCode = if (finished) {
                process.exitValue()
            } else {
                process.destroyForcibly()
                124
            }
            outThread.join(1000L)
            errThread.join(1000L)

            val duration = System.currentTimeMillis() - start
            val result = CommandResult(
                command = command,
                exitCode = exitCode,
                stdout = stdoutBuilder.toString(),
                stderr = if (!finished) "Command timed out after ${timeoutSeconds}s" else stderrBuilder.toString(),
                durationMs = duration
            )
            if (recordLog) appendLog(result)
            result
        } catch (t: Throwable) {
            val duration = System.currentTimeMillis() - start
            val result = CommandResult(
                command = command,
                exitCode = -1,
                stdout = "",
                stderr = t.message ?: "su binary unavailable",
                durationMs = duration
            )
            if (recordLog) appendLog(result)
            result
        } finally {
            process?.destroy()
        }
    }

    suspend fun probeEnvironment(): RootEnvironment = withContext(Dispatchers.IO) {
        val idResult = exec("id", timeoutSeconds = 8L, recordLog = true)
        val granted = idResult.isSuccess && idResult.stdout.contains("uid=0")

        if (!granted) {
            val nonRootMaxUsers = readSystemPropUnprivileged("fw.max_users")
                .toIntOrNull()
                ?.coerceAtLeast(1) ?: 4
            return@withContext RootEnvironment(
                isChecking = false,
                isRootGranted = false,
                provider = detectUnprivilegedSuHint(),
                suVersion = if (idResult.stderr.isNotBlank()) idResult.stderr.lines().first() else "Not granted",
                selinuxMode = "Restricted",
                kernelVersion = readKernelVersionUnprivileged(),
                maxUsers = nonRootMaxUsers,
                moduleCount = 0,
                androidVersion = "Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})",
                primaryAbi = Build.SUPPORTED_ABIS.firstOrNull() ?: "unknown"
            )
        }

        val probeScript = """
            echo "SU_VER=${'$'}(su -v 2>/dev/null || echo unknown)"
            echo "SELINUX=${'$'}(getenforce 2>/dev/null || echo Unknown)"
            echo "KERNEL=${'$'}(uname -r 2>/dev/null || echo Linux)"
            echo "MAX_USERS=${'$'}(pm get-max-users 2>/dev/null | grep -o '[0-9]*' | head -n1)"
            echo "PROP_MAX=${'$'}(getprop fw.max_users 2>/dev/null)"
            if [ -d /data/adb/ksu ]; then echo "PROV=KSU"
            elif [ -d /data/adb/ap ]; then echo "PROV=APATCH"
            elif [ -d /data/adb/magisk ] || command -v magisk >/dev/null 2>&1; then echo "PROV=MAGISK"
            else echo "PROV=GENERIC"; fi
            echo "MODS=${'$'}(ls -1 /data/adb/modules 2>/dev/null | wc -l)"
        """.trimIndent()

        val probe = exec(probeScript, timeoutSeconds = 10L, recordLog = false)
        val kv = parseKeyValues(probe.stdout)

        val suVer = kv["SU_VER"].orEmpty().ifBlank { "su (uid=0)" }
        val provider = when {
            kv["PROV"] == "KSU" || suVer.contains("KernelSU", ignoreCase = true) -> RootProvider.KERNEL_SU
            kv["PROV"] == "APATCH" || suVer.contains("APatch", ignoreCase = true) -> RootProvider.APATCH
            kv["PROV"] == "MAGISK" || suVer.contains("MAGISK", ignoreCase = true) -> RootProvider.MAGISK
            suVer.contains("SuperSU", ignoreCase = true) -> RootProvider.SUPER_SU
            else -> RootProvider.GENERIC_SU
        }

        val maxUsers = kv["MAX_USERS"]?.toIntOrNull()
            ?: kv["PROP_MAX"]?.toIntOrNull()
            ?: 4

        RootEnvironment(
            isChecking = false,
            isRootGranted = true,
            provider = provider,
            suVersion = suVer,
            selinuxMode = kv["SELINUX"].orEmpty().ifBlank { "Unknown" },
            kernelVersion = kv["KERNEL"].orEmpty().ifBlank { readKernelVersionUnprivileged() },
            maxUsers = maxUsers,
            moduleCount = kv["MODS"]?.trim()?.toIntOrNull() ?: 0,
            androidVersion = "Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})",
            primaryAbi = Build.SUPPORTED_ABIS.firstOrNull() ?: "unknown"
        )
    }

    private fun appendLog(result: CommandResult) {
        val preview = result.combinedOutput.let {
            if (it.length > 400) it.take(400) + "…" else it
        }
        val entry = CommandLogEntry(
            id = nextLogId.getAndIncrement(),
            timestampMs = System.currentTimeMillis(),
            command = result.command,
            exitCode = result.exitCode,
            durationMs = result.durationMs,
            outputPreview = preview
        )
        _commandLog.update { current ->
            (listOf(entry) + current).take(MAX_LOG_ENTRIES)
        }
    }

    private fun parseKeyValues(output: String): Map<String, String> =
        output.lineSequence()
            .mapNotNull { line ->
                val idx = line.indexOf('=')
                if (idx > 0) line.substring(0, idx).trim() to line.substring(idx + 1).trim()
                else null
            }
            .toMap()

    private fun detectUnprivilegedSuHint(): RootProvider {
        val paths = listOf(
            "/system/bin/su",
            "/system/xbin/su",
            "/sbin/su",
            "/su/bin/su",
            "/vendor/bin/su"
        )
        return if (paths.any { File(it).exists() }) RootProvider.GENERIC_SU else RootProvider.NONE
    }

    private fun readKernelVersionUnprivileged(): String =
        try {
            File("/proc/version").takeIf { it.canRead() }
                ?.readText()
                ?.split(" ")
                ?.getOrNull(2)
                ?.takeIf { it.isNotBlank() }
                ?: System.getProperty("os.version").orEmpty().ifBlank { "Linux" }
        } catch (_: Throwable) {
            System.getProperty("os.version").orEmpty().ifBlank { "Linux" }
        }

    private fun readSystemPropUnprivileged(prop: String): String =
        try {
            val proc = ProcessBuilder("getprop", prop).start()
            val text = BufferedReader(InputStreamReader(proc.inputStream)).use { it.readText().trim() }
            proc.waitFor(2, TimeUnit.SECONDS)
            text
        } catch (_: Throwable) {
            ""
        }
}
