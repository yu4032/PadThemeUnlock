package com.hellovoid.padthemeunlock.xposed

import android.content.pm.ActivityInfo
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
    fun selectBestStubs_prefersNoRelaunchAndSupportsUnknownRenamedStubs() {
        val candidates = listOf(
            StubCandidate(
                name = "com.future.theme.OpaqueNoConfig",
                screenOrientation = OrientationPolicy.SCREEN_ORIENTATION_UNSPECIFIED,
                launchMode = ActivityInfo.LAUNCH_MULTIPLE,
                configChanges = 0,
                isTranslucent = false,
                exported = true,
                enabled = true,
                sameProcess = true,
            ),
            StubCandidate(
                name = "com.future.theme.OpaqueBest",
                screenOrientation = OrientationPolicy.SCREEN_ORIENTATION_UNSPECIFIED,
                launchMode = ActivityInfo.LAUNCH_MULTIPLE,
                configChanges = OrientationPolicy.CONFIG_ROTATION_NO_RELAUNCH,
                isTranslucent = false,
                exported = false,
                enabled = true,
                sameProcess = true,
            ),
            StubCandidate(
                name = "com.future.theme.TranslucentBest",
                screenOrientation = OrientationPolicy.SCREEN_ORIENTATION_UNSPECIFIED,
                launchMode = ActivityInfo.LAUNCH_MULTIPLE,
                configChanges = OrientationPolicy.CONFIG_ROTATION_NO_RELAUNCH,
                isTranslucent = true,
                exported = true,
                enabled = true,
                sameProcess = true,
            ),
            StubCandidate(
                name = "com.future.theme.WrongProcess",
                screenOrientation = OrientationPolicy.SCREEN_ORIENTATION_UNSPECIFIED,
                launchMode = ActivityInfo.LAUNCH_MULTIPLE,
                configChanges = 0x0d80,
                isTranslucent = false,
                exported = true,
                enabled = true,
                sameProcess = false,
            ),
            StubCandidate(
                name = "com.future.theme.SingleTask",
                screenOrientation = OrientationPolicy.SCREEN_ORIENTATION_UNSPECIFIED,
                launchMode = ActivityInfo.LAUNCH_SINGLE_TASK,
                configChanges = 0x0d80,
                isTranslucent = false,
                exported = true,
                enabled = true,
                sameProcess = true,
            ),
        )

        val internal = OrientationPolicy.selectBestStubs(candidates, requireExported = false)
        assertEquals("com.future.theme.OpaqueBest", internal.pick(isTranslucent = false))
        assertEquals("com.future.theme.TranslucentBest", internal.pick(isTranslucent = true))
        assertTrue(internal.isNoRelaunchStub("com.future.theme.OpaqueBest"))
        assertFalse(internal.isNoRelaunchStub("com.future.theme.OpaqueNoConfig"))

        val exported = OrientationPolicy.selectBestStubs(candidates, requireExported = true)
        assertEquals("com.future.theme.OpaqueNoConfig", exported.pick(isTranslucent = false))
        assertEquals("com.future.theme.TranslucentBest", exported.pick(isTranslucent = true))

        val declared = setOf(
            "com.future.theme.HomeActivity",
            "com.future.theme.OpaqueBest",
            "com.future.theme.TranslucentBest",
        )
        assertTrue(
            OrientationPolicy.isProxyableTarget(
                targetClassName = "com.future.theme.HomeActivity",
                launchMode = ActivityInfo.LAUNCH_SINGLE_TOP,
                sameProcess = true,
                stubs = internal,
                declaredActivities = declared,
            ),
        )
        assertFalse(
            OrientationPolicy.isProxyableTarget(
                targetClassName = "com.future.theme.OpaqueBest",
                launchMode = ActivityInfo.LAUNCH_MULTIPLE,
                sameProcess = true,
                stubs = internal,
                declaredActivities = declared,
            ),
        )
        assertFalse(
            OrientationPolicy.isProxyableTarget(
                targetClassName = "com.future.theme.HomeActivity",
                launchMode = ActivityInfo.LAUNCH_SINGLE_INSTANCE,
                sameProcess = true,
                stubs = internal,
                declaredActivities = declared,
            ),
        )
        assertFalse(
            OrientationPolicy.isProxyableTarget(
                targetClassName = "com.evil.InjectedActivity",
                launchMode = ActivityInfo.LAUNCH_MULTIPLE,
                sameProcess = true,
                stubs = internal,
                declaredActivities = declared,
            ),
        )
    }
}
