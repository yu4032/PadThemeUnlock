package com.hellovoid.padthemeunlock.config

import android.content.Intent
import org.junit.Assert.assertEquals
import org.junit.Test

class BigIconConfigPublisherTest {

    @Test
    fun bootReceiverHandlesLockedAndUnlockedBoot() {
        assertEquals(true, BigIconMemlockBootReceiver.shouldHandleAction(Intent.ACTION_LOCKED_BOOT_COMPLETED))
        assertEquals(true, BigIconMemlockBootReceiver.shouldHandleAction(Intent.ACTION_BOOT_COMPLETED))
        assertEquals(false, BigIconMemlockBootReceiver.shouldHandleAction(null))
        assertEquals(false, BigIconMemlockBootReceiver.shouldHandleAction(Intent.ACTION_USER_PRESENT))
    }

    @Test
    fun memlockReadbackRequiresTheActualLauncher() {
        assertEquals(false, BigIconConfigPublisher.isLauncherMemlockReady(
            "MEMLOCK pid=10 role=spawner soft=4194304 hard=4194304 ready=1\n" +
                "MEMLOCK pid=20 role=launcher soft=65536 hard=65536 ready=0",
        ))
        assertEquals(true, BigIconConfigPublisher.isLauncherMemlockReady(
            "MEMLOCK pid=20 role=launcher soft=4194304 hard=4194304 ready=1",
        ))
        assertEquals(false, BigIconConfigPublisher.isLauncherMemlockReady(
            "MEMLOCK_RAISE_FAILED pid=20 hard",
        ))
    }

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
