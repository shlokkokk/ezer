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
import com.shlok.ezer.core.voice.LoadGuard
import com.shlok.ezer.core.voice.SoundGate
import com.shlok.ezer.core.voice.VoiceMatcher
import com.shlok.ezer.core.voice.VoicePrint
import com.shlok.ezer.core.voice.WakePhrase
import com.shlok.ezer.diag.EzerLog
import com.shlok.ezer.voice.Wav
import java.io.File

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

    /**
     * Blocks the thread until the phrase is heard or [stop] is called: one of [lines], see [WakePhrase.lines], or the way the user
     * says it, [print]. [careful] is asked while somebody speaks, and true wants it closer to [print].
     */
    fun listen(lines: String, print: VoicePrint? = null, careful: () -> Boolean = { false }): End {
        if (lines.isBlank() || !supported()) return End.NoModel
        val spotter = try {
            guard(context).run { KeywordSpotter(context.assets, config()) }
        } catch (e: Throwable) {
            EzerLog.w(TAG, "the listening model did not load", e)
            null
        }
        // The voice of the user works without the model.
        if (spotter == null && print == null) return End.NoModel
        try {
            val rec = openMicrophone() ?: return End.NoMic
            record = rec
            try {
                if (stopped) return End.Stopped
                rec.startRecording()
                if (rec.recordingState != AudioRecord.RECORDSTATE_RECORDING) return End.NoMic
                return hear(rec, spotter, lines, print, careful)
            } catch (_: IllegalStateException) {
                return if (stopped) End.Stopped else End.NoMic
            } finally {
                record = null
                rec.release()
            }
        } finally {
            spotter?.release()
        }
    }

    private fun hear(rec: AudioRecord, spotter: KeywordSpotter?, lines: String, print: VoicePrint?, careful: () -> Boolean): End {
        val stream = spotter?.createStream(lines)
        val voice = print?.let(::VoiceMatcher)
        val gate = SoundGate()
        val chunk = ShortArray(CHUNK)
        try {
            while (!stopped) {
                val n = rec.read(chunk, 0, CHUNK)
                if (n <= 0) return if (stopped) End.Stopped else End.NoMic
                val parts = gate.pass(chunk.copyOf(n))
                val strict = voice != null && parts.isNotEmpty() && careful()
                for (part in parts) {
                    if (voice?.hears(part, strict) == true) return End.Heard
                    stream?.acceptWaveform(FloatArray(part.size) { part[it] / 32768f }, Wav.RATE)
                }
                if (spotter == null || stream == null) continue
                while (spotter.isReady(stream)) {
                    spotter.decode(stream)
                    if (spotter.getResult(stream).keyword.isBlank()) continue
                    // The letters alone fit other words too, so with a voice they only settle what is nearly certain.
                    if (voice == null || voice.near) return End.Heard
                    spotter.reset(stream)
                }
            }
            return End.Stopped
        } finally {
            stream?.release()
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
        internal const val CHUNK = Wav.RATE / 10
        private const val SCORE = 1.5f
        private const val THRESHOLD = 0.25f

        fun supported(): Boolean = "arm64-v8a" in Build.SUPPORTED_ABIS

        /** The library ends the app when it does not like what it loads, and listening starts together with the app. */
        private fun guard(context: Context): LoadGuard {
            val installed = runCatching { context.packageManager.getPackageInfo(context.packageName, 0).lastUpdateTime }.getOrDefault(0)
            return LoadGuard(File(context.noBackupFilesDir, "wake-loading"), "$installed")
        }
    }
}

/** The microphone for speech, or null when the phone has none free. */
@SuppressLint("MissingPermission")
internal fun openMicrophone(): AudioRecord? {
    val min = AudioRecord.getMinBufferSize(Wav.RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
    val rec = runCatching {
        AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION, Wav.RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, maxOf(min, WakeEar.CHUNK * 2 * 10))
    }.getOrNull() ?: return null
    if (rec.state == AudioRecord.STATE_INITIALIZED) return rec
    rec.release()
    return null
}
