package com.cnife.listenreader.tts

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.cnife.listenreader.model.SelfDefaults
import com.cnife.listenreader.service.ports.TtsPriority
import com.cnife.listenreader.testing.FakeSettingsStore
import java.io.File
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.SocketPolicy
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class SelfHostedSpeechSynthesizerTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private lateinit var server: MockWebServer
    private lateinit var settings: FakeSettingsStore
    private lateinit var cacheDir: File
    private val logs = mutableListOf<String>()

    @Before
    fun setUp() = runBlocking {
        server = MockWebServer()
        server.start()
        settings = FakeSettingsStore()
        settings.setSelfConfig(server.url("").toString().trimEnd('/'), null)
        cacheDir = tempFolder.newFolder("cache")
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    @Test
    fun `synthesize posts the gateway contract with priority and writes audio`() = runBlocking {
        val audio = byteArrayOf(0x49, 0x44, 0x33, 0x04, 0x00, 0x00)
        server.enqueue(MockResponse().setResponseCode(200).setBody(okio.Buffer().write(audio)))
        val destination = File(cacheDir, "segments/0.mp3")

        val duration = synthesizer().synthesize(
            text = "第一句要朗读的文字。",
            model = SelfDefaults.MODEL,
            voice = "serena",
            destination = destination,
            priority = TtsPriority.LOW,
        )

        assertEquals(TEST_DURATION_MS, duration)
        assertTrue(destination.isFile)
        val request = server.takeRequest()
        assertEquals("POST", request.method)
        assertEquals("/v1/audio/speech", request.path)
        assertNull(request.getHeader("Authorization"))
        assertEquals("low", request.getHeader("X-Priority"))
        val body = Json.parseToJsonElement(request.body.readUtf8()).jsonObject
        assertEquals(SelfDefaults.MODEL, body.getValue("model").jsonPrimitive.content)
        assertEquals("第一句要朗读的文字。", body.getValue("input").jsonPrimitive.content)
        assertEquals("serena", body.getValue("voice").jsonPrimitive.content)
        assertEquals("mp3", body.getValue("response_format").jsonPrimitive.content)

        server.enqueue(MockResponse().setResponseCode(200).setBody(okio.Buffer().write(audio)))
        synthesizer().synthesize(
            text = "当前句。",
            model = SelfDefaults.MODEL,
            voice = "serena",
            destination = File(cacheDir, "segments/1.mp3"),
            priority = TtsPriority.HIGH,
        )
        assertEquals("high", server.takeRequest().getHeader("X-Priority"))
    }

    @Test
    fun `cancelling the coroutine cancels the http call`() = runBlocking {
        server.enqueue(
            MockResponse()
                .setSocketPolicy(SocketPolicy.NO_RESPONSE)
                .setHeadersDelay(30, TimeUnit.SECONDS),
        )
        val started = System.currentTimeMillis()
        val job = launch(Dispatchers.Default) {
            synthesizer().synthesize(
                text = "这一句会被取消。",
                model = SelfDefaults.MODEL,
                voice = "serena",
                destination = File(cacheDir, "segments/cancelled.mp3"),
                priority = TtsPriority.HIGH,
            )
        }
        server.takeRequest(10, TimeUnit.SECONDS)
        delay(200)
        job.cancel()
        withTimeout(5_000) { job.join() }
        val elapsed = System.currentTimeMillis() - started
        assertTrue("取消耗时 ${elapsed}ms", elapsed < 5_000)
        assertTrue(!File(cacheDir, "segments/cancelled.mp3").exists())
    }

    private fun synthesizer(): SelfHostedSpeechSynthesizer = SelfHostedSpeechSynthesizer(
        settingsStore = settings,
        cacheDir = cacheDir,
        durationReader = { TEST_DURATION_MS },
        log = { logs += it },
    )

    private companion object {
        const val TEST_DURATION_MS = 1_500L
    }
}
