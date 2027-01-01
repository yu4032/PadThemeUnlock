package com.hellovoid.padthemeunlock.xposed

import android.app.Activity
import android.app.Application
import android.app.Instrumentation
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.os.PersistableBundle
import android.util.Log
import com.hellovoid.padthemeunlock.config.HookSettings
import com.hellovoid.padthemeunlock.config.ModuleConfig
import io.github.libxposed.api.XposedModule
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

internal data class StubCandidate(
    val name: String,
    val screenOrientation: Int,
    val launchMode: Int,
    val configChanges: Int,
    val isTranslucent: Boolean,
    val exported: Boolean,
    val enabled: Boolean,
    val sameProcess: Boolean,
)

internal data class ResolvedStubs(
    val opaqueNoRelaunch: String? = null,
    val opaqueFallback: String? = null,
    val translucentNoRelaunch: String? = null,
    val translucentFallback: String? = null,
) {
    fun pick(isTranslucent: Boolean): String? = if (isTranslucent) {
        translucentNoRelaunch ?: translucentFallback
    } else {
        opaqueNoRelaunch ?: opaqueFallback
    }

    fun isStub(name: String?): Boolean {
        if (name.isNullOrEmpty()) return false
        return name == opaqueNoRelaunch ||
            name == opaqueFallback ||
            name == translucentNoRelaunch ||
            name == translucentFallback
    }

    fun isNoRelaunchStub(name: String?): Boolean {
        if (name.isNullOrEmpty()) return false
        return name == opaqueNoRelaunch || name == translucentNoRelaunch
    }
}

internal object OrientationPolicy {
    const val SCREEN_ORIENTATION_UNSPECIFIED = -1
    const val SCREEN_ORIENTATION_PORTRAIT = 1
    const val SCREEN_ORIENTATION_SENSOR_PORTRAIT = 7
    const val SCREEN_ORIENTATION_REVERSE_PORTRAIT = 9
    const val SCREEN_ORIENTATION_USER_PORTRAIT = 12

    const val CONFIG_ROTATION_NO_RELAUNCH =
        ActivityInfo.CONFIG_ORIENTATION or ActivityInfo.CONFIG_SCREEN_SIZE
    private const val CONFIG_LAYOUT_SCORE_MASK =
        ActivityInfo.CONFIG_ORIENTATION or
            ActivityInfo.CONFIG_SCREEN_SIZE or
            ActivityInfo.CONFIG_SCREEN_LAYOUT or
            ActivityInfo.CONFIG_SMALLEST_SCREEN_SIZE

    const val EXTRA_PROXY_TARGET = "com.hellovoid.padthemeunlock.EXTRA_PROXY_TARGET"
    const val EXTRA_BOUNCE_TARGET = "com.hellovoid.padthemeunlock.EXTRA_BOUNCE_TARGET"

    private val PREFERRED_OPAQUE_NO_RELAUNCH = listOf(
        "com.mibi.sdk.web.MibiWebActivity",
    )
    private val PREFERRED_OPAQUE_FALLBACK = listOf(
        "com.android.thememanager.activity.DebugActivity",
    )
    private val PREFERRED_TRANSLUCENT = listOf(
        "com.android.thememanager.activity.ai.AiRouterActivity",
    )

