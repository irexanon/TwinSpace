package com.example.root

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.example.data.SpacePreferencesRepository
import com.example.data.TwinSpaceEngineProvider
import com.example.domain.EngineResult
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * Resumes interrupted journal recovery strictly after first user unlock (`ACTION_USER_UNLOCKED`),
 * because Credential-Encrypted storage (`/data/user/0`, `/data/misc_ce/0`) is locked before that.
 *
 * Fail-safe rule: after reboot every bind-mount app is back on Main (never auto re-mounts).
 * Any app whose previous active account was secondary is recorded so the UI displays a clear notice.
 */
class RecoveryBootReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_USER_UNLOCKED) return
        val pending = goAsync()
        val appContext = context.applicationContext
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            try {
                val bundle = TwinSpaceEngineProvider.acquire(appContext) ?: return@launch
                bundle.switchMachine.recover()
                val reconciled = bundle.switchMachine.reconcileBindMounts()
                if (reconciled is EngineResult.Ok && reconciled.value.isNotEmpty()) {
                    SpacePreferencesRepository(appContext).addRevertedToMainPackages(reconciled.value)
                }
            } catch (_: Throwable) {
                // Recovery will retry automatically on next app start or vault operation.
            } finally {
                pending.finish()
            }
        }
    }
}
