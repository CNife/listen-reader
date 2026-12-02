package com.cnife.listenreader.capture

import android.content.Intent
import android.net.Uri
import androidx.core.content.IntentCompat

sealed interface SharePayload {
    data class File(val uri: Uri) : SharePayload
    data class Text(val text: String) : SharePayload
}

object ShareIntentParser {

    fun parse(intent: Intent?): SharePayload? {
        if (intent?.action != Intent.ACTION_SEND) return null
        val stream = IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java)
            ?.takeIf { it.scheme == "content" }
        if (stream != null) return SharePayload.File(stream)
        if (intent.type?.startsWith("text/") != true) return null
        val text = intent.getCharSequenceExtra(Intent.EXTRA_TEXT)?.toString()
            ?: intent.getStringExtra(Intent.EXTRA_TEXT)
        if (text.isNullOrBlank()) return null
        return SharePayload.Text(text)
    }
}
