package com.hellovoid.padthemeunlock.xposed

import android.app.Activity
import android.app.Application
import android.content.Context
import android.content.pm.ApplicationInfo
import android.os.Build
import android.os.Bundle
import android.util.Log
import com.hellovoid.padthemeunlock.config.HookSettings
import com.hellovoid.padthemeunlock.config.ModuleConfig
import io.github.libxposed.api.XposedModule
import io.github.libxposed.api.XposedModuleInterface
import java.lang.reflect.Method
import java.lang.reflect.Modifier
import java.util.concurrent.atomic.AtomicBoolean
import org.json.JSONObject
import org.luckypray.dexkit.DexKitBridge

class HookEntry : XposedModule() {

    companion object {
        private const val TAG = "PadThemeUnlock"
        private val installedForTarget = AtomicBoolean(false)
        private val installedForAssistant = AtomicBoolean(false)
        private val installedForDownloads = AtomicBoolean(false)
        private val installedDeviceHelper = AtomicBoolean(false)
        private val installedWallpaperUrlHook = AtomicBoolean(false)
        private val installedGlideFallbackHook = AtomicBoolean(false)
        private val loggedVerification = AtomicBoolean(false)
    }

    override fun onPackageLoaded(param: XposedModuleInterface.PackageLoadedParam) {
        if (param.packageName == ModuleConfig.DOWNLOADS_PACKAGE) {
            if (!installedForDownloads.compareAndSet(false, true)) return
            val settings = loadSettings()
            if (!settings.enabled) return
            hookDownloadsNetworkSecurityConfig(param.defaultClassLoader, settings)
            return
        }
        if (param.packageName != ModuleConfig.TARGET_PACKAGE) return
        if (!installedForTarget.compareAndSet(false, true)) return

        val settings = loadSettings()
        if (!settings.enabled) return

        log(
            Log.INFO,
            TAG,
            "loading API ${apiVersion} hooks for ${param.packageName} " +
                "(device=${settings.device}, model=${settings.model})",
        )

        val classLoader = param.defaultClassLoader

        // 1. Hook android.os.SystemProperties FIRST so miuix.os.Build.<clinit>() sees phone values.
        hookSystemProperties(classLoader, settings)

        // 2. Patch miui.os.Build static fields.
        patchMiuiBuild(classLoader, settings)

        // 3. Patch android.os.Build static fields for server API parameters (ParamInterceptor / OnlineService).
        patchAndroidBuild(settings)

        // 4. Hook miui.util.FeatureParser (e.g. DeviceFeatureUtils reading "is_pad").
        hookFeatureParser(classLoader, settings)

        // 5. Hook android.pc.MiuiPcManager to disable PC-mode detection on tablets.
        hookMiuiPcManager(classLoader, settings)

        // 6. Expose widget (paid widgets) tab by satisfying the host-package capability check.
        hookWidgetSupport(settings)

        // 7. Log one-shot verification once Application.onCreate completes.
        hookApplicationVerification(classLoader)
    }

    override fun onPackageReady(param: XposedModuleInterface.PackageReadyParam) {
        if (param.packageName == ModuleConfig.ASSISTANT_PACKAGE) {
            if (!installedForAssistant.compareAndSet(false, true)) return
            val settings = loadSettings()
            if (!settings.enabled) return
            hookAssistantPickerLayout(param.classLoader, settings)
            runCatching { hookAssistantMamlEditorLayout(param.classLoader) }.onFailure {
                logVerbose(settings, "assistant editor layout hook unavailable: ${it.javaClass.simpleName}")
            }
            hookParsedAssistantMethods(param.classLoader, settings)
            return
        }
        if (param.packageName != ModuleConfig.TARGET_PACKAGE) return
        val settings = loadSettings()
        if (!settings.enabled) return
        hookMiuixDeviceHelper(param.classLoader, settings)
        hookWallpaperThumbnailUrls(param.classLoader, settings)
        hookGlideOkHttpFallback(param.classLoader, settings)
    }

