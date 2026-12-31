package com.cnife.listenreader.data.library

import com.cnife.listenreader.model.Resource
import com.cnife.listenreader.model.SourceKind
import org.junit.Assert.assertEquals
import org.junit.Test

class LibraryItemMappingTest {

    @Test
    fun `library item keeps segment count duration source and progress`() {
        val item = resource(activeTrackId = "track-1").toLibraryItem(
            LibraryItemStats(segmentCount = 3, durationMs = 9_000),
        )

        assertEquals(3, item.segmentCount)
        assertEquals(9_000L, item.durationMs)
        assertEquals("微信公众号", item.sourceLabel)
        assertEquals(2, item.currentSegmentIndex)
        assertEquals(1_500L, item.currentPositionMs)
        assertEquals(4_000L, item.createdAt)
        assertEquals(5_000L, item.lastOpenedAt)
    }

    @Test
    fun `site labels match complete host suffixes with column precedence`() {
        val labels = mapOf(
            "xueqiu.com" to "雪球", "zhihu.com" to "知乎", "zhuanlan.zhihu.com" to "知乎专栏",
            "mp.weixin.qq.com" to "微信公众号", "sspai.com" to "少数派", "juejin.cn" to "稀土掘金",
            "github.com" to "GitHub", "medium.com" to "Medium", "36kr.com" to "36氪",
            "substack.com" to "Substack", "x.com" to "X", "twitter.com" to "X",
            "bilibili.com" to "哔哩哔哩", "v2ex.com" to "V2EX", "jianshu.com" to "简书",
            "cnblogs.com" to "博客园", "csdn.net" to "CSDN", "notxueqiu.com" to "notxueqiu.com",
        )
        for ((host, label) in labels) {
            val source = resource(null).copy(sourceUrl = "https://$host/post")
            assertEquals(label, source.toLibraryItem(LibraryItemStats(1, 0)).sourceLabel)
            if (host == "notxueqiu.com") continue
            val subdomain = source.copy(sourceUrl = "https://Blog.$host:443/post")
            assertEquals(label, subdomain.toLibraryItem(LibraryItemStats(1, 0)).sourceLabel)
        }
    }

    private fun resource(activeTrackId: String?) = Resource(
        id = "resource-1",
        title = "通勤读物",
        sourceKind = SourceKind.URL,
        sourceUrl = "https://mp.weixin.qq.com/s/demo",
        byline = null,
        publishedAt = null,
        extractor = null,
        snapshotPath = null,
        currentSegmentIndex = 2,
        currentPositionMs = 1_500,
        activeTrackId = activeTrackId,
        createdAt = 4_000,
        lastOpenedAt = 5_000,
    )
}
