package com.hellovoid.padthemeunlock.ui

import android.app.Activity
import android.content.Intent
import android.os.Build
import android.os.Bundle
import com.hellovoid.padthemeunlock.config.ModuleConfig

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
        val forward = Intent(targetAction).setPackage(ModuleConfig.TARGET_PACKAGE).apply {
            if (extras != null) {
                putExtras(extras)
            }
        }

        runCatching {
            startActivity(forward)
        }.onFailure {
            if (targetAction != ACTION_PHONE_SETTING_WALLPAPER) {
                runCatching {
                    val fallback = Intent(ACTION_PHONE_SETTING_WALLPAPER)
                        .setPackage(ModuleConfig.TARGET_PACKAGE)
                        .apply {
                            if (extras != null) {
                                putExtras(extras)
                            }
                        }
                    startActivity(fallback)
                }
            }
        }

        finish()
        disableTransition()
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
