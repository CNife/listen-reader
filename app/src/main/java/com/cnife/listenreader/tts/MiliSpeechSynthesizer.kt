package com.cnife.listenreader.tts

import android.util.Log
import com.cnife.listenreader.core.ErrorKind
import com.cnife.listenreader.model.Voices
import com.cnife.listenreader.service.ports.ConnectionTestResult
import com.cnife.listenreader.service.ports.SpeechSynthesizer
import com.cnife.listenreader.service.ports.TtsPriority
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

object MiliTtsAssets {
    const val YOMI = "mili-yomi-zh-q8_0.gguf"
    const val TRUNK = "mili-tts-zh-en-v0.3.0-trunk-pn1p0-q8_0.gguf"
    const val LINXI = "mili-tts-zh-en-v0.3.0-linxi-pn1p0-q8_0.film.gguf"
    const val SUQING = "mili-tts-zh-en-v0.3.0-suqing-pn1p0-q8_0.film.gguf"
    const val LUCHUAN = "mili-tts-zh-en-v0.3.0-luchuan-pn1p0-q8_0.film.gguf"

    fun adapterFor(voice: String): String? = when (voice) {
        Voices.LINXI -> LINXI
        Voices.SUQING -> SUQING
        Voices.LUCHUAN -> LUCHUAN
        else -> null
    }
}

class MiliSpeechSynthesizer(
    private val engine: MiliTtsEngine,
    private val models: MiliModelSource,
    private val cacheDir: File,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val log: (String) -> Unit = { message -> Log.i(TAG, message) },
) : SpeechSynthesizer {

    private val mutex = Mutex()
    private var loaded = false
    private val adapterHandles = mutableMapOf<String, Int>()

    override suspend fun synthesize(
        text: String,
        model: String,
        voice: String,
        destination: File,
        priority: TtsPriority,
    ): Long = withContext(ioDispatcher) {
        val input = text.trim()
        if (input.isEmpty()) {
            throw SpeechException(ErrorKind.UNKNOWN, "没有可合成的文本")
        }
        val adapterFile = MiliTtsAssets.adapterFor(voice)
            ?: throw SpeechException(ErrorKind.UNKNOWN, "不支持的本地音色：$voice")
        mutex.withLock {
            ensureLoaded()
            val adapter = adapterHandles.getOrPut(voice) {
                val bytes = readModel(adapterFile)
                try {
                    engine.loadAdapter(bytes)
                } catch (t: Throwable) {
                    throw SpeechException(ErrorKind.UNKNOWN, "加载本地音色失败：${t.message ?: "未知错误"}", cause = t)
                }
            }
            val sampleRate = try {
                engine.sampleRate().takeIf { it > 0 } ?: DEFAULT_SAMPLE_RATE
            } catch (t: Throwable) {
                throw SpeechException(ErrorKind.UNKNOWN, "读取本地采样率失败：${t.message ?: "未知错误"}", cause = t)
            }
            val startedAtNanos = System.nanoTime()
            val samples = try {
                engine.synthesize(input, adapter, DEFAULT_SPEED, DEFAULT_SEED)
            } catch (t: Throwable) {
                throw SpeechException(ErrorKind.UNKNOWN, "本地语音合成失败：${t.message ?: "未知错误"}", cause = t)
            }
            if (samples.isEmpty()) {
                throw SpeechException(ErrorKind.UNKNOWN, "本地语音合成返回空音频")
            }
            writeWavAtomically(destination, samples, sampleRate)
            val audioMs = samples.size * 1000L / sampleRate
            val elapsedMs = (System.nanoTime() - startedAtNanos) / 1_000_000.0
            val rtf = if (audioMs > 0) elapsedMs / audioMs else 0.0
            log(
                "mili synth elapsed_ms=${"%.1f".format(elapsedMs)} audio_ms=$audioMs " +
                    "rtf=${"%.3f".format(rtf)} samples=${samples.size} rate=$sampleRate voice=$voice",
            )
            audioMs
        }
    }

    override suspend fun testConnection(model: String, voice: String): ConnectionTestResult {
        val directory = cacheDir.apply { mkdirs() }
        val file = runCatching { File.createTempFile("mili-test-", ".wav", directory) }.getOrElse {
            return ConnectionTestResult(false, "本地缓存目录不可写")
        }
        return try {
            val durationMs = synthesize(TTS_TEST_PHRASE, model, voice, file, TtsPriority.HIGH)
            val readable = "（${"%.1f".format(durationMs / 1000.0)} 秒）"
            ConnectionTestResult(true, "本地合成成功$readable")
        } catch (c: CancellationException) {
            throw c
        } catch (e: SpeechException) {
            ConnectionTestResult(false, e.message)
        } catch (e: Throwable) {
            ConnectionTestResult(false, "本地合成失败，请稍后重试")
        } finally {
            file.delete()
        }
    }

    private fun ensureLoaded() {
        if (loaded) return
        val startedAtNanos = System.nanoTime()
        try {
            engine.loadYomi(readModel(MiliTtsAssets.YOMI))
            engine.loadTrunk(readModel(MiliTtsAssets.TRUNK))
            loaded = true
            val elapsedMs = (System.nanoTime() - startedAtNanos) / 1_000_000.0
            log("mili load elapsed_ms=${"%.1f".format(elapsedMs)}")
        } catch (e: SpeechException) {
            throw e
        } catch (t: Throwable) {
            throw SpeechException(ErrorKind.UNKNOWN, "加载本地语音模型失败：${t.message ?: "未知错误"}", cause = t)
        }
    }

    private fun readModel(fileName: String): ByteArray = try {
        models.read(fileName)
    } catch (e: IOException) {
        throw SpeechException(ErrorKind.UNKNOWN, "读取本地语音模型失败：$fileName", cause = e)
    }

    private fun writeWavAtomically(destination: File, samples: FloatArray, sampleRate: Int) {
        val dataBytes = samples.size * 2
        val buffer = ByteBuffer.allocate(WAV_HEADER_SIZE + dataBytes).order(ByteOrder.LITTLE_ENDIAN)
        buffer.put("RIFF".toByteArray(Charsets.US_ASCII))
        buffer.putInt(36 + dataBytes)
        buffer.put("WAVE".toByteArray(Charsets.US_ASCII))
        buffer.put("fmt ".toByteArray(Charsets.US_ASCII))
        buffer.putInt(16)
        buffer.putShort(1)
        buffer.putShort(1)
        buffer.putInt(sampleRate)
        buffer.putInt(sampleRate * 2)
        buffer.putShort(2)
        buffer.putShort(16)
        buffer.put("data".toByteArray(Charsets.US_ASCII))
        buffer.putInt(dataBytes)
        for (sample in samples) {
            val clamped = sample.coerceIn(-1f, 1f)
            buffer.putShort((clamped * 32767f).toInt().toShort())
        }
        try {
            writeAudioAtomically(destination, buffer.array())
        } catch (e: SpeechException) {
            throw e
        } catch (e: IOException) {
            throw SpeechException(ErrorKind.UNKNOWN, "音频文件写入失败，请重试", retryable = true, cause = e)
        }
    }

    private companion object {
        const val TAG = "MiliTts"
        const val DEFAULT_SAMPLE_RATE = 24000
        const val DEFAULT_SPEED = 0f
        const val DEFAULT_SEED = 42
        const val WAV_HEADER_SIZE = 44
    }
}
