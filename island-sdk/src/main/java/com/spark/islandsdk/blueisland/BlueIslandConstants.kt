package com.spark.islandsdk.blueisland

import android.net.Uri
import com.spark.islandsdk.IslandScene

/**
 * 实况蓝岛（vivo OriginOS 原子岛公开代理通道）协议常量。
 *
 * 与宿主「实况蓝岛」(`com.linecorp.linemanth`) 的 `VivoCapsuleProvider` 保持严格一致。
 */
object BlueIslandConstants {
    const val HOST_PACKAGE = "com.linecorp.linemanth"
    const val PROVIDER_AUTHORITY = "com.linecorp.linemanth.island.provider"
    const val PROVIDER_URI_STRING = "content://$PROVIDER_AUTHORITY"

    fun providerUri(): Uri = Uri.parse(PROVIDER_URI_STRING)

    const val METHOD_CHECK_PERMISSIONS = "check_permissions"
    const val METHOD_GET_INFO = "get_info"
    const val METHOD_UPDATE = "update"
    const val METHOD_STOP = "stop"

    const val EXTRA_TITLE = "extra_title"
    const val EXTRA_BODY = "extra_body"
    const val EXTRA_SHORT_TEXT = "extra_short_text"
    const val EXTRA_PROGRESS = "extra_progress"
    const val EXTRA_PROGRESS_MAX = "extra_progress_max"
    const val EXTRA_IS_TRANSIENT = "extra_is_transient"
    const val EXTRA_SCENE = "extra_scene"
    const val EXTRA_SHOW_ICON = "extra_show_icon"
    const val EXTRA_SMALL_ICON = "extra_small_icon"
    const val EXTRA_CONTENT_INTENT = "extra_content_intent"
    const val EXTRA_DISMISS_INTENT = "extra_dismiss_intent"

    const val SCENE_MSG = "MSG"
    const val SCENE_PROGRESS = "PROGRESS"
    const val SCENE_NAVIGATION = "NAVIGATION"

    const val RESULT_SUCCESS = "success"
    const val RESULT_ERROR = "error"
    const val RESULT_PROTOCOL_VERSION = "protocol_version"
    const val RESULT_PUBLIC_API = "public_api"
    const val RESULT_NOTIFICATION_ENABLED = "notification_enabled"
    const val RESULT_PROMOTED_SUPPORTED = "promoted_supported"
    const val RESULT_PROMOTED_ENABLED = "promoted_enabled"
    const val RESULT_CHANNEL_ENABLED = "channel_enabled"
    const val RESULT_BATTERY_IGNORED = "battery_optimization_ignored"

    fun mapScene(scene: IslandScene): String = when (scene) {
        IslandScene.PROGRESS, IslandScene.TIMER -> SCENE_PROGRESS
        IslandScene.NAVIGATION -> SCENE_NAVIGATION
        else -> SCENE_MSG
    }
}
