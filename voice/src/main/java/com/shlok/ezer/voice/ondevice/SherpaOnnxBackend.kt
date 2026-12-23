package com.shlok.ezer.voice.ondevice

import android.os.Build
import com.k2fsa.sherpa.onnx.FeatureConfig
import com.k2fsa.sherpa.onnx.OfflineDolphinModelConfig
import com.k2fsa.sherpa.onnx.OfflineModelConfig
import com.k2fsa.sherpa.onnx.OfflineRecognizer
import com.k2fsa.sherpa.onnx.OfflineRecognizerConfig
import com.k2fsa.sherpa.onnx.OfflineSenseVoiceModelConfig
import com.k2fsa.sherpa.onnx.OfflineWhisperModelConfig
import com.shlok.ezer.voice.Wav
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

class SherpaOnnxBackend : OnDeviceSttBackend {
    override val id = ID

    override fun supports(family: String) = family in FAMILIES

    override fun abiSupported() = ABI in Build.SUPPORTED_ABIS

    override fun load(pack: InstalledVoicePack, options: EngineOptions): OnDeviceSttEngine {
        if (!abiSupported()) throw OnDeviceSttException(OnDeviceSttException.Kind.Unsupported, "sherpa-onnx needs $ABI")
        val model = modelConfig(pack, options)
        pack.entry.files.map { File(pack.dir, it.name) }.firstOrNull { !it.isFile }?.let {
            throw OnDeviceSttException(OnDeviceSttException.Kind.Missing, "voice pack ${pack.entry.id} is missing ${it.name}")
        }
        val config = OfflineRecognizerConfig(featConfig = FeatureConfig(sampleRate = Wav.RATE, featureDim = 80), modelConfig = model)
        val bias = pack.entry.files.firstOrNull { it.vocabBias != null }
        val script = bias?.let { Script(File(pack.dir, it.name), it.vocabBias!!, pack.file("tokens")) }
        return Engine(OfflineRecognizer(assetManager = null, config = config), config, pack.entry.family, script)
    }

    
    /** Where [CtcScript] limits this pack's model to one language's letters. */
    private class Script(val model: File, val offset: Long, val tokens: File)

    private class Engine(
        private var recognizer: OfflineRecognizer?,
        private val config: OfflineRecognizerConfig,
        private val family: String,
        private val script: Script?,
    ) : OnDeviceSttEngine {
        private val lock = Any()
        private var closed = false
        private var senseVoiceLanguage = config.modelConfig.senseVoice.language

        override suspend fun transcribe(pcm: ShortArray, language: String?): String =
            withContext(Dispatchers.Default) { synchronized(lock) { decode(pcm, language.orEmpty()) } }

        private fun decode(pcm: ShortArray, language: String): String {
            if (closed) throw OnDeviceSttException(OnDeviceSttException.Kind.Missing, "recognizer released")
            val active = recognizer ?: throw OnDeviceSttException(OnDeviceSttException.Kind.Missing, "recognizer released")
            // a multilingual CTC model cannot be told the language; its letters are limited in the file, then it is reloaded
            if (script != null && CtcScript.apply(script.model, script.offset, script.tokens, language)) {
                active.release()
                // Keep the engine without a recognizer if construction fails, so a freed native object is never reused.
                recognizer = null
                recognizer = OfflineRecognizer(assetManager = null, config = config)
            }
            val current = recognizer ?: throw OnDeviceSttException(OnDeviceSttException.Kind.Missing, "recognizer released")
            if (family == SENSE_VOICE && language != senseVoiceLanguage) {
                current.setConfig(
                    config.copy(modelConfig = config.modelConfig.copy(senseVoice = config.modelConfig.senseVoice.copy(language = language))),
                )
                senseVoiceLanguage = language
            }
            val stream = current.createStream()
            try {
                if (family == WHISPER) {
                    stream.setOption("language", language)
                    stream.setOption("max_tokens_per_second", "25")
                }
                stream.acceptWaveform(toFloat(pcm), Wav.RATE)
                current.decode(stream)
                return current.getResult(stream).text.trim()
            } finally {
                stream.release()
            }
        }

        override fun close() = synchronized(lock) {
            if (!closed) {
                closed = true
                recognizer?.release()
                recognizer = null
            }
        }
    }

    companion object {
        const val ID = "sherpa-onnx"
        private const val ABI = "arm64-v8a"
        private const val SENSE_VOICE = "sense_voice"
        private const val WHISPER = "whisper"
        private const val DOLPHIN = "dolphin"
        private val FAMILIES = setOf(SENSE_VOICE, WHISPER, DOLPHIN)

        
        internal fun modelConfig(pack: InstalledVoicePack, options: EngineOptions): OfflineModelConfig {
            fun path(role: String) = pack.file(role).path
            val m = OfflineModelConfig(tokens = path("tokens"), numThreads = options.threads)
            when (pack.entry.family) {
                SENSE_VOICE -> m.senseVoice = OfflineSenseVoiceModelConfig(model = path("model"), language = "")
                WHISPER -> m.whisper = OfflineWhisperModelConfig(encoder = path("encoder"), decoder = path("decoder"), language = "", task = "transcribe")
                DOLPHIN -> m.dolphin = OfflineDolphinModelConfig(model = path("model"))
                else -> throw OnDeviceSttException(OnDeviceSttException.Kind.Unsupported, "sherpa-onnx family ${pack.entry.family}")
            }
            return m
        }

        internal fun toFloat(pcm: ShortArray) = FloatArray(pcm.size) { pcm[it] / 32768f }
    }
}