    private fun hookAssistantPickerLayout(classLoader: ClassLoader, settings: HookSettings) {
        runCatching {
            val picker = classLoader.loadClass(
                "com.miui.personalassistant.picker.business.home.pages.PickerHomeActivity",
            )
            val onCreate = picker.getDeclaredMethod("onCreate", Bundle::class.java)
            hook(onCreate).intercept { chain ->
                val result = chain.proceed()
                fitAssistantPickerToNavigation(chain.thisObject as Activity)
                result
            }
        }.onFailure {
            logVerbose(settings, "assistant picker layout hook unavailable: ${it.javaClass.simpleName}")
        }
    }

    private fun hookParsedAssistantMethods(classLoader: ClassLoader, settings: HookSettings) {
        runCatching {
            System.loadLibrary("dexkit")
            DexKitBridge.create(classLoader, false).use { dex ->
                val resolver = AssistantDexResolver(dex, classLoader)
                installAssistantHook("editor widget loader") {
                    val loadEditorWidget = resolver.editorWidgetLoader()
                    hookAssistantMamlEditor(classLoader, loadEditorWidget)
                    loadEditorWidget.toString()
                }
                installAssistantHook("request environment") {
                    val buildSignal = resolver.environment()
                    hookAssistantEnvironment(buildSignal, settings)
                    buildSignal.toString()
                }
                installAssistantHook("widget host capability") {
                    val (checkHosts, isPhone) = resolver.widgetHostCapability()
                    hookAssistantWidgetHostCapability(checkHosts, isPhone)
                    "$checkHosts -> $isPhone"
                }
            }
        }.onFailure {
            log(Log.WARN, TAG, "assistant DEX parsing unavailable", it)
        }
    }

    private fun installAssistantHook(label: String, install: () -> String) {
        runCatching(install).onSuccess { target ->
            log(Log.INFO, TAG, "assistant DEX resolved $label: $target")
        }.onFailure {
            log(Log.WARN, TAG, "assistant $label hook unavailable: ${it.message}")
        }
    }

    private fun hookAssistantEnvironment(buildSignal: Method, settings: HookSettings) {
        val loggedSignal = AtomicBoolean(false)
        hook(buildSignal).intercept { chain ->
            val signal = chain.proceed() as? JSONObject ?: return@intercept null
            val terminal = signal.optString("terminal")
            if (terminal == "pad" && signal.has("phoneDevice") && signal.has("phoneModel")) {
                signal.put("terminal", "phone")
                signal.put("phoneDevice", settings.device)
                signal.put("phoneModel", settings.model)
                if (loggedSignal.compareAndSet(false, true)) {
                    log(Log.INFO, TAG, "assistant environment: terminal=$terminal -> phone, " +
                        "device=${settings.device}, model=${settings.model}, Build.DEVICE=${Build.DEVICE}")
                }
            }
            signal
        }
    }

    private fun hookAssistantWidgetHostCapability(checkHosts: Method, isPhone: Method) {
        val checkingHosts = ThreadLocal<Boolean>()
        hook(isPhone).intercept { chain ->
            if (checkingHosts.get() == true) true else chain.proceed()
        }
        hook(checkHosts).intercept { chain ->
            val alreadyChecking = checkingHosts.get() == true
            checkingHosts.set(true)
            try {
                chain.proceed()
            } finally {
                if (!alreadyChecking) checkingHosts.remove()
            }
        }
    }

