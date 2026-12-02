package com.cnife.listenreader.data.document

import android.content.ContentResolver
import android.net.Uri
import android.provider.OpenableColumns
import com.cnife.listenreader.core.TextFileDecoder
import com.cnife.listenreader.service.ports.DocumentContent
import com.cnife.listenreader.service.ports.DocumentReadException
import com.cnife.listenreader.service.ports.DocumentReader
import java.io.ByteArrayOutputStream
import java.io.IOException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

class ContentDocumentReader(
    private val resolver: ContentResolver,
    private val maxBytes: Long = MAX_FILE_BYTES,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) : DocumentReader {

    override suspend fun read(uri: String): DocumentContent = withContext(ioDispatcher) {
        val parsed = Uri.parse(uri)
        val name = displayName(parsed)
        val text = TextFileDecoder.decode(readBytes(parsed))
            ?: throw DocumentReadException(NOT_TEXT_MESSAGE)
        DocumentContent(name = name, text = text)
    }

    private fun displayName(uri: Uri): String? = runCatching {
        resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
            val index = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
            if (index >= 0 && cursor.moveToFirst()) cursor.getString(index) else null
        }
    }.getOrNull()

    private fun readBytes(uri: Uri): ByteArray {
        val stream = try {
            resolver.openInputStream(uri)
        } catch (e: IOException) {
            null
        } ?: throw DocumentReadException(READ_FAILURE_MESSAGE)
        return stream.use { input ->
            val output = ByteArrayOutputStream()
            val buffer = ByteArray(BUFFER_BYTES)
            var total = 0L
            while (true) {
                val read = try {
                    input.read(buffer)
                } catch (e: IOException) {
                    throw DocumentReadException(READ_FAILURE_MESSAGE)
                }
                if (read < 0) break
                total += read
                if (total > maxBytes) throw DocumentReadException(TOO_LARGE_MESSAGE)
                output.write(buffer, 0, read)
            }
            output.toByteArray()
        }
    }

    companion object {
        const val MAX_FILE_BYTES = 100L * 1024 * 1024
        const val TOO_LARGE_MESSAGE = "文件太大，超过 100 MB"
        const val NOT_TEXT_MESSAGE = "不是可识别的文本文件"
        const val READ_FAILURE_MESSAGE = "读取文件失败，请稍后重试"
        private const val BUFFER_BYTES = 64 * 1024
    }
}
