package com.spark.islandsdk

import org.junit.Assert.assertEquals
import org.junit.Test

class IslandRouterTest {

    private fun caps(
        superSupported: Boolean = false,
        superPerm: Boolean = false,
        isVivo: Boolean = false,
        blueReady: Boolean = false,
    ) = IslandCapabilities(
        apiLevel = 36,
        manufacturer = if (isVivo) "vivo" else "Google",
        brand = if (isVivo) "vivo" else "google",
        notificationsEnabled = true,
        liveUpdateSupported = true,
        liveUpdatePermissionGranted = true,
        superIslandSupported = superSupported,
        superIslandPermissionGranted = superPerm,
        isVivoFamily = isVivo,
        blueIsland = BlueIslandStatus(
            installed = blueReady,
            publicApiSupported = blueReady,
            protocolVersion = if (blueReady) 2 else 0,
            notificationEnabled = blueReady,
            channelEnabled = blueReady,
        ),
        recommendedChannel = IslandRouter.recommendChannel(
            superIslandSupported = superSupported,
            superIslandPermissionGranted = superPerm,
            isVivoFamily = isVivo,
            blueIslandReady = blueReady,
        ),
    )

    @Test
    fun autoRoutesToSuperIslandOnHyperOs3WithFocusPermission() {
        val resolved = IslandRouter.resolveChannel(
            IslandChannel.AUTO,
            caps(superSupported = true, superPerm = true),
        )
        assertEquals(IslandChannel.SUPER_ISLAND, resolved)
    }

    @Test
    fun autoFallsBackToLiveUpdateWhenHyperFocusPermissionMissing() {
        val resolved = IslandRouter.resolveChannel(
            IslandChannel.AUTO,
            caps(superSupported = true, superPerm = false),
        )
        assertEquals(IslandChannel.LIVE_UPDATE, resolved)
    }

    @Test
    fun autoRoutesToBlueIslandOnVivoWhenHostReady() {
        val resolved = IslandRouter.resolveChannel(
            IslandChannel.AUTO,
            caps(isVivo = true, blueReady = true),
        )
        assertEquals(IslandChannel.BLUE_ISLAND, resolved)
    }

    @Test
    fun autoFallsBackToLiveUpdateOnVivoWhenBlueIslandNotReady() {
        val resolved = IslandRouter.resolveChannel(
            IslandChannel.AUTO,
            caps(isVivo = true, blueReady = false),
        )
        assertEquals(IslandChannel.LIVE_UPDATE, resolved)
    }

    @Test
    fun explicitChannelAlwaysOverridesAutoRecommendation() {
        val c = caps(superSupported = true, superPerm = true)
        assertEquals(IslandChannel.LIVE_UPDATE, IslandRouter.resolveChannel(IslandChannel.LIVE_UPDATE, c))
        assertEquals(IslandChannel.BLUE_ISLAND, IslandRouter.resolveChannel(IslandChannel.BLUE_ISLAND, c))
    }
}