    private val PORTRAIT_LOCKED = setOf(
        SCREEN_ORIENTATION_PORTRAIT,
        SCREEN_ORIENTATION_SENSOR_PORTRAIT,
        SCREEN_ORIENTATION_REVERSE_PORTRAIT,
        SCREEN_ORIENTATION_USER_PORTRAIT,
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
     * Dynamically selects the best UNSPECIFIED + standard-launchMode + same-process stubs
     * from a target package's manifest activities, preferring stubs that declare
     * `orientation|screenSize` in `configChanges` so rotation never recreates the Activity.
     */
    fun selectBestStubs(
        candidates: Iterable<StubCandidate>,
        requireExported: Boolean = false,
    ): ResolvedStubs {
        val eligible = candidates.filter { c ->
            c.enabled &&
                c.sameProcess &&
                c.launchMode == ActivityInfo.LAUNCH_MULTIPLE &&
                c.screenOrientation == SCREEN_ORIENTATION_UNSPECIFIED &&
                (!requireExported || c.exported)
        }

        fun pickBest(
            pool: List<StubCandidate>,
            preferredOrder: List<String>,
        ): String? {
            if (pool.isEmpty()) return null
            return pool.sortedWith(
                compareBy<StubCandidate>(
                    { c ->
                        val idx = preferredOrder.indexOf(c.name)
                        if (idx >= 0) idx else Int.MAX_VALUE
                    },
                    { c -> -Integer.bitCount(c.configChanges and CONFIG_LAYOUT_SCORE_MASK) },
                    { c -> if (c.exported) 0 else 1 },
                    { c -> c.name },
                ),
            ).first().name
        }

        val opaque = eligible.filter { !it.isTranslucent }
        val translucent = eligible.filter { it.isTranslucent }

        val opaqueNoRelaunch = pickBest(
            opaque.filter { (it.configChanges and CONFIG_ROTATION_NO_RELAUNCH) == CONFIG_ROTATION_NO_RELAUNCH },
            PREFERRED_OPAQUE_NO_RELAUNCH,
        )
        val opaqueFallback = pickBest(opaque, PREFERRED_OPAQUE_FALLBACK)
        val translucentNoRelaunch = pickBest(
            translucent.filter { (it.configChanges and CONFIG_ROTATION_NO_RELAUNCH) == CONFIG_ROTATION_NO_RELAUNCH },
            PREFERRED_TRANSLUCENT,
        )
        val translucentFallback = pickBest(translucent, PREFERRED_TRANSLUCENT)

        return ResolvedStubs(
            opaqueNoRelaunch = opaqueNoRelaunch,
            opaqueFallback = opaqueFallback,
            translucentNoRelaunch = translucentNoRelaunch,
            translucentFallback = translucentFallback,
        )
    }

    fun isProxyableTarget(
        targetClassName: String?,
        launchMode: Int,
        sameProcess: Boolean,
        stubs: ResolvedStubs,
        declaredActivities: Set<String>?,
    ): Boolean {
        if (targetClassName.isNullOrEmpty() || !sameProcess) return false
        if (launchMode == ActivityInfo.LAUNCH_SINGLE_INSTANCE) return false
        if (stubs.isStub(targetClassName)) return false
        return declaredActivities == null || targetClassName in declaredActivities
    }
}

internal data class ThemeManifestCatalog(
    val stubs: ResolvedStubs,
    val exportedStubs: ResolvedStubs,
    val homeActivityName: String?,
    val declaredActivities: Set<String>,
)

internal object ThemeManifestScanner {
    fun isActivityTranslucent(context: Context, themeRes: Int): Boolean {
        if (themeRes == 0) return false
        return runCatching {
            val attrs = intArrayOf(
                android.R.attr.windowIsTranslucent,
                android.R.attr.windowIsFloating,
            )
            val targetContext = if (context.packageName == ModuleConfig.TARGET_PACKAGE) {
                context
            } else {
                context.createPackageContext(ModuleConfig.TARGET_PACKAGE, 0)
            }
            val ta = targetContext.theme.obtainStyledAttributes(themeRes, attrs)
            try {
                ta.getBoolean(0, false) || ta.getBoolean(1, false)
            } finally {
                ta.recycle()
            }
        }.getOrDefault(false)
    }

