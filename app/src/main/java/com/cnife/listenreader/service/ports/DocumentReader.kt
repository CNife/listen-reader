package com.cnife.listenreader.service.ports

interface DocumentReader {
    suspend fun read(uri: String): DocumentContent
}

data class DocumentContent(val name: String?, val text: String)

class DocumentReadException(message: String) : Exception(message)
