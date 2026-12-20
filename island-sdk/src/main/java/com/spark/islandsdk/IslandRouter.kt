package com.spark.islandsdk

/**
 * 通道路由器（纯逻辑，无 Android 运行时强依赖，便于单测）。
 *
 * 自动路由（[IslandChannel.AUTO]）优先级：
 * 1. 小米澎湃 OS 3+ 且超级岛可用并已授予焦点通知权限 → [IslandChannel.SUPER_ISLAND]
 * 2. vivo / iQOO 设备且「实况蓝岛」已安装并就绪 → [IslandChannel.BLUE_ISLAND]
 * 3. 其他设备或上述条件未就绪 → [IslandChannel.LIVE_UPDATE]（Android 16+ 走标准 Live Update，低版本降级为普通持续通知）
 */
object IslandRouter {

    fun recommendChannel(
        superIslandSupported: Boolean,
        superIslandPermissionGranted: Boolean,
        isVivoFamily: Boolean,
        blueIslandReady: Boolean,
    ): IslandChannel = when {
        superIslandSupported && superIslandPermissionGranted -> IslandChannel.SUPER_ISLAND
        isVivoFamily && blueIslandReady -> IslandChannel.BLUE_ISLAND
        else -> IslandChannel.LIVE_UPDATE
    }

    fun resolveChannel(
        requested: IslandChannel,
        capabilities: IslandCapabilities,
    ): IslandChannel = when (requested) {
        IslandChannel.AUTO -> recommendChannel(
            superIslandSupported = capabilities.superIslandSupported,
            superIslandPermissionGranted = capabilities.superIslandPermissionGranted,
            isVivoFamily = capabilities.isVivoFamily,
            blueIslandReady = capabilities.blueIsland.isReady,
        )
        else -> requested
    }
}
