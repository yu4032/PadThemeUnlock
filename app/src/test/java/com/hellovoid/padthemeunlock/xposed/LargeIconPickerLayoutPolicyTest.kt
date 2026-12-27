package com.hellovoid.padthemeunlock.xposed

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LargeIconPickerLayoutPolicyTest {

    @Test
    fun computeSheetWidthPx_redmiKPadLandscape_returnsTwoThirdsWidth() {
        val width = LargeIconPickerLayoutPolicy.computeSheetWidthPx(
            landscape = true,
            containerWidthPx = 3008,
            containerHeightPx = 1880,
            density = 2.8125f,
        )
        assertEquals(2005, width)
    }

    @Test
    fun computeSheetWidthPx_elevenInchTabletLandscape_returnsTwoThirdsWidth() {
        val width = LargeIconPickerLayoutPolicy.computeSheetWidthPx(
            landscape = true,
            containerWidthPx = 2560,
            containerHeightPx = 1600,
            density = 2.0f,
        )
        assertEquals(1706, width)
    }

    @Test
    fun computeSheetWidthPx_portrait_returnsNull() {
        assertNull(
            LargeIconPickerLayoutPolicy.computeSheetWidthPx(
                landscape = false,
                containerWidthPx = 1880,
                containerHeightPx = 3008,
                density = 2.8125f,
            ),
        )
        assertNull(
            LargeIconPickerLayoutPolicy.computeSheetWidthPx(
                landscape = true,
                containerWidthPx = 1880,
                containerHeightPx = 3008,
                density = 2.8125f,
            ),
        )
    }

    @Test
    fun computeSheetWidthPx_narrowFreeformLandscape_returnsNull() {
        assertNull(
            LargeIconPickerLayoutPolicy.computeSheetWidthPx(
                landscape = true,
                containerWidthPx = 800,
                containerHeightPx = 600,
                density = 2.8125f,
            ),
        )
    }

    @Test
    fun computeSheetWidthPx_mediumFreeformLandscape_clampsToMinFloor() {
        val width = LargeIconPickerLayoutPolicy.computeSheetWidthPx(
            landscape = true,
            containerWidthPx = 950,
            containerHeightPx = 600,
            density = 2.8125f,
        )
        assertEquals(844, width)
    }

    @Test
    fun computeGridItemSizePx_fourCardSelectorAndTwoColumnRecommend() {
        val selectorItem = LargeIconPickerLayoutPolicy.computeGridItemSizePx(
            containerWidthPx = 2005,
            spanCount = 4,
            borderedPx = 45,
            centerPx = 34,
        )
        assertEquals(453, selectorItem)

        val recommendItem = LargeIconPickerLayoutPolicy.computeGridItemSizePx(
            containerWidthPx = 2005,
            spanCount = 2,
            borderedPx = 34,
            centerPx = 11,
        )
        assertEquals(963, recommendItem)
    }

    @Test
    fun computeGridItemSizePx_invalidInputs_returnNull() {
        assertNull(LargeIconPickerLayoutPolicy.computeGridItemSizePx(0, 4, 45, 34))
        assertNull(LargeIconPickerLayoutPolicy.computeGridItemSizePx(1002, 0, 45, 34))
        assertNull(LargeIconPickerLayoutPolicy.computeGridItemSizePx(1002, 4, -1, 34))
        assertNull(LargeIconPickerLayoutPolicy.computeGridItemSizePx(1002, 4, 45, -1))
        assertNull(LargeIconPickerLayoutPolicy.computeGridItemSizePx(100, 4, 45, 34))
    }

    @Test
    fun isAndroidResourceId_checksLowerBound() {
        assertFalse(LargeIconPickerLayoutPolicy.isAndroidResourceId(0))
        assertFalse(LargeIconPickerLayoutPolicy.isAndroidResourceId(45))
        assertFalse(LargeIconPickerLayoutPolicy.isAndroidResourceId(0x00ffffff))
        assertTrue(LargeIconPickerLayoutPolicy.isAndroidResourceId(0x01000000))
        assertTrue(LargeIconPickerLayoutPolicy.isAndroidResourceId(0x7f070123))
    }
}
