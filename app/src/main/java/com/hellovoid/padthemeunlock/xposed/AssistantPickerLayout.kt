package com.hellovoid.padthemeunlock.xposed

import android.app.Activity
import android.content.res.Configuration
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import java.util.concurrent.atomic.AtomicBoolean

internal fun fitAssistantPickerToNavigation(activity: Activity, enabledFlag: AtomicBoolean) {
    val resources = activity.resources
    val packageName = activity.packageName
    val content = activity.findViewById<View>(
        resources.getIdentifier("picker_content", "id", packageName),
    ) ?: return
    val panel = content.parent as? LinearLayout ?: return
    val navigation = panel.findViewById<View>(
        resources.getIdentifier("picker_navigation", "id", packageName),
    ) ?: return
    val divider = panel.findViewById<View>(
        resources.getIdentifier("picker_split_divider", "id", packageName),
    ) ?: return
    val stockWidthId = resources.getIdentifier(
        "pa_layout_picker_activity_content_width", "dimen", packageName,
    )
    if (stockWidthId == 0 || panel.orientation != LinearLayout.HORIZONTAL ||
        navigation.parent !== panel || divider.parent !== panel
    ) {
        return
    }

    var adjustedWidth: Int? = null
    panel.viewTreeObserver.addOnGlobalLayoutListener {
        val params = content.layoutParams as? LinearLayout.LayoutParams
            ?: return@addOnGlobalLayoutListener
        val split = navigation.visibility == View.VISIBLE && divider.visibility == View.VISIBLE
        if (!enabledFlag.get()) {
            if (params.width == adjustedWidth) {
                val stockWidth = if (split) {
                    resources.getDimensionPixelOffset(stockWidthId)
                } else {
                    ViewGroup.LayoutParams.MATCH_PARENT
                }
                if (params.width != stockWidth) {
                    params.width = stockWidth
                    content.layoutParams = params
                }
            }
            adjustedWidth = null
            return@addOnGlobalLayoutListener
        }
        val landscape = resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
        val width = if (split && landscape) {
            val available = panel.width - panel.paddingLeft - panel.paddingRight
            val detailWidth = available - navigation.width - divider.width
            if (navigation.width <= 0 || detailWidth <= 0) return@addOnGlobalLayoutListener
            detailWidth
        } else if (params.width == adjustedWidth) {
            if (split) resources.getDimensionPixelOffset(stockWidthId) else ViewGroup.LayoutParams.MATCH_PARENT
        } else {
            adjustedWidth = null
            return@addOnGlobalLayoutListener
        }

        adjustedWidth = if (split && landscape) width else null
        if (params.width != width) {
            params.width = width
            content.layoutParams = params
        }
    }
}
