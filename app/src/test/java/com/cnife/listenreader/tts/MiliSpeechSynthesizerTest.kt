package com.cnife.listenreader.tts

import com.cnife.listenreader.core.ErrorKind
import com.cnife.listenreader.model.TtsModels
import com.cnife.listenreader.model.Voices
import com.cnife.listenreader.testing.FakeMiliModelSource
import com.cnife.listenreader.testing.FakeMiliTtsEngine
import com.cnife.listenreader.testing.fakeMiliSynthesizer
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class MiliSpeechSynthesizerTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun `synthesize writes 24 kHz mono 16-bit wav and clamps samples`() = runBlocking {
        val samples = FloatArray(24000) { index ->
            when (index) {
                0 -> 1.5f
                1 -> -1.5f
                2 -> 0.5f
                else -> 0f
            }
        }
        val engine = FakeMiliTtsEngine(samples = samples, sampleRateValue = 24000)
        val synth = fakeMiliSynthesizer(tempFolder.newFolder("wav"), engine = engine)
        val destination = File(tempFolder.newFolder("out"), "segment.wav")

        val durationMs = synth.synthesize(
            text = "你好，世界。",
            model = TtsModels.MILI_ZH_EN_V03,
            voice = Voices.LINXI,
            destination = destination,
        )

        assertEquals(1000L, durationMs)
        assertEquals(listOf("你好，世界。"), engine.synthCalls.map { it.text })
        assertEquals(0.0f, engine.synthCalls.single().speed)
        assertEquals(42, engine.synthCalls.single().seed)
        val bytes = destination.readBytes()
        assertEquals(44 + 24000 * 2, bytes.size)
        val buffer = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        assertEquals("RIFF", String(bytes, 0, 4, Charsets.US_ASCII))
        assertEquals(36 + 24000 * 2, buffer.getInt(4))
        assertEquals("WAVE", String(bytes, 8, 4, Charsets.US_ASCII))
        assertEquals("fmt ", String(bytes, 12, 4, Charsets.US_ASCII))
        assertEquals(16, buffer.getInt(16))
        assertEquals(1, buffer.getShort(20).toInt())
        assertEquals(1, buffer.getShort(22).toInt())
        assertEquals(24000, buffer.getInt(24))
        assertEquals(48000, buffer.getInt(28))
        assertEquals(2, buffer.getShort(32).toInt())
        assertEquals(16, buffer.getShort(34).toInt())
        assertEquals("data", String(bytes, 36, 4, Charsets.US_ASCII))
        assertEquals(24000 * 2, buffer.getInt(40))
        assertEquals(32767, buffer.getShort(44).toInt())
        assertEquals(-32767, buffer.getShort(46).toInt())
        assertEquals(16383, buffer.getShort(48).toInt())
        assertFalse(File(destination.parentFile, destination.name + TTS_TEMP_SUFFIX).exists())
    }

    @Test
    fun `models load once and adapters switch by voice handle`() = runBlocking {
        val engine = FakeMiliTtsEngine()
        val models = FakeMiliModelSource()
        val synth = fakeMiliSynthesizer(tempFolder.newFolder("lazy"), engine = engine, models = models)
        val outDir = tempFolder.newFolder("lazy-out")

        synth.synthesize("第一句", TtsModels.MILI_ZH_EN_V03, Voices.LINXI, File(outDir, "0.wav"))
        synth.synthesize("第二句", TtsModels.MILI_ZH_EN_V03, Voices.LINXI, File(outDir, "1.wav"))
        synth.synthesize("第三句", TtsModels.MILI_ZH_EN_V03, Voices.SUQING, File(outDir, "2.wav"))
        synth.synthesize("第四句", TtsModels.MILI_ZH_EN_V03, Voices.LINXI, File(outDir, "3.wav"))

        assertEquals(1, engine.yomiLoads.size)
        assertEquals(1, engine.trunkLoads.size)
        assertEquals(2, engine.adapterLoads.size)
        assertEquals(listOf(0, 0, 1, 0), engine.synthCalls.map { it.adapter })
        assertEquals(
            listOf(MiliTtsAssets.YOMI, MiliTtsAssets.TRUNK, MiliTtsAssets.LINXI, MiliTtsAssets.SUQING),
            models.reads,
        )
    }

    @Test
    fun `native failures become speech exceptions and leave no output`() = runBlocking {
        val engine = FakeMiliTtsEngine().apply { failure = IllegalStateException("boom") }
        val synth = fakeMiliSynthesizer(tempFolder.newFolder("errors"), engine = engine)
        val destination = File(tempFolder.newFolder("errors-out"), "bad.wav")

        try {
            synth.synthesize("会失败的句子", TtsModels.MILI_ZH_EN_V03, Voices.LINXI, destination)
            fail("expected SpeechException")
        } catch (e: SpeechException) {
            assertEquals(ErrorKind.UNKNOWN, e.kind)
            assertTrue(e.message.contains("boom"))
        }
        assertFalse(destination.exists())

        try {
            synth.synthesize("不支持的音色", TtsModels.MILI_ZH_EN_V03, "unknown-voice", destination)
            fail("expected SpeechException")
        } catch (e: SpeechException) {
            assertTrue(e.message.contains("不支持的本地音色"))
        }
    }

    @Test
    fun `model read failures are reported to the user`() = runBlocking {
        val synth = MiliSpeechSynthesizer(
            engine = FakeMiliTtsEngine(),
            models = object : MiliModelSource {
                override fun read(fileName: String): ByteArray = throw IOException("asset missing")
            },
            cacheDir = tempFolder.newFolder("missing-cache"),
        )
        val destination = File(tempFolder.newFolder("missing-out"), "x.wav")
        try {
            synth.synthesize("读取失败", TtsModels.MILI_ZH_EN_V03, Voices.LINXI, destination)
            fail("expected SpeechException")
        } catch (e: SpeechException) {
            assertTrue(e.message.contains("读取本地语音模型失败"))
        }
        assertFalse(destination.exists())
    }

    @Test
    fun `test connection synthesizes a probe and cleans the temp file`() = runBlocking {
        val engine = FakeMiliTtsEngine(samples = FloatArray(2400) { 0.1f })
        val cacheDir = tempFolder.newFolder("probe")
        val synth = fakeMiliSynthesizer(cacheDir, engine = engine)

        val ok = synth.testConnection(TtsModels.MILI_ZH_EN_V03, Voices.LINXI)
        assertTrue(ok.ok)
        assertTrue(ok.message.contains("本地合成成功"))
        assertEquals(1, engine.synthCalls.size)
        assertArrayEquals(emptyArray<String>(), cacheDir.listFiles().orEmpty().map { it.name }.toTypedArray())

        engine.failure = RuntimeException("probe failed")
        val failed = synth.testConnection(TtsModels.MILI_ZH_EN_V03, Voices.LINXI)
        assertFalse(failed.ok)
        assertTrue(failed.message.contains("probe failed"))
    }
}