    private fun loadSettings(): HookSettings {
        return runCatching {
            val prefs = getRemotePreferences(ModuleConfig.PREFS_NAME)
            val presetId = prefs.getString(ModuleConfig.KEY_PRESET_ID, ModuleConfig.DEFAULT_PRESET_ID)
            val preset = ModuleConfig.findPreset(presetId)
            val isCustom = preset.id == ModuleConfig.PRESET_CUSTOM_ID

            val device = if (isCustom) {
                prefs.getString(ModuleConfig.KEY_CUSTOM_DEVICE, ModuleConfig.DEFAULT_DEVICE)
                    ?.trim().takeUnless { it.isNullOrEmpty() } ?: ModuleConfig.DEFAULT_DEVICE
            } else {
                preset.device
            }
            val model = if (isCustom) {
                prefs.getString(ModuleConfig.KEY_CUSTOM_MODEL, ModuleConfig.DEFAULT_MODEL)
                    ?.trim().takeUnless { it.isNullOrEmpty() } ?: ModuleConfig.DEFAULT_MODEL
            } else {
                preset.model
            }
            val marketName = if (isCustom) {
                prefs.getString(ModuleConfig.KEY_CUSTOM_MARKET_NAME, ModuleConfig.DEFAULT_MARKET_NAME)
                    ?.trim().takeUnless { it.isNullOrEmpty() } ?: ModuleConfig.DEFAULT_MARKET_NAME
            } else {
                preset.marketName
            }

            HookSettings(
                enabled = prefs.getBoolean(ModuleConfig.KEY_ENABLED, true),
                presetId = preset.id,
                device = device,
                model = model,
                marketName = marketName,
                verboseLog = prefs.getBoolean(ModuleConfig.KEY_VERBOSE_LOG, false),
            )
        }.getOrElse {
            log(Log.WARN, TAG, "failed to load RemotePreferences, using defaults", it)
            HookSettings()
        }
    }

    private fun hookSystemProperties(classLoader: ClassLoader, settings: HookSettings) {
        runCatching {
            val sysPropsClass = findClassOrNull("android.os.SystemProperties", classLoader)
                ?: Class.forName("android.os.SystemProperties")

            val getOne = sysPropsClass.getDeclaredMethod("get", String::class.java)
            val getTwo = sysPropsClass.getDeclaredMethod("get", String::class.java, String::class.java)
            val stringIntercept: (io.github.libxposed.api.XposedInterface.Chain) -> Any? = { chain ->
                val key = chain.getArg(0) as? String
                val original = chain.proceed() as? String
                if (key == null) {
                    original
                } else {
                    val spoofed = PropertySpoofer.spoofStringProperty(key, original, settings)
                    if (spoofed != null && spoofed != original) {
                        logVerbose(settings, "SystemProperties.get($key): '$original' -> '$spoofed'")
                        spoofed
                    } else {
                        original
                    }
                }
            }
            hook(getOne).intercept(stringIntercept)
            hook(getTwo).intercept(stringIntercept)

            val getInt = sysPropsClass.getDeclaredMethod(
                "getInt",
                String::class.java,
                Int::class.javaPrimitiveType,
            )
            hook(getInt).intercept { chain ->
                val key = chain.getArg(0) as? String
                val spoofed = key?.let { PropertySpoofer.spoofIntProperty(it) }
                if (spoofed != null) {
                    logVerbose(settings, "SystemProperties.getInt($key) -> $spoofed")
                    spoofed
                } else {
                    chain.proceed()
                }
            }

            val getBoolean = sysPropsClass.getDeclaredMethod(
                "getBoolean",
                String::class.java,
                Boolean::class.javaPrimitiveType,
            )
            hook(getBoolean).intercept { chain ->
                val key = chain.getArg(0) as? String
                val spoofed = key?.let { PropertySpoofer.spoofBooleanProperty(it) }
                if (spoofed != null) {
                    logVerbose(settings, "SystemProperties.getBoolean($key) -> $spoofed")
                    spoofed
                } else {
                    chain.proceed()
                }
            }
        }.onFailure {
            log(Log.ERROR, TAG, "hookSystemProperties failed", it)
        }
    }

