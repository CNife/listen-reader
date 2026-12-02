package com.cnife.listenreader.data.document

import android.content.Context
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.cnife.listenreader.service.ports.DocumentReadException
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ContentDocumentReaderTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private val resolver get() = ApplicationProvider.getApplicationContext<Context>().contentResolver

    @Test
    fun `plain text file is read with its text`() = runBlocking {
        val file = tempFolder.newFile("note.txt").apply { writeText("文件里的正文内容。") }
        val reader = ContentDocumentReader(resolver)
        val content = reader.read(Uri.fromFile(file).toString())
        assertEquals("文件里的正文内容。", content.text)
    }

    @Test
    fun `file over the configured limit is rejected`() = runBlocking {
        val file = tempFolder.newFile("big.txt").apply { writeBytes(ByteArray(64)) }
        val reader = ContentDocumentReader(resolver, maxBytes = 32)
        val error = runCatching { reader.read(Uri.fromFile(file).toString()) }.exceptionOrNull()
        assertTrue(error is DocumentReadException)
        assertEquals(ContentDocumentReader.TOO_LARGE_MESSAGE, error?.message)
    }

    @Test
    fun `binary file is rejected`() = runBlocking {
        val file = tempFolder.newFile("bin.dat").apply {
            writeBytes(byteArrayOf(0x00, 0x01, 0x02, 0x03, 0x04))
        }
        val reader = ContentDocumentReader(resolver)
        val error = runCatching { reader.read(Uri.fromFile(file).toString()) }.exceptionOrNull()
        assertTrue(error is DocumentReadException)
        assertEquals(ContentDocumentReader.NOT_TEXT_MESSAGE, error?.message)
    }

    @Test
    fun `production limit is one hundred megabytes`() {
        assertEquals(100L * 1024 * 1024, ContentDocumentReader.MAX_FILE_BYTES)
    }

    @Test
    fun `missing file reports a read failure`() = runBlocking {
        val file = File(tempFolder.root, "missing.txt")
        val reader = ContentDocumentReader(resolver)
        val error = runCatching { reader.read(Uri.fromFile(file).toString()) }.exceptionOrNull()
        assertTrue(error is DocumentReadException)
        assertEquals(ContentDocumentReader.READ_FAILURE_MESSAGE, error?.message)
    }
}
