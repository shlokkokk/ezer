package com.shlok.ezer.voice.model

import com.shlok.ezer.voice.OpenAiCallProtocol
import com.shlok.ezer.voice.RealtimeDialect

/**
 * Voices each protocol offers, so pages show a list instead of a free-text voice id.
 * A saved voice outside the list (an older custom value, a cloned voice) is kept and listed first.
 */
object VoiceVoices {
    /** Google's speech and live models share their voices. */
    private val GEMINI = listOf(
        "Kore", "Puck", "Charon", "Zephyr", "Fenrir", "Leda", "Orus", "Aoede", "Callirrhoe", "Autonoe", "Enceladus",
        "Iapetus", "Umbriel", "Algieba", "Despina", "Erinome", "Algenib", "Rasalgethi", "Laomedeia", "Achernar",
        "Alnilam", "Schedar", "Gacrux", "Pulcherrima", "Achird", "Zubenelgenubi", "Vindemiatrix", "Sadachbia",
        "Sadaltager", "Sulafat",
    )

    fun tts(protocol: TtsProtocol): List<String> = when (protocol) {
        TtsProtocol.AndroidSystem -> emptyList()
        TtsProtocol.OpenAiSpeech -> listOf("alloy", "ash", "ballad", "coral", "echo", "fable", "nova", "onyx", "sage", "shimmer", "verse", "marin", "cedar")
        TtsProtocol.OpenAiRealtimeSpeech -> OpenAiCallProtocol.SPEECH_VOICES
        TtsProtocol.GeminiTts -> GEMINI
        TtsProtocol.BailianQwenTts -> listOf(
            "Cherry", "Serena", "Ethan", "Chelsie", "Momo", "Vivian", "Moon", "Maia", "Kai", "Nofish", "Bella", "Jennifer",
            "Ryan", "Katerina", "Aiden", "Eldric", "Mia", "Mochi", "Bellona", "Vincent", "Bunny", "Neil", "Elias", "Arthur",
            "Nini", "Seren", "Pip", "Stella", "Bodega", "Sonrisa", "Alek", "Dolce", "Sohee", "Ono", "Lenn", "Emilien",
            "Andre", "Radio", "Jada", "Dylan", "Li", "Marcus", "Roy", "Peter", "Sunny", "Eric", "Rocky", "Kiki",
        )
        else -> emptyList()
    }

    /** The voices [model] offers: its own list when the vendor registry gave one, else the protocol's. */
    fun tts(model: VoiceModel): List<String> {
        val binding = model.tts ?: return emptyList()
        return binding.voices.ifEmpty { tts(binding) }
    }

    private fun tts(binding: TtsBinding): List<String> = tts(binding.protocol)

    fun realtime(protocol: RealtimeProtocol): List<String> = when (protocol) {
        RealtimeProtocol.OpenAiRealtime -> OpenAiCallProtocol.SPEECH_VOICES
        RealtimeProtocol.GeminiLive -> GEMINI
    }

    /** The live voices at [endpoint]: services that speak OpenAI's protocol bring voices of their own. */
    fun realtime(protocol: RealtimeProtocol, endpoint: String): List<String> =
        if (protocol == RealtimeProtocol.OpenAiRealtime) RealtimeDialect.at(endpoint).voices ?: realtime(protocol) else realtime(protocol)

    /** [known] with [current] in front when it is set and not one of them. */
    fun withCurrent(known: List<String>, current: String): List<String> {
        val saved = current.trim()
        return if (saved.isEmpty() || saved in known) known else listOf(saved) + known
    }

    /** The vendor's own name for [voice] when the list gave one, else [label]. */
    fun label(model: VoiceModel?, voice: String): String = model?.tts?.voiceNames?.get(voice)?.takeIf { it.isNotBlank() } ?: label(voice)

    fun label(voice: String): String = voice
}
