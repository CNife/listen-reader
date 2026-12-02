package com.cnife.listenreader.capture

import android.content.Intent
import android.net.Uri
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ShareIntentParserTest {

    @Test
    fun `stream takes precedence over text`() {
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "text/markdown"
            putExtra(Intent.EXTRA_STREAM, Uri.parse("content://docs/1"))
            putExtra(Intent.EXTRA_TEXT, "https://example.com/a")
        }

        val payload = ShareIntentParser.parse(intent)
        assertTrue(payload is SharePayload.File)
        assertEquals("content://docs/1", (payload as SharePayload.File).uri.toString())
    }

    @Test
    fun `plain text share stays text`() {
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_TEXT, "只有一段分享文字。")
        }

        val payload = ShareIntentParser.parse(intent) as SharePayload.Text
        assertEquals("只有一段分享文字。", payload.text)
    }

    @Test
    fun `text share with a url is still text`() {
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_TEXT, "https://example.com/a")
        }

        val payload = ShareIntentParser.parse(intent) as SharePayload.Text
        assertEquals("https://example.com/a", payload.text)
    }

    @Test
    fun `file scheme stream falls back to text`() {
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_STREAM, Uri.parse("file:///tmp/note.txt"))
            putExtra(Intent.EXTRA_TEXT, "分享文字")
        }

        val payload = ShareIntentParser.parse(intent) as SharePayload.Text
        assertEquals("分享文字", payload.text)
    }

    @Test
    fun `blank text is ignored`() {
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_TEXT, "   ")
        }

        assertNull(ShareIntentParser.parse(intent))
    }

    @Test
    fun `non send actions are ignored`() {
        val intent = Intent(Intent.ACTION_VIEW).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_TEXT, "无关内容")
        }

        assertNull(ShareIntentParser.parse(intent))
    }
}