    private fun patchMiuiBuild(classLoader: ClassLoader, settings: HookSettings) {
        runCatching {
            val miuiBuild = findClassOrNull("miui.os.Build", classLoader) ?: run {
                log(Log.WARN, TAG, "miui.os.Build not found")
                return
            }

            setStaticField(miuiBuild, "IS_TABLET", false)
            logVerbose(settings, "miui.os.Build.IS_TABLET -> false")

            val deviceField = miuiBuild.declaredFields.firstOrNull {
                it.name == "DEVICE" && Modifier.isStatic(it.modifiers) && it.type == String::class.java
            }
            if (deviceField != null) {
                deviceField.isAccessible = true
                deviceField.set(null, settings.device)
                logVerbose(settings, "miui.os.Build.DEVICE -> ${settings.device}")
            }
        }.onFailure {
            log(Log.ERROR, TAG, "patchMiuiBuild failed", it)
        }
    }

    private fun patchAndroidBuild(settings: HookSettings) {
        runCatching {
            setStaticField(Build::class.java, "DEVICE", settings.device)
            setStaticField(Build::class.java, "MODEL", settings.model)
            setStaticField(Build::class.java, "PRODUCT", settings.device)
            logVerbose(
                settings,
                "android.os.Build patched: DEVICE=${settings.device}, MODEL=${settings.model}, PRODUCT=${settings.device}",
            )
        }.onFailure {
            log(Log.ERROR, TAG, "patchAndroidBuild failed", it)
        }
    }

    private fun hookFeatureParser(classLoader: ClassLoader, settings: HookSettings) {
        runCatching {
            val featureParser = findClassOrNull("miui.util.FeatureParser", classLoader) ?: run {
                log(Log.WARN, TAG, "miui.util.FeatureParser not found")
                return
            }

            val getBoolean = featureParser.getDeclaredMethod(
                "getBoolean",
                String::class.java,
                Boolean::class.javaPrimitiveType,
            )
            hook(getBoolean).intercept { chain ->
                val key = chain.getArg(0) as? String
                val spoofed = key?.let { PropertySpoofer.spoofFeatureBoolean(it) }
                if (spoofed != null) {
                    logVerbose(settings, "FeatureParser.getBoolean($key) -> $spoofed")
                    spoofed
                } else {
                    chain.proceed()
                }
            }

            val getString = featureParser.getDeclaredMethod("getString", String::class.java)
            hook(getString).intercept { chain ->
                val key = chain.getArg(0) as? String
                val original = chain.proceed() as? String
                if (key == null) {
                    original
                } else {
                    val spoofed = PropertySpoofer.spoofFeatureString(key, original)
                    if (spoofed != null && spoofed != original) {
                        logVerbose(settings, "FeatureParser.getString($key): '$original' -> '$spoofed'")
                        spoofed
                    } else {
                        original
                    }
                }
            }
        }.onFailure {
            log(Log.ERROR, TAG, "hookFeatureParser failed", it)
        }
    }

    private fun hookMiuiPcManager(classLoader: ClassLoader, settings: HookSettings) {
        runCatching {
            val pcManagerClass = findClassOrNull("android.pc.MiuiPcManager", classLoader) ?: return
            for (methodName in listOf("supportPcMode", "isOnPcMode")) {
                val method = pcManagerClass.declaredMethods.firstOrNull {
                    it.name == methodName && it.parameterCount == 0
                } ?: continue
                hook(method).intercept { false }
                logVerbose(settings, "MiuiPcManager.$methodName() -> false")
            }
        }.onFailure {
            log(Log.ERROR, TAG, "hookMiuiPcManager failed", it)
        }
    }

