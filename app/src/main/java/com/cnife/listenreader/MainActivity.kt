package com.cnife.listenreader

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import com.cnife.listenreader.capture.ShareIntentParser
import com.cnife.listenreader.capture.SharePayload
import com.cnife.listenreader.service.ReadingService

class MainActivity : ComponentActivity() {

    private lateinit var readingService: ReadingService

    private var shareIntentHandled = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        readingService = (application as ListenReaderApp).container.readingService
        setContent {
            ListenReaderApp(readingService)
        }
        shareIntentHandled = savedInstanceState?.getBoolean(STATE_SHARE_HANDLED) == true
        if (!shareIntentHandled) handleShareIntent(intent)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putBoolean(STATE_SHARE_HANDLED, shareIntentHandled)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleShareIntent(intent)
    }

    private fun handleShareIntent(intent: Intent?) {
        val payload = ShareIntentParser.parse(intent) ?: return
        when (payload) {
            is SharePayload.File -> readingService.beginFileCapture(payload.uri.toString())
            is SharePayload.Text -> readingService.handleShareIntent(payload.text)
        }
        shareIntentHandled = true
    }

    private companion object {
        const val STATE_SHARE_HANDLED = "share_intent_handled"
    }
}
