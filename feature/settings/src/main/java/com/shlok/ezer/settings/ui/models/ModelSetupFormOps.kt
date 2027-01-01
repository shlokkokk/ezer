package com.shlok.ezer.settings.ui.models

import com.shlok.ezer.core.engine.model.KeyText
import com.shlok.ezer.core.model.Capabilities
import com.shlok.ezer.core.engine.model.KeyPool
import com.shlok.ezer.core.model.ListFailure
import com.shlok.ezer.core.model.ModelEndpoint
import com.shlok.ezer.core.model.ModelError
import com.shlok.ezer.core.model.ModelListResult
import com.shlok.ezer.core.model.ModelRole
import com.shlok.ezer.settings.ModelOptions
import com.shlok.ezer.settings.ProbeResult
import com.shlok.ezer.settings.Provider
import com.shlok.ezer.settings.ProviderConfig
import com.shlok.ezer.settings.ProviderPresets
import com.shlok.ezer.settings.connect
import com.shlok.ezer.settings.isMainModel
import com.shlok.ezer.settings.listModels
import com.shlok.ezer.settings.markTyped
import com.shlok.ezer.settings.markVerified
import com.shlok.ezer.settings.probe
import com.shlok.ezer.settings.providerKeys
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import com.shlok.ezer.settings.ui.models.ModelSetupViewModel.ProbeOutcome
import com.shlok.ezer.settings.ui.models.ModelSetupViewModel.Companion.PROBE_TIMEOUT_MS
import com.shlok.ezer.settings.ui.models.ModelSetupViewModel.Companion.MAX_NAME
import com.shlok.ezer.strings.S
import com.shlok.ezer.strings.settings

fun ModelSetupViewModel.openForm() = _state.update { it.copy(formOpen = true) }

fun ModelSetupViewModel.closeForm() {
    testJob?.cancel()
    _state.update { it.copy(formOpen = false, saved = null, form = AddForm.of(ProviderPresets.all.first())) }
}

fun ModelSetupViewModel.useCustomUrl() = edit { it.copy(customUrl = true, noList = false) }

fun ModelSetupViewModel.selectPreset(label: String) {
    val p = AddForm.presetFor(label)
    if (p.label == _state.value.form.preset && !_state.value.form.customUrl) return
    val form = _state.value.form
    edit { AddForm.of(p).copy(apiKey = form.apiKey, keyNotice = form.keyNotice) }
}

fun ModelSetupViewModel.setKind(kind: ProviderConfig.Kind) = edit { it.copy(kind = kind, noList = false) }

fun ModelSetupViewModel.setBaseUrl(url: String) = edit { it.copy(baseUrl = url, noList = false) }

fun ModelSetupViewModel.setAccountId(input: String) {
    val trimmed = input.trim()
    val accountId = when {
        trimmed.contains("/accounts/") -> trimmed.substringAfter("/accounts/").substringBefore("/").trim()
        trimmed.contains("dash.cloudflare.com/") -> trimmed.substringAfter("dash.cloudflare.com/").substringBefore("/").trim()
        else -> trimmed
    }
    val newUrl = if (accountId.isBlank()) {
        "https://api.cloudflare.com/client/v4/accounts/{account_id}/ai/v1"
    } else {
        "https://api.cloudflare.com/client/v4/accounts/$accountId/ai/v1"
    }
    setBaseUrl(newUrl)
}

fun ModelSetupViewModel.setApiKey(key: String) {
    val accepted = KeyText.accept(key)
    edit { it.copy(apiKey = accepted.text, keyNotice = accepted.notice) }
}

fun ModelSetupViewModel.setModel(model: String) = edit { it.copy(model = model) }

fun ModelSetupViewModel.setManual(on: Boolean) = edit { it.copy(manual = on, model = if (on || it.noList) it.model else "") }

