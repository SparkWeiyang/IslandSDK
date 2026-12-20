package com.spark.islandsdk.direct

import com.spark.islandsdk.IslandRequest

/**
 * 零第三方依赖的澎湃 OS 3+ 超级岛（Focus Notification V3）JSON 构造器。
 *
 * 输出标准 `miui.focus.param` 结构（含 `param_v2` + `param_island` 大岛/小岛双态配置），
 * 纯 Kotlin 实现（不依赖 Android 运行时 `org.json` stub），可在任何 JVM 环境直接生成与单测。
 */
object HyperFocusV3Builder {

    const val PIC_KEY_ICON = "miui.focus.pic_island_icon"

    fun buildFocusParamJson(
        request: IslandRequest,
        sequence: Long,
        firstPost: Boolean,
        hasIconPic: Boolean = true,
    ): String {
        val business = request.businessTag.trim().ifEmpty { IslandRequest.DEFAULT_BUSINESS_TAG }
        val title = request.title.trim().take(48)
        val body = request.body.trim().take(120)
        val shortText = request.resolvedShortText()
        val contentText = body.ifEmpty { shortText }
        val rightTitle = body.ifEmpty { title }.take(24)
        val progress = request.resolvedProgress()
        val progressMax = request.resolvedProgressMax()

        val v2Fields = mutableListOf<String>()
        v2Fields += kv("business", quote(business))
        v2Fields += kv("ticker", quote(shortText))
        v2Fields += kv("enableFloat", request.enableFloat.toString())
        v2Fields += kv("islandFirstFloat", (firstPost && request.enableFloat).toString())
        v2Fields += kv("isShowNotification", "true")
        v2Fields += kv("updatable", "true")
        v2Fields += kv("sequence", sequence.toString())
        if (request.timeoutMs > 0L) {
            v2Fields += kv("timeout", (request.timeoutMs / 1000L).coerceAtLeast(1L).toString())
        }

        val baseInfo = obj(
            kv("type", "1"),
            kv("title", quote(title)),
            kv("content", quote(contentText)),
        )
        v2Fields += kv("baseInfo", baseInfo)

        if (progress != null) {
            val pct = ((progress * 100L) / progressMax).toInt().coerceIn(0, 100)
            val progressFields = mutableListOf(kv("progress", pct.toString()))
            request.accentColor?.let { progressFields += kv("colorProgress", quote(formatHexColor(it))) }
            v2Fields += kv("progressInfo", obj(*progressFields.toTypedArray()))
        }

        val picInfo = obj(
            kv("type", "1"),
            kv("pic", quote(PIC_KEY_ICON)),
        )
        val leftFields = mutableListOf(kv("type", "1"))
        if (hasIconPic) leftFields += kv("picInfo", picInfo)
        leftFields += kv("textInfo", obj(kv("title", quote(shortText))))

        val smallFields = mutableListOf<String>()
        if (hasIconPic) smallFields += kv("picInfo", picInfo)
        smallFields += kv("textInfo", obj(kv("title", quote(shortText))))

        val paramIsland = obj(
            kv("islandProperty", "1"),
            kv(
                "bigIslandArea",
                obj(
                    kv("imageTextInfoLeft", obj(*leftFields.toTypedArray())),
                    kv("textInfoRight", obj(kv("title", quote(rightTitle)))),
                ),
            ),
            kv(
                "smallIslandArea",
                obj(
                    kv("combinePicInfo", obj(*smallFields.toTypedArray())),
                ),
            ),
        )
        v2Fields += kv("param_island", paramIsland)

        return obj(kv("param_v2", obj(*v2Fields.toTypedArray())))
    }

    internal fun formatHexColor(argb: Int): String =
        String.format("#%06X", argb and 0xFFFFFF)

    private fun obj(vararg fields: String): String =
        fields.joinToString(prefix = "{", postfix = "}", separator = ",")

    private fun kv(key: String, rawJsonValue: String): String =
        "${quote(key)}:$rawJsonValue"

    internal fun quote(raw: String): String {
        val sb = StringBuilder(raw.length + 2)
        sb.append('"')
        for (ch in raw) {
            when (ch) {
                '"' -> sb.append("\\\"")
                '\\' -> sb.append("\\\\")
                '\b' -> sb.append("\\b")
                '\u000C' -> sb.append("\\f")
                '\n' -> sb.append("\\n")
                '\r' -> sb.append("\\r")
                '\t' -> sb.append("\\t")
                else -> if (ch.code < 0x20) {
                    sb.append(String.format("\\u%04x", ch.code))
                } else {
                    sb.append(ch)
                }
            }
        }
        sb.append('"')
        return sb.toString()
    }
}
