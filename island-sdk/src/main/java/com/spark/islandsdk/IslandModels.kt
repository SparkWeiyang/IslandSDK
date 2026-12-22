package com.spark.islandsdk

import android.app.PendingIntent
import android.graphics.drawable.Icon

/**
 * 实况通知 SDK 上岛通道。
 *
 * SDK 分为两大部分：
 * 1. **第一部分（应用直发上岛，无需安装宿主 App）**：
 *    - [LIVE_UPDATE]：Android 16+ 标准 Live Update（实况通知 / Promoted Ongoing），低版本优雅降级为普通持续通知。
 *    - [SUPER_ISLAND]：小米澎湃 OS 3+ 超级岛（Focus Notification V3 JSON 协议）。
 * 2. **第二部分（实况蓝岛代理上岛，专用于 vivo OriginOS 原子岛）**：
 *    - [BLUE_ISLAND]：调用公开的「实况蓝岛」(`com.linecorp.linemanth`) ContentProvider 在 vivo OriginOS 上岛。
 *
 * 使用 [AUTO] 时由 [IslandRouter] 按当前机型与权限自动选择最佳通道。
 */
enum class IslandChannel {
    AUTO,
    LIVE_UPDATE,
    SUPER_ISLAND,
    BLUE_ISLAND,
}

/**
 * 上岛业务场景提示，用于各通道选择更贴合的模板与图标样式。
 */
enum class IslandScene {
    MESSAGE,
    PROGRESS,
    NAVIGATION,
    TIMER,
    MEDIA,
    CUSTOM,
}

/**
 * 岛内交互按键（最多支持 2 个）。
 */
data class IslandAction(
    val label: String,
    val pendingIntent: PendingIntent,
    val icon: Icon? = null,
)

/**
 * 单次上岛 / 更新请求。
 *
 * Kotlin 可直接具名构造，Java 可使用 [Builder]。
 */
