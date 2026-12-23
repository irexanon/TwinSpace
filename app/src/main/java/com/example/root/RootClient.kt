package com.example.root

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.IBinder
import com.topjohnwu.superuser.Shell
import com.topjohnwu.superuser.ipc.RootService
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout

/**
 * Manages the `libsu` [TwinSpaceRootService] AIDL binding cleanly across UI lifecycles.
 */
object RootClient {

    private val bindMutex = Mutex()

    @Volatile
    private var configured = false

    @Volatile
    private var activeService: ITwinSpaceRoot? = null

    fun ensureShellConfigured() {
        if (!configured) {
            synchronized(this) {
                if (!configured) {
                    if (Shell.getCachedShell() == null) {
                        runCatching {
                            Shell.setDefaultBuilder(
                                Shell.Builder.create()
                                    .setFlags(Shell.FLAG_MOUNT_MASTER or Shell.FLAG_REDIRECT_STDERR)
                                    .setTimeout(15L)
                            )
                        }
                    }
                    configured = true
                }
            }
        }
    }

    suspend fun getService(context: Context, timeoutMs: Long = 15_000L): Result<ITwinSpaceRoot> {
        ensureShellConfigured()

        activeService?.let { existing ->
            if (existing.asBinder().isBinderAlive) {
                return Result.success(existing)
            }
            activeService = null
        }

        val appContext = context.applicationContext
        return bindMutex.withLock {
            activeService?.let { existing ->
                if (existing.asBinder().isBinderAlive) {
                    return@withLock Result.success(existing)
                }
                activeService = null
            }

            // First confirm root shell access via libsu so errors are crisp.
            val shell = withContext(Dispatchers.IO) { Shell.getShell() }
            if (!shell.isRoot) {
                return@withLock Result.failure(
                    IllegalStateException("Root access denied or unavailable via libsu.")
                )
            }

            val deferred = CompletableDeferred<ITwinSpaceRoot>()
            val connection = object : ServiceConnection {
                override fun onServiceConnected(name: ComponentName?, service: IBinder?) {
                    if (service == null) {
                        deferred.completeExceptionally(IllegalStateException("RootService returned null binder."))
                        return
                    }
                    val stub = ITwinSpaceRoot.Stub.asInterface(service)
                    activeService = stub
                    if (!deferred.isCompleted) {
                        deferred.complete(stub)
                    }
                }

                override fun onServiceDisconnected(name: ComponentName?) {
                    activeService = null
                    if (!deferred.isCompleted) {
                        deferred.completeExceptionally(IllegalStateException("RootService disconnected during bind."))
                    }
                }
            }

            try {
                // libsu requires RootService.bind() on the Main thread.
                withContext(Dispatchers.Main.immediate) {
                    val intent = Intent(appContext, TwinSpaceRootService::class.java)
                    RootService.bind(intent, connection)
                }
                val bound = withTimeout(timeoutMs) { deferred.await() }
                Result.success(bound)
            } catch (t: Throwable) {
                activeService = null
                Result.failure(
                    IllegalStateException(
                        "Failed to bind TwinSpaceRootService: ${t.message ?: t::class.simpleName}",
                        t
                    )
                )
            }
        }
    }

    suspend fun detectProviderViaLibsu(): String = withContext(Dispatchers.IO) {
        runCatching {
            ensureShellConfigured()
            val shell = Shell.getShell()
            if (!shell.isRoot) return@runCatching "No root"
            val out = Shell.cmd(
                "VER=\$(su -v 2>/dev/null || echo unknown)",
                "if [ -d /data/adb/ksu ]; then echo \"KernelSU|\$VER\"",
                "elif [ -d /data/adb/ap ]; then echo \"APatch|\$VER\"",
                "elif [ -d /data/adb/magisk ] || command -v magisk >/dev/null 2>&1; then echo \"Magisk|\$VER\"",
                "else echo \"Generic su|\$VER\"; fi"
            ).exec().out.firstOrNull().orEmpty()
            out.ifBlank { "Root (unknown provider)" }
        }.getOrDefault("Root")
    }
}