fun ModelSetupViewModel.setName(name: String) = edit {
    val n = name.codePointCount(0, name.length)
    it.copy(name = if (n <= MAX_NAME) name else name.substring(0, name.offsetByCodePoints(0, MAX_NAME)))
}

fun ModelSetupViewModel.setNickname(nickname: String) = edit { it.copy(nickname = nicknameInput(nickname)) }

internal fun nicknameInput(text: String): String {
    val n = text.codePointCount(0, text.length)
    return if (n <= Provider.MAX_NICKNAME) text else text.substring(0, text.offsetByCodePoints(0, Provider.MAX_NICKNAME))
}

internal fun ModelSetupViewModel.edit(change: (AddForm) -> AddForm) {
    testJob?.cancel()
    _state.update { it.copy(form = change(it.form).copy(test = ListState.Idle)) }
}

fun ModelSetupViewModel.testAndSave(stay: Boolean = false) {
    val f = _state.value.form
    if (!f.canTest) return
    val key = headerKey(f.apiKey) ?: return rejectKey()
    testJob?.cancel()
    _state.update { it.copy(form = it.form.copy(test = ListState.Running, progress = null), probeNote = null, pickToProbe = null) }
    testJob = scope.launch {
        val baseUrl = Provider.cleanBaseUrl(f.baseUrl) ?: f.baseUrl.trim()
        val typed = f.typedModel
        val listed = listSafely { store.listModels(f.kind, baseUrl, key.ifEmpty { null }, f.sessionHeader) }
        val models = (listed as? ModelListResult.Ok)?.models.orEmpty()
        val fromCatalog = (listed as? ModelListResult.Ok)?.fromCatalog == true
        if (models.isNotEmpty()) progress { TestProgress(listed = models.size, fromCatalog = fromCatalog) }
        var typedProbe: ProbeOutcome? = null
        if (models.isEmpty()) {
            if (typed.isEmpty()) {
                _state.update {
                    it.copy(form = if (listed is ModelListResult.Failed && listed.reason != ListFailure.NotSupported) {
                        it.form.copy(test = ListState.Failed(listMessage(listed)), manual = true)
                    } else it.form.copy(test = ListState.Idle, noList = true))
                }
                return@launch
            }
            val caps = ProviderPresets.forBaseUrl(baseUrl)?.capabilities ?: AddForm.presetFor(f.preset).capabilities
            val outcome = probeModel(f.kind, baseUrl, key.ifEmpty { null }, f.sessionHeader, typed, null, caps, f.exampleKind)
            if (outcome is ProbeOutcome.Failed) {
                _state.update { it.copy(form = it.form.copy(test = ListState.Failed(outcome.message))) }
                return@launch
            }
            typedProbe = outcome
        }
        val saved = try {
            withContext(io) {
                store.connect(
                    f.providerName, f.kind, baseUrl, key, models, f.sessionHeader,
                    verified = setOfNotNull(typed.takeIf { typedProbe != null }),
                    typed = setOfNotNull(typed.takeIf { it.isNotEmpty() && models.none { model -> model.id == it } }),
                    nickname = f.nickname,
                )
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            _state.update { it.copy(form = it.form.copy(test = ListState.Failed(listFailureText(e)))) }
            return@launch
        }
        var note: String? = null
        if (!store.roles.value.hasMain && typedProbe != null) {
            if (typedProbe == ProbeOutcome.Passed) {
                val options = ModelOptions.ofProvider(saved, store.list())
                withContext(io) { store.provider(saved.id)?.let { use(ModelRole.Main, it, typed, options) } }
            } else {
                note = S.settings.modelSavedNoMain(reason = S.settings.modelProbeNoToolsPick(model = typed))
            }
        } else if (!store.roles.value.hasMain) {
            val options = ModelOptions.ofProvider(saved, store.list())
            val candidate = typed.takeIf { t -> t.isNotBlank() && (models.none { it.id == t } || options.any { it.id == t }) }
                ?: ModelOptions.defaultMain(options, f.familyTokens) ?: options.firstOrNull()?.id
            if (candidate != null) {
                progress { it?.copy(trying = candidate) ?: TestProgress(trying = candidate) }
                val problem = verifyMain(saved, candidate)
                if (problem == null) {
                    withContext(io) { store.provider(saved.id)?.let { use(ModelRole.Main, it, candidate, options) } }
                } else {
                    note = S.settings.modelSavedNoMain(reason = problem)
                }
            }
        }
        _state.update {
            snapshot(it.copy(
                form = if (stay) it.form.copy(test = ListState.Idle, progress = null) else AddForm.of(ProviderPresets.all.first()),
                formOpen = stay, saved = if (stay) SavedProvider(saved.id, fromCatalog) else null,
                probeNote = note, pickToProbe = saved.id.takeIf { note != null },
            ))
        }
    }
}

private fun ModelSetupViewModel.progress(change: (TestProgress?) -> TestProgress) =
    _state.update { it.copy(form = it.form.copy(progress = change(it.form.progress))) }

fun ModelSetupViewModel.saveWithoutTest() {
    val f = _state.value.form
    if (!f.canSaveUntested) return
    val key = headerKey(f.apiKey) ?: return rejectKey()
    testJob?.cancel()
    _state.update { it.copy(form = it.form.copy(test = ListState.Running, progress = null), probeNote = null, pickToProbe = null) }
    testJob = scope.launch {
        val baseUrl = Provider.cleanBaseUrl(f.baseUrl) ?: f.baseUrl.trim()
        val typed = f.typedModel
        try {
            withContext(io) {
                store.connect(
                    f.providerName, f.kind, baseUrl, key.ifEmpty { null }, emptyList(), f.sessionHeader, untested = true,
                    nickname = f.nickname,
                ).also { p -> if (typed.isNotEmpty()) store.markTyped(p.id, typed) }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            _state.update { it.copy(form = it.form.copy(test = ListState.Failed(listFailureText(e)))) }
            return@launch
        }
        _state.update {
            snapshot(it.copy(
                form = AddForm.of(ProviderPresets.all.first()), formOpen = false,
                probeNote = S.settings.modelSavedUntested(providerName = f.providerName),
            ))
        }
    }
}

internal fun ModelSetupViewModel.headerKey(raw: String): String? {
    val accepted = KeyText.accept(raw)
    if (accepted.notice == KeyText.Notice.IllegalCharacters) return null
    val key = accepted.text.trim()
    if (key.isEmpty()) return ""
    val parsed = KeyPool.shared.parseKeys(key)
    return if (parsed.isNotEmpty() && parsed.all { KeyText.isHeaderLegal(it) }) key else null
}

internal fun ModelSetupViewModel.rejectKey() {
    _state.update { it.copy(form = it.form.copy(keyNotice = KeyText.Notice.IllegalCharacters, test = ListState.Idle)) }
}

internal suspend fun ModelSetupViewModel.listSafely(block: suspend () -> ModelListResult): ModelListResult = try {
    withContext(io) { block() }
} catch (e: CancellationException) {
    throw e
} catch (e: Exception) {
    listFailure(e)
}

internal fun ModelSetupViewModel.listFailure(e: Exception): ModelListResult.Failed = when (e) {
    is ModelError.IllegalHeader, is IllegalArgumentException -> ModelListResult.Failed(ListFailure.IllegalKey)
    else -> ModelListResult.Failed(ListFailure.of(e), e.message.orEmpty())
}

internal fun ModelSetupViewModel.listMessage(r: ModelListResult.Failed): String = ModelsCopy.listFailure(r)

internal fun ModelSetupViewModel.listFailureText(e: Exception): String = when (e) {
    is ModelError.IllegalHeader, is IllegalArgumentException -> S.settings.modelKeyIllegalChars
    else -> e.message.orEmpty()
}

internal suspend fun ModelSetupViewModel.probeModel(
    kind: ProviderConfig.Kind, baseUrl: String, key: String?, sessionHeader: String?,
    model: String, endpoint: ModelEndpoint?, caps: Capabilities, exampleKind: ProviderConfig.Kind,
    providerId: String = "",
): ProbeOutcome {
    val result = try {
        withContext(io) {
            withTimeout(PROBE_TIMEOUT_MS) {
                store.probe(kind, baseUrl, key, sessionHeader, model, endpoint, caps, providerId)
            }
        }
    } catch (e: TimeoutCancellationException) {
        return ProbeOutcome.Failed(S.settings.modelProbeTimeout(model = model, seconds = (PROBE_TIMEOUT_MS / 1000).toInt()))
    }
    return when (result) {
        ProbeResult.ToolCalled -> ProbeOutcome.Passed
        ProbeResult.NoToolCall -> ProbeOutcome.NoToolCall(model)
        is ProbeResult.Failed -> when (val e = result.error) {
            is ModelError.ModelNotAvailable -> {
                val detail = e.detail.ifEmpty { e.message.orEmpty() }
                ProbeOutcome.Failed(S.settings.modelProbeNotAvailable(model = model, detail = detail))
            }
            is ModelError.RateLimited -> ProbeOutcome.Failed(S.settings.modelProbeBusy(model = model))
            is ModelError.ToolsUnsupported -> ProbeOutcome.Failed(S.settings.modelProbeNoToolsPick(model = model))
            is ModelError.ModelNotFound -> ProbeOutcome.Failed(
                S.settings.modelProbeNotFound(model = model, example = ModelSetupCopy.modelExample(exampleKind)),
            )
            is ModelError.Proxy -> ProbeOutcome.Failed(S.settings.modelProbeFailed(model = model, reason = proxyReason(e)))
            is ModelError.IllegalHeader -> ProbeOutcome.Failed(S.settings.modelKeyIllegalChars)
            else -> ProbeOutcome.Failed(S.settings.modelProbeFailed(model = model, reason = e.message.orEmpty()))
        }
    }
}

internal suspend fun ModelSetupViewModel.probeSaved(p: Provider, model: String): ProbeOutcome {
    val stored = store.provider(p.id)
        ?: return ProbeOutcome.Failed(S.settings.modelProbeNotFound(model = model, example = ModelSetupCopy.modelExample(p.kind)))
    val options = ModelOptions.ofProvider(stored, store.list())
    val caps = options.firstOrNull { it.id == model }?.capabilities ?: ModelOptions.baseOf(stored)
    val listed = stored.models?.firstOrNull { it.id == model }
    val example = ProviderPresets.forHost(stored.baseUrl)?.kind ?: stored.kind
    return probeModel(
        stored.kind, stored.baseUrl, store.providerKeys(p.id).firstOrNull(), stored.sessionHeader, model, listed?.endpoint, caps, example,
        providerId = stored.id,
    )
}

internal suspend fun ModelSetupViewModel.verifyMain(p: Provider, model: String): String? {
    if (store.isMainModel(p.id, model)) return null
    return when (val outcome = probeSaved(p, model)) {
        ProbeOutcome.Passed -> {
            withContext(io) { store.markVerified(p.id, model) }
            null
        }
        is ProbeOutcome.NoToolCall -> S.settings.modelProbeNoToolsPick(model = model)
        is ProbeOutcome.Failed -> outcome.message
    }
}

internal suspend fun ModelSetupViewModel.verifyTyped(p: Provider, model: String, role: ModelRole): String? =
    when (val outcome = probeSaved(p, model)) {
        ProbeOutcome.Passed -> {
            withContext(io) { store.markVerified(p.id, model) }
            null
        }
        is ProbeOutcome.NoToolCall -> if (role == ModelRole.Vision) {
            withContext(io) { store.markVerified(p.id, model) }
            null
        } else S.settings.modelProbeNoToolsPick(model = model)
        is ProbeOutcome.Failed -> outcome.message
    }
