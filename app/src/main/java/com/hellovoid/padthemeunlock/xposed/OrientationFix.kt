package com.hellovoid.padthemeunlock.xposed

import android.app.Activity
import android.app.Instrumentation
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.PersistableBundle
import android.util.Log
import com.hellovoid.padthemeunlock.config.HookSettings
import com.hellovoid.padthemeunlock.config.ModuleConfig
import io.github.libxposed.api.XposedModule
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean

internal object OrientationPolicy {
    const val SCREEN_ORIENTATION_UNSPECIFIED = -1
    const val SCREEN_ORIENTATION_PORTRAIT = 1
    const val SCREEN_ORIENTATION_SENSOR_PORTRAIT = 7
    const val SCREEN_ORIENTATION_REVERSE_PORTRAIT = 9
    const val SCREEN_ORIENTATION_USER_PORTRAIT = 12

    const val EXTRA_PROXY_TARGET = "com.hellovoid.padthemeunlock.EXTRA_PROXY_TARGET"
    const val STUB_TRANSLUCENT_ACTIVITY = "com.android.thememanager.activity.ai.AiRouterActivity"
    const val STUB_OPAQUE_ACTIVITY = "com.android.thememanager.activity.DebugActivity"

    private val PORTRAIT_LOCKED = setOf(
        SCREEN_ORIENTATION_PORTRAIT,
        SCREEN_ORIENTATION_SENSOR_PORTRAIT,
        SCREEN_ORIENTATION_REVERSE_PORTRAIT,
        SCREEN_ORIENTATION_USER_PORTRAIT,
    )

    private val TRANSLUCENT_PROXY_TARGETS = setOf(
        "com.android.thememanager.settings.ThemeAndWallpaperPickerSettingActivity",
        "com.android.thememanager.settings.AodThemeAndWallpaperPickerSettingActivity",
    )

    private val OPAQUE_PROXY_TARGETS = setOf(
        "com.android.thememanager.settings.ThemeAndWallpaperSettingActivity",
        "com.android.thememanager.settings.WallpaperTabActivity",
        "com.android.thememanager.activity.WallpaperDetailActivity",
        "com.android.thememanager.activity.WallpaperExternalListActivity",
        "com.android.thememanager.activity.WallpaperExternalPreviewActivity",
        "com.android.thememanager.settings.superwallpaper.activity.HomeWallpaperPreviewActivity",
        "com.android.thememanager.activity.LargeIconAllActivity",
        "com.android.thememanager.mine.remote.view.activity.MineRemotePackageLargeIconActivity",
    )

    /**
     * Rewrites portrait-locked orientation requests to UNSPECIFIED so phone Theme Store
     * activities follow the tablet's natural orientation/rotation policy.
     */
    fun rewriteRequestedOrientation(requestedOrientation: Int): Int? {
        return if (requestedOrientation in PORTRAIT_LOCKED) {
            SCREEN_ORIENTATION_UNSPECIFIED
        } else {
            null
        }
    }

    /**
     * Returns an existing UNSPECIFIED-orientation stub activity inside Theme Store matching
     * the target's translucency, so system_server opens it without forcing portrait rotation.
     */
    fun resolveProxyStub(targetClassName: String?): String? {
        if (targetClassName == null) return null
        return when (targetClassName) {
            in TRANSLUCENT_PROXY_TARGETS -> STUB_TRANSLUCENT_ACTIVITY
            in OPAQUE_PROXY_TARGETS -> STUB_OPAQUE_ACTIVITY
            else -> null
        }
    }

    fun isValidProxyTarget(targetClassName: String?): Boolean {
        return resolveProxyStub(targetClassName) != null
    }
}

