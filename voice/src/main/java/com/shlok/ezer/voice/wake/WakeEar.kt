package com.shlok.ezer.voice.wake

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Build
import com.k2fsa.sherpa.onnx.FeatureConfig
import com.k2fsa.sherpa.onnx.KeywordSpotter
import com.k2fsa.sherpa.onnx.KeywordSpotterConfig
import com.k2fsa.sherpa.onnx.OnlineModelConfig
import com.k2fsa.sherpa.onnx.OnlineRecognizer
import com.k2fsa.sherpa.onnx.OnlineRecognizerConfig
import com.k2fsa.sherpa.onnx.OnlineTransducerModelConfig
import com.shlok.ezer.core.voice.SoundGate
import com.shlok.ezer.core.voice.WakePhrase
import com.shlok.ezer.diag.EzerLog
import com.shlok.ezer.voice.Wav

/**
 * Listens for one phrase, on the phone alone. Sound is in memory for as long as the model needs it, about a second, and is
 * never written down or sent.
 */
class WakeEar(private val context: Context) {
    /** Why listening ended. */
    enum class End { Heard, Stopped, NoMic, NoModel }

    @Volatile private var record: AudioRecord? = null
    @Volatile private var stopped = false

    /** The id of this recording, so it can be told apart from the ones that go first. */
    val session: Int? get() = record?.audioSessionId

    fun stop() {
        stopped = true
        runCatching { record?.stop() }
    }

    /** Blocks the thread until one of [lines] is heard or [stop] is called. See [WakePhrase.lines]. */
    fun listen(lines: String): End {
        if (lines.isBlank() || !supported()) return End.NoModel
        val spotter = try {
            KeywordSpotter(context.assets, config())
        } catch (e: Throwable) {
            EzerLog.w(TAG, "the listening model did not load", e)
            return End.NoModel
        }
        try {
            val rec = open() ?: return End.NoMic
            record = rec
            try {
                if (stopped) return End.Stopped
                rec.startRecording()
                if (rec.recordingState != AudioRecord.RECORDSTATE_RECORDING) return End.NoMic
                return hear(rec, spotter, lines)
            } catch (_: IllegalStateException) {
                return if (stopped) End.Stopped else End.NoMic
            } finally {
                record = null
                rec.release()
            }
        } finally {
            spotter.release()
        }
    }

    @SuppressLint("MissingPermission")
    private fun open(): AudioRecord? {
        val min = AudioRecord.getMinBufferSize(Wav.RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        val rec = runCatching {
            AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION, Wav.RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, maxOf(min, CHUNK * 2 * 10))
        }.getOrNull() ?: return null
        if (rec.state == AudioRecord.STATE_INITIALIZED) return rec
        rec.release()
        return null
    }

    /** Listens to the user once and gives back what the model writes down. Empty when nobody spoke, null without microphone or model. */
    fun learn(): List<String>? {
        if (!supported()) return null
        val recognizer = try {
            OnlineRecognizer(context.assets, OnlineRecognizerConfig(
                featConfig = FeatureConfig(sampleRate = Wav.RATE, featureDim = 80), modelConfig = model(),
                enableEndpoint = false, decodingMethod = "modified_beam_search", maxActivePaths = 8,
            ))
        } catch (e: Throwable) {
            EzerLog.w(TAG, "the listening model did not load", e)
            return null
        }
        try {
            val rec = open() ?: return null
            val spoken = try {
                record = rec
                if (stopped) return null
                rec.startRecording()
                take(rec)
            } catch (_: IllegalStateException) {
                return null
            } finally {
                record = null
                rec.release()
            }
            if (spoken.isEmpty()) return emptyList()
            val stream = recognizer.createStream()
            try {
                for (part in spoken) stream.acceptWaveform(FloatArray(part.size) { part[it] / 32768f }, Wav.RATE)
                stream.acceptWaveform(FloatArray(Wav.RATE / 2), Wav.RATE)
                stream.inputFinished()
                while (recognizer.isReady(stream)) recognizer.decode(stream)
                return recognizer.getResult(stream).tokens.toList()
            } finally {
                stream.release()
            }
        } finally {
            recognizer.release()
        }
    }

    /** From the first loud sound until it is quiet again. */
    private fun take(rec: AudioRecord): List<ShortArray> {
        val gate = SoundGate()
        val out = mutableListOf<ShortArray>()
        val chunk = ShortArray(CHUNK)
        for (i in 0 until TAKE_CHUNKS) {
            val n = rec.read(chunk, 0, CHUNK)
            if (n <= 0 || stopped) return emptyList()
            val parts = gate.pass(chunk.copyOf(n))
            if (parts.isEmpty() && out.isNotEmpty()) break
            out += parts
        }
        return out
    }

    private fun hear(rec: AudioRecord, spotter: KeywordSpotter, lines: String): End {
        val stream = spotter.createStream(lines)
        val gate = SoundGate()
        val chunk = ShortArray(CHUNK)
        try {
            while (!stopped) {
                val n = rec.read(chunk, 0, CHUNK)
                if (n <= 0) return if (stopped) End.Stopped else End.NoMic
                for (part in gate.pass(chunk.copyOf(n))) stream.acceptWaveform(FloatArray(part.size) { part[it] / 32768f }, Wav.RATE)
                while (spotter.isReady(stream)) {
                    spotter.decode(stream)
                    if (spotter.getResult(stream).keyword.isNotBlank()) return End.Heard
                }
            }
            return End.Stopped
        } finally {
            stream.release()
        }
    }

    private fun model() = OnlineModelConfig(
        transducer = OnlineTransducerModelConfig(encoder = "$DIR/encoder.onnx", decoder = "$DIR/decoder.onnx", joiner = "$DIR/joiner.onnx"),
        tokens = "$DIR/tokens.txt", numThreads = 1,
    )

    private fun config() = KeywordSpotterConfig(
        featConfig = FeatureConfig(sampleRate = Wav.RATE, featureDim = 80),
        modelConfig = model(),
        // The library wants a file. The one phrase that counts is given to the stream.
        keywordsFile = "$DIR/keywords.txt",
        keywordsScore = SCORE, keywordsThreshold = THRESHOLD,
    )

    companion object {
        private const val TAG = "WakeEar"
        private const val DIR = "wake"
        private const val CHUNK = Wav.RATE / 10
        private const val TAKE_CHUNKS = 60
        private const val SCORE = 1.5f
        private const val THRESHOLD = 0.25f

        fun supported(): Boolean = "arm64-v8a" in Build.SUPPORTED_ABIS
    }
}
