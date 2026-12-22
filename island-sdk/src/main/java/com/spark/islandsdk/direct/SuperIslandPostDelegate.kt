package com.spark.islandsdk.direct

import android.content.Context

/**
 * 澎湃超级岛发帖前置/后置钩子接口。
 *
 * 默认实现直接执行 [postAction]；接入方可在本地注入原版实况通知的 `HyperIslandBypass`
 * 鉴权前置流程（如 Shizuku 授权与发帖确认回填），无需修改 SDK 内部实现。
 */
interface SuperIslandPostDelegate {
    /** 当前前置条件是否就绪（默认 true；注入外部绕过器时可返回对应授权状态）。 */
    fun isReady(context: Context): Boolean = true

    /** 包裹真正的 `NotificationManager.notify` 发帖动作。 */
    fun dispatchPost(
        context: Context,
        postAction: () -> Unit,
        onComplete: (() -> Unit)? = null,
        onFailed: (() -> Unit)? = null,
    ) {
        try {
            postAction()
            onComplete?.invoke()
        } catch (_: Throwable) {
            onFailed?.invoke()
        }
    }

    /** 引擎存活校验回填：岛发帖后是否仍在位。 */
    fun onPostVerified(alive: Boolean) {}

    companion object {
        val DIRECT: SuperIslandPostDelegate = object : SuperIslandPostDelegate {}
    }
}
