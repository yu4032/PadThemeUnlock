package com.hellovoid.padthemeunlock.xposed

import android.app.Activity
import android.content.ContextWrapper
import android.content.res.Configuration
import android.os.Bundle
import android.util.Log
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import com.hellovoid.padthemeunlock.config.HookSettings
import io.github.libxposed.api.XposedModule
import java.lang.reflect.Method
import java.lang.reflect.Modifier
import kotlin.math.roundToInt

/**
 * Pure Kotlin layout policy for Theme Store's `LargeIconPickerActivity` tablet sheet.
 */
object LargeIconPickerLayoutPolicy {
    const val LANDSCAPE_WIDTH_NUMERATOR = 2
    const val LANDSCAPE_WIDTH_DIVISOR = 3
    const val MIN_SHEET_WIDTH_DP = 300f
    const val ANDROID_RESOURCE_ID_MIN = 0x01000000

    fun computeSheetWidthPx(
        landscape: Boolean,
        containerWidthPx: Int,
        containerHeightPx: Int,
        density: Float,
    ): Int? {
        if (!landscape || containerWidthPx <= 0 || containerHeightPx <= 0) return null
        if (containerWidthPx <= containerHeightPx) return null

        val minSheetWidthPx = (MIN_SHEET_WIDTH_DP * density.coerceAtLeast(1f)).roundToInt()
        if (containerWidthPx <= minSheetWidthPx) return null

        val targetWidth = (containerWidthPx * LANDSCAPE_WIDTH_NUMERATOR) / LANDSCAPE_WIDTH_DIVISOR
        return maxOf(targetWidth, minSheetWidthPx).coerceAtMost(containerWidthPx)
    }

    fun computeGridItemSizePx(
        containerWidthPx: Int,
        spanCount: Int,
        borderedPx: Int,
        centerPx: Int,
    ): Int? {
        if (containerWidthPx <= 0 || spanCount <= 0 || borderedPx < 0 || centerPx < 0) return null
        val available = containerWidthPx - borderedPx * 2 - centerPx * (spanCount - 1)
        if (available <= 0) return null
        return (available / spanCount).coerceAtLeast(1)
    }

    fun isAndroidResourceId(value: Int): Boolean = value >= ANDROID_RESOURCE_ID_MIN
}

private data class PickerWidthScope(
    val activity: Activity,
    val sheetWidthPx: Int,
)

private val pickerWidthScope = ThreadLocal<PickerWidthScope?>()

private const val LARGE_ICON_PICKER_ACTIVITY_CLASS =
    "com.android.thememanager.activity.LargeIconPickerActivity"
private const val LARGE_ICON_PICKER_FRAGMENT_CLASS =
    "com.android.thememanager.activity.LargeIconPickerFragment"
private const val RECOMMEND_VM_LIST_VIEW_CLASS =
    "com.android.thememanager.recommend.view.listview.RecommendVMListView"
private const val LARGE_ICON_PICKER_ADAPTER_CLASS =
    "com.android.thememanager.recommend.view.listview.LargeIconPickerAdapter"

/**
 * Constrains `LargeIconPickerActivity`'s bottom sheet (`@id/smooth_container`) to 2/3 of the
 * container width and horizontally centers it in tablet landscape mode. Also scopes
 * `RecommendVMListView`'s static item-size calculators during `LargeIconPickerFragment.onViewCreated`
 * and synchronizes attached selector cards and recommendation previews during layout passes so
 * cards and previews remain properly sized across rotations and config changes.
 */