    fun scan(context: Context): ThemeManifestCatalog? {
        return runCatching {
            val pm = context.packageManager
            val pkgInfo = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.getPackageInfo(
                    ModuleConfig.TARGET_PACKAGE,
                    PackageManager.PackageInfoFlags.of(PackageManager.GET_ACTIVITIES.toLong()),
                )
            } else {
                @Suppress("DEPRECATION")
                pm.getPackageInfo(ModuleConfig.TARGET_PACKAGE, PackageManager.GET_ACTIVITIES)
            }
            val mainProcess = pkgInfo.applicationInfo?.processName ?: ModuleConfig.TARGET_PACKAGE
            val activities = pkgInfo.activities.orEmpty()
            val declared = HashSet<String>(activities.size)
            val candidates = ArrayList<StubCandidate>(activities.size)

            for (info in activities) {
                val name = info.name ?: continue
                declared.add(name)
                val sameProcess = info.processName.isNullOrEmpty() || info.processName == mainProcess
                if (
                    info.enabled &&
                    sameProcess &&
                    info.launchMode == ActivityInfo.LAUNCH_MULTIPLE &&
                    info.screenOrientation == OrientationPolicy.SCREEN_ORIENTATION_UNSPECIFIED
                ) {
                    candidates.add(
                        StubCandidate(
                            name = name,
                            screenOrientation = info.screenOrientation,
                            launchMode = info.launchMode,
                            configChanges = info.configChanges,
                            isTranslucent = isActivityTranslucent(context, info.themeResource),
                            exported = info.exported,
                            enabled = info.enabled,
                            sameProcess = sameProcess,
                        ),
                    )
                }
            }

            val homeActivity = runCatching {
                pm.getLaunchIntentForPackage(ModuleConfig.TARGET_PACKAGE)?.component?.className
            }.getOrNull()

            ThemeManifestCatalog(
                stubs = OrientationPolicy.selectBestStubs(candidates, requireExported = false),
                exportedStubs = OrientationPolicy.selectBestStubs(candidates, requireExported = true),
                homeActivityName = homeActivity,
                declaredActivities = declared,
            )
        }.getOrNull()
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
    val loggedCatalog = AtomicBoolean(false)
    val translucentCache = ConcurrentHashMap<String, Boolean>()

    val cachedCatalog = AtomicReference<ThemeManifestCatalog?>(null)

    fun resolveCurrentApplication(): Context? {
        return runCatching {
            val atClass = Class.forName("android.app.ActivityThread")
            atClass.getDeclaredMethod("currentApplication").invoke(null) as? Context
        }.getOrNull()
    }

    fun getCatalog(context: Context? = null): ThemeManifestCatalog? {
        cachedCatalog.get()?.let { return it }
        val ctx = context ?: resolveCurrentApplication() ?: return null
        val scanned = ThemeManifestScanner.scan(ctx) ?: return null
        cachedCatalog.set(scanned)
        if (loggedCatalog.compareAndSet(false, true)) {
            log(
                Log.INFO,
                tag,
                "orientation dynamic catalog: home=${scanned.homeActivityName}, " +
                    "opaque=${scanned.stubs.opaqueNoRelaunch ?: scanned.stubs.opaqueFallback}, " +
                    "translucent=${scanned.stubs.translucentNoRelaunch ?: scanned.stubs.translucentFallback}, " +
                    "activities=${scanned.declaredActivities.size}",
            )
        }
        return scanned
    }

    fun isActivityTranslucentCached(context: Context, info: ActivityInfo): Boolean {
        return translucentCache.getOrPut(info.name) {
            ThemeManifestScanner.isActivityTranslucent(context, info.themeResource)
        }
    }

    // Warm the dynamic manifest catalog as early as Application.onCreate so cold-start
    // newActivity already knows the dynamic home Activity and best no-relaunch stubs.
    runCatching {
        val appOnCreate = Application::class.java.getDeclaredMethod("onCreate")
        registry.installOrReplace("theme.orientation.appOnCreate", appOnCreate) { chain ->
            val result = chain.proceed()
            (chain.thisObject as? Context)?.let { getCatalog(it) }
            result
        }
    }.onFailure {
        log(Log.WARN, tag, "hookPortraitOrientationUnlock Application.onCreate failed", it)
    }