data class IslandRequest(
    val sessionId: String = DEFAULT_SESSION_ID,
    val title: String,
    val body: String = "",
    val shortText: String = "",
    val scene: IslandScene = IslandScene.CUSTOM,
    val channel: IslandChannel = IslandChannel.AUTO,
    val progress: Int? = null,
    val progressMax: Int = 100,
    val smallIconRes: Int = 0,
    val smallIcon: Icon? = null,
    val accentColor: Int? = null,
    val contentIntent: PendingIntent? = null,
    val dismissIntent: PendingIntent? = null,
    val actions: List<IslandAction> = emptyList(),
    val isTransient: Boolean = false,
    val enableFloat: Boolean = true,
    val timeoutMs: Long = 0L,
    val businessTag: String = DEFAULT_BUSINESS_TAG,
) {
    /** 胶囊短文本：未单独指定时自动取标题前 12 个字符。 */
    fun resolvedShortText(): String {
        val raw = shortText.trim().ifEmpty { title.trim() }
        return raw.take(MAX_SHORT_TEXT_LEN)
    }

    /** 规范化进度值（0..resolvedProgressMax），未设置进度时返回 null。 */
    fun resolvedProgress(): Int? {
        val p = progress ?: return null
        val max = resolvedProgressMax()
        return p.coerceIn(0, max)
    }

    fun resolvedProgressMax(): Int = progressMax.coerceIn(1, 10_000)

    class Builder(private val title: String) {
        private var sessionId: String = DEFAULT_SESSION_ID
        private var body: String = ""
        private var shortText: String = ""
        private var scene: IslandScene = IslandScene.CUSTOM
        private var channel: IslandChannel = IslandChannel.AUTO
        private var progress: Int? = null
        private var progressMax: Int = 100
        private var smallIconRes: Int = 0
        private var smallIcon: Icon? = null
        private var accentColor: Int? = null
        private var contentIntent: PendingIntent? = null
        private var dismissIntent: PendingIntent? = null
        private val actions: MutableList<IslandAction> = mutableListOf()
        private var isTransient: Boolean = false
        private var enableFloat: Boolean = true
        private var timeoutMs: Long = 0L
        private var businessTag: String = DEFAULT_BUSINESS_TAG

        fun sessionId(value: String) = apply { sessionId = value }
        fun body(value: String) = apply { body = value }
        fun shortText(value: String) = apply { shortText = value }
        fun scene(value: IslandScene) = apply { scene = value }
        fun channel(value: IslandChannel) = apply { channel = value }
        fun progress(value: Int, max: Int = 100) = apply {
            progress = value
            progressMax = max
        }
        fun smallIconRes(resId: Int) = apply { smallIconRes = resId }
        fun smallIcon(icon: Icon?) = apply { smallIcon = icon }
        fun accentColor(argb: Int) = apply { accentColor = argb }
        fun contentIntent(intent: PendingIntent?) = apply { contentIntent = intent }
        fun dismissIntent(intent: PendingIntent?) = apply { dismissIntent = intent }
        fun addAction(action: IslandAction) = apply {
            if (actions.size < 2) actions.add(action)
        }
        fun isTransient(value: Boolean) = apply { isTransient = value }
        fun enableFloat(value: Boolean) = apply { enableFloat = value }
        fun timeoutMs(value: Long) = apply { timeoutMs = value }
        fun businessTag(value: String) = apply { businessTag = value }

        fun build(): IslandRequest = IslandRequest(
            sessionId = sessionId.ifBlank { DEFAULT_SESSION_ID },
            title = title,
            body = body,
            shortText = shortText,
            scene = scene,
            channel = channel,
            progress = progress,
            progressMax = progressMax,
            smallIconRes = smallIconRes,
            smallIcon = smallIcon,
            accentColor = accentColor,
            contentIntent = contentIntent,
            dismissIntent = dismissIntent,
            actions = actions.toList(),
            isTransient = isTransient,
            enableFloat = enableFloat,
            timeoutMs = timeoutMs.coerceAtLeast(0L),
            businessTag = businessTag.ifBlank { DEFAULT_BUSINESS_TAG },
        )
    }

    companion object {
        const val DEFAULT_SESSION_ID = "default"
        const val DEFAULT_BUSINESS_TAG = "sdk_custom"
        const val MAX_SHORT_TEXT_LEN = 12
    }
}

enum class IslandStatus {
    POSTED,
    UPDATED,
    DISMISSED,
    FALLBACK_POSTED,
    PERMISSION_REQUIRED,
    NOT_SUPPORTED,
    HOST_NOT_INSTALLED,
    RATE_LIMITED,
    FAILED,
}

data class IslandResult(
    val ok: Boolean,
    val status: IslandStatus,
    val channelUsed: IslandChannel?,
    val sessionId: String,
    val message: String = "",
    val errorCode: String? = null,
)

/**
 * 实况蓝岛（vivo OriginOS 原子岛通道）状态快照。
 */
data class BlueIslandStatus(
    val installed: Boolean = false,
    val publicApiSupported: Boolean = false,
    val protocolVersion: Int = 0,
    val notificationEnabled: Boolean = false,
    val promotedSupported: Boolean = false,
    val promotedEnabled: Boolean = false,
    val channelEnabled: Boolean = false,
    val batteryOptimizationIgnored: Boolean = false,
) {
    /** 实况蓝岛是否已安装且具备基本发岛能力。 */
    val isReady: Boolean
        get() = installed && publicApiSupported && notificationEnabled && channelEnabled
}

/**
 * 当前设备的两大部分上岛能力探测快照。
 */
data class IslandCapabilities(
    val apiLevel: Int,
    val manufacturer: String,
    val brand: String,
    val notificationsEnabled: Boolean,
    val liveUpdateSupported: Boolean,
    val liveUpdatePermissionGranted: Boolean,
    val superIslandSupported: Boolean,
    val superIslandPermissionGranted: Boolean,
    val isVivoFamily: Boolean,
    val blueIsland: BlueIslandStatus,
    val recommendedChannel: IslandChannel,
)
