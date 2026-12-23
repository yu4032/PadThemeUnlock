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
        private val installedDeviceHelper = AtomicBoolean(false)
        private val loggedVerification = AtomicBoolean(false)
    }

    override fun onPackageLoaded(param: XposedModuleInterface.PackageLoadedParam) {
        if (param.packageName != ModuleConfig.TARGET_PACKAGE) return
        if (!installedForTarget.compareAndSet(false, true)) return

        val settings = loadSettings()
        if (!settings.enabled) return

        log(
            Log.INFO,
            TAG,
            "loading API ${apiVersion} hooks for ${param.packageName} " +
                "(spoofDevice=${settings.spoofDevice}, device=${settings.device}, model=${settings.model})",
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
        if (settings.unlockWidgets) {
            hookWidgetSupport(settings)
        }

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
                if (settings.spoofAssistant) {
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
                spoofDevice = prefs.getBoolean(ModuleConfig.KEY_SPOOF_DEVICE, true),
                spoofAssistant = prefs.getBoolean(ModuleConfig.KEY_SPOOF_ASSISTANT, false),
                presetId = preset.id,
                device = device,
                model = model,
                marketName = marketName,
                unlockWidgets = prefs.getBoolean(ModuleConfig.KEY_UNLOCK_WIDGETS, true),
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

            if (settings.spoofDevice) {
                val deviceField = miuiBuild.declaredFields.firstOrNull {
                    it.name == "DEVICE" && Modifier.isStatic(it.modifiers) && it.type == String::class.java
                }
                if (deviceField != null) {
                    deviceField.isAccessible = true
                    deviceField.set(null, settings.device)
                    logVerbose(settings, "miui.os.Build.DEVICE -> ${settings.device}")
                }
            }
        }.onFailure {
            log(Log.ERROR, TAG, "patchMiuiBuild failed", it)
        }
    }

    private fun patchAndroidBuild(settings: HookSettings) {
        if (!settings.spoofDevice) return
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
