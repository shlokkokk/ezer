package com.shlok.ezer.voice.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.shlok.ezer.voice.model.RealtimeProtocol
import com.shlok.ezer.voice.model.SttProtocol
import com.shlok.ezer.voice.model.TtsProtocol
import com.shlok.ezer.voice.model.VoiceModel

internal enum class AccountSource { Existing, Owned, None }

/** Which identifier the active account source requires. */
internal enum class AccountFieldError { ProviderId, OwnedName, ServiceName }

internal data class CatalogFormErrors(
    val accountError: AccountFieldError? = null,
    val modelIdMissing: Boolean = false,
) {
    val hasError: Boolean get() = accountError != null || modelIdMissing
}

internal fun validateCatalogForm(
    editing: VoiceModel?,
    accountSource: AccountSource,
    providerId: String,
    secretId: String,
    serviceName: String,
    modelId: String,
): CatalogFormErrors =
    CatalogFormErrors(
        accountError = if (editing == null) {
            when (accountSource) {
                AccountSource.Existing -> if (providerId.isBlank()) AccountFieldError.ProviderId else null
                AccountSource.Owned -> if (secretId.isBlank()) AccountFieldError.OwnedName else null
                AccountSource.None -> if (serviceName.isBlank()) AccountFieldError.ServiceName else null
            }
        } else null,
        modelIdMissing = editing == null && modelId.isBlank(),
    )

internal class CatalogForm {
    var accountError by mutableStateOf<AccountFieldError?>(null)
    var modelIdMissing by mutableStateOf(false)
    var accountSource by mutableStateOf(AccountSource.None)
    var serviceName by mutableStateOf("")
    var providerId by mutableStateOf("")
    var secretId by mutableStateOf("")
    var apiKey by mutableStateOf("")
    var appId by mutableStateOf("")
    var accessKey by mutableStateOf("")
    var modelId by mutableStateOf("")
    var displayName by mutableStateOf("")
    var sttOn by mutableStateOf(false)
    var sttProtocol by mutableStateOf(SttProtocol.AudioTranscriptions)
    var sttEndpoint by mutableStateOf("")
    var ttsOn by mutableStateOf(false)
    var ttsProtocol by mutableStateOf(TtsProtocol.OpenAiSpeech)
    var ttsEndpoint by mutableStateOf("")
    var realtimeOn by mutableStateOf(false)
    var realtimeProtocol by mutableStateOf(RealtimeProtocol.OpenAiRealtime)
    var realtimeEndpoint by mutableStateOf("")

    /** All that was typed or chosen, to tell whether anything would be lost. */
    fun filled(): List<Any> = listOf(
        accountSource, serviceName, providerId, secretId, apiKey, appId, accessKey, modelId, displayName,
        sttOn, sttProtocol, sttEndpoint, ttsOn, ttsProtocol, ttsEndpoint, realtimeOn, realtimeProtocol, realtimeEndpoint,
    )

    fun applyErrors(errors: CatalogFormErrors) {
        accountError = errors.accountError
        modelIdMissing = errors.modelIdMissing
    }
}
