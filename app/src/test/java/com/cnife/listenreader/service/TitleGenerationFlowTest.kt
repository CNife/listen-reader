package com.cnife.listenreader.service

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.cnife.listenreader.data.db.ListenReaderDatabase
import com.cnife.listenreader.data.library.RoomLibraryStore
import com.cnife.listenreader.model.L2Status
import com.cnife.listenreader.model.SegmentDraft
import com.cnife.listenreader.model.SegmentKind
import com.cnife.listenreader.service.ports.CleanResult
import com.cnife.listenreader.testing.FakeScriptCleaner
import com.cnife.listenreader.testing.FakeSettingsStore
import com.cnife.listenreader.testing.testReadingService
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class TitleGenerationFlowTest {
    @get:Rule
    val temp = TemporaryFolder()

    @Test
    fun `saving before generation updates the same resource and player after leaving preview`() = runBlocking {
        val scope = CoroutineScope(coroutineContext + SupervisorJob())
        val settings = FakeSettingsStore()
        val db = Room.inMemoryDatabaseBuilder(
            ApplicationProvider.getApplicationContext<Context>(), ListenReaderDatabase::class.java,
        ).allowMainThreadQueries().build()
        val store = RoomLibraryStore(db, temp.newFolder(), settings)
        val title = CompletableDeferred<String?>()
        val body = "原文开头。原文后续内容。"
        val cleaner = FakeScriptCleaner(
            configured = true,
            generatedTitle = title,
            result = CleanResult.Success(listOf(SegmentDraft(body, SegmentKind.PARAGRAPH))),
        )
        val service = testReadingService(scope, libraryStore = store, scriptCleaner = cleaner, settingsStore = settings)
        try {
            withTimeout(10_000) {
                service.beginTextCapture(body)
                service.capture.first { it.preview?.l2Status == L2Status.SUCCEEDED }
                val id = service.saveCapture()!!
                service.capture.first { it.savedResourceId == id }
                assertEquals("原文开头", store.getResource(id)?.title)
                service.discardCapture()
                service.openResource(id)
                service.player.first { it.resourceId == id }
                service.beginTextCapture("下一篇标题\n另一篇正文。")
                title.complete("异步生成的标题")
                service.player.first { it.title == "异步生成的标题" }
                service.library.first { it.items.singleOrNull()?.title == "异步生成的标题" }
                assertEquals("下一篇标题", service.capture.value.preview?.title)
                assertEquals(body, store.getSegments(id).single().text)
                assertEquals("异步生成的标题", store.getResource(id)?.title)
            }
        } finally {
            scope.cancel()
            db.close()
        }
    }

    @Test
    fun `title completion preserves concurrent cleaning and cannot override a manual title`() = runBlocking {
        val scope = CoroutineScope(coroutineContext + SupervisorJob())
        val gate = CompletableDeferred<Unit>()
        val body = "首句足够长，保留原文。"
        val cleaner = FakeScriptCleaner(
            configured = true,
            gate = gate,
            generatedTitle = CompletableDeferred("自动标题"),
            result = CleanResult.Success(listOf(SegmentDraft(body, SegmentKind.PARAGRAPH))),
        )
        val service = testReadingService(scope, scriptCleaner = cleaner)
        try {
            withTimeout(5_000) {
                service.beginTextCapture(body)
                service.capture.first { it.preview?.title == "自动标题" }
                gate.complete(Unit)
                val preview = service.capture.first { it.preview?.l2Status == L2Status.SUCCEEDED }.preview!!
                assertFalse(preview.speakTitle)
                assertEquals(body, preview.segmentDrafts.single().text)
                val delayed = CompletableDeferred<String?>()
                cleaner.generatedTitle = delayed
                service.beginTextCapture(body)
                service.capture.first { it.preview?.l2Status == L2Status.SUCCEEDED }
                service.updatePreviewTitle("手动标题")
                delayed.complete("迟到的标题")
                val id = service.saveCapture()!!
                service.capture.first { it.savedResourceId == id }
                assertEquals("手动标题", service.capture.value.preview?.title)
                assertTrue(service.capture.value.preview!!.speakTitle)
                assertNull(service.capture.value.error)
            }
        } finally {
            scope.cancel()
        }
    }
}
