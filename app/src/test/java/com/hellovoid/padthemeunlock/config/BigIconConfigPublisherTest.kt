package com.hellovoid.padthemeunlock.config

import org.junit.Assert.assertEquals
import org.junit.Test

class BigIconConfigPublisherTest {

    @Test
    fun formatConf_disabledClearsAlignAndTitle() {
        assertEquals(
            "enabled=0\n",
            BigIconConfigPublisher.formatConf(
                enabled = false,
                alignIcon = true,
                titleEnabled = true,
            ),
        )
    }

    @Test
    fun formatConf_fillModeForcesTitleOff() {
        assertEquals(
            "enabled=1\nalign_icon=0\ntitle_enabled=0\n",
            BigIconConfigPublisher.formatConf(
                enabled = true,
                alignIcon = false,
                titleEnabled = true,
            ),
        )
    }

    @Test
    fun formatConf_alignedWithTitleEnabled() {
        assertEquals(
            "enabled=1\nalign_icon=1\ntitle_enabled=1\n",
            BigIconConfigPublisher.formatConf(
                enabled = true,
                alignIcon = true,
                titleEnabled = true,
            ),
        )
    }

    @Test
    fun formatConf_alignedWithTitleDisabled() {
        assertEquals(
            "enabled=1\nalign_icon=1\ntitle_enabled=0\n",
            BigIconConfigPublisher.formatConf(
                enabled = true,
                alignIcon = true,
                titleEnabled = false,
            ),
        )
    }
}
