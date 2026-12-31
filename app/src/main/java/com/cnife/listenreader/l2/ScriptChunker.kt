package com.cnife.listenreader.l2

internal object ScriptChunker {
    private const val MAX_CHUNK_CHARS = 8000
    private const val FIRST_PREFIX_CHARS = 4
    private const val HARD_BREAKS = "。！？.!?；;，,、"

    fun chunk(markdown: String): List<List<String>> {
        val chunks = mutableListOf<List<String>>()
        var blocks = mutableListOf<String>()
        var length = 0

        fun flush() {
            if (blocks.isEmpty()) return
            chunks += blocks
            blocks = mutableListOf()
            length = 0
        }

        for (line in markdown.lineSequence()) {
            val text = line.trim()
            if (text.isEmpty()) continue
            var start = 0
            while (text.length - start > MAX_CHUNK_CHARS - FIRST_PREFIX_CHARS) {
                flush()
                val limit = start + MAX_CHUNK_CHARS - FIRST_PREFIX_CHARS
                var cut = limit
                while (cut > start + MAX_CHUNK_CHARS / 2 && text[cut - 1] !in HARD_BREAKS) cut--
                if (cut <= start + MAX_CHUNK_CHARS / 2) cut = limit
                if (text[cut - 1].isHighSurrogate()) cut--
                chunks += listOf(text.substring(start, cut))
                start = cut
            }
            val block = text.substring(start).trimStart()
            if (block.isEmpty()) continue
            val prefixLength = if (blocks.isEmpty()) FIRST_PREFIX_CHARS else blocks.size.toString().length + 4
            if (length + prefixLength + block.length > MAX_CHUNK_CHARS) flush()
            length += (if (blocks.isEmpty()) FIRST_PREFIX_CHARS else prefixLength) + block.length
            blocks += block
        }
        flush()
        return chunks
    }
}
