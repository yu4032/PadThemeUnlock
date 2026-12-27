package com.hellovoid.padthemeunlock.config

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/**
 * A hard memlock limit is process-local and may reset on every device boot.
 * Only refresh it if the user previously wrote an enabled BigIcon config
 * successfully with Root. Never launch or force-stop the home app at boot.
 */
class BigIconMemlockBootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED || !isEnabled(context)) return
        val pending = goAsync()
        Thread({
            try {
                BigIconConfigPublisher.ensureLauncherMemlock()
            } finally {
                pending.finish()
            }
        }, "ptu-bigicon-memlock").start()
    }

    companion object {
        private const val PREFS = "bigicon_memlock"
        private const val ENABLED = "enabled"

        private fun isEnabled(context: Context): Boolean =
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(ENABLED, false)

        fun setEnabled(context: Context, enabled: Boolean) {
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .edit().putBoolean(ENABLED, enabled).apply()
        }
    }
}
