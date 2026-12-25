package com.hellovoid.padthemeunlock.xposed

import com.hellovoid.padthemeunlock.config.ModuleConfig
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Test

class HookRegistryTest {

    @Test
    fun signatureId_distinguishesOverloads() {
        val sub1 = String::class.java.getDeclaredMethod("substring", Int::class.javaPrimitiveType)
        val sub2 = String::class.java.getDeclaredMethod(
            "substring",
            Int::class.javaPrimitiveType,
            Int::class.javaPrimitiveType,
        )

        val id1 = HotReloadHelper.signatureId("test.sub", sub1)
        val id2 = HotReloadHelper.signatureId("test.sub", sub2)

        assertEquals("test.sub(int)", id1)
        assertEquals("test.sub(int,int)", id2)
        assertNotEquals(id1, id2)
        assertEquals(id1, HotReloadHelper.signatureId("test.sub", sub1))
    }

    @Test
    fun inferPackageFromProcessName_mapsAllScopesAndSubprocesses() {
        assertEquals(
            ModuleConfig.TARGET_PACKAGE,
            HotReloadHelper.inferPackageFromProcessName("com.android.thememanager"),
        )
        assertEquals(
            ModuleConfig.TARGET_PACKAGE,
            HotReloadHelper.inferPackageFromProcessName("com.android.thememanager:remote"),
        )
        assertEquals(
            ModuleConfig.ASSISTANT_PACKAGE,
            HotReloadHelper.inferPackageFromProcessName("com.miui.personalassistant"),
        )
        assertEquals(
            ModuleConfig.ASSISTANT_PACKAGE,
            HotReloadHelper.inferPackageFromProcessName("com.miui.personalassistant:widget"),
        )
        assertEquals(
            ModuleConfig.DOWNLOADS_PACKAGE,
            HotReloadHelper.inferPackageFromProcessName("com.android.providers.downloads"),
        )
        assertEquals(
            ModuleConfig.DOWNLOADS_PACKAGE,
            HotReloadHelper.inferPackageFromProcessName("android.process.media"),
        )
        assertEquals(
            ModuleConfig.DOWNLOADS_PACKAGE,
            HotReloadHelper.inferPackageFromProcessName("com.android.providers.downloads:ui"),
        )
        assertNull(HotReloadHelper.inferPackageFromProcessName("com.example.other"))
        assertNull(HotReloadHelper.inferPackageFromProcessName(""))
        assertNull(HotReloadHelper.inferPackageFromProcessName(null))
    }
}
