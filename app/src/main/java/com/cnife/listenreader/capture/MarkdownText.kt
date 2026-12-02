package com.cnife.listenreader.capture

import org.commonmark.ext.front.matter.YamlFrontMatterBlock
import org.commonmark.ext.front.matter.YamlFrontMatterExtension
import org.commonmark.ext.gfm.strikethrough.Strikethrough
import org.commonmark.ext.gfm.strikethrough.StrikethroughExtension
import org.commonmark.ext.gfm.tables.TableBlock
import org.commonmark.ext.gfm.tables.TableCell
import org.commonmark.ext.gfm.tables.TableRow
import org.commonmark.ext.gfm.tables.TablesExtension
import org.commonmark.node.BlockQuote
import org.commonmark.node.Code
import org.commonmark.node.CustomBlock
import org.commonmark.node.Document
import org.commonmark.node.FencedCodeBlock
import org.commonmark.node.HardLineBreak
import org.commonmark.node.Heading
import org.commonmark.node.HtmlBlock
import org.commonmark.node.HtmlInline
import org.commonmark.node.Image
import org.commonmark.node.IndentedCodeBlock
import org.commonmark.node.Link
import org.commonmark.node.ListBlock
import org.commonmark.node.ListItem
import org.commonmark.node.Node
import org.commonmark.node.Paragraph
import org.commonmark.node.SoftLineBreak
import org.commonmark.node.Text
import org.commonmark.node.ThematicBreak
import org.commonmark.parser.Parser

data class MarkdownDocument(val title: String?, val body: String)

object MarkdownText {

    private val parser = Parser.builder()
        .extensions(
            listOf(
                TablesExtension.create(),
                StrikethroughExtension.create(),
                YamlFrontMatterExtension.create(),
            ),
        )
        .build()

    fun parse(markdown: String): MarkdownDocument {
        val document = parser.parse(markdown)
        val titleNode = firstHeading(document)
        val title = titleNode?.let { inlineText(it).trim() }?.takeIf { it.isNotEmpty() }
        val body = renderBlocks(document, titleNode).joinToString("\n\n").trim()
        return MarkdownDocument(title = title, body = body)
    }

    private fun firstHeading(node: Node): Heading? {
        var child = node.firstChild
        while (child != null) {
            if (child is YamlFrontMatterBlock) {
                child = child.next
                continue
            }
            return child as? Heading
        }
        return null
    }

    private fun renderBlocks(parent: Node, skip: Node?): List<String> {
        val blocks = mutableListOf<String>()
        var node = parent.firstChild
        while (node != null) {
            if (node !== skip) {
                renderBlock(node)?.takeIf { it.isNotBlank() }?.let(blocks::add)
            }
            node = node.next
        }
        return blocks
    }

    private fun renderBlock(node: Node): String? = when (node) {
        is Document -> renderBlocks(node, null).joinToString("\n\n")
        is Heading -> inlineText(node).trim()
        is Paragraph -> inlineText(node).trim()
        is BlockQuote -> renderBlocks(node, null).joinToString("\n\n")
        is ListBlock -> renderList(node)
        is FencedCodeBlock -> node.literal?.trimEnd()
        is IndentedCodeBlock -> node.literal?.trimEnd()
        is TableBlock -> renderTable(node)
        is ThematicBreak, is HtmlBlock, is YamlFrontMatterBlock -> null
        is CustomBlock -> renderBlocks(node, null).joinToString("\n\n").ifBlank { null }
        else -> {
            val nested = renderBlocks(node, null).joinToString("\n\n")
            nested.ifBlank { inlineText(node).trim().ifBlank { null } }
        }
    }

    private fun renderList(list: ListBlock): String? {
        val lines = mutableListOf<String>()
        var child = list.firstChild
        while (child != null) {
            if (child is ListItem) {
                val parts = mutableListOf<String>()
                var itemChild = child.firstChild
                while (itemChild != null) {
                    if (itemChild is ListBlock) {
                        renderList(itemChild)?.let(parts::add)
                    } else {
                        renderBlock(itemChild)?.takeIf { it.isNotBlank() }?.let(parts::add)
                    }
                    itemChild = itemChild.next
                }
                if (parts.isNotEmpty()) lines += parts.joinToString("\n")
            }
            child = child.next
        }
        return lines.joinToString("\n").ifBlank { null }
    }

    private fun renderTable(table: TableBlock): String? {
        val rows = mutableListOf<String>()
        var section = table.firstChild
        while (section != null) {
            var row = section.firstChild
            while (row != null) {
                if (row is TableRow) {
                    val cells = mutableListOf<String>()
                    var cell = row.firstChild
                    while (cell != null) {
                        if (cell is TableCell) cells += inlineText(cell).trim()
                        cell = cell.next
                    }
                    rows += cells.joinToString("，")
                }
                row = row.next
            }
            section = section.next
        }
        return rows.filter { it.isNotBlank() }.joinToString("\n").ifBlank { null }
    }

    private fun inlineText(node: Node): String {
        val out = StringBuilder()
        appendInline(node, out)
        return out.toString()
    }

    private fun appendInline(node: Node, out: StringBuilder) {
        var child = node.firstChild
        while (child != null) {
            when (child) {
                is Text -> out.append(child.literal.orEmpty())
                is Code -> out.append(child.literal.orEmpty())
                is SoftLineBreak -> out.append(' ')
                is HardLineBreak -> out.append('\n')
                is HtmlInline -> Unit
                is Link, is Image, is org.commonmark.node.Emphasis,
                is org.commonmark.node.StrongEmphasis, is Strikethrough -> appendInline(child, out)
                else -> appendInline(child, out)
            }
            child = child.next
        }
    }
}
