package com.hellovoid.padthemeunlock.xposed

import android.content.Context
import org.json.JSONObject
import org.luckypray.dexkit.DexKitBridge
import org.luckypray.dexkit.query.FindMethod
import org.luckypray.dexkit.query.enums.StringMatchType
import org.luckypray.dexkit.query.matchers.FieldMatcher
import org.luckypray.dexkit.query.matchers.MethodMatcher
import org.luckypray.dexkit.result.MethodData
import java.lang.reflect.Method
import java.lang.reflect.Modifier

internal class AssistantDexResolver(
    private val dex: DexKitBridge,
    private val classLoader: ClassLoader,
) {
    fun environment(): Method = findUnique(
        "request environment",
        MethodMatcher.create()
            .modifiers(Modifier.STATIC)
            .paramTypes(Context::class.java, String::class.java)
            .returnType(JSONObject::class.java)
            .usingStrings("terminal", "phoneModel", "phoneDevice", "assistantVersion", "connectionType"),
    ).getMethodInstance(classLoader)

    fun widgetHostCapability(): Pair<Method, Method> {
        val hostCheck = findUnique(
            "widget host check",
            MethodMatcher.create()
                .paramCount(0)
                .returnType(Void.TYPE)
                .usingStrings("supportPaidWidget", "com.android.thememanager", "com.miui.home"),
        )
        val phoneChecks = dex.findMethod(
            FindMethod.create().searchInMethod(hostCheck.invokes).matcher(
                MethodMatcher.create()
                    .modifiers(Modifier.STATIC)
                    .paramCount(0)
                    .returnType("boolean")
                    .addUsingField(FieldMatcher.create().name("PHONE")),
            ),
        )
        val phoneCheck = phoneChecks.singleOrNull()
            ?: error("widget host phone predicate matched ${phoneChecks.size} methods")
        return hostCheck.getMethodInstance(classLoader) to phoneCheck.getMethodInstance(classLoader)
    }

    fun displayCardTransform(): Pair<Method, Method> {
        val transform = findUnique(
            "display card transform",
            MethodMatcher.create()
                .modifiers(Modifier.STATIC)
                .paramTypes(List::class.java, Boolean::class.javaPrimitiveType!!)
                .usingStrings("cardContentList", "expandContent", "parse styles failed"),
        )
        val padChecks = dex.findMethod(
            FindMethod.create().searchInMethod(transform.invokes).matcher(
                MethodMatcher.create()
                    .modifiers(Modifier.STATIC)
                    .paramCount(0)
                    .returnType("boolean")
                    .addUsingField(FieldMatcher.create().name("PAD")),
            ),
        )
        val padCheck = padChecks.singleOrNull()
            ?: error("display card transform pad predicate matched ${padChecks.size} methods")
        return transform.getMethodInstance(classLoader) to padCheck.getMethodInstance(classLoader)
    }

    fun editorWidgetLoader(): Method = findUnique(
        "editor widget loader",
        MethodMatcher.create()
            .name("run")
            .paramCount(0)
            .returnType(Void.TYPE)
            .addUsingString("EditMamlFragmentViewModel", StringMatchType.Equals)
            .addUsingString("getMamlWidgetInfo -> mamlVersion =", StringMatchType.Contains)
            .addInvoke(
                MethodMatcher.create()
                    .declaredClass("com.miui.maml.widget.edit.MamlutilKt")
                    .name("firstNumber"),
            ),
    ).getMethodInstance(classLoader)

    private fun findUnique(label: String, matcher: MethodMatcher): MethodData {
        val matches = dex.findMethod(FindMethod.create().matcher(matcher))
        return matches.singleOrNull() ?: error("$label matched ${matches.size} methods")
    }
}