    /**
     * Theme Store only shows widgets when every host package (com.miui.personalassistant, com.miui.home)
     * declares `supportPaidWidget=true` in its ApplicationInfo meta-data. Pad builds of the host lack it,
     * so inject it into the ApplicationInfo returned to the Theme Store process only.
     * Hooked on framework API (name-stable), not on obfuscated app methods.
     */
    private fun hookWidgetSupport(settings: HookSettings) {
        runCatching {
            val apm = Class.forName("android.app.ApplicationPackageManager")
            val targets = apm.declaredMethods.filter {
                it.name == "getApplicationInfo" &&
                    it.parameterCount == 2 &&
                    it.parameterTypes[0] == String::class.java
            }
            for (method in targets) {
                hook(method).intercept { chain ->
                    val result = chain.proceed()
                    val pkg = chain.getArg(0) as? String
                    if (result is ApplicationInfo && PropertySpoofer.needsWidgetMetaPatch(pkg)) {
                        val meta = result.metaData ?: Bundle().also { result.metaData = it }
                        if (!meta.getBoolean("supportPaidWidget")) {
                            meta.putBoolean("supportPaidWidget", true)
                            logVerbose(settings, "ApplicationInfo($pkg).supportPaidWidget -> true")
                        }
                    }
                    result
                }
            }
            logVerbose(settings, "hooked ApplicationPackageManager.getApplicationInfo x${targets.size}")
        }.onFailure {
            log(Log.ERROR, TAG, "hookWidgetSupport failed", it)
        }
    }

    /**
     * Signature-based fallback for miuix.os.DeviceHelper to bypass obfuscated method names
     * (e.g. `k(Context): Int` in 11.6.7.0 / 91.2.1.0-HD). Rewrites TABLET (2) -> PHONE (1).
     */
    private fun hookMiuixDeviceHelper(classLoader: ClassLoader, settings: HookSettings) {
        if (!installedDeviceHelper.compareAndSet(false, true)) return
        runCatching {
            val helperClass = findClassOrNull("miuix.os.DeviceHelper", classLoader) ?: return
            val method = helperClass.declaredMethods.firstOrNull {
                Modifier.isStatic(it.modifiers) &&
                    it.parameterCount == 1 &&
                    it.parameterTypes[0] == Context::class.java &&
                    it.returnType == Int::class.javaPrimitiveType
            } ?: return

            hook(method).intercept { chain ->
                val result = chain.proceed()
                if (result == 2) {
                    logVerbose(settings, "miuix.os.DeviceHelper.${method.name}(Context): 2 -> 1")
                    1
                } else {
                    result
                }
            }
            logVerbose(settings, "hooked miuix.os.DeviceHelper.${method.name}(Context): Int")
        }.onFailure {
            log(Log.WARN, TAG, "hookMiuixDeviceHelper skipped: ${it.message}")
        }
    }

    /**
     * Rewrites problematic Xiaomi Theme Store CDN thumbnail URLs in GlideUrl(String, Headers)
     * before network fetch to avoid HTTP 502 on tablet widths (e.g. w1880q100, w859q90).
     */
    private fun hookWallpaperThumbnailUrls(classLoader: ClassLoader, settings: HookSettings) {
        if (!installedWallpaperUrlHook.compareAndSet(false, true)) return
        runCatching {
            val glideUrlClass = findClassOrNull("com.bumptech.glide.load.model.GlideUrl", classLoader) ?: return
            val ctor = glideUrlClass.declaredConstructors.firstOrNull {
                it.parameterCount == 2 && it.parameterTypes[0] == String::class.java
            } ?: return
            val loggedFirstRewrite = AtomicBoolean(false)

            hook(ctor).intercept { chain ->
                val original = chain.getArg(0) as? String
                val rewritten = WallpaperUrlRewriter.rewrite(original)
                if (rewritten != null) {
                    val args = chain.args.toTypedArray()
                    args[0] = rewritten
                    if (loggedFirstRewrite.compareAndSet(false, true)) {
                        log(Log.INFO, TAG, "GlideUrl rewrite active: $original -> $rewritten")
                    } else {
                        logVerbose(settings, "GlideUrl: $original -> $rewritten")
                    }
                    chain.proceed(args)
                } else {
                    chain.proceed()
                }
            }
            log(Log.INFO, TAG, "hooked GlideUrl wallpaper thumbnail rewriter")
        }.onFailure {
            log(Log.WARN, TAG, "hookWallpaperThumbnailUrls skipped: ${it.message}")
        }
    }

