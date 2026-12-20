package com.spark.islandsdk.blueisland

import android.content.Context
import android.content.Intent
import android.graphics.drawable.Icon
import android.os.Build
import android.os.Bundle
import com.spark.islandsdk.BlueIslandStatus
import com.spark.islandsdk.IslandChannel
import com.spark.islandsdk.IslandRequest
import com.spark.islandsdk.IslandResult
import com.spark.islandsdk.IslandStatus

/**
 * 第二部分（实况蓝岛 SDK 调用）—— vivo OriginOS 原子岛公开客户端。
 *
 * 通过公开的 `ContentProvider` (`content://com.linecorp.linemanth.island.provider`) 与已安装的
 * 「实况蓝岛」通信，帮助第三方应用在 vivo / iQOO OriginOS 上直接显示、更新与撤回原子岛胶囊。
 *
 * 注意：实况通知本体（`com.spark.noticeflow`）已不再作为 SDK 宿主，vivo 原子岛调用统一由「实况蓝岛」公开提供。
 */
object BlueIslandClient {

    /** 当前设备是否为 vivo / iQOO 机型。 */
    fun isVivoFamily(
        manufacturer: String = Build.MANUFACTURER.orEmpty(),
        brand: String = Build.BRAND.orEmpty(),
    ): Boolean = manufacturer.equals("vivo", ignoreCase = true) ||
        brand.equals("vivo", ignoreCase = true) ||
        brand.equals("iQOO", ignoreCase = true)

    /** 检测「实况蓝岛」是否已安装。 */
    fun isInstalled(context: Context): Boolean = runCatching {
        context.packageManager.getPackageInfo(BlueIslandConstants.HOST_PACKAGE, 0)
        true
    }.getOrDefault(false)

    /** 探测「实况蓝岛」的公开接口可用性与权限状态。 */
    fun probeStatus(context: Context): BlueIslandStatus {
        val installed = isInstalled(context)
        if (!installed) return BlueIslandStatus(installed = false)

        val result = runCatching {
            context.contentResolver.call(
                BlueIslandConstants.providerUri(),
                BlueIslandConstants.METHOD_CHECK_PERMISSIONS,
                null,
                null,
            )
        }.getOrNull()

        if (result == null) {
            return BlueIslandStatus(installed = true, publicApiSupported = false)
        }

        val ok = result.getBoolean(BlueIslandConstants.RESULT_SUCCESS, false)
        val protocolVersion = result.getInt(BlueIslandConstants.RESULT_PROTOCOL_VERSION, if (ok) 1 else 0)
        val publicApi = result.getBoolean(BlueIslandConstants.RESULT_PUBLIC_API, ok)
        return BlueIslandStatus(
            installed = true,
            publicApiSupported = ok && publicApi,
            protocolVersion = protocolVersion,
            notificationEnabled = result.getBoolean(BlueIslandConstants.RESULT_NOTIFICATION_ENABLED, false),
            promotedSupported = result.getBoolean(BlueIslandConstants.RESULT_PROMOTED_SUPPORTED, false),
            promotedEnabled = result.getBoolean(BlueIslandConstants.RESULT_PROMOTED_ENABLED, false),
            channelEnabled = result.getBoolean(BlueIslandConstants.RESULT_CHANNEL_ENABLED, false),
            batteryOptimizationIgnored = result.getBoolean(BlueIslandConstants.RESULT_BATTERY_IGNORED, false),
        )
    }

