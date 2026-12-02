package com.cnife.listenreader.core

import java.io.ByteArrayInputStream
import java.nio.charset.Charset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class TextFileDecoderTest {

    @Test
    fun `utf8 chinese decodes without a bom`() {
        val text = "你好，这是一段 UTF-8 文本。"
        assertEquals(text, TextFileDecoder.decode(text.toByteArray(Charsets.UTF_8)))
    }

    @Test
    fun `gbk chinese is detected and decoded`() {
        val text = "你好世界，这是一段中文。"
        val bytes = text.toByteArray(Charset.forName("GBK"))
        assertEquals(text, TextFileDecoder.decode(bytes))
    }

    @Test
    fun `utf8 bom is stripped`() {
        val text = "带 BOM 的文本"
        val bytes = byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte()) + text.toByteArray(Charsets.UTF_8)
        assertEquals(text, TextFileDecoder.decode(bytes))
    }

    @Test
    fun `strict utf8 is used when detection has no conclusion`() {
        val text = "严格 UTF-8 回退"
        assertEquals(text, TextFileDecoder.decode(text.toByteArray(Charsets.UTF_8), null))
    }

    @Test
    fun `invalid utf8 without detection is rejected`() {
        assertNull(TextFileDecoder.decode(byteArrayOf(0xC3.toByte(), 0x28), null))
    }

    @Test
    fun `nul bytes are rejected as binary`() {
        assertNull(TextFileDecoder.decode(byteArrayOf(0x00, 0x01, 0x02, 0x03)))
    }

    @Test
    fun `too many control characters are rejected`() {
        val bytes = ByteArray(64) { 0x01 } + "abc".toByteArray(Charsets.UTF_8)
        assertNull(TextFileDecoder.decode(bytes, null))
    }

    @Test
    fun `streaming decode matches byte decode for gbk content`() {
        val text = "你好世界，这是一段中文。"
        val bytes = text.toByteArray(Charset.forName("GBK"))
        assertEquals(text, TextFileDecoder.decode({ ByteArrayInputStream(bytes) }, TextFileDecoder.detect(bytes)))
    }

    @Test
    fun `streaming decode reads across buffer boundaries`() {
        val text = "跨缓冲区读取的分段文本。\n\n".repeat(1000)
        val bytes = text.toByteArray(Charsets.UTF_8)
        assertEquals(text, TextFileDecoder.decode({ ByteArrayInputStream(bytes) }, TextFileDecoder.detect(bytes)))
    }

    @Test
    fun `streaming decode strips a utf8 bom`() {
        val text = "流式解码去除 BOM"
        val bytes = byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte()) + text.toByteArray(Charsets.UTF_8)
        assertEquals(text, TextFileDecoder.decode({ ByteArrayInputStream(bytes) }, null))
    }

    @Test
    fun `streaming decode rejects invalid utf8 without detection`() {
        assertNull(TextFileDecoder.decode({ ByteArrayInputStream(byteArrayOf(0xC3.toByte(), 0x28)) }, null))
    }

    @Test
    fun `streaming decode of an empty stream is empty`() {
        assertEquals("", TextFileDecoder.decode({ ByteArrayInputStream(ByteArray(0)) }, null))
    }
}
