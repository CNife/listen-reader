package com.cnife.listenreader.l2

import com.cnife.listenreader.model.SegmentKind
import com.cnife.listenreader.service.ports.AppSettings
import com.cnife.listenreader.service.ports.CleanResult
import com.cnife.listenreader.testing.FakeSettingsStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class LlmScriptCleanerTest {
    private companion object {
        const val KEEP_ALL = """{"drop":[],"headings":[],"quotes":[],"clean":{}}"""
    }

    private lateinit var server: MockWebServer
    private lateinit var settingsStore: FakeSettingsStore
    private lateinit var scope: CoroutineScope

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
        settingsStore = FakeSettingsStore(AppSettings())
        scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
    }

    @After
    fun tearDown() {
        scope.cancel()
        server.shutdown()
    }

    @Test
    fun `title generation uses the entire short text or both ends with a reasoning budget`() = runBlocking {
        configure()
        val cleaner = newCleaner()
        val start = "始".repeat(2_999) + "𠮷"
        val end = "终".repeat(1_000)
        for (text in listOf("短文", start + end, start + "略" + end)) {
            server.enqueue(jsonResponse(completionBody("生成标题")))
            assertEquals("生成标题", cleaner.generateTitle(text))
            val payload = Json.parseToJsonElement(server.takeRequest().body.readUtf8()).jsonObject
            assertEquals("2048", payload.getValue("max_tokens").jsonPrimitive.content)
            val message = payload.getValue("messages").jsonArray.last().jsonObject
            assertEquals(text.replace("略", ""), message.getValue("content").jsonPrimitive.content)
        }
        server.enqueue(jsonResponse("").setResponseCode(500))
        assertEquals(null, cleaner.generateTitle("失败"))
        assertEquals(4, server.requestCount)
    }

    @Test
    fun `filters numbered blocks and segments retained text locally`() = runBlocking {
        configure()
        val cleaner = newCleaner()
        server.enqueue(jsonResponse(completionBody("""
            ```json
            {"drop":[1],"headings":[0,2],"quotes":[4],"clean":{"3":"这里保留原句的语气和标点。第二句也要按规则单独朗读！"}}
            ```
        """.trimIndent())))
        val result = cleaner.clean(
            "文章标题",
            "# 文章标题\r\n\r\n关注作者\n小标题\n这里保留原句的语气和标点。第二句也要按规则单独朗读！点赞\n\n引用。",
        )

        assertTrue(result is CleanResult.Success)
        val segments = (result as CleanResult.Success).segments
        assertEquals(
            listOf(
                "文章标题" to SegmentKind.HEADING,
                "小标题" to SegmentKind.HEADING,
                "这里保留原句的语气和标点。" to SegmentKind.PARAGRAPH,
                "第二句也要按规则单独朗读！" to SegmentKind.PARAGRAPH,
                "引用。" to SegmentKind.QUOTE,
            ),
            segments.map { it.text to it.kind },
        )

        val request = server.takeRequest()
        val body = Json.parseToJsonElement(request.body.readUtf8()).jsonObject
        assertEquals("test-model", body["model"]!!.jsonPrimitive.content)
        assertEquals("8192", body["max_tokens"]!!.jsonPrimitive.content)
        val messages = body["messages"]!!.jsonArray
        val systemPrompt = messages[0].jsonObject["content"]!!.jsonPrimitive.content
        assertTrue(systemPrompt.contains("drop"))
        assertTrue(systemPrompt.contains("JSON"))
        val userPrompt = messages[1].jsonObject["content"]!!.jsonPrimitive.content
        assertTrue(userPrompt.contains("文章标题"))
        assertTrue(userPrompt.contains("[0] # 文章标题\n[1] 关注作者\n[2] 小标题\n[3] 这里保留原句"))
        assertTrue(userPrompt.endsWith("[4] 引用。"))
    }

    @Test
    fun `retries once when json is invalid and succeeds on the second attempt`() = runBlocking {
        configure()
        val cleaner = newCleaner()
        server.enqueue(jsonResponse(completionBody("抱歉，我无法输出 JSON。")))
        server.enqueue(jsonResponse(completionBody(KEEP_ALL)))

        val result = cleaner.clean("标题", "正文内容。")

        assertTrue(result is CleanResult.Success)
        assertEquals(2, server.requestCount)
        assertEquals("正文内容。", (result as CleanResult.Success).segments.last().text)
    }

    @Test
    fun `missing fields retry once then fail with readable reason`() = runBlocking {
        configure()
        val cleaner = newCleaner()
        val broken = completionBody("""{"drop":[],"quotes":[],"clean":{}}""")
        server.enqueue(jsonResponse(broken))
        server.enqueue(jsonResponse(broken))

        val result = cleaner.clean("标题", "正文内容。")

        assertTrue(result is CleanResult.Failure)
        val failure = result as CleanResult.Failure
        assertTrue(failure.retryable)
        assertTrue(failure.message.contains("JSON"))
        assertEquals("恰好重试一次", 2, server.requestCount)
    }

    @Test
    fun `non json prose fails after exactly one retry`() = runBlocking {
        configure()
        val cleaner = newCleaner()
        repeat(2) { server.enqueue(jsonResponse(completionBody("这不是 JSON，只是一段解释。"))) }

        val result = cleaner.clean("标题", "正文内容。")

        assertTrue(result is CleanResult.Failure)
        assertTrue((result as CleanResult.Failure).retryable)
        assertEquals(2, server.requestCount)
    }

    @Test
    fun `chunks include numbering in budget and reset indices without losing long blocks`() = runBlocking {
        configure()
        val cleaner = newCleaner()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest) = jsonResponse(completionBody(KEEP_ALL))
        }
        val paragraphs = (1..400).map { "第${it}段。" + "这是一句足够长、需要被清洗与分段的正文内容。".repeat(2) }
        val source = paragraphs + ("甲".repeat(7995) + "𠮷" + "乙".repeat(400))
        val result = cleaner.clean("长文章", source.joinToString("\n\n")) as CleanResult.Success

        assertTrue(server.requestCount >= 3)
        repeat(server.requestCount) {
            val body = Json.parseToJsonElement(server.takeRequest().body.readUtf8()).jsonObject
            val message = body["messages"]!!.jsonArray[1].jsonObject["content"]!!.jsonPrimitive.content
            val chunk = message.substringAfter("正文：\n")
            assertTrue(chunk.startsWith("[0] "))
            assertTrue(chunk.length <= 8000)
            assertFalse(chunk.contains('?'))
        }
        assertEquals("长文章", result.segments.first().text)
        assertEquals(source.joinToString(""), result.segments.drop(1).joinToString("") { it.text })
    }

    @Test
    fun `rejects invalid indices conflicting kinds and clean rewrites`() = runBlocking {
        configure()
        val cleaner = newCleaner()
        for (invalid in listOf(
            KEEP_ALL.replace("\"drop\":[]", "\"drop\":[1]"),
            KEEP_ALL.replace("\"quotes\":[]", "\"quotes\":[-1]"),
            KEEP_ALL.replace("[]", "[0]"),
            KEEP_ALL.replace("{}", """{"0":"改写正文。"}"""),
            KEEP_ALL.replace("{}", """{"0":""}"""),
            KEEP_ALL.replace("{}", """{"1":"正文。"}"""),
        )) {
            repeat(2) { server.enqueue(jsonResponse(completionBody(invalid))) }
            assertTrue(invalid, cleaner.clean("标题", "正文。") is CleanResult.Failure)
        }
    }

    @Test
    fun `supplementary characters survive encoding individual speech segments`() = runBlocking {
        configure()
        server.enqueue(jsonResponse(completionBody(KEEP_ALL)))
        val source = "甲".repeat(219) + "𠮷乙"
        val result = newCleaner().clean("", source) as CleanResult.Success
        assertEquals(source, result.segments.joinToString("") { it.text.encodeToByteArray().decodeToString() })
    }

    @Test
    fun `drop guard uses whole source lengths and strict thresholds`() = runBlocking {
        configure()
        val cleaner = newCleaner()
        val dropFirst = KEEP_ALL.replace("\"drop\":[]", "\"drop\":[0]")
        suspend fun filter(drop: Int, keep: Int): CleanResult {
            server.enqueue(jsonResponse(completionBody(dropFirst)))
            return cleaner.clean("标题", "甲".repeat(drop) + "\n\n" + "乙".repeat(keep))
        }
        assertTrue(filter(211, 89) is CleanResult.Success)
        assertTrue(filter(217, 93) is CleanResult.Success)
        assertTrue(filter(218, 92) is CleanResult.Failure)
        assertTrue(filter(30, 0) is CleanResult.Failure)
        server.enqueue(jsonResponse(completionBody(dropFirst)))
        server.enqueue(jsonResponse(completionBody(KEEP_ALL)))
        val result = cleaner.clean("标题", "甲".repeat(7900) + "\n\n" + "乙".repeat(4100)) as CleanResult.Success
        assertEquals("乙".repeat(4100), result.segments.drop(1).joinToString("") { it.text })
        assertEquals(6, server.requestCount)
    }

    @Test
    fun `empty body skips network and source markdown retains heading and quote`() = runBlocking {
        configure()
        val cleaner = newCleaner()
        assertTrue(cleaner.clean("标题", "\n \r") is CleanResult.Failure)
        assertEquals(0, server.requestCount)
        server.enqueue(jsonResponse(completionBody(KEEP_ALL)))
        val result = cleaner.clean("标题", "## 小节\n> 引用。") as CleanResult.Success
        assertEquals(listOf("标题", "小节", "引用。"), result.segments.map { it.text })
        assertEquals(listOf(SegmentKind.HEADING, SegmentKind.HEADING, SegmentKind.QUOTE), result.segments.map { it.kind })
    }

    @Test
    fun `without a key it fails fast and never calls the network`() = runBlocking {
        val cleaner = newCleaner()

        assertFalse(cleaner.isConfigured())
        val result = cleaner.clean("标题", "正文内容。")

        assertTrue(result is CleanResult.Failure)
        val failure = result as CleanResult.Failure
        assertFalse(failure.retryable)
        assertTrue(failure.message.contains("未配置"))
        assertEquals(0, server.requestCount)
    }

    @Test
    fun `http auth failure surfaces a readable non retryable message`() = runBlocking {
        configure()
        val cleaner = newCleaner()
        server.enqueue(MockResponse().setResponseCode(401))

        val result = cleaner.clean("标题", "正文内容。")

        assertTrue(result is CleanResult.Failure)
        val failure = result as CleanResult.Failure
        assertFalse(failure.retryable)
        assertTrue(failure.message.contains("Key"))
        assertEquals(1, server.requestCount)
    }

    @Test
    fun `isConfigured follows the saved key`() = runBlocking {
        val cleaner = newCleaner()
        assertFalse(cleaner.isConfigured())

        configure()
        assertTrue(cleaner.isConfigured())

        settingsStore.setLlmConfig("http://localhost/v1", "test-model", null)
        assertFalse(cleaner.isConfigured())
    }

    private suspend fun configure() {
        settingsStore.setLlmConfig(
            endpoint = server.url("/api/v1").toString(),
            model = "test-model",
            key = "sk-test-secret",
        )
    }

    private fun newCleaner(): LlmScriptCleaner =
        LlmScriptCleaner(settingsStore = settingsStore, scope = scope)

    private fun jsonResponse(body: String): MockResponse = MockResponse()
        .setResponseCode(200)
        .setHeader("Content-Type", "application/json")
        .setBody(body)

    private fun completionBody(content: String): String = buildJsonObject {
        putJsonArray("choices") {
            addJsonObject {
                putJsonObject("message") {
                    put("role", "assistant")
                    put("content", content)
                }
            }
        }
    }.toString()
}