    /**
     * Reactive fallback: if Xiaomi's thumbnail resizer returns HTTP 5xx even on t1.market.xiaomi.com,
     * retry the fetch directly against the static `/download/` object endpoint.
     * Members are resolved strictly by parameter/field types to survive R8 obfuscation.
     */
    private fun hookGlideOkHttpFallback(classLoader: ClassLoader, settings: HookSettings) {
        if (!installedGlideFallbackHook.compareAndSet(false, true)) return
        runCatching {
            val fetcherClass = findClassOrNull(
                "com.bumptech.glide.integration.okhttp3.OkHttpStreamFetcher",
                classLoader,
            ) ?: return
            val glideUrlClass = findClassOrNull(
                "com.bumptech.glide.load.model.GlideUrl",
                classLoader,
            ) ?: return
            val priorityClass = findClassOrNull("com.bumptech.glide.Priority", classLoader) ?: return
            val dataCallbackClass = findClassOrNull(
                "com.bumptech.glide.load.data.DataFetcher\$DataCallback",
                classLoader,
            ) ?: return
            val callClass = findClassOrNull("okhttp3.Call", classLoader) ?: return
            val responseClass = findClassOrNull("okhttp3.Response", classLoader) ?: return

            val onResponse = fetcherClass.declaredMethods.firstOrNull {
                it.parameterCount == 2 &&
                    it.parameterTypes[0] == callClass &&
                    it.parameterTypes[1] == responseClass
            } ?: return
            val loadData = fetcherClass.declaredMethods.firstOrNull {
                it.parameterCount == 2 &&
                    it.parameterTypes[0] == priorityClass &&
                    it.parameterTypes[1] == dataCallbackClass
            }?.apply { isAccessible = true } ?: return

            val glideUrlField = fetcherClass.declaredFields.firstOrNull {
                it.type == glideUrlClass
            }?.apply { isAccessible = true } ?: return
            val callbackField = fetcherClass.declaredFields.firstOrNull {
                it.type == dataCallbackClass
            }?.apply { isAccessible = true } ?: return
            val callField = fetcherClass.declaredFields.firstOrNull {
                it.type == callClass
            }?.apply { isAccessible = true } ?: return
            val responseCodeField = responseClass.declaredFields.firstOrNull {
                it.type == Int::class.javaPrimitiveType
            }?.apply { isAccessible = true } ?: return
            val responseCloseMethod = responseClass.methods.firstOrNull {
                it.name == "close" && it.parameterCount == 0
            }

            val glideUrlCtor2 = glideUrlClass.declaredConstructors.firstOrNull {
                it.parameterCount == 2 && it.parameterTypes[0] == String::class.java
            }
            val headersField = glideUrlCtor2?.let { ctor ->
                glideUrlClass.declaredFields.firstOrNull {
                    it.type == ctor.parameterTypes[1]
                }?.apply { isAccessible = true }
            }
            val glideUrlCtor1 = glideUrlClass.declaredConstructors.firstOrNull {
                it.parameterCount == 1 && it.parameterTypes[0] == String::class.java
            } ?: return

            val defaultPriority = priorityClass.enumConstants?.firstOrNull()
            val loggedFirstFallback = AtomicBoolean(false)

            hook(onResponse).intercept { chain ->
                val fetcher = chain.thisObject ?: return@intercept chain.proceed()
                val call = chain.getArg(0)
                val response = chain.getArg(1) ?: return@intercept chain.proceed()
                val code = responseCodeField.getInt(response)
                if (code in 500..599 && callField.get(fetcher) === call) {
                    val callback = callbackField.get(fetcher)
                    val currentGlideUrl = glideUrlField.get(fetcher)
                    val fallbackUrl = WallpaperUrlRewriter.fallbackToDownload(currentGlideUrl?.toString())
                    if (callback != null && fallbackUrl != null) {
                        runCatching {
                            if (response is java.io.Closeable) {
                                response.close()
                            } else {
                                responseCloseMethod?.invoke(response)
                            }
                        }
                        val existingHeaders = if (currentGlideUrl != null && headersField != null) {
                            headersField.get(currentGlideUrl)
                        } else {
                            null
                        }
                        val newGlideUrl = if (glideUrlCtor2 != null && existingHeaders != null) {
                            glideUrlCtor2.newInstance(fallbackUrl, existingHeaders)
                        } else {
                            glideUrlCtor1.newInstance(fallbackUrl)
                        }
                        glideUrlField.set(fetcher, newGlideUrl)
                        if (loggedFirstFallback.compareAndSet(false, true)) {
                            log(Log.INFO, TAG, "Glide HTTP $code fallback -> $fallbackUrl")
                        } else {
                            logVerbose(settings, "Glide HTTP $code fallback -> $fallbackUrl")
                        }
                        loadData.invoke(fetcher, defaultPriority, callback)
                        return@intercept null
                    }
                }
                chain.proceed()
            }
            log(Log.INFO, TAG, "hooked OkHttpStreamFetcher HTTP 5xx download fallback")
        }.onFailure {
            log(Log.WARN, TAG, "hookGlideOkHttpFallback skipped: ${it.message}")
        }
    }

