package com.hellovoid.padthemeunlock.xposed

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class OrientationPolicyTest {

    @Test
    fun rewriteRequestedOrientation_unlocksAllPortraitLocks() {
        assertEquals(
            OrientationPolicy.SCREEN_ORIENTATION_UNSPECIFIED,
            OrientationPolicy.rewriteRequestedOrientation(1),
        )
        assertEquals(
            OrientationPolicy.SCREEN_ORIENTATION_UNSPECIFIED,
            OrientationPolicy.rewriteRequestedOrientation(7),
        )
        assertEquals(
            OrientationPolicy.SCREEN_ORIENTATION_UNSPECIFIED,
            OrientationPolicy.rewriteRequestedOrientation(9),
        )
        assertEquals(
            OrientationPolicy.SCREEN_ORIENTATION_UNSPECIFIED,
            OrientationPolicy.rewriteRequestedOrientation(12),
        )
    }

    @Test
    fun rewriteRequestedOrientation_preservesNonPortraitValues() {
        for (orientation in listOf(-1, 0, 2, 3, 4, 6, 10, 13, 14)) {
            assertNull(
                "Expected null for orientation=$orientation",
                OrientationPolicy.rewriteRequestedOrientation(orientation),
            )
        }
    }

    @Test
    fun resolveProxyStub_mapsWallpaperActivitiesToMatchingStub() {
        assertEquals(
            OrientationPolicy.STUB_TRANSLUCENT_ACTIVITY,
            OrientationPolicy.resolveProxyStub(
                "com.android.thememanager.settings.ThemeAndWallpaperPickerSettingActivity",
            ),
        )
        assertEquals(
            OrientationPolicy.STUB_OPAQUE_ACTIVITY,
            OrientationPolicy.resolveProxyStub(
                "com.android.thememanager.activity.WallpaperDetailActivity",
            ),
        )
        assertEquals(
            OrientationPolicy.STUB_OPAQUE_ACTIVITY,
            OrientationPolicy.resolveProxyStub(
                "com.android.thememanager.settings.ThemeAndWallpaperSettingActivity",
            ),
        )
        assertEquals(
            OrientationPolicy.STUB_OPAQUE_ACTIVITY,
            OrientationPolicy.resolveProxyStub(
                "com.android.thememanager.activity.LargeIconAllActivity",
            ),
        )
        assertEquals(
            OrientationPolicy.STUB_OPAQUE_ACTIVITY,
            OrientationPolicy.resolveProxyStub(
                "com.android.thememanager.mine.remote.view.activity.MineRemotePackageLargeIconActivity",
            ),
        )
        assertNull(OrientationPolicy.resolveProxyStub("com.example.OtherActivity"))
        assertNull(OrientationPolicy.resolveProxyStub(null))

        assertTrue(
            OrientationPolicy.isValidProxyTarget(
                "com.android.thememanager.settings.ThemeAndWallpaperPickerSettingActivity",
            ),
        )
        assertFalse(OrientationPolicy.isValidProxyTarget("com.example.OtherActivity"))
        assertFalse(OrientationPolicy.isValidProxyTarget(null))
    }
}