internal fun XposedModule.hookPortraitOrientationUnlock(
    registry: HookRegistry,
    settingsProvider: () -> HookSettings,
) {
    val tag = "PadThemeUnlock"
    val loggedSet = AtomicBoolean(false)
    val loggedOnCreate = AtomicBoolean(false)
    val loggedProxy = AtomicBoolean(false)
    val stubAvailableCache = ConcurrentHashMap<String, Boolean>()

    fun isStubAvailable(context: Context, stubClassName: String): Boolean {
        return stubAvailableCache.getOrPut(stubClassName) {
            runCatching {
                context.packageManager.getActivityInfo(
                    ComponentName(ModuleConfig.TARGET_PACKAGE, stubClassName),
                    0,
                )
                true
            }.getOrDefault(false)
        }
    }

    // 1. Intercept outgoing starts inside Theme Store so portrait-locked wallpaper pages
    //    launch through an UNSPECIFIED-orientation stub instead of triggering a portrait flash.
    runCatching {
        val execMethods = Instrumentation::class.java.declaredMethods.filter { method ->
            method.name == "execStartActivity" &&
                method.parameterTypes.firstOrNull() == Context::class.java &&
                method.parameterTypes.any { it == Intent::class.java }
        }
        for (method in execMethods) {
            val intentIndex = method.parameterTypes.indexOfFirst { it == Intent::class.java }
            val hookId = HotReloadHelper.signatureId("theme.orientation.execStartActivity", method)
            registry.installOrReplace(hookId, method) { chain ->
                val settings = settingsProvider()
                if (!settings.enabled) return@installOrReplace chain.proceed()
                val context = chain.getArg(0) as? Context
                val intent = chain.getArg(intentIndex) as? Intent
                if (context != null && intent != null && !intent.hasExtra(OrientationPolicy.EXTRA_PROXY_TARGET)) {
                    val info = runCatching {
                        context.packageManager.resolveActivity(intent, 0)?.activityInfo
                    }.getOrNull()
                    val stub = if (
                        info != null &&
                        info.packageName == ModuleConfig.TARGET_PACKAGE &&
                        OrientationPolicy.rewriteRequestedOrientation(info.screenOrientation) != null
                    ) {
                        OrientationPolicy.resolveProxyStub(info.name)
                    } else {
                        null
                    }
                    if (info != null && stub != null && isStubAvailable(context, stub)) {
                        val proxied = Intent(intent).apply {
                            putExtra(OrientationPolicy.EXTRA_PROXY_TARGET, info.name)
                            component = ComponentName(ModuleConfig.TARGET_PACKAGE, stub)
                        }
                        val args = chain.args.toTypedArray()
                        args[intentIndex] = proxied
                        if (loggedProxy.compareAndSet(false, true)) {
                            log(Log.INFO, tag, "orientation proxy route: ${info.name} -> $stub")
                        } else if (settings.verboseLog) {
                            log(Log.DEBUG, tag, "orientation proxy route: ${info.name} -> $stub")
                        }
                        return@installOrReplace chain.proceed(args)
                    }
                }
                chain.proceed()
            }
        }
    }.onFailure {
        log(Log.WARN, tag, "hookPortraitOrientationUnlock execStartActivity failed", it)
    }

    // 2. Instantiate the real target Activity when launched via an UNSPECIFIED stub.
    runCatching {
        val newActivity = Instrumentation::class.java.getDeclaredMethod(
            "newActivity",
            ClassLoader::class.java,
            String::class.java,
            Intent::class.java,
        )
        registry.installOrReplace("theme.orientation.newActivity", newActivity) { chain ->
            val intent = chain.getArg(2) as? Intent
            val target = intent?.getStringExtra(OrientationPolicy.EXTRA_PROXY_TARGET)
            if (OrientationPolicy.isValidProxyTarget(target)) {
                val args = chain.args.toTypedArray()
                args[1] = target
                if (settingsProvider().verboseLog) {
                    log(Log.DEBUG, tag, "orientation proxy newActivity -> $target")
                }
                return@installOrReplace chain.proceed(args)
            }
            chain.proceed()
        }
    }.onFailure {
        log(Log.WARN, tag, "hookPortraitOrientationUnlock newActivity failed", it)
    }

    // 3. Restore the real target's theme and ComponentName right before Activity.onCreate runs.
    val componentField = runCatching {
        Activity::class.java.getDeclaredField("mComponent").apply { isAccessible = true }
    }.getOrNull()

    fun restoreProxyActivity(activity: Activity?) {
        val intent = activity?.intent ?: return
        val target = intent.getStringExtra(OrientationPolicy.EXTRA_PROXY_TARGET) ?: return
        if (!OrientationPolicy.isValidProxyTarget(target)) return
        intent.removeExtra(OrientationPolicy.EXTRA_PROXY_TARGET)
        val realComponent = ComponentName(ModuleConfig.TARGET_PACKAGE, target)
        intent.component = realComponent
        runCatching { componentField?.set(activity, realComponent) }
        runCatching {
            val targetInfo = activity.packageManager.getActivityInfo(realComponent, 0)
            if (targetInfo.themeResource != 0) {
                activity.setTheme(targetInfo.themeResource)
            }
        }.onFailure {
            log(Log.WARN, tag, "orientation proxy setTheme failed for $target", it)
        }
    }

    runCatching {
        val callOnCreate2 = Instrumentation::class.java.getDeclaredMethod(
            "callActivityOnCreate",
            Activity::class.java,
            Bundle::class.java,
        )
        val hookId = HotReloadHelper.signatureId("theme.orientation.callActivityOnCreate", callOnCreate2)
        registry.installOrReplace(hookId, callOnCreate2) { chain ->
            restoreProxyActivity(chain.getArg(0) as? Activity)
            chain.proceed()
        }
    }.onFailure {
        log(Log.WARN, tag, "hookPortraitOrientationUnlock callActivityOnCreate(2) failed", it)
    }

    runCatching {
        val callOnCreate3 = Instrumentation::class.java.getDeclaredMethod(
            "callActivityOnCreate",
            Activity::class.java,
            Bundle::class.java,
            PersistableBundle::class.java,
        )
        val hookId = HotReloadHelper.signatureId("theme.orientation.callActivityOnCreate", callOnCreate3)
        registry.installOrReplace(hookId, callOnCreate3) { chain ->
            restoreProxyActivity(chain.getArg(0) as? Activity)
            chain.proceed()
        }
    }.onFailure {
        log(Log.WARN, tag, "hookPortraitOrientationUnlock callActivityOnCreate(3) failed", it)
    }

    // 4. General fallback for runtime orientation calls and unproxied Theme Store activities.
    runCatching {
        val setRequestedOrientation = Activity::class.java.getDeclaredMethod(
            "setRequestedOrientation",
            Int::class.javaPrimitiveType,
        )
        registry.installOrReplace("theme.orientation.setRequestedOrientation", setRequestedOrientation) { chain ->
            val settings = settingsProvider()
            if (!settings.enabled) return@installOrReplace chain.proceed()
            val requested = chain.getArg(0) as? Int
            val rewritten = requested?.let { OrientationPolicy.rewriteRequestedOrientation(it) }
            if (rewritten != null) {
                if (loggedSet.compareAndSet(false, true)) {
                    val activityName = chain.thisObject?.javaClass?.simpleName ?: "Activity"
                    log(
                        Log.INFO,
                        tag,
                        "orientation unlock setRequestedOrientation($activityName): $requested -> $rewritten",
                    )
                } else if (settings.verboseLog) {
                    val activityName = chain.thisObject?.javaClass?.simpleName ?: "Activity"
                    log(
                        Log.DEBUG,
                        tag,
                        "orientation unlock setRequestedOrientation($activityName): $requested -> $rewritten",
                    )
                }
                chain.proceed(arrayOf(rewritten))
            } else {
                chain.proceed()
            }
        }
    }.onFailure {
        log(Log.WARN, tag, "hookPortraitOrientationUnlock setRequestedOrientation failed", it)
    }

    runCatching {
        val onCreate = Activity::class.java.getDeclaredMethod("onCreate", Bundle::class.java)
        registry.installOrReplace("theme.orientation.activityOnCreate", onCreate) { chain ->
            val settings = settingsProvider()
            if (!settings.enabled) return@installOrReplace chain.proceed()
            val activity = chain.thisObject as? Activity
            if (activity != null) {
                runCatching {
                    val current = activity.requestedOrientation
                    val rewritten = OrientationPolicy.rewriteRequestedOrientation(current)
                    if (rewritten != null) {
                        activity.requestedOrientation = rewritten
                        if (loggedOnCreate.compareAndSet(false, true)) {
                            log(
                                Log.INFO,
                                tag,
                                "orientation unlock onCreate(${activity.javaClass.simpleName}): $current -> $rewritten",
                            )
                        } else if (settings.verboseLog) {
                            log(
                                Log.DEBUG,
                                tag,
                                "orientation unlock onCreate(${activity.javaClass.simpleName}): $current -> $rewritten",
                            )
                        }
                    }
                }
            }
            chain.proceed()
        }
    }.onFailure {
        log(Log.WARN, tag, "hookPortraitOrientationUnlock onCreate failed", it)
    }
}
