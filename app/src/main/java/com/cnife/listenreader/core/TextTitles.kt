package com.cnife.listenreader.core

object TextTitles {
    private val heading = Regex("^#{1,6}\\s+(.+)$")
    private val prefix = Regex("^(?:[>#*+_`~-]+\\s*|\\d+[.)]\\s+)+")
    private const val LIMIT = 50

    fun split(text: String): Pair<String?, String> {
        val first = text.substringBefore('\n').trim()
        val markdown = heading.matchEntire(first)?.groupValues?.get(1)?.trim()
        if (markdown != null) return markdown to text.substringAfter('\n', "").trim()
        if (first.length == text.length || first.last() in "。；;…" || first.codePointCount(0, first.length) > LIMIT) {
            return null to text
        }
        return first to text.substringAfter('\n').trim()
    }

    fun firstSentence(text: String): String {
        val start = text.trimStart().replaceFirst(prefix, "")
        val sentence = start.takeWhile { it !in "。！？!?；;\n\r" }.trim().ifBlank { text.trim() }
        return limit(sentence)
    }

    fun limit(title: String): String = if (title.codePointCount(0, title.length) <= LIMIT) {
        title
    } else {
        title.substring(0, title.offsetByCodePoints(0, LIMIT)).trimEnd()
    }
}
