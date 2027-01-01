package com.hellovoid.padthemeunlock.ui

import android.app.Activity
import android.content.ComponentName
import android.content.Intent
import android.os.Build
import android.os.Bundle
import com.hellovoid.padthemeunlock.config.ModuleConfig
import com.hellovoid.padthemeunlock.service.XposedServiceHolder
import com.hellovoid.padthemeunlock.xposed.OrientationPolicy
import com.hellovoid.padthemeunlock.xposed.ThemeManifestScanner

/**
 * Translucent bridge Activity that translates tablet-only wallpaper picker/settings
 * Intent actions into their Phone Theme Store equivalents.
 */
class WallpaperPickerBridgeActivity : Activity() {

    companion object {
        const val ACTION_PAD_FLOAT_PICKER = "miui.intent.action.THEME_WALLPAPER_PICKER_PAGE_FLOATWINDOW"
        const val ACTION_PAD_SETTING_WALLPAPER = "com.setting.pad.WALLPAPER"
        const val ACTION_PHONE_PICKER = "miui.intent.action.THEME_WALLPAPER_PICKER_PAGE"
        const val ACTION_PHONE_SETTING_WALLPAPER = "com.android.thememanager.action.OPEN_SETTING_WALLPAPER"
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val targetAction = when (intent?.action) {
            ACTION_PAD_SETTING_WALLPAPER -> ACTION_PHONE_SETTING_WALLPAPER
            else -> ACTION_PHONE_PICKER
        }

        val extras = intent?.extras
        val enabled = runCatching {
            XposedServiceHolder.getPreferences(this).first.getBoolean(ModuleConfig.KEY_ENABLED, true)
        }.getOrDefault(true)
        val forward = buildForwardIntent(targetAction, extras, enabled)

        runCatching {
            startActivity(forward)
        }.onFailure {
            if (targetAction != ACTION_PHONE_SETTING_WALLPAPER) {
                runCatching {
                    startActivity(buildForwardIntent(ACTION_PHONE_SETTING_WALLPAPER, extras, enabled))
                }
            }
        }

        finish()
        disableTransition()
    }

    private fun buildForwardIntent(action: String, extras: Bundle?, useProxy: Boolean): Intent {
        val base = Intent(action).setPackage(ModuleConfig.TARGET_PACKAGE).apply {
            if (extras != null) {
                putExtras(extras)
            }
        }
        if (!useProxy) return base
        val resolved = runCatching {
            packageManager.resolveActivity(base, 0)?.activityInfo
        }.getOrNull() ?: return base
        if (OrientationPolicy.rewriteRequestedOrientation(resolved.screenOrientation) == null) {
            return base
        }
        val catalog = ThemeManifestScanner.scan(this) ?: return base
        val isTranslucent = ThemeManifestScanner.isActivityTranslucent(this, resolved.themeResource)
        val stub = catalog.exportedStubs.pick(isTranslucent) ?: return base
        return base.apply {
            putExtra(OrientationPolicy.EXTRA_PROXY_TARGET, resolved.name)
            component = ComponentName(ModuleConfig.TARGET_PACKAGE, stub)
        }
    }

    private fun disableTransition() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            overrideActivityTransition(OVERRIDE_TRANSITION_OPEN, 0, 0)
            overrideActivityTransition(OVERRIDE_TRANSITION_CLOSE, 0, 0)
        } else {
            @Suppress("DEPRECATION")
            overridePendingTransition(0, 0)
        }
    }
}
