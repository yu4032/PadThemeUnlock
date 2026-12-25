package com.hellovoid.padthemeunlock.xposed

import android.content.Context
import android.util.Log
import io.github.libxposed.api.XposedModule
import java.lang.reflect.Method
import java.util.concurrent.atomic.AtomicBoolean

internal fun XposedModule.hookAssistantMamlEditor(
    classLoader: ClassLoader,
    loadEditorWidget: Method,
    registry: HookRegistry,
    enabledFlag: AtomicBoolean,
) {
    val resourceUtils = classLoader.loadClass("com.miui.maml.widget.edit.MamlutilKt")
    val intType = Int::class.javaPrimitiveType
    val findWidget = resourceUtils.getDeclaredMethod(
        "findLocalMamlInfo",
        Context::class.java, String::class.java, String::class.java,
        intType, intType, intType, String::class.java,
    )

    val editing = ThreadLocal<Boolean>()
    registry.installOrReplace("assistant.maml_editor.findLocalMamlInfo", findWidget) { chain ->
        if (!enabledFlag.get()) return@installOrReplace chain.proceed()
        val result = chain.proceed()
        val width = chain.getArg(3) as Int
        val height = chain.getArg(4) as Int
        if (editing.get() != true || result !is List<*> || result.isNotEmpty() ||
            width < 2 || height < 2 || width % 2 != 0 || height % 2 != 0 ||
            (width == 2 && height == 2)
        ) {
            return@installOrReplace result
        }

        // The editor can receive launcher grid spans at twice the resource's grid scale.
        val args = chain.args.toTypedArray()
        args[3] = width / 2
        args[4] = height / 2
        val fallback = chain.proceed(args)
        if (fallback is List<*> && fallback.isNotEmpty()) {
            log(Log.INFO, "PadThemeUnlock", "editor resource: ${width}x${height} -> ${args[3]}x${args[4]}")
            fallback
        } else {
            result
        }
    }
    registry.installOrReplace("assistant.maml_editor.loadWidget", loadEditorWidget) { chain ->
        if (!enabledFlag.get()) return@installOrReplace chain.proceed()
        editing.set(true)
        try {
            chain.proceed()
        } finally {
            editing.remove()
        }
    }
}
