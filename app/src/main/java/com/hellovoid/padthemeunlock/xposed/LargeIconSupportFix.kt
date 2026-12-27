package com.hellovoid.padthemeunlock.xposed

import android.content.ContentResolver
import android.net.Uri
import android.os.Bundle
import android.util.Log
import com.hellovoid.padthemeunlock.config.HookSettings
import io.github.libxposed.api.XposedInterface
import io.github.libxposed.api.XposedModule
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Pure Kotlin decision helper for Theme Store's `supportLargeIcon` query against
 * `content://com.miui.home.launcher.bigicon.iconsize`.
 */
object LargeIconSupportPolicy {
    const val ICON_SIZE_AUTHORITY = "com.miui.home.launcher.bigicon.iconsize"
    const val METHOD_SUPPORT_LARGE_ICON = "supportLargeIcon"
    const val KEY_SUPPORT_LARGE_ICON = "supportLargeIcon"
    const val KEY_LAUNCHER_MODE = "launcherMode"
    const val DEFAULT_LAUNCHER_MODE = "desktop"

    fun isSupportQuery(authority: String?, method: String?): Boolean {
        return authority == ICON_SIZE_AUTHORITY && method == METHOD_SUPPORT_LARGE_ICON
    }

    fun resolveLauncherMode(existingMode: String?): String {
        return existingMode?.trim().takeUnless { it.isNullOrEmpty() } ?: DEFAULT_LAUNCHER_MODE
    }

    fun needsPatch(currentSupported: Boolean, existingMode: String?): Boolean {
        return !currentSupported || existingMode.isNullOrBlank()
    }
}

/**
 * Hooks `ContentResolver.call(...)` inside `com.android.thememanager` so Theme Store
 * unlocks the Large Icon tab and pages even when the tablet launcher has not yet
 * reported `supportLargeIcon=true`.
 *
 * When the launcher itself returns `supportLargeIcon=true` and a non-blank `launcherMode`,
 * the original `Bundle` is returned untouched.
 */
internal fun XposedModule.hookLargeIconSupport(
    registry: HookRegistry,
    settingsProvider: () -> HookSettings,
) {
    val tag = "PadThemeUnlock"
    val loggedFirstInject = AtomicBoolean(false)

    val interceptor: (XposedInterface.Chain) -> Any? = { chain ->
        val arg0 = chain.getArg(0)
        val authority = (arg0 as? Uri)?.authority ?: (arg0 as? String)
        val method = chain.getArg(1) as? String

        if (!LargeIconSupportPolicy.isSupportQuery(authority, method)) {
            chain.proceed()
        } else {
            val settings = settingsProvider()
            if (!settings.enabled) {
                chain.proceed()
            } else {
                val original = runCatching { chain.proceed() as? Bundle }.getOrNull()
                val alreadySupported = original?.getBoolean(
                    LargeIconSupportPolicy.KEY_SUPPORT_LARGE_ICON,
                    false,
                ) == true
                val existingMode = original?.getString(LargeIconSupportPolicy.KEY_LAUNCHER_MODE)

                if (!LargeIconSupportPolicy.needsPatch(alreadySupported, existingMode)) {
                    original
                } else {
                    val patched = if (original != null) Bundle(original) else Bundle()
                    val mode = LargeIconSupportPolicy.resolveLauncherMode(existingMode)
                    patched.putBoolean(LargeIconSupportPolicy.KEY_SUPPORT_LARGE_ICON, true)
                    patched.putString(LargeIconSupportPolicy.KEY_LAUNCHER_MODE, mode)
                    val msg = "large icon support injected: supportLargeIcon=true, " +
                        "launcherMode=$mode (was supported=$alreadySupported, mode=$existingMode)"
                    if (loggedFirstInject.compareAndSet(false, true)) {
                        log(Log.INFO, tag, msg)
                    } else if (settings.verboseLog) {
                        log(Log.DEBUG, tag, msg)
                    }
                    patched
                }
            }
        }
    }

    runCatching {
        val resolverClass = ContentResolver::class.java
        val callUri = resolverClass.getDeclaredMethod(
            "call",
            Uri::class.java,
            String::class.java,
            String::class.java,
            Bundle::class.java,
        )
        val callAuthority = resolverClass.getDeclaredMethod(
            "call",
            String::class.java,
            String::class.java,
            String::class.java,
            Bundle::class.java,
        )
        registry.installOrReplace(
            HotReloadHelper.signatureId("theme.large_icon.content_resolver_call", callUri),
            callUri,
            interceptor,
        )
        registry.installOrReplace(
            HotReloadHelper.signatureId("theme.large_icon.content_resolver_call", callAuthority),
            callAuthority,
            interceptor,
        )
        if (settingsProvider().verboseLog) {
            log(Log.DEBUG, tag, "hooked ContentResolver.call x2 for large icon support")
        }
    }.onFailure {
        log(Log.ERROR, tag, "hookLargeIconSupport failed", it)
    }
}
