package com.cnife.listenreader.tts

import android.content.res.AssetManager

interface MiliTtsEngine : AutoCloseable {
    fun loadYomi(bytes: ByteArray)

    fun loadTrunk(bytes: ByteArray)

    fun loadAdapter(bytes: ByteArray): Int

    fun synthesize(text: String, adapter: Int, speed: Float, seed: Int): FloatArray

    fun sampleRate(): Int

    override fun close()
}

class JniMiliTtsEngine : MiliTtsEngine {
    private var libraryLoaded = false

    private fun ensureLibrary() {
        if (!libraryLoaded) {
            System.loadLibrary("mili_tts_jni")
            libraryLoaded = true
        }
    }

    override fun loadYomi(bytes: ByteArray) {
        ensureLibrary()
        MiliTtsNative.nativeLoadYomi(bytes)
    }

    override fun loadTrunk(bytes: ByteArray) {
        ensureLibrary()
        MiliTtsNative.nativeLoadTrunk(bytes)
    }

    override fun loadAdapter(bytes: ByteArray): Int {
        ensureLibrary()
        return MiliTtsNative.nativeLoadAdapter(bytes)
    }

    override fun synthesize(text: String, adapter: Int, speed: Float, seed: Int): FloatArray {
        ensureLibrary()
        return MiliTtsNative.nativeSynthesize(text, adapter, speed, seed)
            ?: throw IllegalStateException("本地语音合成返回空结果")
    }

    override fun sampleRate(): Int {
        ensureLibrary()
        return MiliTtsNative.nativeSampleRate()
    }

    override fun close() {
        if (!libraryLoaded) return
        MiliTtsNative.nativeRelease()
    }
}

interface MiliModelSource {
    fun read(fileName: String): ByteArray
}

class AssetMiliModelSource(private val assets: AssetManager) : MiliModelSource {
    override fun read(fileName: String): ByteArray =
        assets.open("$ASSET_DIR/$fileName").use { it.readBytes() }

    private companion object {
        const val ASSET_DIR = "mili-tts"
    }
}
