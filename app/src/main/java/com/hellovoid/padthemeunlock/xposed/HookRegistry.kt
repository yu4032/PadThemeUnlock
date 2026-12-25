package com.hellovoid.padthemeunlock.xposed

import android.util.Log
import com.hellovoid.padthemeunlock.config.ModuleConfig
import io.github.libxposed.api.XposedInterface
import io.github.libxposed.api.XposedModule
import java.lang.reflect.Executable

/**
 * Pure Kotlin helpers for API 102 hot reload so hook ID generation and
 * process-to-package mapping can be unit-tested on the JVM.
 */
object HotReloadHelper {

    fun signatureId(prefix: String, executable: Executable): String {
        val params = executable.parameterTypes.joinToString(",") { it.simpleName }
        return "$prefix($params)"
    }

    fun inferPackageFromProcessName(processName: String?): String? {
        if (processName.isNullOrBlank()) return null
        return when {
            processName == ModuleConfig.TARGET_PACKAGE ||
                processName.startsWith("${ModuleConfig.TARGET_PACKAGE}:") ->
                ModuleConfig.TARGET_PACKAGE

            processName == ModuleConfig.ASSISTANT_PACKAGE ||
                processName.startsWith("${ModuleConfig.ASSISTANT_PACKAGE}:") ->
                ModuleConfig.ASSISTANT_PACKAGE

            processName == ModuleConfig.DOWNLOADS_PACKAGE ||
                processName == "android.process.media" ||
                processName.startsWith("${ModuleConfig.DOWNLOADS_PACKAGE}:") ->
                ModuleConfig.DOWNLOADS_PACKAGE

            else -> null
        }
    }
}

/**
 * Manages deterministic hook IDs and atomic `HookHandle.replaceHook(...)` upgrades
 * across libxposed API 102 hot reloads.
 */
internal class HookRegistry(
    private val module: XposedModule,
    oldHandles: List<XposedInterface.HookHandle> = emptyList(),
) {
    private val oldById = LinkedHashMap<String, XposedInterface.HookHandle>()
    private val unclaimed = ArrayList<XposedInterface.HookHandle>()

    var replacedCount: Int = 0
        private set
    var freshCount: Int = 0
        private set
    var unhookedCount: Int = 0
        private set

    init {
        for (handle in oldHandles) {
            val id = runCatching { handle.id }.getOrNull()
            if (id.isNullOrEmpty() || oldById.containsKey(id)) {
                unclaimed.add(handle)
            } else {
                oldById[id] = handle
            }
        }
    }

    fun installOrReplace(
        id: String,
        executable: Executable,
        hooker: XposedInterface.Hooker,
    ): XposedInterface.HookHandle {
        val existing = oldById.remove(id)
        if (existing != null) {
            val sameExec = runCatching { existing.executable == executable }.getOrDefault(false)
            if (sameExec) {
                val replaced = runCatching { existing.replaceHook(hooker) }
                val handle = replaced.getOrNull()
                if (handle != null) {
                    replacedCount++
                    return handle
                }
                module.log(
                    Log.WARN,
                    "PadThemeUnlock",
                    "replaceHook failed for $id, reinstalling",
                    replaced.exceptionOrNull(),
                )
            }
            runCatching { existing.unhook() }
            unhookedCount++
        }

        val handle = module.hook(executable)
            .setId(id)
            .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
            .intercept(hooker)
        freshCount++
        return handle
    }

    fun unhookRemaining() {
        for (handle in oldById.values) {
            runCatching { handle.unhook() }
            unhookedCount++
        }
        oldById.clear()
        for (handle in unclaimed) {
            runCatching { handle.unhook() }
            unhookedCount++
        }
        unclaimed.clear()
    }
}
