package com.hellovoid.padthemeunlock.xposed

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AssistantMamlEditorLayoutTest {

    @Test
    fun landscape2x2Widget_compactsFrameToLeaveSpaceForEditor() {
        val layout = computeEditorPreviewLayout(
            landscape = true,
            originalFrameHeight = 954,
            availableHeight = 983,
            frameWidth = 1125,
            previewWidth = 367,
            previewHeight = 367,
            widgetRectWidth = 576,
            widgetRectHeight = 576,
            density = 2.8125f,
        )

        assertNotNull(layout)
        assertEquals(1f, layout!!.scale, 0.0001f)
        assertEquals(457, layout.frameHeight)
        assertTrue(layout.adjusted)
        assertTrue(983 - layout.frameHeight > 983 / 2)
    }

    @Test
    fun landscape4x4Widget_scalesDownWithinHalfAvailableHeight() {
        val layout = computeEditorPreviewLayout(
            landscape = true,
            originalFrameHeight = 954,
            availableHeight = 983,
            frameWidth = 1125,
            previewWidth = 750,
            previewHeight = 750,
            widgetRectWidth = 1152,
            widgetRectHeight = 1152,
            density = 2.8125f,
        )

        assertNotNull(layout)
        assertTrue(layout!!.scale < 0.6f)
        assertEquals(492, layout.frameHeight)
        assertTrue(layout.adjusted)
    }

    @Test
    fun emptyWidgetRect_stillCompactsFrameInLandscape() {
        val layout = computeEditorPreviewLayout(
            landscape = true,
            originalFrameHeight = 954,
            availableHeight = 983,
            frameWidth = 1125,
            previewWidth = 367,
            previewHeight = 367,
            widgetRectWidth = 0,
            widgetRectHeight = 0,
            density = 2.8125f,
        )

        assertNotNull(layout)
        assertEquals(1f, layout!!.scale, 0.0001f)
        assertEquals(457, layout.frameHeight)
        assertTrue(layout.adjusted)
    }

    @Test
    fun tallPortrait_leavesFrameUntouched() {
        val layout = computeEditorPreviewLayout(
            landscape = false,
            originalFrameHeight = 954,
            availableHeight = 2000,
            frameWidth = 1125,
            previewWidth = 367,
            previewHeight = 367,
            widgetRectWidth = 576,
            widgetRectHeight = 576,
            density = 2.8125f,
        )

        assertNotNull(layout)
        assertEquals(1f, layout!!.scale, 0.0001f)
        assertEquals(954, layout.frameHeight)
        assertFalse(layout.adjusted)
    }

    @Test
    fun compactSplitScreenPortrait_compactsFrame() {
        val layout = computeEditorPreviewLayout(
            landscape = false,
            originalFrameHeight = 954,
            availableHeight = 983,
            frameWidth = 1125,
            previewWidth = 367,
            previewHeight = 367,
            widgetRectWidth = 576,
            widgetRectHeight = 576,
            density = 2.8125f,
        )

        assertNotNull(layout)
        assertTrue(layout!!.adjusted)
        assertTrue(layout.frameHeight <= 491)
    }
}
