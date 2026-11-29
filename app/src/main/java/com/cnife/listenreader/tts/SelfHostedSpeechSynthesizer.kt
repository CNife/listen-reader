package com.cnife.listenreader.tts

import android.util.Log
import com.cnife.listenreader.core.ErrorKind
import com.cnife.listenreader.model.SelfDefaults
import com.cnife.listenreader.service.ports.ConnectionTestResult
import com.cnife.listenreader.service.ports.SettingsStore
import com.cnife.listenreader.service.ports.SpeechSynthesizer
import com.cnife.listenreader.service.ports.TtsPriority
import java.io.File
import java.io.IOException
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.Call
import okhttp3.Callback
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response

class SelfHostedSpeechSynthesizer(
    private val settingsStore: SettingsStore,
    private val cacheDir: File,
    private val httpClient: OkHttpClient = defaultTtsHttpClient(),
    private val retryDelaysMs: List<Long> = DEFAULT_TTS_RETRY_DELAYS,
    private val sleep: suspend (Long) -> Unit = { delay(it) },
    private val durationReader: (File) -> Long? = ::readDurationMs,
    private val log: (String) -> Unit = { message -> Log.i(TAG, message) },
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) : SpeechSynthesizer {

    override suspend fun synthesize(
        text: String,
        model: String,
        voice: String,
        destination: File,
        priority: TtsPriority,
    ): Long = withContext(ioDispatcher) {
        val endpoint = settingsStore.selfEndpoint().trim().trimEnd('/')
        if (endpoint.isEmpty()) {
            throw SpeechException(ErrorKind.NO_KEY, "尚未配置自建服务地址，请到设置填写")
        }
        val input = text.trim()
        if (input.isEmpty()) {
            throw SpeechException(ErrorKind.UNKNOWN, "没有可合成的文本")
        }
        val clipped = if (input.length > MAX_INPUT_CHARS) input.take(MAX_INPUT_CHARS) else input
        val key = settingsStore.selfKey()?.takeIf { it.isNotBlank() }
        val body = buildJsonObject {
            put("model", SelfDefaults.MODEL)
            put("input", clipped)
            put("voice", voice)
            put("response_format", "mp3")
        }.toString()
        val builder = Request.Builder()
            .url("$endpoint/v1/audio/speech")
            .header("Accept", "audio/mpeg, audio/*")
            .header("Content-Type", "application/json")
            .header("X-Priority", if (priority == TtsPriority.LOW) "low" else "high")
            .post(body.toRequestBody(JSON_MEDIA_TYPE))
        if (key != null) {
            builder.header("Authorization", "Bearer $key")
        }
        val request = builder.build()

        for (attempt in 1..MAX_ATTEMPTS) {
            try {
                val bytes = httpClient.newCall(request).await().use { response ->
                    if (!response.isSuccessful) throw httpError(response.code)
                    response.body?.bytes() ?: ByteArray(0)
                }
                if (bytes.isEmpty()) {
                    throw SpeechException(ErrorKind.NETWORK, "自建服务返回了空音频，请稍后重试", retryable = true)
                }
                writeAudioAtomically(destination, bytes)
                log("self synthesize ok: ${bytes.size} bytes")
                return@withContext requireDurationMs(destination, durationReader, log)
            } catch (c: CancellationException) {
                throw c
            } catch (e: SpeechException) {
                if (!e.retryable || attempt >= MAX_ATTEMPTS) throw e
                log("self synthesize retry ${attempt + 1} after response error")
                sleep(nextBackoffDelay(retryDelaysMs, attempt))
            } catch (e: IOException) {
                if (attempt >= MAX_ATTEMPTS) {
                    throw SpeechException(
                        ErrorKind.NETWORK,
                        "网络连接失败，请检查网络后重试",
                        retryable = true,
                        cause = e,
                    )
                }
                log("self synthesize retry ${attempt + 1} after IO error")
                sleep(nextBackoffDelay(retryDelaysMs, attempt))
            }
        }
        throw SpeechException(ErrorKind.NETWORK, "网络连接失败，请检查网络后重试", retryable = true)
    }

    override suspend fun testConnection(model: String, voice: String): ConnectionTestResult {
        val directory = cacheDir.apply { mkdirs() }
        val file = runCatching { File.createTempFile("self-test-", ".mp3", directory) }
            .getOrElse {
                return ConnectionTestResult(false, "本地缓存目录不可写")
            }
        return try {
            val durationMs = synthesize(TTS_TEST_PHRASE, model, voice, file, TtsPriority.HIGH)
            val readable = "（${"%.1f".format(durationMs / 1000.0)} 秒）"
            ConnectionTestResult(true, "连接成功，已合成试听音频$readable")
        } catch (c: CancellationException) {
            throw c
        } catch (e: SpeechException) {
            ConnectionTestResult(false, e.message)
        } catch (t: Throwable) {
            ConnectionTestResult(false, "连接失败，请稍后重试")
        } finally {
            file.delete()
        }
    }

    private fun httpError(code: Int): SpeechException {
        log("self host http $code")
        return when (code) {
            401, 403 -> SpeechException(ErrorKind.AUTH, "自建服务鉴权失败，请检查 Key")
            404 -> SpeechException(ErrorKind.SERVER, "自建服务地址不正确（404）")
            400, 422 -> SpeechException(ErrorKind.PARSE, "自建服务无法合成这段文本")
            499 -> SpeechException(ErrorKind.NETWORK, "请求已被丢弃", retryable = true)
            503 -> SpeechException(ErrorKind.SERVER, "自建服务繁忙，请稍后重试", retryable = true)
            in 500..599 -> SpeechException(ErrorKind.SERVER, "自建服务出错（$code），请稍后重试", retryable = true)
            else -> SpeechException(ErrorKind.UNKNOWN, "自建服务返回 $code")
        }
    }

    private suspend fun Call.await(): Response =
        suspendCancellableCoroutine { continuation ->
            enqueue(
                object : Callback {
                    override fun onFailure(call: Call, e: IOException) {
                        if (continuation.isActive) {
                            continuation.resumeWithException(e)
                        }
                    }

                    override fun onResponse(call: Call, response: Response) {
                        if (continuation.isActive) {
                            continuation.resume(response)
                        } else {
                            response.close()
                        }
                    }
                },
            )
            continuation.invokeOnCancellation { runCatching { cancel() } }
        }

    private companion object {
        const val TAG = "SelfHostedTts"
        const val MAX_INPUT_CHARS = 1000
        const val MAX_RETRIES = 2
        const val MAX_ATTEMPTS = MAX_RETRIES + 1
        val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
    }
}
