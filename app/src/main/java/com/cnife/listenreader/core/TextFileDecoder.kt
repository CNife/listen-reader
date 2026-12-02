package com.cnife.listenreader.core

import java.io.ByteArrayInputStream
import java.io.InputStream
import java.io.InputStreamReader
import java.nio.charset.Charset
import org.mozilla.universalchardet.UniversalDetector

object TextFileDecoder {

    fun decode(bytes: ByteArray): String? = decode({ ByteArrayInputStream(bytes) }, detect(bytes))

    fun decode(open: () -> InputStream, detected: Charset?): String? {
        val utf8 = streamDecode(open, Charsets.UTF_8)
        val chosen = when {
            detected == null -> utf8
            utf8 != null && detected.isLegacySingleByte() -> utf8
            else -> streamDecode(open, detected) ?: utf8
        } ?: return null
        val text = chosen.removePrefix("\uFEFF")
        return text.takeIf(::isReadable)
    }

    internal fun decode(bytes: ByteArray, detected: Charset?): String? =
        decode({ ByteArrayInputStream(bytes) }, detected)

    fun detect(sample: ByteArray): Charset? {
        val detector = UniversalDetector(null)
        detector.handleData(sample, 0, sample.size)
        detector.dataEnd()
        val name = detector.detectedCharset
        detector.reset()
        return name?.let { runCatching { Charset.forName(it) }.getOrNull() }
    }

    private fun streamDecode(open: () -> InputStream, charset: Charset): String? = try {
        open().use { input ->
            val reader = InputStreamReader(input, charset)
            val out = StringBuilder()
            val buffer = CharArray(STREAM_BUFFER_CHARS)
            while (true) {
                val count = reader.read(buffer)
                if (count < 0) break
                out.append(buffer, 0, count)
            }
            val text = out.toString()
            if (text.contains('\uFFFD')) null else text
        }
    } catch (e: CharacterCodingException) {
        null
    }

    private fun isReadable(text: String): Boolean {
        if (text.indexOf('\u0000') >= 0) return false
        var control = 0
        for (char in text) {
            when {
                char < ' ' && char != '\n' && char != '\r' && char != '\t' -> control++
                char == '\u007F' -> control++
            }
        }
        return control == 0 || control * 100 < text.length * CONTROL_PERCENT
    }

    private fun Charset.isLegacySingleByte(): Boolean =
        name().uppercase() in LEGACY_SINGLE_BYTE

    private val LEGACY_SINGLE_BYTE = setOf(
        "US-ASCII",
        "ISO-8859-1",
        "ISO-8859-15",
        "WINDOWS-1252",
    )

    private const val STREAM_BUFFER_CHARS = 8192
    private const val CONTROL_PERCENT = 2
}
