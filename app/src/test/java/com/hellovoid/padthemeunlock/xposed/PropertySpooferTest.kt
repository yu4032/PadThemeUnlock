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
    fun spoofStringProperty_respectsSpoofDeviceFlagAndPassthrough() {
        val spoofOn = HookSettings(
            spoofDevice = true,
            device = "houji",
            model = "23127PN0CC",
            marketName = "Xiaomi 14",
        )
        val spoofOff = spoofOn.copy(spoofDevice = false)

        // Form-factor properties always spoofed regardless of spoofDevice
        assertEquals("default", PropertySpoofer.spoofStringProperty("ro.build.characteristics", "tablet", spoofOff))
        assertEquals("1", PropertySpoofer.spoofStringProperty("persist.sys.multi_display_type", "3", spoofOff))
        assertEquals("0", PropertySpoofer.spoofStringProperty("persist.sys.muiltdisplay_type", "2", spoofOff))
        assertEquals("false", PropertySpoofer.spoofStringProperty("ro.config.is_pad", "true", spoofOff))
        assertEquals("false", PropertySpoofer.spoofStringProperty("ro.miui.pad", "true", spoofOff))
        assertEquals("false", PropertySpoofer.spoofStringProperty("ro.miui.support.system.app.uninstall.v2", "true", spoofOff))

        // Device identity spoofed only when spoofDevice=true
        assertEquals("houji", PropertySpoofer.spoofStringProperty("ro.product.device", "pipa", spoofOn))
        assertEquals("houji", PropertySpoofer.spoofStringProperty("ro.product.name", "pipa", spoofOn))
        assertEquals("houji_global", PropertySpoofer.spoofStringProperty("ro.product.mod_device", "pipa_global", spoofOn))
        assertEquals("23127PN0CC", PropertySpoofer.spoofStringProperty("ro.product.model", "23043RP34C", spoofOn))
        assertEquals("Xiaomi 14", PropertySpoofer.spoofStringProperty("ro.product.marketname", "Xiaomi Pad 6", spoofOn))
        assertEquals("Xiaomi 14", PropertySpoofer.spoofStringProperty("ro.product.odm.marketname", "REDMI K Pad", spoofOn))
        assertEquals("Xiaomi 14", PropertySpoofer.spoofStringProperty("ro.product.system_dlkm.marketname", "REDMI K Pad", spoofOn))

        assertNull(PropertySpoofer.spoofStringProperty("ro.product.device", "pipa", spoofOff))
        assertNull(PropertySpoofer.spoofStringProperty("ro.product.mod_device", "pipa_global", spoofOff))
        assertNull(PropertySpoofer.spoofStringProperty("ro.product.model", "23043RP34C", spoofOff))
        assertNull(PropertySpoofer.spoofStringProperty("ro.product.marketname", "Xiaomi Pad 6", spoofOff))

        // Unrelated properties pass through untouched
        assertNull(PropertySpoofer.spoofStringProperty("ro.miui.ui.version.name", "V816", spoofOn))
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
