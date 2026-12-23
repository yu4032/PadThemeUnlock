package com.hellovoid.padthemeunlock.xposed

import android.app.Activity
import android.content.res.Configuration
import android.graphics.Rect
import android.os.Bundle
import android.view.View
import io.github.libxposed.api.XposedModule
import kotlin.math.roundToInt

internal fun XposedModule.hookAssistantMamlEditorLayout(classLoader: ClassLoader) {
    val editor = classLoader.loadClass("com.miui.personalassistant.maml.edit.EditMamlActivity")
    val onCreate = editor.getDeclaredMethod("onCreate", Bundle::class.java)
    val getWidgetRect = editor.getMethod("getRect")
    hook(onCreate).intercept { chain ->
        val result = chain.proceed()
        val activity = chain.thisObject as Activity
        val widgetRect = getWidgetRect.invoke(activity) as? Rect
        if (widgetRect != null) {
            fitLandscapeEditor(activity, Rect(widgetRect))
        }
        result
    }
}

private fun fitLandscapeEditor(activity: Activity, widgetRect: Rect) {
    val resources = activity.resources
    fun view(name: String): View? =
        activity.findViewById(resources.getIdentifier(name, "id", activity.packageName))

    val window = activity.window.decorView
    var originalFrameHeight = 0
    var adjustedFrameHeight: Int? = null
    var originalContentHeight = 0
    var adjustedContentHeight: Int? = null
    window.viewTreeObserver.addOnGlobalLayoutListener {
        val sheet = view("miuix_bottom_sheet_container_view") ?: return@addOnGlobalLayoutListener
        val content = view("content_container") ?: return@addOnGlobalLayoutListener
        val frame = view("mamlContainerParent") ?: return@addOnGlobalLayoutListener
        val preview = view("mamlContainer") ?: return@addOnGlobalLayoutListener
        if (content.parent !== sheet || preview.parent !== frame) return@addOnGlobalLayoutListener

        val landscape = resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
        val contentParams = content.layoutParams
        if (contentParams.height != adjustedContentHeight) originalContentHeight = contentParams.height
        val requestedContentHeight = if (landscape && sheet.height > 0 && originalContentHeight > 0) {
            // The centered tablet sheet can be taller than the fixed fragment height.
            maxOf(originalContentHeight, sheet.height - sheet.paddingTop - sheet.paddingBottom)
        } else {
            originalContentHeight
        }
        adjustedContentHeight = if (landscape) requestedContentHeight else null
        if (contentParams.height != requestedContentHeight) {
            contentParams.height = requestedContentHeight
            content.layoutParams = contentParams
        }

        val frameParams = frame.layoutParams
        if (frameParams.height != adjustedFrameHeight) originalFrameHeight = frameParams.height
        val scale = if (landscape && !widgetRect.isEmpty && preview.width > 0 && preview.height > 0) {
            minOf(1f, widgetRect.width().toFloat() / preview.width, widgetRect.height().toFloat() / preview.height)
        } else {
            1f
        }
        if (preview.scaleX != scale) preview.scaleX = scale
        if (preview.scaleY != scale) preview.scaleY = scale
        val height = if (scale < 1f && originalFrameHeight > 0) {
            originalFrameHeight - (preview.height * (1f - scale)).roundToInt()
        } else {
            originalFrameHeight
        }
        adjustedFrameHeight = if (landscape) height else null
        if (frameParams.height != height && height > 0) {
            frameParams.height = height
            frame.layoutParams = frameParams
        }
    }
}