internal fun XposedModule.hookLargeIconPickerLayout(
    classLoader: ClassLoader,
    registry: HookRegistry,
    settingsProvider: () -> HookSettings,
) {
    val tag = "PadThemeUnlock"

    val activityClass = classLoader.loadClass(LARGE_ICON_PICKER_ACTIVITY_CLASS)
    val onCreate = activityClass.getDeclaredMethod("onCreate", Bundle::class.java)
    registry.installOrReplace(
        "theme.large_icon_picker_layout.activity.onCreate",
        onCreate,
    ) { chain ->
        val result = chain.proceed()
        val activity = chain.thisObject as? Activity
        if (activity != null) {
            runCatching { attachLargeIconPickerSheetLayout(activity, settingsProvider) }
                .onFailure { log(Log.WARN, tag, "attach large icon picker sheet layout failed", it) }
        }
        result
    }

    val fragmentClass = classLoader.loadClass(LARGE_ICON_PICKER_FRAGMENT_CLASS)
    val onViewCreated = findMethodInHierarchy(
        fragmentClass,
        "onViewCreated",
        View::class.java,
        Bundle::class.java,
    )
    if (onViewCreated != null) {
        registry.installOrReplace(
            "theme.large_icon_picker_layout.fragment.onViewCreated",
            onViewCreated,
        ) { chain ->
            val fragment = chain.thisObject
            if (fragment == null || !fragmentClass.isInstance(fragment) || !settingsProvider().enabled) {
                return@installOrReplace chain.proceed()
            }
            val view = chain.getArg(0) as? View
            val activity = resolveFragmentActivity(fragment, view)
                ?: return@installOrReplace chain.proceed()
            val sheetWidth = computeActivitySheetWidthPx(activity)
                ?: return@installOrReplace chain.proceed()

            val previous = pickerWidthScope.get()
            pickerWidthScope.set(PickerWidthScope(activity, sheetWidth))
            try {
                chain.proceed()
            } finally {
                if (previous == null) {
                    pickerWidthScope.remove()
                } else {
                    pickerWidthScope.set(previous)
                }
            }
        }
    } else {
        log(Log.WARN, tag, "LargeIconPickerFragment.onViewCreated not found")
    }

    val listViewClass = classLoader.loadClass(RECOMMEND_VM_LIST_VIEW_CLASS)
    val itemSizeMethods = listViewClass.declaredMethods
        .filter { method ->
            Modifier.isStatic(method.modifiers) &&
                method.returnType == Int::class.javaPrimitiveType &&
                method.parameterCount == 3 &&
                method.parameterTypes.all { it == Int::class.javaPrimitiveType }
        }
        .sortedBy { it.name }

    for (method in itemSizeMethods) {
        val hookId = HotReloadHelper.signatureId(
            "theme.large_icon_picker_layout.grid_item_size.${method.name}",
            method,
        )
        registry.installOrReplace(hookId, method) { chain ->
            val scope = pickerWidthScope.get() ?: return@installOrReplace chain.proceed()
            if (!settingsProvider().enabled) return@installOrReplace chain.proceed()

            val spanCount = chain.getArg(0) as? Int ?: return@installOrReplace chain.proceed()
            val arg1 = chain.getArg(1) as? Int ?: return@installOrReplace chain.proceed()
            val arg2 = chain.getArg(2) as? Int ?: return@installOrReplace chain.proceed()

            val borderedPx: Int
            val centerPx: Int
            if (LargeIconPickerLayoutPolicy.isAndroidResourceId(arg1) ||
                LargeIconPickerLayoutPolicy.isAndroidResourceId(arg2)
            ) {
                val resources = scope.activity.resources
                val resolved = runCatching {
                    val edge = if (arg1 == 0) 0 else resources.getDimensionPixelSize(arg1)
                    val center = if (arg2 == 0) 0 else resources.getDimensionPixelSize(arg2)
                    edge to center
                }.getOrNull() ?: return@installOrReplace chain.proceed()
                borderedPx = resolved.first
                centerPx = resolved.second
            } else {
                borderedPx = arg1
                centerPx = arg2
            }

            LargeIconPickerLayoutPolicy.computeGridItemSizePx(
                containerWidthPx = scope.sheetWidthPx,
                spanCount = spanCount,
                borderedPx = borderedPx,
                centerPx = centerPx,
            ) ?: chain.proceed()
        }
    }

    log(
        Log.INFO,
        tag,
        "installed large icon picker layout hooks (itemSizeMethods=${itemSizeMethods.size})",
    )
}

