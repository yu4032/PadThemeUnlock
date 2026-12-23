package com.hellovoid.padthemeunlock.xposed

import android.app.Application
import android.content.Context
import android.os.Build
import android.util.Log
import com.hellovoid.padthemeunlock.config.HookSettings
import com.hellovoid.padthemeunlock.config.ModuleConfig
import io.github.libxposed.api.XposedModule
import io.github.libxposed.api.XposedModuleInterface
import java.lang.reflect.Modifier
import java.util.concurrent.atomic.AtomicBoolean

class HookEntry : XposedModule() {

    companion object {
        private const val TAG = "PadThemeUnlock"
        private val installedForTarget = AtomicBoolean(false)
        private val installedDeviceHelper = AtomicBoolean(false)
        private val loggedVerification = AtomicBoolean(false)
    }

    override fun onPackageLoaded(param: XposedModuleInterface.PackageLoadedParam) {
        if (param.packageName != ModuleConfig.TARGET_PACKAGE) return
        if (!installedForTarget.compareAndSet(false, true)) return

        val settings = loadSettings()
        if (!settings.enabled) {
            log(Log.INFO, TAG, "disabled by user settings, skipping hooks")
            return
        }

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

        // 6. Log one-shot verification once Application.onCreate completes.
        hookApplicationVerification(classLoader)
    }

    override fun onPackageReady(param: XposedModuleInterface.PackageReadyParam) {
        if (param.packageName != ModuleConfig.TARGET_PACKAGE) return
        val settings = loadSettings()
        if (!settings.enabled) return
        hookMiuixDeviceHelper(param.classLoader, settings)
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