    private fun hookApplicationVerification(classLoader: ClassLoader) {
        runCatching {
            val onCreate = Application::class.java.getDeclaredMethod("onCreate")
            hook(onCreate).intercept { chain ->
                val result = chain.proceed()
                if (loggedVerification.compareAndSet(false, true)) {
                    logVerificationState(classLoader)
                }
                result
            }
        }.onFailure {
            log(Log.ERROR, TAG, "hookApplicationVerification failed", it)
        }
    }

    private fun logVerificationState(classLoader: ClassLoader) {
        val isTablet = runCatching {
            val miuiBuild = findClassOrNull("miui.os.Build", classLoader)
            miuiBuild?.getDeclaredField("IS_TABLET")?.apply { isAccessible = true }?.getBoolean(null)
        }.getOrNull()

        val sysProps = runCatching {
            findClassOrNull("android.os.SystemProperties", classLoader)
                ?: Class.forName("android.os.SystemProperties")
        }.getOrNull()

        val characteristics = runCatching {
            sysProps?.getDeclaredMethod("get", String::class.java, String::class.java)
                ?.invoke(null, "ro.build.characteristics", "")
        }.getOrNull()
        val modDevice = runCatching {
            sysProps?.getDeclaredMethod("get", String::class.java, String::class.java)
                ?.invoke(null, "ro.product.mod_device", "")
        }.getOrNull()
        val uninstallV2 = runCatching {
            sysProps?.getDeclaredMethod("getBoolean", String::class.java, Boolean::class.javaPrimitiveType)
                ?.invoke(null, "ro.miui.support.system.app.uninstall.v2", false)
        }.getOrNull()

        log(
            Log.INFO,
            TAG,
            "verify: miui.os.Build.IS_TABLET=$isTablet, " +
                "Build.DEVICE=${Build.DEVICE}, Build.MODEL=${Build.MODEL}, " +
                "ro.build.characteristics=$characteristics, " +
                "ro.product.mod_device=$modDevice, " +
                "uninstallV2=$uninstallV2",
        )
    }

    private fun findClassOrNull(name: String, classLoader: ClassLoader): Class<*>? {
        return runCatching { Class.forName(name, false, classLoader) }.getOrNull()
            ?: runCatching { Class.forName(name) }.getOrNull()
    }

    private fun setStaticField(clazz: Class<*>, fieldName: String, value: Any?) {
        val field = clazz.getDeclaredField(fieldName)
        field.isAccessible = true
        field.set(null, value)
    }

    private fun logVerbose(settings: HookSettings, message: String) {
        if (settings.verboseLog) {
            log(Log.DEBUG, TAG, message)
        }
    }
}
