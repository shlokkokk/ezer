package com.shlok.ezer.voice

import android.content.Context
import android.webkit.MimeTypeMap
import com.shlok.ezer.core.media.TranscribeError
import com.shlok.ezer.core.media.TranscribePort
import com.shlok.ezer.core.media.Transcript
import com.shlok.ezer.core.engine.model.ClientHeaders
import com.shlok.ezer.core.engine.model.ModelSession
import com.shlok.ezer.core.engine.model.ModelSwitches
import com.shlok.ezer.core.engine.model.withBackups
import com.shlok.ezer.core.engine.model.withKeyRotationOnFailure
import com.shlok.ezer.settings.ProviderStore
import com.shlok.ezer.settings.keyRotation
import com.shlok.ezer.settings.providerKeys
import com.shlok.ezer.voice.model.ResolvedAccount
import com.shlok.ezer.voice.model.ResolvedVoiceModel
import com.shlok.ezer.voice.model.SttSelectionController
import com.shlok.ezer.voice.model.VoiceFailover
import com.shlok.ezer.voice.model.VoiceModelEnvironment

class AndroidTranscribePort(
    private val context: Context,
    private val conversationId: String,
    private val choice: SpeechChoice.Provider?,
    private val stt: SttSelectionController = VoiceModelEnvironment.get(context).stt,
    private val switches: ModelSwitches? = null,
    private val readFile: suspend (String) -> ByteArray,
) : TranscribePort {

    override suspend fun transcribe(path: String, language: String?): Transcript {
        val migrated = stt.migrated
        val batch = stt.batchModels()
        if (migrated && batch.isEmpty()) {
            throw TranscribeError.Unsupported("the selected STT model cannot transcribe files; choose a batch speech model")
        }
        val bytes = readFile(path)
        if (migrated) {
            return withBackups(batch, { it.model.displayName.ifBlank { it.model.id } }, switches, VoiceFailover::canTryNext) {
                transcribeMigrated(it, bytes, path, language)
            }
        }
        return transcribeLegacy(requireNotNull(choice), bytes, path, language)
    }

    private suspend fun transcribeMigrated(
        model: ResolvedVoiceModel,
        bytes: ByteArray,
        path: String,
        language: String?,
    ): Transcript {
        val spec = stt.spec(model) as? SpeechEngineSpec.Provider
            ?: throw TranscribeError.Unsupported("the selected STT model cannot transcribe files")
        val headers = (model.account as? ResolvedAccount.ExistingProvider)?.headers
            ?: ClientHeaders.of("Ezer", spec.provider.sessionHeader, ModelSession.fresh())
        val transcriber = Transcriber(ProviderStore.modelHttp, headers)
        val text = stt.accounts.withPooledKey(model) { keyed ->
            transcriber.transcribe(
                spec.provider,
                keyed.account.credentials.apiKey.ifBlank { null },
                model.model.id,
                spec.method,
                bytes,
                language,
                mimeOf(path.substringAfterLast('.', "")),
                path.substringAfterLast('/'),
            )
        }
        return Transcript(text, language)
    }

    private suspend fun transcribeLegacy(
        choice: SpeechChoice.Provider,
        bytes: ByteArray,
        path: String,
        language: String?,
    ): Transcript {
        val store = ProviderStore.get(context)
        val provider = store.provider(choice.providerId) ?: throw TranscribeError.Unsupported("the configured speech provider was removed")
        if (!Transcriber.supports(provider)) throw TranscribeError.Unsupported("this provider cannot transcribe files; choose a provider speech model in Settings › Voice and calls › Voice input")
        val transcriber = Transcriber(ProviderStore.modelHttp, ClientHeaders.of("Ezer", provider.sessionHeader, ModelSession.fresh()))
        val pool = store.keyRotation(provider.id)
        val text = withKeyRotationOnFailure(pool?.nextKey ?: { store.providerKeys(provider.id).firstOrNull() }, pool?.keyLedger) { key ->
            transcriber.transcribe(
                provider, key, choice.model, choice.method, bytes, language,
                mimeOf(path.substringAfterLast('.', "")), path.substringAfterLast('/'),
            )
        }
        return Transcript(text, language)
    }

    private fun mimeOf(ext: String): String {
        val e = ext.lowercase()
        return when (e) {
            "m4a", "mp4" -> "audio/mp4"
            "mp3" -> "audio/mpeg"
            "ogg" -> "audio/ogg"
            "opus" -> "audio/opus"
            "amr" -> "audio/amr"
            "aac" -> "audio/aac"
            "flac" -> "audio/flac"
            "webm" -> "audio/webm"
            "wav" -> "audio/wav"
            else -> MimeTypeMap.getSingleton().getMimeTypeFromExtension(e)?.takeIf { it.startsWith("audio/") } ?: "audio/wav"
        }
    }
}
