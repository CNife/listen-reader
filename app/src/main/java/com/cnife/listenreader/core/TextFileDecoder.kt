package com.cnife.listenreader.core

import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction
import org.mozilla.universalchardet.UniversalDetector

object TextFileDecoder {

    fun decode(bytes: ByteArray): String? = decode(bytes, detect(bytes))

    internal fun decode(bytes: ByteArray, detected: Charset?): String? {
        if (bytes.isEmpty()) return ""
        val utf8 = strictDecode(bytes, Charsets.UTF_8)
        val chosen = when {
            detected == null -> utf8
            utf8 != null && detected.isLegacySingleByte() -> utf8
            else -> strictDecode(bytes, detected) ?: utf8
        } ?: return null
        val text = chosen.removePrefix("\uFEFF")
        return text.takeIf(::isReadable)
    }

    private fun detect(bytes: ByteArray): Charset? {
        val detector = UniversalDetector(null)
        detector.handleData(bytes, 0, bytes.size)
        detector.dataEnd()
        val name = detector.detectedCharset
        detector.reset()
        return name?.let { runCatching { Charset.forName(it) }.getOrNull() }
    }

    private fun strictDecode(bytes: ByteArray, charset: Charset): String? = try {
        charset.newDecoder()
            .onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT)
            .decode(ByteBuffer.wrap(bytes))
            .toString()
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

    private const val CONTROL_PERCENT = 2
}
