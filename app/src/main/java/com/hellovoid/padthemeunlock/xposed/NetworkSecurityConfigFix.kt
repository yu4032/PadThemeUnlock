package com.hellovoid.padthemeunlock.xposed

import android.content.Context
import android.content.pm.ApplicationInfo
import android.util.Log
import com.hellovoid.padthemeunlock.config.HookSettings
import com.hellovoid.padthemeunlock.config.ModuleConfig
import io.github.libxposed.api.XposedModule

/**
 * Pure Kotlin decision helper for resolving mismatched `networkSecurityConfigRes`
 * resource IDs caused by systemless bind-mount namespace divergence between
 * `system_server` / Theme Store and `com.android.providers.downloads`.
 */
object NetworkSecurityConfigResolver {

    const val EXPECTED_TYPE = "xml"
    const val EXPECTED_ENTRY = "network_security_config"

    /**
     * Returns the replacement resource ID when [configuredResId] does not point to
     * `xml/network_security_config` for [ModuleConfig.TARGET_PACKAGE], or null when
     * no rewrite is needed.
     */
    fun resolveFixedResourceId(
        packageName: String?,
        configuredResId: Int,
        resolvedType: String?,
        resolvedEntry: String?,
        fallbackByNameResId: Int,
    ): Int? {
        if (packageName != ModuleConfig.TARGET_PACKAGE) return null
        if (configuredResId == 0) return null
        if (resolvedType == EXPECTED_TYPE && resolvedEntry == EXPECTED_ENTRY) return null
        return fallbackByNameResId
    }
}

internal fun XposedModule.hookDownloadsNetworkSecurityConfig(
    classLoader: ClassLoader,
    registry: HookRegistry,
    settingsProvider: () -> HookSettings,
) {
    val tag = "PadThemeUnlock"
    runCatching {
        val mcsClass = runCatching {
            Class.forName("android.security.net.config.ManifestConfigSource", false, classLoader)
        }.getOrNull() ?: Class.forName("android.security.net.config.ManifestConfigSource")

        val ctor = mcsClass.getDeclaredConstructor(Context::class.java)
        val appInfoField = mcsClass.declaredFields.firstOrNull {
            it.name == "mApplicationInfo" && it.type == ApplicationInfo::class.java
        }?.apply { isAccessible = true }
        val legacyConfigIdField = mcsClass.declaredFields.firstOrNull {
            it.name == "mConfigResourceId" && it.type == Int::class.javaPrimitiveType
        }?.apply { isAccessible = true }
        val nscResField = ApplicationInfo::class.java.declaredFields.firstOrNull {
            it.name == "networkSecurityConfigRes" && it.type == Int::class.javaPrimitiveType
        }?.apply { isAccessible = true }

        if (nscResField == null && legacyConfigIdField == null) {
            log(Log.WARN, tag, "ManifestConfigSource hook skipped: no config resId field found")
            return
        }

        registry.installOrReplace("downloads.manifest_config_source.ctor", ctor) { chain ->
            val result = chain.proceed()
            val settings = settingsProvider()
            if (!settings.enabled) return@installOrReplace result
            val pkgContext = chain.getArg(0) as? Context ?: return@installOrReplace result
            if (pkgContext.packageName != ModuleConfig.TARGET_PACKAGE) return@installOrReplace result
            val instance = chain.thisObject ?: return@installOrReplace result

            val appInfo = appInfoField?.get(instance) as? ApplicationInfo
            val fromAppInfo = if (appInfo != null && nscResField != null) {
                nscResField.getInt(appInfo)
            } else {
                0
            }
            val configuredResId = if (fromAppInfo != 0) {
                fromAppInfo
            } else {
                legacyConfigIdField?.getInt(instance) ?: 0
            }
            if (configuredResId == 0) return@installOrReplace result

            val res = pkgContext.resources
            val typeName = runCatching { res.getResourceTypeName(configuredResId) }.getOrNull()
            val entryName = runCatching { res.getResourceEntryName(configuredResId) }.getOrNull()
            val byNameResId = runCatching {
                res.getIdentifier(
                    NetworkSecurityConfigResolver.EXPECTED_ENTRY,
                    NetworkSecurityConfigResolver.EXPECTED_TYPE,
                    ModuleConfig.TARGET_PACKAGE,
                )
            }.getOrDefault(0)

            val fixedResId = NetworkSecurityConfigResolver.resolveFixedResourceId(
                packageName = pkgContext.packageName,
                configuredResId = configuredResId,
                resolvedType = typeName,
                resolvedEntry = entryName,
                fallbackByNameResId = byNameResId,
            )

            if (fixedResId != null) {
                if (appInfo != null && nscResField != null) {
                    nscResField.setInt(appInfo, fixedResId)
                }
                if (legacyConfigIdField != null) {
                    legacyConfigIdField.setInt(instance, fixedResId)
                }
                log(
                    Log.INFO,
                    tag,
                    "DownloadProvider ManifestConfigSource resId mismatch for ${ModuleConfig.TARGET_PACKAGE}: " +
                        "0x${configuredResId.toString(16)} ($typeName/$entryName) -> 0x${fixedResId.toString(16)}",
                )
            } else if (settings.verboseLog) {
                log(
                    Log.DEBUG,
                    tag,
                    "DownloadProvider ManifestConfigSource ok for ${ModuleConfig.TARGET_PACKAGE}: " +
                        "0x${configuredResId.toString(16)} ($typeName/$entryName)",
                )
            }
            result
        }
        log(Log.INFO, tag, "hooked ManifestConfigSource for ${ModuleConfig.DOWNLOADS_PACKAGE}")
    }.onFailure {
        log(Log.WARN, tag, "hookDownloadsNetworkSecurityConfig failed: ${it.message}", it)
    }
}
