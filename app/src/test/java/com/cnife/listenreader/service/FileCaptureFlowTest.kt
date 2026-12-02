package com.cnife.listenreader.service

import com.cnife.listenreader.model.LibraryFilter
import com.cnife.listenreader.model.Resource
import com.cnife.listenreader.model.SourceKind
import com.cnife.listenreader.service.ports.DocumentContent
import com.cnife.listenreader.service.ports.DocumentReadException
import com.cnife.listenreader.testing.FakeDocumentReader
import com.cnife.listenreader.testing.FakeLibraryStore
import com.cnife.listenreader.testing.FakeSettingsStore
import com.cnife.listenreader.testing.FixedTimeProvider
import com.cnife.listenreader.testing.testReadingService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FileCaptureFlowTest {

    @Test
    fun `markdown file uses its heading and saves as a file resource`() = runBlocking {
        val reader = FakeDocumentReader(
            DocumentContent(
                "note.md",
                """
                ---
                title: 原始标题
                ---

                # 文件标题

                **加粗** 的正文段落。

                - 第一项
                - 第二项
                """.trimIndent(),
            ),
        )
        val store = FakeLibraryStore()
        val service = newService(store, reader)
        awaitState { !service.library.value.isLoading }

        service.beginFileCapture("content://docs/1")
        awaitState { service.capture.value.preview != null }

        val preview = service.capture.value.preview!!
        assertEquals("文件标题", preview.title)
        assertEquals(SourceKind.FILE, preview.sourceKind)
        assertEquals("文件", preview.sourceLabel)
        assertFalse(preview.titleFromFileName)
        assertFalse(preview.body.contains("原始标题"))
        assertFalse(preview.body.contains("文件标题"))
        assertTrue(preview.body.contains("加粗 的正文段落。"))
        assertTrue(preview.body.contains("第一项\n第二项"))
        assertEquals("文件标题", preview.segmentDrafts.first().text)

        val id = service.saveCapture()!!
        awaitState { service.capture.value.savedResourceId == id }

        val resource = store.createdResource!!
        assertEquals(SourceKind.FILE, resource.sourceKind)
        assertNull(resource.sourceUrl)
        assertEquals("文件导入", resource.extractor)
        assertEquals(preview.body, store.createdSourceText)
    }

    @Test
    fun `plain text file without a title falls back to its file name and stays unspoken`() = runBlocking {
        val reader = FakeDocumentReader(
            DocumentContent(
                "我的笔记.txt",
                "第一句足够长的内容。\n\n第二句足够长的内容。",
            ),
        )
        val store = FakeLibraryStore()
        val service = newService(store, reader)
        awaitState { !service.library.value.isLoading }

        service.beginFileCapture("content://docs/2")
        awaitState { service.capture.value.preview != null }

        val preview = service.capture.value.preview!!
        assertEquals("我的笔记", preview.title)
        assertTrue(preview.titleFromFileName)
        assertTrue(preview.segmentDrafts.none { it.text == "我的笔记" })
        assertEquals("第一句足够长的内容。", preview.segmentDrafts.first().text)

        val id = service.saveCapture()!!
        awaitState { service.capture.value.savedResourceId == id }

        assertEquals("我的笔记", store.createdResource!!.title)
        assertTrue(store.savedSegments.none { it.text == "我的笔记" })
    }

    @Test
    fun `markdown without a heading falls back to the first line heuristic`() = runBlocking {
        val reader = FakeDocumentReader(
            DocumentContent("note.md", "我的标题\n\n第一段足够长的正文内容。"),
        )
        val service = newService(FakeLibraryStore(), reader)
        awaitState { !service.library.value.isLoading }

        service.beginFileCapture("content://docs/3")
        awaitState { service.capture.value.preview != null }

        val preview = service.capture.value.preview!!
        assertEquals("我的标题", preview.title)
        assertFalse(preview.titleFromFileName)
        assertEquals("第一段足够长的正文内容。", preview.body)
        assertEquals(1, preview.segmentDrafts.count { it.text == "我的标题" })
        assertEquals("第一段足够长的正文内容。", preview.segmentDrafts[1].text)
    }

    @Test
    fun `read failure surfaces as a capture error`() = runBlocking {
        val reader = FakeDocumentReader(failure = DocumentReadException("不是可识别的文本文件"))
        val service = newService(FakeLibraryStore(), reader)
        awaitState { !service.library.value.isLoading }

        service.beginFileCapture("content://docs/bin")

        awaitState { service.capture.value.error != null }
        assertEquals("不是可识别的文本文件", service.capture.value.error!!.message)
        assertNull(service.capture.value.preview)
    }

    @Test
    fun `text filter includes pasted text and file resources`() = runBlocking {
        val store = FakeLibraryStore()
        store.addResource(resource("file", SourceKind.FILE))
        store.addResource(resource("text", SourceKind.TEXT))
        store.addResource(resource("web", SourceKind.URL))
        val service = newService(store, FakeDocumentReader())
        awaitState { !service.library.value.isLoading }

        service.setLibraryFilter(LibraryFilter.TEXT)

        assertEquals(setOf("file", "text"), service.library.value.items.map { it.id }.toSet())
    }

    private fun newService(
        store: FakeLibraryStore,
        reader: FakeDocumentReader,
    ): DefaultReadingService = testReadingService(
        scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined),
        libraryStore = store,
        documentReader = reader,
        settingsStore = FakeSettingsStore(),
        timeProvider = FixedTimeProvider(1_000L),
    )

    private fun resource(id: String, kind: SourceKind): Resource = Resource(
        id = id,
        title = id,
        sourceKind = kind,
        sourceUrl = if (kind == SourceKind.URL) "https://example.com/$id" else null,
        byline = null,
        publishedAt = null,
        extractor = null,
        snapshotPath = null,
        currentSegmentIndex = 0,
        currentPositionMs = 0,
        activeTrackId = null,
        createdAt = 0,
        lastOpenedAt = 0,
    )

    private suspend fun awaitState(
        timeoutMs: Long = 5_000,
        condition: () -> Boolean,
    ) {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (!condition()) {
            if (System.currentTimeMillis() > deadline) throw AssertionError("state timeout")
            delay(10)
        }
    }
}
