package com.hellovoid.padthemeunlock.config

data class DevicePreset(
    val id: String,
    val label: String,
    val device: String,
    val model: String,
    val marketName: String,
)

data class HookSettings(
    val enabled: Boolean = true,
    val presetId: String = ModuleConfig.DEFAULT_PRESET_ID,
    val device: String = ModuleConfig.DEFAULT_DEVICE,
    val model: String = ModuleConfig.DEFAULT_MODEL,
    val marketName: String = ModuleConfig.DEFAULT_MARKET_NAME,
    val verboseLog: Boolean = false,
)

object ModuleConfig {
    const val PREFS_NAME = "pad_theme_unlocker_prefs"
    const val TARGET_PACKAGE = "com.android.thememanager"
    const val ASSISTANT_PACKAGE = "com.miui.personalassistant"
    const val DOWNLOADS_PACKAGE = "com.android.providers.downloads"
    const val LAUNCHER_PACKAGE = "com.miui.home"

    const val KEY_ENABLED = "enabled"
    const val KEY_PRESET_ID = "preset_id"
    const val KEY_CUSTOM_DEVICE = "custom_device"
    const val KEY_CUSTOM_MODEL = "custom_model"
    const val KEY_CUSTOM_MARKET_NAME = "custom_market_name"
    const val KEY_VERBOSE_LOG = "verbose_log"
    const val KEY_BIG_ICON_ENABLED = "big_icon_enabled"
    const val KEY_BIG_ICON_ALIGN_ICON = "big_icon_align_icon"
    const val KEY_BIG_ICON_TITLE_ENABLED = "big_icon_title_enabled"

    /** Host packages whose `supportPaidWidget` meta-data gates the widget tab in Theme Store. */
    val WIDGET_HOST_PACKAGES: Set<String> = setOf(ASSISTANT_PACKAGE)

    const val PRESET_CUSTOM_ID = "custom"
    const val DEFAULT_PRESET_ID = "houji"
    const val DEFAULT_DEVICE = "houji"
    const val DEFAULT_MODEL = "23127PN0CC"
    const val DEFAULT_MARKET_NAME = "Xiaomi 14"

    val DEVICE_PRESETS: List<DevicePreset> = listOf(
        DevicePreset(
            id = "houji",
            label = "Xiaomi 14 (houji / 23127PN0CC)",
            device = "houji",
            model = "23127PN0CC",
            marketName = "Xiaomi 14",
        ),
        DevicePreset(
            id = "aurora",
            label = "Xiaomi 14 Ultra (aurora / 24031PN0DC)",
            device = "aurora",
            model = "24031PN0DC",
            marketName = "Xiaomi 14 Ultra",
        ),
        DevicePreset(
            id = "haotian",
            label = "Xiaomi 15 Pro (haotian / 24101PNB7C)",
            device = "haotian",
            model = "24101PNB7C",
            marketName = "Xiaomi 15 Pro",
        ),
        DevicePreset(
            id = "miro",
            label = "Redmi K80 Pro (miro / 24122RKC7C)",
            device = "miro",
            model = "24122RKC7C",
            marketName = "Redmi K80 Pro",
        ),
        DevicePreset(
            id = PRESET_CUSTOM_ID,
            label = "自定义机型",
            device = DEFAULT_DEVICE,
            model = DEFAULT_MODEL,
            marketName = DEFAULT_MARKET_NAME,
        ),
    )

    fun findPreset(id: String?): DevicePreset {
        return DEVICE_PRESETS.firstOrNull { it.id == id } ?: DEVICE_PRESETS.first()
    }
}
