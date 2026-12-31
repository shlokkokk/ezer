package com.shlok.ezer.voice.wake

import android.media.AudioRecord
import android.os.SystemClock
import com.shlok.ezer.core.voice.TakeCutter
import com.shlok.ezer.core.voice.VoiceLesson
import com.shlok.ezer.core.voice.VoicePrint
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Where the lesson is. Everything the page shows comes from here. */
sealed interface LessonStep {
    /** The microphone is not on yet, so nothing said now would be heard. */
    data object Starting : LessonStep
    /** It listens, and has [learned] takes. At [VoiceLesson.TAKES] it asks once more to see that it works. */
    data class Say(val learned: Int, val hint: LessonHint? = null) : LessonStep
    data object Works : LessonStep
    data object NoMic : LessonStep
    /** Nobody said anything for a long time. */
    data object Nobody : LessonStep
}

/** Why the last sound did not count. */
enum class LessonHint { Louder, TooShort, TooLong, Different }

/** The user says the phrase three times and once more to try it. One recording from the first to the last word, kept in memory only. */
class WakeLessons(private val open: () -> AudioRecord? = ::openMicrophone, private val now: () -> Long = SystemClock::elapsedRealtime) {
    private val _step = MutableStateFlow<LessonStep>(LessonStep.Starting)
    val step: StateFlow<LessonStep> = _step.asStateFlow()
    private val cutter = TakeCutter()

    /** How loud it is right now, from 0 to 1. */
    val level: Float get() = if (step.value is LessonStep.Say) cutter.level else 0f

    @Volatile private var stopped = false
    @Volatile private var record: AudioRecord? = null

    fun stop() {
        stopped = true
        runCatching { record?.stop() }
    }

    /** Blocks the thread until it is over. The way this user says the phrase, or null when it was stopped or did not work out. */
    fun run(): VoicePrint? {
        val rec = open() ?: return end(LessonStep.NoMic)
        record = rec
        try {
            if (stopped) return null
            rec.startRecording()
            if (rec.recordingState != AudioRecord.RECORDSTATE_RECORDING) return end(LessonStep.NoMic)
            val chunk = ShortArray(CHUNK)
            return teach {
                val n = rec.read(chunk, 0, CHUNK)
                if (n <= 0 || stopped) null else chunk.copyOf(n)
            }
        } catch (_: IllegalStateException) {
            return end(LessonStep.NoMic)
        } finally {
            record = null
            rec.release()
        }
    }

    private fun end(step: LessonStep): VoicePrint? {
        if (!stopped) _step.value = step
        return null
    }

    internal fun teach(read: () -> ShortArray?): VoicePrint? {
        var lesson = VoiceLesson()
        var print: VoicePrint? = null
        var misses = 0
        var lastSound = 0L
        var said = false
        while (true) {
            val chunk = read() ?: return end(LessonStep.NoMic)
            if (lastSound == 0L) {
                lastSound = now()
                // Only now a word is really heard.
                _step.value = LessonStep.Say(0)
            }
            val take = cutter.pass(chunk)
            if (cutter.speaking) { lastSound = now(); said = true }
            if (take == null) {
                val silent = now() - lastSound
                if (silent > GIVE_UP_MS) return end(LessonStep.Nobody)
                if (silent > LOUDER_MS && !said) say(lesson.count, LessonHint.Louder)
                continue
            }
            said = false
            val known = print
            if (known == null) {
                val hint = when (lesson.add(take)) {
                    VoiceLesson.Take.Learned -> null
                    VoiceLesson.Take.TooShort -> LessonHint.TooShort
                    VoiceLesson.Take.TooLong -> LessonHint.TooLong
                    VoiceLesson.Take.Different -> LessonHint.Different
                }
                if (lesson.done) print = lesson.print()
                say(lesson.count, hint)
            } else {
                val works = lesson.check(known, take)
                if (works != null) { _step.value = LessonStep.Works; return works }
                if (++misses < CHECKS) say(lesson.count, LessonHint.Different) else {
                    // What was learned is not how the user says it. Start over, and say so.
                    lesson = VoiceLesson(); print = null; misses = 0
                    say(0, LessonHint.Different)
                }
            }
        }
    }

    private fun say(learned: Int, hint: LessonHint?) { _step.value = LessonStep.Say(learned, hint) }

    private companion object {
        const val CHUNK = 1_600
        const val CHECKS = 3
        const val LOUDER_MS = 7_000L
        const val GIVE_UP_MS = 30_000L
    }
}