private fun attachLargeIconPickerSheetLayout(
    activity: Activity,
    settingsProvider: () -> HookSettings,
) {
    val resources = activity.resources
    val pkg = activity.packageName
    val dragLayerId = resources.getIdentifier("dragLayer", "id", pkg)
    val smoothContainerId = resources.getIdentifier("smooth_container", "id", pkg)
    if (dragLayerId == 0 || smoothContainerId == 0) return

    val dragLayer = activity.findViewById<ViewGroup>(dragLayerId) ?: return
    val smoothContainer = dragLayer.findViewById<View>(smoothContainerId) ?: return
    if (smoothContainer.parent !== dragLayer) return

    val selectorId = resources.getIdentifier("selector", "id", pkg)
    val selectContainerId = resources.getIdentifier("select_container", "id", pkg)
    val recommendListId = resources.getIdentifier("recommend_list", "id", pkg)
    val previewId = resources.getIdentifier("preview", "id", pkg)

    val density = resources.displayMetrics.density
    val selectorEdgeFallback = (16f * density).roundToInt()
    val selectorCenterFallback = (12f * density).roundToInt()
    val recommendCenterFallback = (4f * density).roundToInt()

    val selectorEdgeId = resources.getIdentifier("large_icon_selector_edge_padding", "dimen", pkg)
    val selectorCenterId = resources.getIdentifier("large_icon_selector_center_padding", "dimen", pkg)
    val recommendEdgeId = resources.getIdentifier("large_icon_recommend_list_padding_horizontal", "dimen", pkg)
    val recommendCenterId = resources.getIdentifier("large_icon_recommend_list_padding_center", "dimen", pkg)

    val selectorEdgePx = if (selectorEdgeId != 0) resources.getDimensionPixelSize(selectorEdgeId) else selectorEdgeFallback
    val selectorCenterPx = if (selectorCenterId != 0) resources.getDimensionPixelSize(selectorCenterId) else selectorCenterFallback
    val recommendEdgePx = if (recommendEdgeId != 0) resources.getDimensionPixelSize(recommendEdgeId) else -1
    val recommendCenterPx = if (recommendCenterId != 0) resources.getDimensionPixelSize(recommendCenterId) else recommendCenterFallback

    val initialParams = smoothContainer.layoutParams as? FrameLayout.LayoutParams ?: return
    val originalWidth = initialParams.width
    val originalGravity = initialParams.gravity
    var adjusted = false

    fun applySheetWidth() {
        val lp = smoothContainer.layoutParams as? FrameLayout.LayoutParams ?: return
        val containerWidth = dragLayer.width.takeIf { it > 0 } ?: resources.displayMetrics.widthPixels
        val targetWidth = if (settingsProvider().enabled) {
            computeActivitySheetWidthPx(activity, dragLayer)
        } else {
            null
        }

        if (targetWidth != null) {
            val verticalGravity = if (originalGravity == -1) {
                0
            } else {
                originalGravity and Gravity.VERTICAL_GRAVITY_MASK
            }
            val targetGravity = verticalGravity or Gravity.CENTER_HORIZONTAL
            if (lp.width != targetWidth || lp.gravity != targetGravity) {
                lp.width = targetWidth
                lp.gravity = targetGravity
                smoothContainer.layoutParams = lp
            }
            syncSelectorCards(
                smoothContainer = smoothContainer,
                targetWidthPx = targetWidth,
                selectorId = selectorId,
                selectContainerId = selectContainerId,
                edgePx = selectorEdgePx,
                centerPx = selectorCenterPx,
            )
            syncRecommendGrid(
                smoothContainer = smoothContainer,
                targetWidthPx = targetWidth,
                recommendListId = recommendListId,
                previewId = previewId,
                configuredEdgePx = recommendEdgePx,
                centerPx = recommendCenterPx,
            )
            adjusted = true
        } else if (adjusted) {
            if (lp.width != originalWidth || lp.gravity != originalGravity) {
                lp.width = originalWidth
                lp.gravity = originalGravity
                smoothContainer.layoutParams = lp
            }
            syncSelectorCards(
                smoothContainer = smoothContainer,
                targetWidthPx = containerWidth,
                selectorId = selectorId,
                selectContainerId = selectContainerId,
                edgePx = selectorEdgePx,
                centerPx = selectorCenterPx,
            )
            syncRecommendGrid(
                smoothContainer = smoothContainer,
                targetWidthPx = containerWidth,
                recommendListId = recommendListId,
                previewId = previewId,
                configuredEdgePx = recommendEdgePx,
                centerPx = recommendCenterPx,
            )
            adjusted = false
        }
    }

    applySheetWidth()
    dragLayer.viewTreeObserver.addOnGlobalLayoutListener {
        applySheetWidth()
    }
}

