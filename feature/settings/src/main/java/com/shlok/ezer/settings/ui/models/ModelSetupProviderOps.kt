package com.shlok.ezer.settings.ui.models

import com.shlok.ezer.core.model.ListFailure
import com.shlok.ezer.core.model.ListedModel
import com.shlok.ezer.core.model.ModelListResult
import com.shlok.ezer.settings.BaseUrlUpdate
import com.shlok.ezer.settings.Provider
import com.shlok.ezer.settings.ProviderConfig
import com.shlok.ezer.settings.accountSession
import com.shlok.ezer.settings.addProviderKey
import com.shlok.ezer.settings.chatGptSession
import com.shlok.ezer.settings.hasKey
import com.shlok.ezer.settings.listModels
import com.shlok.ezer.settings.rememberModels
import com.shlok.ezer.settings.reactivateProviderKeys
import com.shlok.ezer.settings.removeProvider
import com.shlok.ezer.settings.removeProviderKey
import com.shlok.ezer.settings.setProviderNickname
import com.shlok.ezer.settings.signOutAccount
import com.shlok.ezer.settings.signOutChatGpt
import com.shlok.ezer.settings.updateProviderBaseUrl
import com.shlok.ezer.settings.updateProviderKey
import com.shlok.ezer.voice.model.VoiceModelRef
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

fun ModelSetupViewModel.renameProvider(providerId: String, nickname: String?) {
    store.setProviderNickname(providerId, nickname)
    sync()
}

fun ModelSetupViewModel.updateBaseUrl(providerId: String, baseUrl: String): BaseUrlUpdate {
    val result = store.updateProviderBaseUrl(providerId, baseUrl)
    if (result == BaseUrlUpdate.Updated) {
        refreshJobs.remove(providerId)?.cancel()
        sync()
        refresh(providerId)
    }
    return result
}

fun ModelSetupViewModel.refresh(providerId: String) {
    val p = store.provider(providerId) ?: return
    if (refreshJobs[providerId]?.isActive == true) return
    _state.update { it.copy(listing = it.listing + (providerId to ListState.Running)) }
    refreshJobs[providerId] = scope.launch {
        val r = listSafely { store.listModels(p) }
        val models: List<ListedModel>? = when (r) {
            is ModelListResult.Ok -> r.models
            is ModelListResult.Failed -> if (r.reason == ListFailure.NotSupported) emptyList() else null
        }
        if (models != null) withContext(io) { store.rememberModels(p.id, models) }
        val after = if (r is ModelListResult.Failed && models == null) ListState.Failed(listMessage(r)) else ListState.Idle
        _state.update { snapshot(it.copy(listing = it.listing + (providerId to after))) }
    }
}

fun ModelSetupViewModel.ensureListed() {
    _state.value.providers.filter { it.models == null && _state.value.listing[it.id] == null && listable(it) }.forEach { refresh(it.id) }
}

internal fun ModelSetupViewModel.listable(p: Provider) = if (p.signIn != null) store.hasKey(p.id) else when (p.kind) {
    ProviderConfig.Kind.ChatGpt -> store.chatGptSession(p.id)?.signedIn == true
    ProviderConfig.Kind.Xai -> store.accountSession(p.id)?.signedIn == true
    else -> true
}

fun ModelSetupViewModel.changeKey(providerId: String, apiKey: String) {
    val k = headerKey(apiKey) ?: return
    if (k.isEmpty()) return
    scope.launch {
        try {
            withContext(io) { store.updateProviderKey(providerId, k) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            _state.update { it.copy(listing = it.listing + (providerId to ListState.Failed(listFailureText(e)))) }
            return@launch
        }
        refreshJobs.remove(providerId)?.cancel()
        refresh(providerId)
        sync()
    }
}

fun ModelSetupViewModel.addProviderKey(providerId: String, apiKey: String) {
    val k = headerKey(apiKey) ?: return
    if (k.isEmpty()) return
    scope.launch {
        try {
            withContext(io) { store.addProviderKey(providerId, k) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            _state.update { it.copy(listing = it.listing + (providerId to ListState.Failed(listFailureText(e)))) }
            return@launch
        }
        refreshJobs.remove(providerId)?.cancel()
        refresh(providerId)
        sync()
    }
}

fun ModelSetupViewModel.removeProviderKey(providerId: String, keyToRemove: String) {
    scope.launch {
        try {
            withContext(io) { store.removeProviderKey(providerId, keyToRemove) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            _state.update { it.copy(listing = it.listing + (providerId to ListState.Failed(listFailureText(e)))) }
            return@launch
        }
        refreshJobs.remove(providerId)?.cancel()
        refresh(providerId)
        sync()
    }
}

fun ModelSetupViewModel.reactivateProviderKeys(providerId: String) {
    store.reactivateProviderKeys(providerId)
    sync()
}

fun ModelSetupViewModel.providerVoiceUsage(providerId: String): List<com.shlok.ezer.voice.model.VoiceModelRef> =
    voiceAccounts?.providerVoiceUsage(providerId) ?: emptyList()

fun ModelSetupViewModel.removeProvider(providerId: String) {
    scope.launch {
        withContext(io + NonCancellable) { // leaving the page while the sign-out is sent must not keep the provider
            when (store.provider(providerId)?.kind) {
                ProviderConfig.Kind.ChatGpt -> store.signOutChatGpt(providerId)
                ProviderConfig.Kind.Xai -> store.signOutAccount(providerId)
                else -> Unit
            }
            store.removeProvider(providerId)
            voiceAccounts?.deleteProviderWithVoiceUsage(providerId)
        }
        _state.update { snapshot(it.copy(listing = it.listing - providerId)) }
    }
}
