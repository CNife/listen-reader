package com.cnife.listenreader.tts

object MiliTtsNative {
    external fun nativeLoadYomi(bytes: ByteArray)

    external fun nativeLoadTrunk(bytes: ByteArray)

    external fun nativeLoadAdapter(bytes: ByteArray): Int

    external fun nativeSynthesize(text: String, adapter: Int, speed: Float, seed: Int): FloatArray?

    external fun nativeSampleRate(): Int

    external fun nativeRelease()
}
