package com.cnife.listenreader.capture

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MarkdownTextTest {

    @Test
    fun `front matter is dropped and heading becomes the title`() {
        val document = MarkdownText.parse(
            """
            ---
            title: 原始标题
            author: 某人
            ---

            # 真正的标题

            第一段正文。
            """.trimIndent(),
        )

        assertEquals("真正的标题", document.title)
        assertFalse(document.body.contains("title: 原始标题"))
        assertFalse(document.body.contains("真正的标题"))
        assertFalse(document.body.contains("#"))
        assertTrue(document.body.contains("第一段正文。"))
    }

    @Test
    fun `inline formatting keeps content and drops urls and html`() {
        val document = MarkdownText.parse(
            "**粗体** 和 *斜体* 以及 ~~删除~~、`代码`、[链接文字](https://example.com/a)、" +
                "![图片说明](a.png) 和 <span>行内 HTML</span>。",
        )

        assertTrue(document.body.contains("粗体"))
        assertTrue(document.body.contains("斜体"))
        assertTrue(document.body.contains("删除"))
        assertTrue(document.body.contains("代码"))
        assertTrue(document.body.contains("链接文字"))
        assertTrue(document.body.contains("图片说明"))
        assertFalse(document.body.contains("https://example.com/a"))
        assertFalse(document.body.contains("a.png"))
        assertTrue(document.body.contains("行内 HTML"))
        assertFalse(document.body.contains("<span>"))
    }

    @Test
    fun `list items stay on their own lines`() {
        val document = MarkdownText.parse(
            """
            - 第一项
            - 第二项
            """.trimIndent(),
        )

        assertEquals("第一项\n第二项", document.body)
    }

    @Test
    fun `table rows join cells with a comma`() {
        val document = MarkdownText.parse(
            """
            | 名称 | 值 |
            | --- | --- |
            | A | 1 |
            """.trimIndent(),
        )

        assertEquals("名称，值\nA，1", document.body)
    }

    @Test
    fun `code blocks keep their text without fences`() {
        val document = MarkdownText.parse(
            """
            ```kotlin
            val answer = 42
            ```
            """.trimIndent(),
        )

        assertEquals("val answer = 42", document.body)
    }

    @Test
    fun `blockquotes keep content and rules are dropped`() {
        val document = MarkdownText.parse(
            """
            > 引用的一句话。

            ---

            <div>整块 HTML</div>

            正文结束。
            """.trimIndent(),
        )

        assertEquals("引用的一句话。\n\n正文结束。", document.body)
    }

    @Test
    fun `heading after the first block stays in the body`() {
        val document = MarkdownText.parse(
            """
            开场白段落。

            # 后记

            收尾。
            """.trimIndent(),
        )

        assertNull(document.title)
        assertEquals("开场白段落。\n\n后记\n\n收尾。", document.body)
    }

    @Test
    fun `heading nested in a blockquote stays in the body`() {
        val document = MarkdownText.parse(
            """
            > # 引用中的标题

            正文。
            """.trimIndent(),
        )

        assertNull(document.title)
        assertEquals("引用中的标题\n\n正文。", document.body)
    }

    @Test
    fun `document without heading has no title`() {
        val document = MarkdownText.parse("只有正文，没有标题。")
        assertNull(document.title)
        assertEquals("只有正文，没有标题。", document.body)
    }

    @Test
    fun `nested list stays readable`() {
        val document = MarkdownText.parse(
            """
            - 外层
              - 内层一
              - 内层二
            - 下一个外层
            """.trimIndent(),
        )

        assertTrue(document.body.contains("外层\n内层一\n内层二"))
        assertTrue(document.body.endsWith("下一个外层"))
    }
}
