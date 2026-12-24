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

    /** Blocks the thread until the phrase is heard or [stop] is called. */
    @SuppressLint("MissingPermission")
    fun listen(phrase: String): End {
        val lines = WakePhrase.lines(phrase) ?: return End.NoModel
        if (!supported()) return End.NoModel
        val spotter = try {
            KeywordSpotter(context.assets, config())
        } catch (e: Throwable) {
            EzerLog.w(TAG, "the listening model did not load", e)
            return End.NoModel
        }
        try {
            val min = AudioRecord.getMinBufferSize(Wav.RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
            val rec = runCatching {
                AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION, Wav.RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, maxOf(min, CHUNK * 2 * 10))
            }.getOrNull()?.takeIf { it.state == AudioRecord.STATE_INITIALIZED } ?: return End.NoMic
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

    private fun config() = KeywordSpotterConfig(
        featConfig = FeatureConfig(sampleRate = Wav.RATE, featureDim = 80),
        modelConfig = OnlineModelConfig(
            transducer = OnlineTransducerModelConfig(encoder = "$DIR/encoder.onnx", decoder = "$DIR/decoder.onnx", joiner = "$DIR/joiner.onnx"),
            tokens = "$DIR/tokens.txt", numThreads = 1,
        ),
        // The library wants a file. The one phrase that counts is given to the stream.
        keywordsFile = "$DIR/keywords.txt",
        keywordsScore = SCORE, keywordsThreshold = THRESHOLD,
    )

    companion object {
        private const val TAG = "WakeEar"
        private const val DIR = "wake"
        private const val CHUNK = Wav.RATE / 10
        private const val SCORE = 1.5f
        private const val THRESHOLD = 0.25f

        fun supported(): Boolean = "arm64-v8a" in Build.SUPPORTED_ABIS
    }
}
