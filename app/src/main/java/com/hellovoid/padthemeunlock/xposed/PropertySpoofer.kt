package com.hellovoid.padthemeunlock.xposed

import com.hellovoid.padthemeunlock.config.HookSettings

/**
 * Pure Kotlin property and feature rewriting logic so it can be unit-tested on JVM
 * without requiring Android or Xposed runtime classes.
 */
object PropertySpoofer {

    private const val PROP_CHARACTERISTICS = "ro.build.characteristics"
    private const val PROP_MULTI_DISPLAY_TYPE = "persist.sys.multi_display_type"
    private const val PROP_MUILT_DISPLAY_TYPE = "persist.sys.muiltdisplay_type"
    private const val PROP_CONFIG_IS_PAD = "ro.config.is_pad"
    private const val PROP_MIUI_PAD = "ro.miui.pad"
    private const val PROP_SYSTEM_APP_UNINSTALL_V2 = "ro.miui.support.system.app.uninstall.v2"
    private const val PROP_MOD_DEVICE = "ro.product.mod_device"

    private val DEVICE_KEYS = setOf(
        "ro.product.device",
        "ro.product.vendor.device",
        "ro.product.system.device",
        "ro.product.odm.device",
        "ro.product.name",
        "ro.product.vendor.name",
        "ro.product.system.name",
        "ro.product.odm.name",
    )

    private val MODEL_KEYS = setOf(
        "ro.product.model",
        "ro.product.vendor.model",
        "ro.product.system.model",
        "ro.product.odm.model",
    )

    private val MARKET_NAME_KEYS = setOf(
        "ro.product.marketname",
        "ro.product.vendor.marketname",
        "ro.product.odm.marketname",
        "ro.product.system_dlkm.marketname",
    )

    private val PAD_FALSE_FEATURES = setOf(
        "is_pad",
        "is_tablet",
        "support_pad_mode",
    )

    /**
     * Removes "tablet" tokens from ro.build.characteristics.
     * Returns null when the input does not contain a tablet token (no rewrite needed).
     */
    fun rewriteCharacteristics(original: String?): String? {
        if (original.isNullOrBlank()) return null
        val tokens = original.split(',').map { it.trim() }.filter { it.isNotEmpty() }
        val hasTablet = tokens.any { it.equals("tablet", ignoreCase = true) }
        if (!hasTablet) return null

        val filtered = tokens.filterNot { it.equals("tablet", ignoreCase = true) }
        return if (filtered.isEmpty()) "default" else filtered.joinToString(",")
    }

    /**
     * Replaces the device codename prefix in ro.product.mod_device while preserving
     * regional suffixes such as _global, _eea_global, _in_global.
     */
    fun rewriteModDevice(original: String?, targetDevice: String): String {
        if (original.isNullOrEmpty()) return targetDevice
        val underscoreIndex = original.indexOf('_')
        if (underscoreIndex < 0) return targetDevice
        val suffix = original.substring(underscoreIndex)
        return targetDevice + suffix
    }

    /**
     * Returns the spoofed string value for a system property, or null to keep the original.
     */
    fun spoofStringProperty(
        key: String,
        original: String?,
        settings: HookSettings,
    ): String? {
        return when (key) {
            PROP_CHARACTERISTICS -> rewriteCharacteristics(original)
            PROP_MULTI_DISPLAY_TYPE -> "1"
            PROP_MUILT_DISPLAY_TYPE -> "0"
            PROP_CONFIG_IS_PAD, PROP_MIUI_PAD, PROP_SYSTEM_APP_UNINSTALL_V2 -> "false"
            PROP_MOD_DEVICE -> if (settings.spoofDevice) rewriteModDevice(original, settings.device) else null
            in DEVICE_KEYS -> if (settings.spoofDevice) settings.device else null
            in MODEL_KEYS -> if (settings.spoofDevice) settings.model else null
            in MARKET_NAME_KEYS -> if (settings.spoofDevice) settings.marketName else null
            else -> null
        }
    }

    /**
     * Returns the spoofed int value for a system property, or null to keep the original.
     */
    fun spoofIntProperty(key: String): Int? {
        return when (key) {
            PROP_MULTI_DISPLAY_TYPE -> 1
            PROP_MUILT_DISPLAY_TYPE -> 0
            else -> null
        }
    }

    /**
     * Returns the spoofed boolean value for a system property, or null to keep the original.
     */
    fun spoofBooleanProperty(key: String): Boolean? {
        return when (key) {
            PROP_CONFIG_IS_PAD, PROP_MIUI_PAD, PROP_SYSTEM_APP_UNINSTALL_V2 -> false
            else -> null
        }
    }

    /**
     * Returns the spoofed boolean value for miui.util.FeatureParser.getBoolean,
     * or null to keep the original.
     */
    fun spoofFeatureBoolean(featureName: String): Boolean? {
        return if (featureName in PAD_FALSE_FEATURES) false else null
    }

    /**
     * Whether the ApplicationInfo of [packageName] should be given `supportPaidWidget=true`
     * meta-data so the Theme Store widget tab is not hidden on tablets.
     */
    fun needsWidgetMetaPatch(packageName: String?): Boolean {
        return packageName != null &&
            packageName in com.hellovoid.padthemeunlock.config.ModuleConfig.WIDGET_HOST_PACKAGES
    }

    /**
     * Returns the spoofed string value for miui.util.FeatureParser.getString,
     * or null to keep the original.
     */
    fun spoofFeatureString(featureName: String, original: String?): String? {
        if (featureName != "device_type" || original.isNullOrBlank()) return null
        return if (original.equals("pad", ignoreCase = true) ||
            original.equals("tablet", ignoreCase = true)
        ) {
            "phone"
        } else {
            null
        }
    }
}