    // 1. Intercept outgoing starts inside Theme Store so ANY same-process portrait-locked
    //    activity launches through an UNSPECIFIED + orientation|screenSize stub instead of
    //    triggering a portrait->landscape flash or recreating on rotation.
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
                    val catalog = getCatalog(context)
                    val info = runCatching {
                        context.packageManager.resolveActivity(intent, 0)?.activityInfo
                    }.getOrNull()
                    if (
                        catalog != null &&
                        info != null &&
                        info.packageName == ModuleConfig.TARGET_PACKAGE &&
                        OrientationPolicy.rewriteRequestedOrientation(info.screenOrientation) != null
                    ) {
                        val sameProcess = info.processName.isNullOrEmpty() ||
                            info.processName == context.applicationInfo.processName
                        if (
                            OrientationPolicy.isProxyableTarget(
                                targetClassName = info.name,
                                launchMode = info.launchMode,
                                sameProcess = sameProcess,
                                stubs = catalog.stubs,
                                declaredActivities = catalog.declaredActivities,
                            )
                        ) {
                            val stub = catalog.stubs.pick(isActivityTranslucentCached(context, info))
                            if (stub != null) {
                                val proxied = Intent(intent).apply {
                                    putExtra(OrientationPolicy.EXTRA_PROXY_TARGET, info.name)
                                    component = ComponentName(ModuleConfig.TARGET_PACKAGE, stub)
                                    when (info.launchMode) {
                                        ActivityInfo.LAUNCH_SINGLE_TOP -> addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP)
                                        ActivityInfo.LAUNCH_SINGLE_TASK ->
                                            addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                                    }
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
                    }
                }
                chain.proceed()
            }
        }
    }.onFailure {
        log(Log.WARN, tag, "hookPortraitOrientationUnlock execStartActivity failed", it)
    }

    // 2. Instantiate the real target Activity when launched via an UNSPECIFIED stub,
    //    or bounce direct external launches of the dynamic launcher Home Activity into
    //    an opaque no-relaunch stub via a lightweight bare Activity trampoline.
    runCatching {
        val newActivity = Instrumentation::class.java.getDeclaredMethod(
            "newActivity",
            ClassLoader::class.java,
            String::class.java,
            Intent::class.java,
        )
        registry.installOrReplace("theme.orientation.newActivity", newActivity) { chain ->
            val settings = settingsProvider()
            val className = chain.getArg(1) as? String
            val intent = chain.getArg(2) as? Intent
            val catalog = getCatalog()
            val target = intent?.getStringExtra(OrientationPolicy.EXTRA_PROXY_TARGET)
            val homeActivity = catalog?.homeActivityName

            if (
                settings.enabled &&
                intent != null &&
                catalog != null &&
                homeActivity != null &&
                catalog.stubs.opaqueNoRelaunch != null &&
                !intent.hasExtra(OrientationPolicy.EXTRA_BOUNCE_TARGET) &&
                (
                    (className == homeActivity && target == null) ||
                        (target == homeActivity && !catalog.stubs.isNoRelaunchStub(className))
                    )
            ) {
                intent.removeExtra(OrientationPolicy.EXTRA_PROXY_TARGET)
                intent.putExtra(OrientationPolicy.EXTRA_BOUNCE_TARGET, homeActivity)
                if (settings.verboseLog) {
                    log(Log.DEBUG, tag, "orientation home trampoline -> $homeActivity")
                }
                return@installOrReplace Activity()
            }

            if (
                target != null &&
                catalog != null &&
                target in catalog.declaredActivities &&
                !catalog.stubs.isStub(target)
            ) {
                val args = chain.args.toTypedArray()
                args[1] = target
                if (settings.verboseLog) {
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
        val catalog = getCatalog(activity) ?: return
        if (target !in catalog.declaredActivities || catalog.stubs.isStub(target)) return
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
            val activity = chain.thisObject as? Activity
            val bounceTarget = activity?.intent?.getStringExtra(OrientationPolicy.EXTRA_BOUNCE_TARGET)
            if (activity != null && bounceTarget != null && activity.javaClass == Activity::class.java) {
                val result = chain.proceed()
                val bounceStub = getCatalog(activity)?.stubs?.opaqueNoRelaunch
                val forwarded = Intent(activity.intent).apply {
                    removeExtra(OrientationPolicy.EXTRA_BOUNCE_TARGET)
                    if (bounceStub != null) {
                        component = ComponentName(ModuleConfig.TARGET_PACKAGE, bounceStub)
                        putExtra(OrientationPolicy.EXTRA_PROXY_TARGET, bounceTarget)
                        addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                    } else {
                        component = ComponentName(ModuleConfig.TARGET_PACKAGE, bounceTarget)
                    }
                }
                runCatching {
                    activity.startActivity(forwarded)
                    if (settings.verboseLog) {
                        log(Log.DEBUG, tag, "orientation home bounce: $bounceTarget -> ${bounceStub ?: "direct"}")
                    }
                }.onFailure {
                    log(Log.WARN, tag, "orientation home bounce failed for $bounceTarget", it)
                }
                activity.finish()
                @Suppress("DEPRECATION")
                activity.overridePendingTransition(0, 0)
                return@installOrReplace result
            }
            if (!settings.enabled) return@installOrReplace chain.proceed()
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
