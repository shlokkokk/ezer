package com.shlok.ezer.voice

import com.shlok.ezer.core.engine.model.Pcm16

object Wav {
    const val RATE = 16_000

    fun encode(pcm16: ShortArray, rate: Int = RATE): ByteArray = Pcm16.wav(Pcm16.toBytes(pcm16), rate)

    
    fun decode(wav: ByteArray): ShortArray = Pcm16.rawSamples(wav)

    
    fun silence(ms: Int, rate: Int = RATE): ByteArray = encode(ShortArray(rate * ms / 1000), rate)
}
