package com.hellovoid.padthemeunlock.xposed

import com.hellovoid.padthemeunlock.config.HookSettings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PropertySpooferTest {

    @Test
    fun rewriteCharacteristics_handlesTabletVariants() {
        assertEquals("default", PropertySpoofer.rewriteCharacteristics("tablet"))
        assertEquals("nosdcard", PropertySpoofer.rewriteCharacteristics("nosdcard,tablet"))
        assertEquals("nosdcard", PropertySpoofer.rewriteCharacteristics("tablet,nosdcard"))
        assertEquals("default", PropertySpoofer.rewriteCharacteristics("TABLET"))
        assertNull(PropertySpoofer.rewriteCharacteristics("default"))
        assertNull(PropertySpoofer.rewriteCharacteristics("nosdcard"))
        assertNull(PropertySpoofer.rewriteCharacteristics(""))
        assertNull(PropertySpoofer.rewriteCharacteristics(null))
    }

    @Test
    fun rewriteModDevice_preservesRegionalSuffix() {
        assertEquals("houji", PropertySpoofer.rewriteModDevice("pipa", "houji"))
        assertEquals("houji_global", PropertySpoofer.rewriteModDevice("pipa_global", "houji"))
        assertEquals("houji_eea_global", PropertySpoofer.rewriteModDevice("sheng_eea_global", "houji"))
        assertEquals("houji_in_global", PropertySpoofer.rewriteModDevice("dizi_in_global", "houji"))
        assertEquals("houji", PropertySpoofer.rewriteModDevice(null, "houji"))
        assertEquals("houji", PropertySpoofer.rewriteModDevice("", "houji"))
    }

    @Test
    fun spoofStringProperty_respectsEnabledFlagAndPassthrough() {
        val enabledSettings = HookSettings(
            enabled = true,
            device = "houji",
            model = "23127PN0CC",
            marketName = "Xiaomi 14",
        )
        val disabledSettings = enabledSettings.copy(enabled = false)

        // Form-factor properties spoofed when enabled
        assertEquals("default", PropertySpoofer.spoofStringProperty("ro.build.characteristics", "tablet", enabledSettings))
        assertEquals("1", PropertySpoofer.spoofStringProperty("persist.sys.multi_display_type", "3", enabledSettings))
        assertEquals("0", PropertySpoofer.spoofStringProperty("persist.sys.muiltdisplay_type", "2", enabledSettings))
        assertEquals("false", PropertySpoofer.spoofStringProperty("ro.config.is_pad", "true", enabledSettings))
        assertEquals("false", PropertySpoofer.spoofStringProperty("ro.miui.pad", "true", enabledSettings))
        assertEquals("false", PropertySpoofer.spoofStringProperty("ro.miui.support.system.app.uninstall.v2", "true", enabledSettings))

        // Device identity spoofed when enabled
        assertEquals("houji", PropertySpoofer.spoofStringProperty("ro.product.device", "pipa", enabledSettings))
        assertEquals("houji", PropertySpoofer.spoofStringProperty("ro.product.name", "pipa", enabledSettings))
        assertEquals("houji_global", PropertySpoofer.spoofStringProperty("ro.product.mod_device", "pipa_global", enabledSettings))
        assertEquals("23127PN0CC", PropertySpoofer.spoofStringProperty("ro.product.model", "23043RP34C", enabledSettings))
        assertEquals("Xiaomi 14", PropertySpoofer.spoofStringProperty("ro.product.marketname", "Xiaomi Pad 6", enabledSettings))
        assertEquals("Xiaomi 14", PropertySpoofer.spoofStringProperty("ro.product.odm.marketname", "REDMI K Pad", enabledSettings))
        assertEquals("Xiaomi 14", PropertySpoofer.spoofStringProperty("ro.product.system_dlkm.marketname", "REDMI K Pad", enabledSettings))

        // Disabled mode passes through all properties untouched
        assertNull(PropertySpoofer.spoofStringProperty("ro.build.characteristics", "tablet", disabledSettings))
        assertNull(PropertySpoofer.spoofStringProperty("persist.sys.multi_display_type", "3", disabledSettings))
        assertNull(PropertySpoofer.spoofStringProperty("ro.product.device", "pipa", disabledSettings))
        assertNull(PropertySpoofer.spoofStringProperty("ro.product.mod_device", "pipa_global", disabledSettings))
        assertNull(PropertySpoofer.spoofStringProperty("ro.product.model", "23043RP34C", disabledSettings))
        assertNull(PropertySpoofer.spoofStringProperty("ro.product.marketname", "Xiaomi Pad 6", disabledSettings))

        // Unrelated properties pass through untouched
        assertNull(PropertySpoofer.spoofStringProperty("ro.miui.ui.version.name", "V816", enabledSettings))
    }

    @Test
    fun spoofIntAndBooleanProperties() {
        assertEquals(1, PropertySpoofer.spoofIntProperty("persist.sys.multi_display_type"))
        assertEquals(0, PropertySpoofer.spoofIntProperty("persist.sys.muiltdisplay_type"))
        assertNull(PropertySpoofer.spoofIntProperty("ro.build.version.sdk"))

        assertEquals(false, PropertySpoofer.spoofBooleanProperty("ro.config.is_pad"))
        assertEquals(false, PropertySpoofer.spoofBooleanProperty("ro.miui.pad"))
        assertEquals(false, PropertySpoofer.spoofBooleanProperty("ro.miui.support.system.app.uninstall.v2"))
        assertNull(PropertySpoofer.spoofBooleanProperty("ro.debuggable"))
    }

    @Test
    fun widgetMetaPatch_onlyTargetsWidgetHost() {
        assertEquals(true, PropertySpoofer.needsWidgetMetaPatch("com.miui.personalassistant"))
        assertEquals(false, PropertySpoofer.needsWidgetMetaPatch("com.miui.home"))
        assertEquals(false, PropertySpoofer.needsWidgetMetaPatch(null))
    }

    @Test
    fun spoofFeatureParserMethods() {
        assertEquals(false, PropertySpoofer.spoofFeatureBoolean("is_pad"))
        assertEquals(false, PropertySpoofer.spoofFeatureBoolean("is_tablet"))
        assertEquals(false, PropertySpoofer.spoofFeatureBoolean("support_pad_mode"))
        assertNull(PropertySpoofer.spoofFeatureBoolean("support_aod"))
        assertNull(PropertySpoofer.spoofFeatureBoolean("is_mediatek"))

        assertEquals("phone", PropertySpoofer.spoofFeatureString("device_type", "pad"))
        assertEquals("phone", PropertySpoofer.spoofFeatureString("device_type", "TABLET"))
        assertNull(PropertySpoofer.spoofFeatureString("device_type", "phone"))
        assertNull(PropertySpoofer.spoofFeatureString("other_key", "pad"))
    }
}
