package com.cnife.listenreader.data.document

import android.content.ContentResolver
import android.net.Uri
import android.provider.OpenableColumns
import com.cnife.listenreader.core.TextFileDecoder
import com.cnife.listenreader.service.ports.DocumentContent
import com.cnife.listenreader.service.ports.DocumentReadException
import com.cnife.listenreader.service.ports.DocumentReader
import java.io.FilterInputStream
import java.io.IOException
import java.io.InputStream
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

class ContentDocumentReader(
    private val resolver: ContentResolver,
    private val maxBytes: Long = MAX_FILE_BYTES,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val availableHeapBytes: () -> Long = ::currentAvailableHeapBytes,
) : DocumentReader {

    override suspend fun read(uri: String): DocumentContent = withContext(ioDispatcher) {
        val parsed = Uri.parse(uri)
        val name = displayName(parsed)
        DocumentContent(name = name, text = readText(parsed))
    }

    private fun readText(uri: Uri): String {
        sizeOf(uri)?.let { size -> checkHeapBudget(size) }
        val detected = TextFileDecoder.detect(readSample(uri))
        val text = try {
            TextFileDecoder.decode({ limitedStream(uri) }, detected)
        } catch (e: StreamLimitException) {
            throw DocumentReadException(e.reason)
        } catch (e: IOException) {
            throw DocumentReadException(READ_FAILURE_MESSAGE)
        }
        return text ?: throw DocumentReadException(NOT_TEXT_MESSAGE)
    }

    private fun checkHeapBudget(bytes: Long) {
        if (bytes * MEMORY_FACTOR > availableHeapBytes()) throw DocumentReadException(MEMORY_MESSAGE)
    }

    private fun readSample(uri: Uri): ByteArray {
        val input = openStream(uri)
        return input.use { stream ->
            val buffer = ByteArray(SAMPLE_BYTES)
            var offset = 0
            while (offset < buffer.size) {
                val read = try {
                    stream.read(buffer, offset, buffer.size - offset)
                } catch (e: IOException) {
                    throw DocumentReadException(READ_FAILURE_MESSAGE)
                }
                if (read < 0) break
                offset += read
            }
            buffer.copyOf(offset)
        }
    }

    private fun limitedStream(uri: Uri): InputStream {
        val input = openStream(uri)
        var total = 0L
        return object : FilterInputStream(input) {
            override fun read(): Int {
                val value = super.read()
                if (value >= 0) count(1)
                return value
            }

            override fun read(b: ByteArray, off: Int, len: Int): Int {
                val read = super.read(b, off, len)
                if (read > 0) count(read.toLong())
                return read
            }

            private fun count(bytes: Long) {
                total += bytes
                if (total > maxBytes) throw StreamLimitException(TOO_LARGE_MESSAGE)
                if (total * MEMORY_FACTOR > availableHeapBytes()) throw StreamLimitException(MEMORY_MESSAGE)
            }
        }
    }

    private fun openStream(uri: Uri): InputStream = try {
        resolver.openInputStream(uri)
    } catch (e: IOException) {
        null
    } ?: throw DocumentReadException(READ_FAILURE_MESSAGE)

    private fun sizeOf(uri: Uri): Long? = runCatching {
        resolver.query(uri, arrayOf(OpenableColumns.SIZE), null, null, null)?.use { cursor ->
            val index = cursor.getColumnIndex(OpenableColumns.SIZE)
            if (index >= 0 && cursor.moveToFirst()) cursor.getLong(index).takeIf { it > 0 } else null
        }
    }.getOrNull()

    private fun displayName(uri: Uri): String? = runCatching {
        resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
            val index = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
            if (index >= 0 && cursor.moveToFirst()) cursor.getString(index) else null
        }
    }.getOrNull()

    companion object {
        const val MAX_FILE_BYTES = 100L * 1024 * 1024
        const val TOO_LARGE_MESSAGE = "文件太大，超过 100 MB"
        const val MEMORY_MESSAGE = "文件过大，当前设备内存不足，无法导入"
        const val NOT_TEXT_MESSAGE = "不是可识别的文本文件"
        const val READ_FAILURE_MESSAGE = "读取文件失败，请稍后重试"
        private const val SAMPLE_BYTES = 64 * 1024
        private const val MEMORY_FACTOR = 4

        private fun currentAvailableHeapBytes(): Long =
            Runtime.getRuntime().let { it.maxMemory() - (it.totalMemory() - it.freeMemory()) }
    }
}

private class StreamLimitException(val reason: String) : RuntimeException(reason)
