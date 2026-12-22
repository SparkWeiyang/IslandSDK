package com.spark.islandsdk

import android.content.Context
import android.os.Build
import com.spark.islandsdk.blueisland.BlueIslandClient
import com.spark.islandsdk.direct.HyperCapability
import com.spark.islandsdk.direct.LiveUpdateEngine
import com.spark.islandsdk.direct.SuperIslandEngine
import java.util.concurrent.ConcurrentHashMap

/**
 * 实况通知 SDK（IslandSDK）统一门面。
 *
 * 两大部分能力一站式接入：
 * - **第一部分（应用直发上岛，无需安装宿主）**：
 *   1. Android 16+ 标准 Live Update（[LiveUpdateEngine]）
 *   2. 小米澎湃 OS 3+ 超级岛（[SuperIslandEngine]）
 * - **第二部分（实况蓝岛代理上岛，vivo OriginOS 原子岛）**：
 *   3. 实况蓝岛公开调用（[BlueIslandClient]）
 *
 * 最小接入示例：
 * ```kotlin
 * IslandSdk.show(
 *     context,
 *     IslandRequest(
 *         sessionId = "order_01",
 *         title = "外卖配送中",
 *         body = "骑手距您 300 米，预计 3 分钟送达",
 *         shortText = "距您300米",
 *         scene = IslandScene.PROGRESS,
 *         progress = 72,
 *     ),
 * )
 * ```
 */
object IslandSdk {

    const val SDK_VERSION = "2.2.0"

    /** 第一部分：Android 16+ Live Update 引擎直接访问入口。 */
    val liveUpdate: LiveUpdateEngine get() = LiveUpdateEngine

    /** 第一部分：小米澎湃超级岛引擎直接访问入口。 */
    val superIsland: SuperIslandEngine get() = SuperIslandEngine

    /** 第二部分：实况蓝岛（vivo OriginOS 原子岛）客户端直接访问入口。 */
    val blueIsland: BlueIslandClient get() = BlueIslandClient

    private val sessionChannels = ConcurrentHashMap<String, IslandChannel>()

    /** 探测当前设备的全部上岛能力与推荐通道。 */
    @JvmStatic
    fun probeCapabilities(context: Context): IslandCapabilities {
        val appContext = context.applicationContext
        val notificationsEnabled = LiveUpdateEngine.areNotificationsEnabled(appContext)
        val liveUpdateSupported = LiveUpdateEngine.isSupported()
        val liveUpdatePerm = LiveUpdateEngine.hasPromotedPermission(appContext)
        val superSupported = HyperCapability.isSupported(appContext)
        val superPerm = if (superSupported) HyperCapability.hasFocusPermission(appContext) else false
        val isVivo = BlueIslandClient.isVivoFamily()
        val blueStatus = BlueIslandClient.probeStatus(appContext)
        val recommended = IslandRouter.recommendChannel(
            superIslandSupported = superSupported,
            superIslandPermissionGranted = superPerm,
            isVivoFamily = isVivo,
            blueIslandReady = blueStatus.isReady,
        )
        return IslandCapabilities(
            apiLevel = Build.VERSION.SDK_INT,
            manufacturer = Build.MANUFACTURER.orEmpty(),
            brand = Build.BRAND.orEmpty(),
            notificationsEnabled = notificationsEnabled,
            liveUpdateSupported = liveUpdateSupported,
            liveUpdatePermissionGranted = liveUpdatePerm,
            superIslandSupported = superSupported,
            superIslandPermissionGranted = superPerm,
            isVivoFamily = isVivo,
            blueIsland = blueStatus,
            recommendedChannel = recommended,
        )
    }

    /** 发送或更新一条实况通知上岛。 */
    @JvmStatic
    fun show(context: Context, request: IslandRequest): IslandResult {
        val appContext = context.applicationContext
        val targetChannel = if (request.channel == IslandChannel.AUTO) {
            IslandRouter.resolveChannel(IslandChannel.AUTO, probeCapabilities(appContext))
        } else {
            request.channel
        }

        val result = when (targetChannel) {
            IslandChannel.LIVE_UPDATE -> LiveUpdateEngine.show(appContext, request)
            IslandChannel.SUPER_ISLAND -> SuperIslandEngine.show(
                context = appContext,
                request = request,
                fallbackToLiveUpdate = request.channel == IslandChannel.AUTO,
            )
            IslandChannel.BLUE_ISLAND -> BlueIslandClient.show(appContext, request)
            IslandChannel.AUTO -> LiveUpdateEngine.show(appContext, request)
        }

        if (result.ok && result.channelUsed != null) {
            sessionChannels[request.sessionId] = result.channelUsed
        }
        return result
    }

    /** [show] 的语义别名，方便更新已有会话。 */
    @JvmStatic
    fun update(context: Context, request: IslandRequest): IslandResult = show(context, request)

    /** 撤回指定会话的岛；默认自动命中该会话上次使用的通道。 */
    @JvmStatic
    @JvmOverloads
    fun dismiss(
        context: Context,
        sessionId: String = IslandRequest.DEFAULT_SESSION_ID,
        channel: IslandChannel = IslandChannel.AUTO,
    ): IslandResult {
        val appContext = context.applicationContext
        val target = if (channel == IslandChannel.AUTO) {
            sessionChannels.remove(sessionId) ?: IslandChannel.LIVE_UPDATE
        } else {
            sessionChannels.remove(sessionId)
            channel
        }
        return when (target) {
            IslandChannel.LIVE_UPDATE -> LiveUpdateEngine.dismiss(appContext, sessionId)
            IslandChannel.SUPER_ISLAND -> SuperIslandEngine.dismiss(appContext, sessionId)
            IslandChannel.BLUE_ISLAND -> BlueIslandClient.stop(appContext, sessionId)
            IslandChannel.AUTO -> LiveUpdateEngine.dismiss(appContext, sessionId)
        }
    }

    /** 一键撤回所有通道下的活跃岛。 */
    @JvmStatic
    fun dismissAll(context: Context): List<IslandResult> {
        val appContext = context.applicationContext
        val results = mutableListOf<IslandResult>()
        results.addAll(LiveUpdateEngine.dismissAll(appContext))
        results.addAll(SuperIslandEngine.dismissAll(appContext))
        if (BlueIslandClient.isInstalled(appContext)) {
            results.add(BlueIslandClient.stop(appContext))
        }
        sessionChannels.clear()
        return results
    }
}

/** 轻量别名，便于偏好 LiveUpdateSdk 命名的团队直接调用。 */
typealias LiveUpdateSdk = IslandSdk