    /** 通过实况蓝岛在 vivo OriginOS 上发布或更新原子岛。 */
    fun show(context: Context, request: IslandRequest): IslandResult {
        val appContext = context.applicationContext
        if (!isInstalled(appContext)) {
            return IslandResult(
                ok = false,
                status = IslandStatus.HOST_NOT_INSTALLED,
                channelUsed = IslandChannel.BLUE_ISLAND,
                sessionId = request.sessionId,
                message = "未安装「实况蓝岛」(${BlueIslandConstants.HOST_PACKAGE})，请先安装并开启通知权限",
                errorCode = "BLUE_ISLAND_NOT_INSTALLED",
            )
        }

        val icon = request.smallIcon
            ?: if (request.smallIconRes != 0) Icon.createWithResource(appContext, request.smallIconRes)
            else if (appContext.applicationInfo.icon != 0) Icon.createWithResource(appContext, appContext.applicationInfo.icon)
            else null

        val progress = request.resolvedProgress()
        val extras = Bundle().apply {
            putString(BlueIslandConstants.EXTRA_TITLE, request.title.trim())
            putString(BlueIslandConstants.EXTRA_BODY, request.body.trim())
            putString(BlueIslandConstants.EXTRA_SHORT_TEXT, request.resolvedShortText())
            putInt(BlueIslandConstants.EXTRA_PROGRESS, progress ?: -1)
            putInt(BlueIslandConstants.EXTRA_PROGRESS_MAX, if (progress != null) request.resolvedProgressMax() else -1)
            putBoolean(BlueIslandConstants.EXTRA_IS_TRANSIENT, request.isTransient)
            putString(BlueIslandConstants.EXTRA_SCENE, BlueIslandConstants.mapScene(request.scene))
            putBoolean(BlueIslandConstants.EXTRA_SHOW_ICON, icon != null)
            if (icon != null) {
                putParcelable(BlueIslandConstants.EXTRA_SMALL_ICON, icon)
            }
            request.contentIntent?.let { putParcelable(BlueIslandConstants.EXTRA_CONTENT_INTENT, it) }
            request.dismissIntent?.let { putParcelable(BlueIslandConstants.EXTRA_DISMISS_INTENT, it) }
        }

        return runCatching {
            val reply = appContext.contentResolver.call(
                BlueIslandConstants.providerUri(),
                BlueIslandConstants.METHOD_UPDATE,
                null,
                extras,
            )
            val ok = reply?.getBoolean(BlueIslandConstants.RESULT_SUCCESS, false) == true
            val errCode = reply?.getString(BlueIslandConstants.RESULT_ERROR)
            when {
                ok -> IslandResult(
                    ok = true,
                    status = IslandStatus.POSTED,
                    channelUsed = IslandChannel.BLUE_ISLAND,
                    sessionId = request.sessionId,
                    message = "已通过实况蓝岛在 vivo 原子岛展示",
                )
                errCode == "RATE_LIMITED" -> IslandResult(
                    ok = false,
                    status = IslandStatus.RATE_LIMITED,
                    channelUsed = IslandChannel.BLUE_ISLAND,
                    sessionId = request.sessionId,
                    message = "调用过于频繁，已触发实况蓝岛限流保护",
                    errorCode = errCode,
                )
                else -> IslandResult(
                    ok = false,
                    status = IslandStatus.FAILED,
                    channelUsed = IslandChannel.BLUE_ISLAND,
                    sessionId = request.sessionId,
                    message = "实况蓝岛拒绝或未能启动服务（请确认已更新到公开版实况蓝岛并开启权限）",
                    errorCode = errCode ?: "BLUE_ISLAND_REJECTED",
                )
            }
        }.getOrElse { err ->
            IslandResult(
                ok = false,
                status = IslandStatus.FAILED,
                channelUsed = IslandChannel.BLUE_ISLAND,
                sessionId = request.sessionId,
                message = err.message ?: "实况蓝岛调用异常",
                errorCode = "BLUE_ISLAND_EXCEPTION",
            )
        }
    }

    /** 撤回当前实况蓝岛胶囊。 */
    fun stop(context: Context, sessionId: String = IslandRequest.DEFAULT_SESSION_ID): IslandResult {
        val appContext = context.applicationContext
        if (!isInstalled(appContext)) {
            return IslandResult(
                ok = false,
                status = IslandStatus.HOST_NOT_INSTALLED,
                channelUsed = IslandChannel.BLUE_ISLAND,
                sessionId = sessionId,
                message = "未安装「实况蓝岛」",
                errorCode = "BLUE_ISLAND_NOT_INSTALLED",
            )
        }
        return runCatching {
            val reply = appContext.contentResolver.call(
                BlueIslandConstants.providerUri(),
                BlueIslandConstants.METHOD_STOP,
                null,
                null,
            )
            val ok = reply?.getBoolean(BlueIslandConstants.RESULT_SUCCESS, false) == true
            val errCode = reply?.getString(BlueIslandConstants.RESULT_ERROR)
            IslandResult(
                ok = ok,
                status = if (ok) IslandStatus.DISMISSED else IslandStatus.FAILED,
                channelUsed = IslandChannel.BLUE_ISLAND,
                sessionId = sessionId,
                message = if (ok) "实况蓝岛已撤回" else "撤回失败（$errCode）",
                errorCode = errCode,
            )
        }.getOrElse { err ->
            IslandResult(
                ok = false,
                status = IslandStatus.FAILED,
                channelUsed = IslandChannel.BLUE_ISLAND,
                sessionId = sessionId,
                message = err.message ?: "实况蓝岛撤回异常",
                errorCode = "BLUE_ISLAND_STOP_EXCEPTION",
            )
        }
    }

    /** 拉起「实况蓝岛」主界面，方便用户一键授予通知 / 原子岛 / 忽略电池优化权限。 */
    fun openBlueIsland(context: Context): Boolean {
        val intent = context.packageManager.getLaunchIntentForPackage(BlueIslandConstants.HOST_PACKAGE)
            ?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            ?: return false
        return runCatching {
            context.startActivity(intent)
            true
        }.getOrDefault(false)
    }
}
