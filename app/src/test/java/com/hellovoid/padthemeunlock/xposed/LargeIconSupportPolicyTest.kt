package com.hellovoid.padthemeunlock.xposed

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LargeIconSupportPolicyTest {

    @Test
    fun isSupportQuery_matchesOnlyExactAuthorityAndMethod() {
        assertTrue(
            LargeIconSupportPolicy.isSupportQuery(
                "com.miui.home.launcher.bigicon.iconsize",
                "supportLargeIcon",
            ),
        )
        assertFalse(
            LargeIconSupportPolicy.isSupportQuery(
                "com.miui.home.launcher.bigicon.iconsize",
                "convertIconSize",
            ),
        )
        assertFalse(
            LargeIconSupportPolicy.isSupportQuery(
                "com.miui.home.launcher.bigicon.iconsize",
                "getIconLocation",
            ),
        )
        assertFalse(
            LargeIconSupportPolicy.isSupportQuery(
                "com.example.other",
                "supportLargeIcon",
            ),
        )
        assertFalse(LargeIconSupportPolicy.isSupportQuery(null, "supportLargeIcon"))
        assertFalse(
            LargeIconSupportPolicy.isSupportQuery(
                "com.miui.home.launcher.bigicon.iconsize",
                null,
            ),
        )
    }

    @Test
    fun resolveLauncherMode_preservesExistingOrFallsBackToDesktop() {
        assertEquals("drawer", LargeIconSupportPolicy.resolveLauncherMode("drawer"))
        assertEquals("desktop", LargeIconSupportPolicy.resolveLauncherMode("desktop"))
        assertEquals("drawer", LargeIconSupportPolicy.resolveLauncherMode("  drawer  "))
        assertEquals("desktop", LargeIconSupportPolicy.resolveLauncherMode(null))
        assertEquals("desktop", LargeIconSupportPolicy.resolveLauncherMode(""))
        assertEquals("desktop", LargeIconSupportPolicy.resolveLauncherMode("   "))
    }

    @Test
    fun needsPatch_passesThroughOnlyWhenSupportedAndModePresent() {
        assertFalse(LargeIconSupportPolicy.needsPatch(true, "drawer"))
        assertFalse(LargeIconSupportPolicy.needsPatch(true, "desktop"))
        assertTrue(LargeIconSupportPolicy.needsPatch(false, "desktop"))
        assertTrue(LargeIconSupportPolicy.needsPatch(false, null))
        assertTrue(LargeIconSupportPolicy.needsPatch(true, null))
        assertTrue(LargeIconSupportPolicy.needsPatch(true, ""))
        assertTrue(LargeIconSupportPolicy.needsPatch(true, "   "))
    }
}
