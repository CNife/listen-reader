package com.cnife.listenreader.service.ports

import java.io.File

enum class TtsPriority { HIGH, LOW }

interface SpeechSynthesizer {
    suspend fun synthesize(
        text: String,
        model: String,
        voice: String,
        destination: File,
        priority: TtsPriority = TtsPriority.HIGH,
    ): Long

    suspend fun testConnection(model: String, voice: String): ConnectionTestResult
}
