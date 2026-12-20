package com.spark.islandsdk

import com.spark.islandsdk.blueisland.BlueIslandConstants
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class IslandRequestTest {

    @Test
    fun shortTextAutoDerivesFromTitleAndTruncatesTo12Chars() {
        val req = IslandRequest(title = "这是一条非常非常长的测试实况通知标题")
        assertEquals(12, req.resolvedShortText().length)
        assertEquals("这是一条非常非常长的测试", req.resolvedShortText())
    }

    @Test
    fun progressClampsWithinBounds() {
        val over = IslandRequest(title = "下载", progress = 180, progressMax = 100)
        assertEquals(100, over.resolvedProgress())

        val under = IslandRequest(title = "下载", progress = -10, progressMax = 100)
        assertEquals(0, under.resolvedProgress())

        val none = IslandRequest(title = "消息")
        assertNull(none.resolvedProgress())
    }

    @Test
    fun builderProducesExpectedRequest() {
        val req = IslandRequest.Builder("导航中")
            .sessionId("nav_1")
            .body("前方 200 米右转")
            .shortText("200米右转")
            .scene(IslandScene.NAVIGATION)
            .channel(IslandChannel.BLUE_ISLAND)
            .progress(40, 100)
            .build()

        assertEquals("nav_1", req.sessionId)
        assertEquals("200米右转", req.resolvedShortText())
        assertEquals(IslandChannel.BLUE_ISLAND, req.channel)
        assertEquals(BlueIslandConstants.SCENE_NAVIGATION, BlueIslandConstants.mapScene(req.scene))
        assertEquals(BlueIslandConstants.SCENE_PROGRESS, BlueIslandConstants.mapScene(IslandScene.TIMER))
        assertEquals(BlueIslandConstants.SCENE_MSG, BlueIslandConstants.mapScene(IslandScene.MESSAGE))
    }
}
