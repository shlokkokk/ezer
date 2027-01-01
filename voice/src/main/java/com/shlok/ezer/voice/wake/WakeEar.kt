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
import com.shlok.ezer.core.voice.Loudness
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
    enum class End { Heard, Stopped, NoMic, NoModel, Silenced }

    @Volatile private var record: AudioRecord? = null
    @Volatile private var stopped = false

    /** With [End.Heard]: the voice with the way the phrase was just said, when that is worth keeping. */
    @Volatile var news: VoicePrint? = null
        private set

    /** The id of this recording, so it can be told apart from the ones that go first. */
    val session: Int? get() = record?.audioSessionId

    fun stop() {
        stopped = true
        runCatching { record?.stop() }
    }

    /**
     * Blocks the thread until the phrase is heard or [stop] is called. [print] is the way the user says it. What only nearly fits it
     * counts when the letters in [lines] are in it too, see [WakePhrase.lines]. Without [print] the letters alone count. [careful] is
     * asked while somebody speaks, and true wants it closer to [print] and lets no letters help.
     */
    fun listen(lines: String, print: VoicePrint? = null, careful: () -> Boolean = { false }): End {
        if (print == null && (lines.isBlank() || !supported())) return End.NoModel
        val hears = try {
            if (print != null) ByVoice(print, careful) { letters(lines) } else ByLetters(spotter() ?: return End.NoModel, lines)
        } catch (e: Throwable) {
            EzerLog.w(TAG, "the listening model did not load", e)
            return End.NoModel
        }
        try {
            val rec = openMicrophone() ?: return End.NoMic
            record = rec
            try {
                if (stopped) return End.Stopped
                rec.startRecording()
                if (rec.recordingState != AudioRecord.RECORDSTATE_RECORDING) return End.NoMic
                EzerLog.i(TAG, "listening by ${if (print != null) "voice, limit ${print.limit}" else "letters"}")
                return hear(hears, muted = { rec.activeRecordingConfiguration?.isClientSilenced == true }) { chunk -> rec.read(chunk, 0, CHUNK) }
            } catch (_: IllegalStateException) {
                return if (stopped) End.Stopped else End.NoMic
            } finally {
                record = null
                rec.release()
            }
        } finally {
            hears.close()
        }
    }

    private fun spotter(): KeywordSpotter? = guard(context).run { KeywordSpotter(context.assets, config()) }

    /** The second opinion for a voice, or null when this phone or this phrase has none. */
    private fun letters(lines: String): SecondLook? {
        if (lines.isBlank() || !supported()) return null
        val spotter = runCatching { spotter() }.onFailure { EzerLog.w(TAG, "no second look", it) }.getOrNull() ?: return null
        return object : SecondLook {
            override fun finds(sound: List<ShortArray>): Boolean = ByLetters(spotter, lines, ownsSpotter = false).use { it.pass(sound) }
            override fun close() = spotter.release()
        }
    }

    internal fun hear(hears: Hears, muted: () -> Boolean, read: (ShortArray) -> Int): End {
        val gate = SoundGate()
        val chunk = ShortArray(CHUNK)
        var dead = 0
        var sounds = false
        while (!stopped) {
            val n = read(chunk)
            if (n <= 0) return if (stopped) End.Stopped else End.NoMic
            // The system gives zeros to an app that may not listen right now. Some microphones do so in a quiet room, so it is asked.
            dead = if ((0 until n).all { chunk[it].toInt() == 0 }) dead + 1 else 0
            if (dead >= DEAD) { if (muted()) return End.Silenced else dead = 0 }
            val parts = gate.pass(chunk.copyOf(n))
            if (parts.isNotEmpty() && hears.pass(parts)) return End.Heard.also { news = hears.news(); hears.report()?.let { EzerLog.i(TAG, "heard the phrase, $it") } }
            // Only how close it was, never what was said.
            if (sounds && parts.isEmpty()) hears.report()?.let { EzerLog.i(TAG, "somebody spoke, $it") }
            sounds = parts.isNotEmpty()
        }
        return End.Stopped
    }

    /** One way to know the phrase. */
    internal interface Hears : AutoCloseable {
        fun pass(parts: List<ShortArray>): Boolean
        /** How close the last sound was, when that is worth a line in the log. */
        fun report(): String? = null
        fun news(): VoicePrint? = null
        override fun close() = Unit
    }

    /** Looks for the letters of the phrase in a few seconds of sound. */
    internal interface SecondLook : AutoCloseable {
        fun finds(sound: List<ShortArray>): Boolean
        override fun close() = Unit
    }

    /** [second] is asked for only when something nearly fits, which is rare, so its model is not in memory before. */
    internal class ByVoice(print: VoicePrint, private val careful: () -> Boolean, private val second: () -> SecondLook? = { null }) : Hears {
        private val voice = VoiceMatcher(print)
        private val limit = print.limit
        private val lately = ArrayDeque<ShortArray>()
        private val letters = lazy { second() }
        private var looksIn = -1
        private var rests = 0

        override fun pass(parts: List<ShortArray>): Boolean = parts.fold(false) { heard, part -> one(part) || heard }

        private fun one(part: ShortArray): Boolean {
            lately.addLast(part)
            if (lately.size > LATELY) lately.removeFirst()
            val strict = careful()
            if (voice.hears(part, strict)) return true
            if (rests > 0) rests--
            if (!strict && looksIn < 0 && rests == 0 && voice.away < limit + NEARLY) looksIn = WAITS
            if (looksIn < 0 || looksIn-- > 0) return false
            rests = RESTS
            // Silence behind it, because the letters come out a little later than they are said.
            return !strict && letters.value?.finds(lately + List(AFTER) { ShortArray(part.size) }) == true
        }

        override fun news() = voice.news

        override fun close() { if (letters.isInitialized()) letters.value?.close() }

        override fun report(): String? = voice.takeClosest().takeIf { it < limit + WORTH_A_LINE }?.let { "%.2f away, limit %.2f".format(java.util.Locale.ROOT, it, limit) }
    }

    private class ByLetters(private val spotter: KeywordSpotter, lines: String, private val ownsSpotter: Boolean = true) : Hears {
        private val stream = spotter.createStream(lines)
        private val loudness = Loudness()

        override fun pass(parts: List<ShortArray>): Boolean {
            for (part in loudness.pass(parts)) stream.acceptWaveform(part, Wav.RATE)
            var heard = false
            while (!heard && spotter.isReady(stream)) {
                spotter.decode(stream)
                heard = spotter.getResult(stream).keyword.isNotBlank()
            }
            return heard
        }

        override fun close() {
            stream.release()
            if (ownsSpotter) spotter.release()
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
        private const val SCORE = 2.5f
        private const val THRESHOLD = 0.1f
        /** Chunks of nothing at all, five seconds. */
        internal const val DEAD = 50
        private const val WORTH_A_LINE = 0.15f
        /** So near the limit the letters are asked. Other words come this near too, and the letters refuse those. */
        private const val NEARLY = 0.15f
        /** In chunks: the sound the letters get, how long the end of the phrase is waited for, the silence after it, the time between two looks. */
        private const val LATELY = 30
        private const val WAITS = 3
        private const val AFTER = 8
        private const val RESTS = 8

        /** Whether the letters can be listened for. The voice of the user works on every phone. */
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
