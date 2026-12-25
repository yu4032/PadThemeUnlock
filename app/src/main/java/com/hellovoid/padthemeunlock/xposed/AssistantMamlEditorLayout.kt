package com.hellovoid.padthemeunlock.xposed

import android.app.Activity
import android.content.res.Configuration
import android.graphics.Rect
import android.os.Bundle
import android.view.View
import io.github.libxposed.api.XposedModule
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.roundToInt

internal data class EditorPreviewLayout(
    val scale: Float,
    val frameHeight: Int,
    val adjusted: Boolean,
)

internal fun computeEditorPreviewLayout(
    landscape: Boolean,
    originalFrameHeight: Int,
    availableHeight: Int,
    frameWidth: Int,
    previewWidth: Int,
    previewHeight: Int,
    widgetRectWidth: Int,
    widgetRectHeight: Int,
    density: Float,
): EditorPreviewLayout? {
    if (originalFrameHeight <= 0 || availableHeight <= 0 || previewWidth <= 0 || previewHeight <= 0) {
        return null
    }
    val previewPaddingPx = (16f * density).roundToInt().coerceAtLeast(0) * 2
    val maxFrameHeight = (availableHeight * 0.50f).roundToInt().coerceAtLeast(previewPaddingPx + 1)
    val shouldCompact = landscape || originalFrameHeight > maxFrameHeight
    if (!shouldCompact) {
        return EditorPreviewLayout(
            scale = 1f,
            frameHeight = originalFrameHeight,
            adjusted = false,
        )
    }

    val rectScale = if (widgetRectWidth > 0 && widgetRectHeight > 0) {
        minOf(
            widgetRectWidth.toFloat() / previewWidth,
            widgetRectHeight.toFloat() / previewHeight,
        )
    } else {
        1f
    }
    val innerMaxHeight = (maxFrameHeight - previewPaddingPx).coerceAtLeast(1)
    val heightScale = innerMaxHeight.toFloat() / previewHeight
    val widthScale = if (frameWidth > previewPaddingPx) {
        (frameWidth - previewPaddingPx).toFloat() / previewWidth
    } else {
        1f
    }
    val scale = minOf(1f, rectScale, heightScale, widthScale).coerceAtLeast(0.1f)
    val fittedHeight = (previewHeight * scale).roundToInt() + previewPaddingPx
    val frameHeight = minOf(originalFrameHeight, maxFrameHeight, fittedHeight).coerceAtLeast(1)
    return EditorPreviewLayout(
        scale = scale,
        frameHeight = frameHeight,
        adjusted = true,
    )
}

internal fun XposedModule.hookAssistantMamlEditorLayout(
    classLoader: ClassLoader,
    registry: HookRegistry,
    enabledFlag: AtomicBoolean,
) {
    val editor = classLoader.loadClass("com.miui.personalassistant.maml.edit.EditMamlActivity")
    val onCreate = editor.getDeclaredMethod("onCreate", Bundle::class.java)
    val getWidgetRect = runCatching { editor.getMethod("getRect") }.getOrNull()
    registry.installOrReplace("assistant.editor_layout.onCreate", onCreate) { chain ->
        val result = chain.proceed()
        if (enabledFlag.get()) {
            val activity = chain.thisObject as Activity
            val widgetRect = runCatching { getWidgetRect?.invoke(activity) as? Rect }.getOrNull()
            fitLandscapeEditor(activity, if (widgetRect != null) Rect(widgetRect) else Rect(), enabledFlag)
        }
        result
    }
}

private fun fitLandscapeEditor(
    activity: Activity,
    widgetRect: Rect,
    enabledFlag: AtomicBoolean,
) {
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

        if (!enabledFlag.get()) {
            if (adjustedContentHeight != null) {
                val contentParams = content.layoutParams
                if (originalContentHeight > 0 && contentParams.height != originalContentHeight) {
                    contentParams.height = originalContentHeight
                    content.layoutParams = contentParams
                }
                adjustedContentHeight = null
            }
            if (adjustedFrameHeight != null) {
                val frameParams = frame.layoutParams
                if (originalFrameHeight > 0 && frameParams.height != originalFrameHeight) {
                    frameParams.height = originalFrameHeight
                    frame.layoutParams = frameParams
                }
                adjustedFrameHeight = null
            }
            if (preview.scaleX != 1f) preview.scaleX = 1f
            if (preview.scaleY != 1f) preview.scaleY = 1f
            return@addOnGlobalLayoutListener
        }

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

        val scrollParent = view("scrollViewParent")
        val buttonBody = view("picker_edit_button_body")
        val availableHeight = when {
            scrollParent != null && scrollParent.bottom > frame.top -> scrollParent.bottom - frame.top
            buttonBody != null && buttonBody.top > frame.top -> buttonBody.top - frame.top
            else -> return@addOnGlobalLayoutListener
        }

        val frameParams = frame.layoutParams
        if (frameParams.height != adjustedFrameHeight && frameParams.height > 0) {
            originalFrameHeight = frameParams.height
        }
        val layout = computeEditorPreviewLayout(
            landscape = landscape,
            originalFrameHeight = originalFrameHeight,
            availableHeight = availableHeight,
            frameWidth = frame.width,
            previewWidth = preview.width,
            previewHeight = preview.height,
            widgetRectWidth = widgetRect.width(),
            widgetRectHeight = widgetRect.height(),
            density = resources.displayMetrics.density,
        ) ?: return@addOnGlobalLayoutListener

        if (preview.scaleX != layout.scale) preview.scaleX = layout.scale
        if (preview.scaleY != layout.scale) preview.scaleY = layout.scale
        adjustedFrameHeight = if (layout.adjusted) layout.frameHeight else null
        if (frameParams.height != layout.frameHeight) {
            frameParams.height = layout.frameHeight
            frame.layoutParams = frameParams
        }
    }
}