private fun syncSelectorCards(
    smoothContainer: View,
    targetWidthPx: Int,
    selectorId: Int,
    selectContainerId: Int,
    edgePx: Int,
    centerPx: Int,
) {
    if (selectorId == 0 || selectContainerId == 0) return
    val selector = smoothContainer.findViewById<ViewGroup>(selectorId) ?: return
    val cardSize = LargeIconPickerLayoutPolicy.computeGridItemSizePx(
        containerWidthPx = targetWidthPx,
        spanCount = 4,
        borderedPx = edgePx,
        centerPx = centerPx,
    ) ?: return

    var changed = false
    for (i in 0 until selector.childCount) {
        val selectContainer = selector.getChildAt(i).findViewById<View>(selectContainerId) ?: continue
        val lp = selectContainer.layoutParams ?: continue
        if (lp.width != cardSize || lp.height != cardSize) {
            lp.width = cardSize
            lp.height = cardSize
            selectContainer.layoutParams = lp
            changed = true
        }
    }
    if (changed) {
        selector.requestLayout()
    }
}

private fun syncRecommendGrid(
    smoothContainer: View,
    targetWidthPx: Int,
    recommendListId: Int,
    previewId: Int,
    configuredEdgePx: Int,
    centerPx: Int,
) {
    if (recommendListId == 0 || previewId == 0) return
    val recommendList = smoothContainer.findViewById<ViewGroup>(recommendListId) ?: return
    val edgePx = if (configuredEdgePx >= 0) configuredEdgePx else recommendList.paddingLeft
    val previewSize = LargeIconPickerLayoutPolicy.computeGridItemSizePx(
        containerWidthPx = targetWidthPx,
        spanCount = 2,
        borderedPx = edgePx,
        centerPx = centerPx,
    ) ?: return

    runCatching {
        val adapter = recommendList.javaClass.getMethod("getAdapter").invoke(recommendList)
        if (adapter != null && adapter.javaClass.name == LARGE_ICON_PICKER_ADAPTER_CLASS) {
            val intFields = adapter.javaClass.declaredFields.filter { field ->
                !Modifier.isStatic(field.modifiers) && field.type == Int::class.javaPrimitiveType
            }
            if (intFields.size == 1) {
                val field = intFields[0].apply { isAccessible = true }
                val current = field.getInt(adapter)
                if (current > 0 && current != previewSize) {
                    field.setInt(adapter, previewSize)
                }
            }
        }
    }

    var changed = false
    for (i in 0 until recommendList.childCount) {
        val preview = recommendList.getChildAt(i).findViewById<View>(previewId) ?: continue
        val lp = preview.layoutParams ?: continue
        if (lp.width != previewSize || lp.height != previewSize) {
            lp.width = previewSize
            lp.height = previewSize
            preview.layoutParams = lp
            changed = true
        }
    }
    if (changed) {
        recommendList.requestLayout()
    }
}

private fun computeActivitySheetWidthPx(activity: Activity, dragLayer: View? = null): Int? {
    val resources = activity.resources
    val landscape = resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
    val layer = dragLayer ?: run {
        val id = resources.getIdentifier("dragLayer", "id", activity.packageName)
        if (id != 0) activity.findViewById(id) else null
    }
    val containerWidth = layer?.width?.takeIf { it > 0 } ?: resources.displayMetrics.widthPixels
    val containerHeight = layer?.height?.takeIf { it > 0 } ?: resources.displayMetrics.heightPixels
    return LargeIconPickerLayoutPolicy.computeSheetWidthPx(
        landscape = landscape,
        containerWidthPx = containerWidth,
        containerHeightPx = containerHeight,
        density = resources.displayMetrics.density,
    )
}

private fun findMethodInHierarchy(
    startClass: Class<*>,
    name: String,
    vararg paramTypes: Class<*>,
): Method? {
    var current: Class<*>? = startClass
    while (current != null && current != Any::class.java) {
        val found = runCatching { current.getDeclaredMethod(name, *paramTypes) }.getOrNull()
        if (found != null) return found
        current = current.superclass
    }
    return null
}

private fun resolveFragmentActivity(fragment: Any, view: View?): Activity? {
    val fromFragment = runCatching {
        findMethodInHierarchy(fragment.javaClass, "getActivity")?.invoke(fragment) as? Activity
    }.getOrNull()
    if (fromFragment != null) return fromFragment

    var ctx = view?.context
    while (ctx is ContextWrapper) {
        if (ctx is Activity) return ctx
        ctx = ctx.baseContext
    }
    return null
}
