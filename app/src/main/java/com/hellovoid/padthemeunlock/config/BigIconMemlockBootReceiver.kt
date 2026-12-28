package com.hellovoid.padthemeunlock.config

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.UserManager

/**
 * A hard memlock limit is process-local and may reset on every device boot.
 * Only refresh it if the user previously wrote an enabled BigIcon config
 * successfully with Root. Never launch or force-stop the home app at boot.
 *
 * Direct-Boot aware so LOCKED_BOOT_COMPLETED can raise hyos_spawner and
 * com.miui.home memlock limits before first unlock, preventing MADV_DONTNEED
 * from reclaiming unlocked Dart hook pages while the tablet sits locked.
 */
class BigIconMemlockBootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (!shouldHandleAction(intent.action) || !isEnabled(context)) return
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

        internal fun shouldHandleAction(action: String?): Boolean =
            action == Intent.ACTION_LOCKED_BOOT_COMPLETED ||
                action == Intent.ACTION_BOOT_COMPLETED

        private fun isUserUnlocked(context: Context): Boolean =
            context.getSystemService(UserManager::class.java)?.isUserUnlocked ?: true

        private fun dePrefs(context: Context) =
            context.createDeviceProtectedStorageContext()
                .getSharedPreferences(PREFS, Context.MODE_PRIVATE)

        fun migrateLegacyIfNeeded(context: Context) {
            val de = dePrefs(context)
            if (de.contains(ENABLED) || !isUserUnlocked(context)) return
            val ce = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            if (ce.contains(ENABLED)) {
                de.edit().putBoolean(ENABLED, ce.getBoolean(ENABLED, false)).apply()
            }
        }

        private fun isEnabled(context: Context): Boolean {
            val de = dePrefs(context)
            if (de.contains(ENABLED)) return de.getBoolean(ENABLED, false)
            if (!isUserUnlocked(context)) return false
            val ce = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            if (!ce.contains(ENABLED)) return false
            val value = ce.getBoolean(ENABLED, false)
            de.edit().putBoolean(ENABLED, value).apply()
            return value
        }

        fun setEnabled(context: Context, enabled: Boolean) {
            dePrefs(context).edit().putBoolean(ENABLED, enabled).apply()
            if (isUserUnlocked(context)) {
                context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                    .edit().putBoolean(ENABLED, enabled).apply()
            }
        }
    }
}
