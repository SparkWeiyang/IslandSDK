package com.spark.islandsdk.shizuku

import com.spark.islandsdk.direct.SuperIslandEngine
import com.spark.islandsdk.direct.SuperIslandPostDelegate
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class SuperIslandShizukuDelegateTest {

    @Before
    fun setUp() {
        SuperIslandShizukuDelegate.resetAdaptiveStateForTest()
        SuperIslandEngine.postDelegate = SuperIslandPostDelegate.DIRECT
    }

    @After
    fun tearDown() {
        SuperIslandShizukuDelegate.uninstall()
        SuperIslandShizukuDelegate.resetAdaptiveStateForTest()
    }

    @Test
    fun clampHoldMsRespectsBounds() {
        assertEquals(SuperIslandShizukuDelegate.MIN_HOLD_MS, SuperIslandShizukuDelegate.clampHoldMs(10L))
        assertEquals(1500L, SuperIslandShizukuDelegate.clampHoldMs(1500L))
        assertEquals(SuperIslandShizukuDelegate.MAX_HOLD_MS, SuperIslandShizukuDelegate.clampHoldMs(99_999L))
    }

    @Test
    fun adaptiveMultiplierScalesUpOnFailureAndRecoversAfterStreak() {
        assertEquals(1.0f, SuperIslandShizukuDelegate.currentAdaptiveMultiplier(), 0.001f)
        assertEquals(1500L, SuperIslandShizukuDelegate.computeEffectiveHoldMs(1500L))

        SuperIslandShizukuDelegate.onPostVerified(alive = false)
        assertEquals(1.5f, SuperIslandShizukuDelegate.currentAdaptiveMultiplier(), 0.001f)
        assertEquals(2250L, SuperIslandShizukuDelegate.computeEffectiveHoldMs(1500L))

        repeat(10) { SuperIslandShizukuDelegate.onPostVerified(alive = false) }
        assertEquals(2.5f, SuperIslandShizukuDelegate.currentAdaptiveMultiplier(), 0.001f)
        assertEquals(3750L, SuperIslandShizukuDelegate.computeEffectiveHoldMs(1500L))
        assertEquals(SuperIslandShizukuDelegate.MAX_HOLD_MS, SuperIslandShizukuDelegate.computeEffectiveHoldMs(5000L))

        // Three consecutive alive verifications step down by 0.25x
        repeat(3) { SuperIslandShizukuDelegate.onPostVerified(alive = true) }
        assertEquals(2.25f, SuperIslandShizukuDelegate.currentAdaptiveMultiplier(), 0.001f)
    }

    @Test
    fun delegateBindingAndUninstallWorks() {
        assertFalse(SuperIslandShizukuDelegate.isInstalled())
        SuperIslandEngine.postDelegate = SuperIslandShizukuDelegate
        assertTrue(SuperIslandShizukuDelegate.isInstalled())
        assertSame(SuperIslandShizukuDelegate, SuperIslandEngine.postDelegate)

        SuperIslandShizukuDelegate.uninstall()
        assertFalse(SuperIslandShizukuDelegate.isInstalled())
        assertSame(SuperIslandPostDelegate.DIRECT, SuperIslandEngine.postDelegate)
    }
}
