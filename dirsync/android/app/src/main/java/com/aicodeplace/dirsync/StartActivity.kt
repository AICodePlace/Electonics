package com.aicodeplace.dirsync

import android.app.Activity
import android.content.Intent
import android.os.Bundle

/**
 * An invisible activity the Ubuntu app opens over adb when Android refuses to start the
 * service from the background: an activity may start a foreground service. Only the adb
 * shell can open it (see the manifest).
 */
class StartActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val i = Intent(this, SyncService::class.java)
            .putExtra(SyncService.EXTRA_TOKEN, intent.getStringExtra(SyncService.EXTRA_TOKEN))
            .putExtra(SyncService.EXTRA_AUTO, true)
        runCatching { startForegroundService(i) }.onFailure { ServerState.log("Could not start: ${it.message}") }
        finish()
    }
}
