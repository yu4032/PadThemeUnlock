package com.hellovoid.padthemeunlock.xposed

import com.hellovoid.padthemeunlock.config.ModuleConfig
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class NetworkSecurityConfigResolverTest {

    @Test
    fun resolveFixedResourceId_rewritesMismatchedEntry() {
        val result = NetworkSecurityConfigResolver.resolveFixedResourceId(
            packageName = ModuleConfig.TARGET_PACKAGE,
            configuredResId = 0x7f15000b,
            resolvedType = "xml",
            resolvedEntry = "my_backup_rules",
            fallbackByNameResId = 0x7f15000c,
        )
        assertEquals(0x7f15000c, result)
    }

    @Test
    fun resolveFixedResourceId_rewritesWhenResourceNotFound() {
        val result = NetworkSecurityConfigResolver.resolveFixedResourceId(
            packageName = ModuleConfig.TARGET_PACKAGE,
            configuredResId = 0x7f15000b,
            resolvedType = null,
            resolvedEntry = null,
            fallbackByNameResId = 0x7f15000c,
        )
        assertEquals(0x7f15000c, result)
    }

    @Test
    fun resolveFixedResourceId_fallsBackToDefaultConfigWhenMissingByName() {
        val result = NetworkSecurityConfigResolver.resolveFixedResourceId(
            packageName = ModuleConfig.TARGET_PACKAGE,
            configuredResId = 0x7f15000b,
            resolvedType = "xml",
            resolvedEntry = "my_backup_rules",
            fallbackByNameResId = 0,
        )
        assertEquals(0, result)
    }

    @Test
    fun resolveFixedResourceId_noopWhenAlreadyMatching() {
        assertNull(
            NetworkSecurityConfigResolver.resolveFixedResourceId(
                packageName = ModuleConfig.TARGET_PACKAGE,
                configuredResId = 0x7f15000b,
                resolvedType = "xml",
                resolvedEntry = "network_security_config",
                fallbackByNameResId = 0x7f15000b,
            ),
        )
    }

    @Test
    fun resolveFixedResourceId_noopForOtherPackagesOrZeroId() {
        assertNull(
            NetworkSecurityConfigResolver.resolveFixedResourceId(
                packageName = "com.example.app",
                configuredResId = 0x7f15000b,
                resolvedType = "xml",
                resolvedEntry = "my_backup_rules",
                fallbackByNameResId = 0x7f15000c,
            ),
        )
        assertNull(
            NetworkSecurityConfigResolver.resolveFixedResourceId(
                packageName = ModuleConfig.TARGET_PACKAGE,
                configuredResId = 0,
                resolvedType = null,
                resolvedEntry = null,
                fallbackByNameResId = 0x7f15000c,
            ),
        )
    }
}
