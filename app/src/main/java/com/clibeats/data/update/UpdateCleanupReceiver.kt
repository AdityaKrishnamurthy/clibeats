package com.clibeats.data.update

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Deletes the downloaded update APK from Downloads immediately after Android finishes installing
 * the new version of CLIBeats, even if the user taps "Done" instead of reopening the app.
 */
class UpdateCleanupReceiver : BroadcastReceiver() {
    @EntryPoint
    @InstallIn(SingletonComponent::class)
    interface CleanupEntryPoint {
        fun updateManager(): UpdateManager
    }

    override fun onReceive(
        context: Context,
        intent: Intent?,
    ) {
        if (intent?.action != Intent.ACTION_MY_PACKAGE_REPLACED) return
        val pendingResult = goAsync()
        val appContext = context.applicationContext
        CoroutineScope(Dispatchers.IO).launch {
            try {
                withTimeoutOrNull(CLEANUP_TIMEOUT_MS) {
                    val manager =
                        EntryPointAccessors
                            .fromApplication(appContext, CleanupEntryPoint::class.java)
                            .updateManager()
                    manager.cleanupLeftoverApks()
                }
            } finally {
                pendingResult.finish()
            }
        }
    }

    private companion object {
        const val CLEANUP_TIMEOUT_MS = 8_000L
    }
}
