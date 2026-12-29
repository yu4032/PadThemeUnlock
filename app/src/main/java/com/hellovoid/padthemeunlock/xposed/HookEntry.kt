package com.hellovoid.padthemeunlock.xposed

import android.app.Activity
import android.app.Application
import android.content.Context
import android.content.SharedPreferences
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

        private const val STATE_ACTIVE_PACKAGE = "activePackage"
        private const val STATE_DEFAULT_CL = "defaultClassLoader"
        private const val STATE_READY_CL = "readyClassLoader"
        private const val STATE_ENABLED_FLAG = "enabledFlag"
        private const val STATE_TARGET_LOADED = "installedTargetLoaded"
        private const val STATE_TARGET_READY = "installedTargetReady"
        private const val STATE_ASSISTANT_READY = "installedAssistantReady"
        private const val STATE_DOWNLOADS_LOADED = "installedDownloadsLoaded"
        private const val STATE_LOGGED_VERIFY = "loggedVerification"
        private const val STATE_ORIG_ANDROID_CAPTURED = "origAndroidCaptured"
        private const val STATE_ORIG_ANDROID_DEVICE = "origAndroidDevice"
        private const val STATE_ORIG_ANDROID_MODEL = "origAndroidModel"
        private const val STATE_ORIG_ANDROID_PRODUCT = "origAndroidProduct"
        private const val STATE_ORIG_MIUI_CAPTURED = "origMiuiCaptured"
        private const val STATE_ORIG_MIUI_IS_TABLET = "origMiuiIsTablet"
        private const val STATE_ORIG_MIUI_DEVICE = "origMiuiDevice"
        private const val STATE_AST_EDITOR_LOADER = "assistantEditorWidgetLoader"
        private const val STATE_AST_ENV_METHOD = "assistantEnvironmentMethod"
        private const val STATE_AST_CHECK_HOSTS = "assistantCheckHostsMethod"
        private const val STATE_AST_IS_PHONE = "assistantIsPhoneMethod"
        private const val STATE_AST_DISPLAY_TRANSFORM = "assistantDisplayTransformMethod"
        private const val STATE_AST_IS_PAD = "assistantIsPadMethod"
    }

    private var processName: String = ""
    private var activePackage: String? = null
    private var defaultClassLoader: ClassLoader? = null
    private var readyClassLoader: ClassLoader? = null

    @Volatile
    private var currentSettings: HookSettings = HookSettings()
    private var enabledFlag: AtomicBoolean = AtomicBoolean(true)
    private var remotePrefs: SharedPreferences? = null

    // Strong reference prevents SharedPreferences from garbage-collecting the listener.
    private val prefChangeListener =
        SharedPreferences.OnSharedPreferenceChangeListener { _, key -> onPreferencesChanged(key) }

    private var origAndroidCaptured: Boolean = false
    private var origAndroidDevice: String? = null
    private var origAndroidModel: String? = null
    private var origAndroidProduct: String? = null

    private var origMiuiCaptured: Boolean = false
    private var origMiuiIsTablet: Boolean? = null
    private var origMiuiDevice: String? = null

    private var assistantEditorWidgetLoader: Method? = null
    private var assistantEnvironmentMethod: Method? = null
    private var assistantCheckHostsMethod: Method? = null
    private var assistantIsPhoneMethod: Method? = null
    private var assistantDisplayTransformMethod: Method? = null
    private var assistantIsPadMethod: Method? = null

    private var installedTargetLoaded = AtomicBoolean(false)
    private var installedTargetReady = AtomicBoolean(false)
    private var installedAssistantReady = AtomicBoolean(false)
    private var installedDownloadsLoaded = AtomicBoolean(false)
    private var loggedVerification = AtomicBoolean(false)

    override fun onModuleLoaded(param: XposedModuleInterface.ModuleLoadedParam) {
        processName = param.processName
    }

    override fun onPackageLoaded(param: XposedModuleInterface.PackageLoadedParam) {
        when (param.packageName) {
            ModuleConfig.DOWNLOADS_PACKAGE -> {
                if (!installedDownloadsLoaded.compareAndSet(false, true)) return
                activePackage = ModuleConfig.DOWNLOADS_PACKAGE
                defaultClassLoader = param.defaultClassLoader
                ensurePreferencesAttached()
                val registry = HookRegistry(this)
                hookDownloadsNetworkSecurityConfig(param.defaultClassLoader, registry) { currentSettings }
                log(
                    Log.INFO,
                    TAG,
                    "loaded API $apiVersion hooks for ${param.packageName} (enabled=${currentSettings.enabled})",
                )
            }

            ModuleConfig.ASSISTANT_PACKAGE -> {
                if (activePackage == null) {
                    activePackage = ModuleConfig.ASSISTANT_PACKAGE
                }
                if (defaultClassLoader == null) {
                    defaultClassLoader = param.defaultClassLoader
                }
                ensurePreferencesAttached()
            }

            ModuleConfig.TARGET_PACKAGE -> {
                if (!installedTargetLoaded.compareAndSet(false, true)) return
                activePackage = ModuleConfig.TARGET_PACKAGE
                defaultClassLoader = param.defaultClassLoader
                ensurePreferencesAttached()
                val settings = currentSettings

                log(
                    Log.INFO,
                    TAG,
                    "loading API $apiVersion hooks for ${param.packageName} " +
                        "(enabled=${settings.enabled}, device=${settings.device}, model=${settings.model})",
                )

                val registry = HookRegistry(this)
                installTargetLoadedHooks(
                    classLoader = param.defaultClassLoader,
                    registry = registry,
                    installVerification = true,
                )
            }
        }
    }

    override fun onPackageReady(param: XposedModuleInterface.PackageReadyParam) {
        when (param.packageName) {
            ModuleConfig.ASSISTANT_PACKAGE -> {
                if (!installedAssistantReady.compareAndSet(false, true)) return
                activePackage = ModuleConfig.ASSISTANT_PACKAGE
                readyClassLoader = param.classLoader
                ensurePreferencesAttached()
                val registry = HookRegistry(this)
                installAssistantReadyHooks(param.classLoader, registry)
                log(
                    Log.INFO,
                    TAG,
                    "loaded API $apiVersion ready hooks for ${param.packageName} (enabled=${currentSettings.enabled})",
                )
            }

            ModuleConfig.TARGET_PACKAGE -> {
                if (!installedTargetReady.compareAndSet(false, true)) return
                activePackage = ModuleConfig.TARGET_PACKAGE
                readyClassLoader = param.classLoader
                ensurePreferencesAttached()
                val registry = HookRegistry(this)
                installTargetReadyHooks(param.classLoader, registry)
            }
        }
    }

    override fun onHotReloading(param: XposedModuleInterface.HotReloadingParam): Boolean {
        detachPreferences()
        val state = HashMap<String, Any?>()
        state[STATE_ACTIVE_PACKAGE] = activePackage
        state[STATE_DEFAULT_CL] = defaultClassLoader
        state[STATE_READY_CL] = readyClassLoader
        state[STATE_ENABLED_FLAG] = enabledFlag
        state[STATE_TARGET_LOADED] = installedTargetLoaded
        state[STATE_TARGET_READY] = installedTargetReady
        state[STATE_ASSISTANT_READY] = installedAssistantReady
        state[STATE_DOWNLOADS_LOADED] = installedDownloadsLoaded
        state[STATE_LOGGED_VERIFY] = loggedVerification
        state[STATE_ORIG_ANDROID_CAPTURED] = origAndroidCaptured
        state[STATE_ORIG_ANDROID_DEVICE] = origAndroidDevice
        state[STATE_ORIG_ANDROID_MODEL] = origAndroidModel
        state[STATE_ORIG_ANDROID_PRODUCT] = origAndroidProduct
        state[STATE_ORIG_MIUI_CAPTURED] = origMiuiCaptured
        state[STATE_ORIG_MIUI_IS_TABLET] = origMiuiIsTablet
        state[STATE_ORIG_MIUI_DEVICE] = origMiuiDevice
        state[STATE_AST_EDITOR_LOADER] = assistantEditorWidgetLoader
        state[STATE_AST_ENV_METHOD] = assistantEnvironmentMethod
        state[STATE_AST_CHECK_HOSTS] = assistantCheckHostsMethod
        state[STATE_AST_IS_PHONE] = assistantIsPhoneMethod
        state[STATE_AST_DISPLAY_TRANSFORM] = assistantDisplayTransformMethod
        state[STATE_AST_IS_PAD] = assistantIsPadMethod
        param.setSavedInstanceState(state)
        log(Log.INFO, TAG, "onHotReloading accepted (process=$processName, pkg=$activePackage)")
        return true
    }

    override fun onHotReloaded(param: XposedModuleInterface.HotReloadedParam) {
        processName = param.processName
        val state = param.savedInstanceState as? Map<*, *>
        if (state != null) {
            activePackage = state[STATE_ACTIVE_PACKAGE] as? String
            defaultClassLoader = state[STATE_DEFAULT_CL] as? ClassLoader
            readyClassLoader = state[STATE_READY_CL] as? ClassLoader
            (state[STATE_ENABLED_FLAG] as? AtomicBoolean)?.let { enabledFlag = it }
            (state[STATE_TARGET_LOADED] as? AtomicBoolean)?.let { installedTargetLoaded = it }
            (state[STATE_TARGET_READY] as? AtomicBoolean)?.let { installedTargetReady = it }
            (state[STATE_ASSISTANT_READY] as? AtomicBoolean)?.let { installedAssistantReady = it }
            (state[STATE_DOWNLOADS_LOADED] as? AtomicBoolean)?.let { installedDownloadsLoaded = it }
            (state[STATE_LOGGED_VERIFY] as? AtomicBoolean)?.let { loggedVerification = it }
            origAndroidCaptured = state[STATE_ORIG_ANDROID_CAPTURED] as? Boolean ?: false
            origAndroidDevice = state[STATE_ORIG_ANDROID_DEVICE] as? String
            origAndroidModel = state[STATE_ORIG_ANDROID_MODEL] as? String
            origAndroidProduct = state[STATE_ORIG_ANDROID_PRODUCT] as? String
            origMiuiCaptured = state[STATE_ORIG_MIUI_CAPTURED] as? Boolean ?: false
            origMiuiIsTablet = state[STATE_ORIG_MIUI_IS_TABLET] as? Boolean
            origMiuiDevice = state[STATE_ORIG_MIUI_DEVICE] as? String
            assistantEditorWidgetLoader = state[STATE_AST_EDITOR_LOADER] as? Method
            assistantEnvironmentMethod = state[STATE_AST_ENV_METHOD] as? Method
            assistantCheckHostsMethod = state[STATE_AST_CHECK_HOSTS] as? Method
            assistantIsPhoneMethod = state[STATE_AST_IS_PHONE] as? Method
            assistantDisplayTransformMethod = state[STATE_AST_DISPLAY_TRANSFORM] as? Method
            assistantIsPadMethod = state[STATE_AST_IS_PAD] as? Method
        }

        if (activePackage == null) {
            activePackage = HotReloadHelper.inferPackageFromProcessName(param.processName)
        }

        if (readyClassLoader == null || defaultClassLoader == null) {
            val bootCl = Any::class.java.classLoader
            val sysCl = ClassLoader.getSystemClassLoader()
            for (handle in param.oldHookHandles) {
                val cl = runCatching { handle.executable.declaringClass.classLoader }.getOrNull()
                if (cl != null && cl !== bootCl && cl !== sysCl) {
                    if (readyClassLoader == null) readyClassLoader = cl
                    if (defaultClassLoader == null) defaultClassLoader = cl
                    break
                }
            }
            if (defaultClassLoader == null) {
                defaultClassLoader = sysCl
            }
        }

        ensurePreferencesAttached()
        val registry = HookRegistry(this, param.oldHookHandles)

        when (activePackage) {
            ModuleConfig.DOWNLOADS_PACKAGE -> {
                val cl = defaultClassLoader ?: ClassLoader.getSystemClassLoader()
                hookDownloadsNetworkSecurityConfig(cl, registry) { currentSettings }
                installedDownloadsLoaded.set(true)
            }

            ModuleConfig.TARGET_PACKAGE -> {
                val loadCl = defaultClassLoader ?: ClassLoader.getSystemClassLoader()
                installTargetLoadedHooks(
                    classLoader = loadCl,
                    registry = registry,
                    installVerification = false,
                )
                installedTargetLoaded.set(true)
                val readyCl = readyClassLoader
                if (readyCl != null) {
                    installTargetReadyHooks(readyCl, registry)
                    installedTargetReady.set(true)
                }
            }

            ModuleConfig.ASSISTANT_PACKAGE -> {
                val readyCl = readyClassLoader ?: defaultClassLoader
                if (readyCl != null) {
                    installAssistantReadyHooks(readyCl, registry)
                    installedAssistantReady.set(true)
                }
            }
        }

        registry.unhookRemaining()
        log(
            Log.INFO,
            TAG,
            "onHotReloaded completed (pkg=$activePackage, replaced=${registry.replacedCount}, " +
                "fresh=${registry.freshCount}, unhooked=${registry.unhookedCount}, " +
                "enabled=${currentSettings.enabled})",
        )
    }

    private fun installTargetLoadedHooks(
        classLoader: ClassLoader,
        registry: HookRegistry,
        installVerification: Boolean,
    ) {
        captureOriginalBuildFields(classLoader)

        // 1. Hook android.os.SystemProperties FIRST so miuix.os.Build.<clinit>() sees phone values.
        hookSystemProperties(classLoader, registry)

        // 2. Patch/restore miui.os.Build & android.os.Build static fields according to currentSettings.
        syncBuildFields(classLoader, currentSettings)

        // 3. Hook miui.util.FeatureParser (e.g. DeviceFeatureUtils reading "is_pad").
        hookFeatureParser(classLoader, registry)

        // 4. Hook android.pc.MiuiPcManager to disable PC-mode detection on tablets.
        hookMiuiPcManager(classLoader, registry)

        // 5. Expose widget (paid widgets) tab by satisfying the host-package capability check.
        hookWidgetSupport(registry)

        // 6. Unlock large icon tab/pages inside Theme Store while preserving real launcher replies.
        hookLargeIconSupport(registry) { currentSettings }

        // 7. Unlock portrait-locked phone Theme Store activities on tablets.
        hookPortraitOrientationUnlock(registry) { currentSettings }

        // 8. Log one-shot verification once Application.onCreate completes (cold load only).
        if (installVerification) {
            hookApplicationVerification(classLoader, registry)
        }
    }

    private fun installTargetReadyHooks(classLoader: ClassLoader, registry: HookRegistry) {
        hookMiuixDeviceHelper(classLoader, registry)
        runCatching { hookLargeIconPickerLayout(classLoader, registry) { currentSettings } }.onFailure {
            log(Log.WARN, TAG, "large icon picker layout hook unavailable: ${it.message}")
        }
        hookWallpaperThumbnailUrls(classLoader, registry)
        hookGlideOkHttpFallback(classLoader, registry)
    }

    private fun installAssistantReadyHooks(classLoader: ClassLoader, registry: HookRegistry) {
        hookAssistantPickerLayout(classLoader, registry)
        runCatching { hookAssistantMamlEditorLayout(classLoader, registry, enabledFlag) }.onFailure {
            logVerbose(currentSettings, "assistant editor layout hook unavailable: ${it.javaClass.simpleName}")
        }
        hookParsedAssistantMethods(classLoader, registry)
    }

    private fun ensurePreferencesAttached() {
        if (remotePrefs != null) return
        runCatching {
            val prefs = getRemotePreferences(ModuleConfig.PREFS_NAME)
            remotePrefs = prefs
            prefs.registerOnSharedPreferenceChangeListener(prefChangeListener)
            val loaded = readSettings(prefs)
            currentSettings = loaded
            enabledFlag.set(loaded.enabled)
        }.onFailure {
            log(Log.WARN, TAG, "failed to attach RemotePreferences, using defaults", it)
            val fallback = HookSettings()
            currentSettings = fallback
            enabledFlag.set(fallback.enabled)
        }
    }

    private fun detachPreferences() {
        val prefs = remotePrefs ?: return
        runCatching { prefs.unregisterOnSharedPreferenceChangeListener(prefChangeListener) }
        remotePrefs = null
    }

    private fun onPreferencesChanged(key: String?) {
        val updated = readSettings(remotePrefs)
        currentSettings = updated
        enabledFlag.set(updated.enabled)
        if (activePackage == ModuleConfig.TARGET_PACKAGE) {
            syncBuildFields(defaultClassLoader, updated)
        }
        log(
            Log.INFO,
            TAG,
            "live config synced (pkg=$activePackage, key=$key): " +
                "enabled=${updated.enabled}, device=${updated.device}, " +
                "model=${updated.model}, verboseLog=${updated.verboseLog}",
        )
    }

    private fun readSettings(prefs: SharedPreferences?): HookSettings {
        if (prefs == null) return HookSettings()
        return runCatching {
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
            log(Log.WARN, TAG, "failed to read RemotePreferences, using defaults", it)
            HookSettings()
        }
    }

    private fun captureOriginalBuildFields(classLoader: ClassLoader?) {
        if (!origAndroidCaptured) {
            runCatching {
                origAndroidDevice = Build.DEVICE
                origAndroidModel = Build.MODEL
                origAndroidProduct = Build.PRODUCT
                origAndroidCaptured = true
            }
        }
        if (!origMiuiCaptured && classLoader != null) {
            runCatching {
                val miuiBuild = findClassOrNull("miui.os.Build", classLoader) ?: return@runCatching
                val isTabletField = miuiBuild.declaredFields.firstOrNull {
                    it.name == "IS_TABLET" && Modifier.isStatic(it.modifiers) &&
                        it.type == Boolean::class.javaPrimitiveType
                }?.apply { isAccessible = true }
                val deviceField = miuiBuild.declaredFields.firstOrNull {
                    it.name == "DEVICE" && Modifier.isStatic(it.modifiers) &&
                        it.type == String::class.java
                }?.apply { isAccessible = true }
                origMiuiIsTablet = isTabletField?.getBoolean(null)
                origMiuiDevice = deviceField?.get(null) as? String
                origMiuiCaptured = true
            }
        }
    }

    private fun syncBuildFields(classLoader: ClassLoader?, settings: HookSettings) {
        if (settings.enabled) {
            patchAndroidBuild(settings)
            if (classLoader != null) {
                patchMiuiBuild(classLoader, settings)
            }
        } else {
            if (origAndroidCaptured) {
                runCatching {
                    setStaticField(Build::class.java, "DEVICE", origAndroidDevice)
                    setStaticField(Build::class.java, "MODEL", origAndroidModel)
                    setStaticField(Build::class.java, "PRODUCT", origAndroidProduct)
                    logVerbose(
                        settings,
                        "android.os.Build restored: DEVICE=$origAndroidDevice, MODEL=$origAndroidModel, PRODUCT=$origAndroidProduct",
                    )
                }.onFailure {
                    log(Log.ERROR, TAG, "restore android.os.Build failed", it)
                }
            }
            if (origMiuiCaptured && classLoader != null) {
                runCatching {
                    val miuiBuild = findClassOrNull("miui.os.Build", classLoader) ?: return@runCatching
                    origMiuiIsTablet?.let { setStaticField(miuiBuild, "IS_TABLET", it) }
                    val deviceField = miuiBuild.declaredFields.firstOrNull {
                        it.name == "DEVICE" && Modifier.isStatic(it.modifiers) &&
                            it.type == String::class.java
                    }
                    if (deviceField != null) {
                        deviceField.isAccessible = true
                        deviceField.set(null, origMiuiDevice)
                    }
                    logVerbose(settings, "miui.os.Build restored: IS_TABLET=$origMiuiIsTablet, DEVICE=$origMiuiDevice")
                }.onFailure {
                    log(Log.ERROR, TAG, "restore miui.os.Build failed", it)
                }
            }
        }
    }

    private fun hookAssistantPickerLayout(classLoader: ClassLoader, registry: HookRegistry) {
        runCatching {
            val picker = classLoader.loadClass(
                "com.miui.personalassistant.picker.business.home.pages.PickerHomeActivity",
            )
            val onCreate = picker.getDeclaredMethod("onCreate", Bundle::class.java)
            registry.installOrReplace("assistant.picker_layout.onCreate", onCreate) { chain ->
                val result = chain.proceed()
                if (enabledFlag.get()) {
                    fitAssistantPickerToNavigation(chain.thisObject as Activity, enabledFlag)
                }
                result
            }
        }.onFailure {
            logVerbose(currentSettings, "assistant picker layout hook unavailable: ${it.javaClass.simpleName}")
        }
    }

    private fun hookParsedAssistantMethods(classLoader: ClassLoader, registry: HookRegistry) {
        val cachedComplete = assistantEditorWidgetLoader != null &&
            assistantEnvironmentMethod != null &&
            assistantCheckHostsMethod != null &&
            assistantIsPhoneMethod != null &&
            assistantDisplayTransformMethod != null &&
            assistantIsPadMethod != null

        if (!cachedComplete) {
            runCatching {
                System.loadLibrary("dexkit")
                DexKitBridge.create(classLoader, false).use { dex ->
                    val resolver = AssistantDexResolver(dex, classLoader)
                    if (assistantEditorWidgetLoader == null) {
                        runCatching { assistantEditorWidgetLoader = resolver.editorWidgetLoader() }
                            .onFailure { log(Log.WARN, TAG, "assistant editor widget loader resolve failed: ${it.message}") }
                    }
                    if (assistantEnvironmentMethod == null) {
                        runCatching { assistantEnvironmentMethod = resolver.environment() }
                            .onFailure { log(Log.WARN, TAG, "assistant request environment resolve failed: ${it.message}") }
                    }
                    if (assistantCheckHostsMethod == null || assistantIsPhoneMethod == null) {
                        runCatching {
                            val (checkHosts, isPhone) = resolver.widgetHostCapability()
                            assistantCheckHostsMethod = checkHosts
                            assistantIsPhoneMethod = isPhone
                        }.onFailure {
                            log(Log.WARN, TAG, "assistant widget host capability resolve failed: ${it.message}")
                        }
                    }
                    if (assistantDisplayTransformMethod == null || assistantIsPadMethod == null) {
                        runCatching {
                            val (transform, isPad) = resolver.displayCardTransform()
                            assistantDisplayTransformMethod = transform
                            assistantIsPadMethod = isPad
                        }.onFailure {
                            log(Log.WARN, TAG, "assistant display card transform resolve failed: ${it.message}")
                        }
                    }
                }
            }.onFailure {
                log(Log.WARN, TAG, "assistant DEX parsing unavailable", it)
            }
        }

        assistantEditorWidgetLoader?.let { loadEditorWidget ->
            installAssistantHook("editor widget loader") {
                hookAssistantMamlEditor(classLoader, loadEditorWidget, registry, enabledFlag)
                loadEditorWidget.toString()
            }
        }
        assistantEnvironmentMethod?.let { buildSignal ->
            installAssistantHook("request environment") {
                hookAssistantEnvironment(buildSignal, registry)
                buildSignal.toString()
            }
        }
        val checkHosts = assistantCheckHostsMethod
        val isPhone = assistantIsPhoneMethod
        if (checkHosts != null && isPhone != null) {
            installAssistantHook("widget host capability") {
                hookAssistantWidgetHostCapability(checkHosts, isPhone, registry)
                "$checkHosts -> $isPhone"
            }
        }
        val displayTransform = assistantDisplayTransformMethod
        val isPad = assistantIsPadMethod
        if (displayTransform != null && isPad != null) {
            installAssistantHook("display card transform") {
                hookAssistantDisplayCardTransform(classLoader, displayTransform, isPad, registry)
                "$displayTransform -> $isPad"
            }
        }
    }

    private fun installAssistantHook(label: String, install: () -> String) {
        runCatching(install).onSuccess { target ->
            log(Log.INFO, TAG, "assistant DEX resolved $label: $target")
        }.onFailure {
            log(Log.WARN, TAG, "assistant $label hook unavailable: ${it.message}")
        }
    }

    private fun hookAssistantEnvironment(buildSignal: Method, registry: HookRegistry) {
        val loggedSignal = AtomicBoolean(false)
        registry.installOrReplace("assistant.environment.build_signal", buildSignal) { chain ->
            val signal = chain.proceed() as? JSONObject ?: return@installOrReplace null
            val settings = currentSettings
            if (!settings.enabled) return@installOrReplace signal
            val terminal = signal.optString("terminal")
            if (terminal == "pad" && signal.has("phoneDevice") && signal.has("phoneModel")) {
                signal.put("terminal", "phone")
                signal.put("phoneDevice", settings.device)
                signal.put("phoneModel", settings.model)
                if (loggedSignal.compareAndSet(false, true)) {
                    log(
                        Log.INFO,
                        TAG,
                        "assistant environment: terminal=$terminal -> phone, " +
                            "device=${settings.device}, model=${settings.model}, Build.DEVICE=${Build.DEVICE}",
                    )
                }
            }
            signal
        }
    }

    private fun hookAssistantWidgetHostCapability(
        checkHosts: Method,
        isPhone: Method,
        registry: HookRegistry,
    ) {
        val checkingHosts = ThreadLocal<Boolean>()
        registry.installOrReplace("assistant.widget_host.is_phone", isPhone) { chain ->
            if (enabledFlag.get() && checkingHosts.get() == true) true else chain.proceed()
        }
        registry.installOrReplace("assistant.widget_host.check_hosts", checkHosts) { chain ->
            if (!enabledFlag.get()) return@installOrReplace chain.proceed()
            val alreadyChecking = checkingHosts.get() == true
            checkingHosts.set(true)
            try {
                chain.proceed()
            } finally {
                if (!alreadyChecking) checkingHosts.remove()
            }
        }
    }

    private fun hookAssistantDisplayCardTransform(
        classLoader: ClassLoader,
        transform: Method,
        isPad: Method,
        registry: HookRegistry,
    ) {
        val usePhoneCards = ThreadLocal<Boolean>()
        val runAsPhoneCards: (io.github.libxposed.api.XposedInterface.Chain) -> Any? = { chain ->
            if (!enabledFlag.get()) {
                chain.proceed()
            } else {
                val alreadyActive = usePhoneCards.get() == true
                usePhoneCards.set(true)
                try {
                    chain.proceed()
                } finally {
                    if (!alreadyActive) usePhoneCards.remove()
                }
            }
        }
        registry.installOrReplace("assistant.display_card.is_pad", isPad) { chain ->
            if (enabledFlag.get() && usePhoneCards.get() == true) false else chain.proceed()
        }
        registry.installOrReplace("assistant.display_card.transform", transform, runAsPhoneCards)

        runCatching {
            val pagingListClass = classLoader.loadClass(
                "com.miui.personalassistant.picker.core.page.BasicPagingListFragment",
            )
            val acquireLayoutManager = pagingListClass.getDeclaredMethod(
                "acquireLayoutManager",
                Int::class.javaPrimitiveType,
            )
            registry.installOrReplace(
                "assistant.paging_list.acquire_layout_manager",
                acquireLayoutManager,
                runAsPhoneCards,
            )
            val tryUpdateMargins = pagingListClass.getDeclaredMethod("tryUpdateItemMarginsInPad")
            registry.installOrReplace(
                "assistant.paging_list.try_update_margins",
                tryUpdateMargins,
                runAsPhoneCards,
            )
        }.onFailure {
            log(Log.WARN, TAG, "assistant paging list layout hook unavailable: ${it.message}")
        }
    }

    private fun hookSystemProperties(classLoader: ClassLoader, registry: HookRegistry) {
        runCatching {
            val sysPropsClass = findClassOrNull("android.os.SystemProperties", classLoader)
                ?: Class.forName("android.os.SystemProperties")

            val getOne = sysPropsClass.getDeclaredMethod("get", String::class.java)
            val getTwo = sysPropsClass.getDeclaredMethod("get", String::class.java, String::class.java)
            val stringIntercept: (io.github.libxposed.api.XposedInterface.Chain) -> Any? = { chain ->
                val settings = currentSettings
                val key = chain.getArg(0) as? String
                val original = chain.proceed() as? String
                if (!settings.enabled || key == null) {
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
            registry.installOrReplace("theme.sysprops.get(String)", getOne, stringIntercept)
            registry.installOrReplace("theme.sysprops.get(String,String)", getTwo, stringIntercept)

            val getInt = sysPropsClass.getDeclaredMethod(
                "getInt",
                String::class.java,
                Int::class.javaPrimitiveType,
            )
            registry.installOrReplace("theme.sysprops.getInt", getInt) { chain ->
                val settings = currentSettings
                if (!settings.enabled) return@installOrReplace chain.proceed()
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
            registry.installOrReplace("theme.sysprops.getBoolean", getBoolean) { chain ->
                val settings = currentSettings
                if (!settings.enabled) return@installOrReplace chain.proceed()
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

    private fun hookFeatureParser(classLoader: ClassLoader, registry: HookRegistry) {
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
            registry.installOrReplace("theme.feature_parser.getBoolean", getBoolean) { chain ->
                val settings = currentSettings
                if (!settings.enabled) return@installOrReplace chain.proceed()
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
            registry.installOrReplace("theme.feature_parser.getString", getString) { chain ->
                val settings = currentSettings
                val key = chain.getArg(0) as? String
                val original = chain.proceed() as? String
                if (!settings.enabled || key == null) {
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

    private fun hookMiuiPcManager(classLoader: ClassLoader, registry: HookRegistry) {
        runCatching {
            val pcManagerClass = findClassOrNull("android.pc.MiuiPcManager", classLoader) ?: return
            for (methodName in listOf("supportPcMode", "isOnPcMode")) {
                val method = pcManagerClass.declaredMethods.firstOrNull {
                    it.name == methodName && it.parameterCount == 0
                } ?: continue
                registry.installOrReplace("theme.pc_manager.$methodName", method) { chain ->
                    if (!currentSettings.enabled) chain.proceed() else false
                }
                logVerbose(currentSettings, "MiuiPcManager.$methodName() -> false")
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
    private fun hookWidgetSupport(registry: HookRegistry) {
        runCatching {
            val apm = Class.forName("android.app.ApplicationPackageManager")
            val targets = apm.declaredMethods.filter {
                it.name == "getApplicationInfo" &&
                    it.parameterCount == 2 &&
                    it.parameterTypes[0] == String::class.java
            }
            for (method in targets) {
                val hookId = HotReloadHelper.signatureId("theme.widget_support.getApplicationInfo", method)
                registry.installOrReplace(hookId, method) { chain ->
                    val result = chain.proceed()
                    val settings = currentSettings
                    if (!settings.enabled) return@installOrReplace result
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
            logVerbose(currentSettings, "hooked ApplicationPackageManager.getApplicationInfo x${targets.size}")
        }.onFailure {
            log(Log.ERROR, TAG, "hookWidgetSupport failed", it)
        }
    }

    /**
     * Signature-based fallback for miuix.os.DeviceHelper to bypass obfuscated method names
     * (e.g. `k(Context): Int` in 11.6.7.0 / 91.2.1.0-HD). Rewrites TABLET (2) -> PHONE (1).
     */
    private fun hookMiuixDeviceHelper(classLoader: ClassLoader, registry: HookRegistry) {
        runCatching {
            val helperClass = findClassOrNull("miuix.os.DeviceHelper", classLoader) ?: return
            val method = helperClass.declaredMethods.firstOrNull {
                Modifier.isStatic(it.modifiers) &&
                    it.parameterCount == 1 &&
                    it.parameterTypes[0] == Context::class.java &&
                    it.returnType == Int::class.javaPrimitiveType
            } ?: return

            registry.installOrReplace("theme.miuix.device_helper", method) { chain ->
                val result = chain.proceed()
                val settings = currentSettings
                if (settings.enabled && result == 2) {
                    logVerbose(settings, "miuix.os.DeviceHelper.${method.name}(Context): 2 -> 1")
                    1
                } else {
                    result
                }
            }
            logVerbose(currentSettings, "hooked miuix.os.DeviceHelper.${method.name}(Context): Int")
        }.onFailure {
            log(Log.WARN, TAG, "hookMiuixDeviceHelper skipped: ${it.message}")
        }
    }

    /**
     * Rewrites problematic Xiaomi Theme Store CDN thumbnail URLs in GlideUrl(String, Headers)
     * before network fetch to avoid HTTP 502 on tablet widths (e.g. w1880q100, w859q90).
     */
    private fun hookWallpaperThumbnailUrls(classLoader: ClassLoader, registry: HookRegistry) {
        runCatching {
            val glideUrlClass = findClassOrNull("com.bumptech.glide.load.model.GlideUrl", classLoader) ?: return
            val ctor = glideUrlClass.declaredConstructors.firstOrNull {
                it.parameterCount == 2 && it.parameterTypes[0] == String::class.java
            } ?: return
            val loggedFirstRewrite = AtomicBoolean(false)

            registry.installOrReplace("theme.wallpaper.glide_url_ctor", ctor) { chain ->
                val settings = currentSettings
                if (!settings.enabled) return@installOrReplace chain.proceed()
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
    private fun hookGlideOkHttpFallback(classLoader: ClassLoader, registry: HookRegistry) {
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

            registry.installOrReplace("theme.wallpaper.okhttp_on_response", onResponse) { chain ->
                val settings = currentSettings
                if (!settings.enabled) return@installOrReplace chain.proceed()
                val fetcher = chain.thisObject ?: return@installOrReplace chain.proceed()
                val call = chain.getArg(0)
                val response = chain.getArg(1) ?: return@installOrReplace chain.proceed()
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
                        return@installOrReplace null
                    }
                }
                chain.proceed()
            }
            log(Log.INFO, TAG, "hooked OkHttpStreamFetcher HTTP 5xx download fallback")
        }.onFailure {
            log(Log.WARN, TAG, "hookGlideOkHttpFallback skipped: ${it.message}")
        }
    }

    private fun hookApplicationVerification(classLoader: ClassLoader, registry: HookRegistry) {
        runCatching {
            val onCreate = Application::class.java.getDeclaredMethod("onCreate")
            registry.installOrReplace("theme.app.onCreate_verify", onCreate) { chain ->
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
            "verify: enabled=${currentSettings.enabled}, miui.os.Build.IS_TABLET=$isTablet, " +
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
