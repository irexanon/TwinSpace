package com.example

import android.app.Application
import com.example.root.RootClient

/**
 * Configures libsu's default [com.topjohnwu.superuser.Shell.Builder] once at process start,
 * strictly before any Activity, ViewModel, or BroadcastReceiver constructs the main shell.
 */
class TwinSpaceApp : Application() {
    override fun onCreate() {
        super.onCreate()
        RootClient.ensureShellConfigured()
    }
}
