package com.shlok.ezer.voice

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.icu.util.ULocale
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.provider.Settings
import android.speech.RecognitionService
import android.speech.RecognitionSupport
import android.speech.RecognitionSupportCallback
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import com.shlok.ezer.core.device.SystemSkin
import com.shlok.ezer.core.device.VendorFamily
import com.shlok.ezer.device.DeviceProfiles
import com.shlok.ezer.i18n.AppLanguage
import kotlinx.coroutines.flow.Flow
import java.util.Locale

data class RecognizerService(val component: String, val open: Boolean, val permission: String?)

object SystemSpeech {
    
    fun capability(context: Context, silent: Boolean = false): SystemCapability {
        val onDevice = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
            runCatching { SpeechRecognizer.isOnDeviceRecognitionAvailable(context) }.getOrDefault(false)
        val online = runCatching { SpeechRecognizer.isRecognitionAvailable(context) }.getOrDefault(false) && services(context).isNotEmpty()
        return SystemCapability(available = online || onDevice, onDevice = onDevice, responsive = !silent)
    }

    
    fun failureOf(code: Int): SpeechFailure? = when (code) {
        SpeechRecognizer.ERROR_NO_MATCH, SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> null
        SpeechRecognizer.ERROR_RECOGNIZER_BUSY, ERROR_TOO_MANY_REQUESTS -> SpeechFailure.Busy
        SpeechRecognizer.ERROR_NETWORK, SpeechRecognizer.ERROR_NETWORK_TIMEOUT,
        SpeechRecognizer.ERROR_SERVER, ERROR_SERVER_DISCONNECTED -> SpeechFailure.Network
        SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> SpeechFailure.NoPermission
        SpeechRecognizer.ERROR_AUDIO -> SpeechFailure.AudioError
        SpeechRecognizer.ERROR_CLIENT -> SpeechFailure.Unavailable(SpeechEngineSpec.Why.SystemFailed)
        else -> SpeechFailure.Unavailable(SpeechEngineSpec.Why.SystemFailed)
    }

    
    fun onDeviceFallsBack(code: Int): Boolean = failureOf(code) is SpeechFailure.Unavailable

    
    sealed interface Outcome {
        data object Retry : Outcome
        
        data object NextService : Outcome
        data object Finish : Outcome
        data class Fail(val why: SpeechFailure) : Outcome
    }

    
    fun afterError(code: Int, holding: Boolean, heard: Boolean, canTryNext: Boolean = false): Outcome {
        val failure = failureOf(code)
        return when {
            failure == null && holding -> Outcome.Retry
            failure == null || heard -> Outcome.Finish
            !holding && code == SpeechRecognizer.ERROR_CLIENT -> Outcome.Finish
            code == SpeechRecognizer.ERROR_CLIENT && canTryNext -> Outcome.NextService
            else -> Outcome.Fail(failure)
        }
    }

    
    fun afterSilence(answered: Boolean): Outcome =
        if (answered) Outcome.Finish else Outcome.Fail(SpeechFailure.Unavailable(SpeechEngineSpec.Why.SystemNoResponse))

    
    fun afterReleaseWait(answered: Boolean): Outcome = afterSilence(answered)

    
    fun services(context: Context): List<RecognizerService> = runCatching {
        context.packageManager.queryIntentServices(Intent(RecognitionService.SERVICE_INTERFACE), 0)
            .filter { it.serviceInfo.packageName != context.packageName }
            .map { r ->
                val s = r.serviceInfo
                RecognizerService(ComponentName(s.packageName, s.name).flattenToShortString(), s.exported, s.permission)
            }
    }.getOrDefault(emptyList())

    
    fun defaultIsSelf(context: Context): Boolean = runCatching {
        Settings.Secure.getString(context.contentResolver, "voice_recognition_service")
            ?.let(ComponentName::unflattenFromString)?.packageName == context.packageName
    }.getOrDefault(false)

    
    fun attempts(context: Context, remembered: String?, compatibility: Boolean = false): List<String?> =
        attempts(services(context), remembered, compatibility, skipDefault = defaultIsSelf(context))

    
    fun attempts(
        services: List<RecognizerService>, remembered: String?, compatibility: Boolean = false, skipDefault: Boolean = false,
    ): List<String?> {
        val known = remembered?.takeIf { r -> services.any { it.component == r } }
        val others = if (services.size < 2 && !compatibility && !skipDefault) emptyList() else
            services.filter { it.component != known }.sortedBy { !it.open }.map { it.component }
        val default = if (skipDefault) emptyList() else listOf(null)
        return (listOfNotNull(known) + default + others).take(MAX_ATTEMPTS)
    }

    
    fun serviceCompatibility(
        sdk: Int = Build.VERSION.SDK_INT,
        family: VendorFamily = DeviceProfiles.family,
        skin: () -> SystemSkin? = { DeviceProfiles.current.skin },
    ): Boolean = sdk >= 34 && family == VendorFamily.Xiaomi && skin() == SystemSkin.HyperOS

    
    const val MAX_ATTEMPTS = 3

    
    internal fun languageMissing(code: Int) = code == ERROR_LANGUAGE_NOT_SUPPORTED || code == ERROR_LANGUAGE_UNAVAILABLE

    
    /** The language to listen for and speak in: what the user chose for the app, in the region of the phone where that fits. */
    fun speechTag(context: Context): String {
        val tag = AppLanguage.tag(context)
        val known = AppLanguage.current(context)
        return if (tag == known.tag) speechTag(known) else regionFor(Locale.forLanguageTag(tag!!)) { ULocale.addLikelySubtags(ULocale.forLocale(it)).country }
    }

    internal fun regionFor(chosen: Locale, system: Locale = Locale.getDefault(), usual: (Locale) -> String): String {
        val region = chosen.country.ifEmpty { if (system.language == chosen.language) system.country else "" }.ifEmpty { usual(chosen) }
        return Locale.Builder().setLanguage(chosen.language).setRegion(region).build().toLanguageTag()
    }

    fun speechTag(language: AppLanguage, system: Locale = Locale.getDefault()): String = when {
        language == AppLanguage.System -> languageRegion(system)
        language.language == "zh" -> language.speechTag!!
        AppLanguage.modernCode(system.language) == language.language && system.country.isNotEmpty() -> languageRegion(system)
        else -> language.speechTag!!
    }

    
    private fun languageRegion(locale: Locale): String =
        Locale.Builder().setLanguage(locale.language).setRegion(locale.country).build().toLanguageTag()

    
    fun installedTag(tag: String, installed: List<String>): String? {
        if (tag in installed) return tag
        val (language, region) = languageAndRegion(tag)
        return installed.firstOrNull { languageAndRegion(it) == language to region }
            ?: installed.firstOrNull { region.isEmpty() && languageAndRegion(it).first == language }
    }

    private fun languageAndRegion(tag: String): Pair<String, String> {
        val locale = Locale.forLanguageTag(tag)
        val language = AppLanguage.modernCode(locale.language)
        return (if (language == "cmn") "zh" else language) to locale.country
    }

    
    fun isoCode(tag: String): String = Locale.forLanguageTag(tag).language

    private const val ERROR_TOO_MANY_REQUESTS = 10
    private const val ERROR_SERVER_DISCONNECTED = 11
    private const val ERROR_LANGUAGE_NOT_SUPPORTED = 12
    private const val ERROR_LANGUAGE_UNAVAILABLE = 13
}

class SystemSpeechSession(
    context: Context,
    private val onDevice: Boolean,
    private val languageTag: String,
    private val onNoResponse: () -> Unit = {},
    private val onAnswered: (String?) -> Unit = {},
    
    private val attempts: List<String?> = listOf(null),
    
    private val compatibility: Boolean = false,
    
    private val serviceWithoutMic: (String?, Boolean) -> SpeechServiceTarget? = { _, _ -> null },
) : SpeechSession {
    private val context = context.applicationContext
    private val main = Handler(Looper.getMainLooper())
    private val out = SessionEvents()
    private val segments = Segments()
    override val events: Flow<SpeechEvent> = out.flow
    override val live = true

    private var recognizer: SpeechRecognizer? = null
    private var serviceLease: SpeechServiceLease? = null
    private var bindingPending = false
    
    private var generation = 0L
    private var usingOnDevice = false
    
    private var tag = languageTag
    
    private var retagged = false
    
    private var asking = false
    
    private var attempt = 0
    private var holding = true
    private val restarts = Restarts()
    private var restartPending = false
    
    private var answered = false
    
    private var reported = false
    
    private var notedSilent = false
    private val timeout = Runnable { concludeRelease() }
    private val silence = Runnable {
        if (done()) return@Runnable
        if (!answered && holding && attempt + 1 < attempts.size) {
            attempt++
            open(preferOnDevice = false)
            return@Runnable
        }
        concludeSilence()
    }

    
    private val bindingTimeout = Runnable {
        if (!bindingPending || done()) return@Runnable
        bindingPending = false
        if (holding && attempt + 1 < attempts.size) {
            attempt++
            open(preferOnDevice = false)
        } else concludeSilence()
    }

    
    private fun concludeSilence() {
        if (done()) return
        when (val o = SystemSpeech.afterSilence(answered)) {
            is SystemSpeech.Outcome.Fail -> {
                noteSilent()
                finish(SpeechEvent.Failed(o.why))
            }
            else -> finish(SpeechEvent.Final(segments.full()))
        }
    }
    private val askTimeout = Runnable {
        if (!asking || done()) return@Runnable
        asking = false
        toOnline()
    }
    private val restart = Runnable {
        restartPending = false
        if (done()) return@Runnable
        if (holding) listen() else concludeRelease()
    }

    
    private fun concludeRelease() {
        if (done()) return
        when (val o = SystemSpeech.afterReleaseWait(answered)) {
            is SystemSpeech.Outcome.Fail -> {
                noteSilent()
                finish(SpeechEvent.Failed(o.why))
            }
            else -> finish(SpeechEvent.Final(segments.full()))
        }
    }

    private fun noteSilent() {
        if (notedSilent) return
        notedSilent = true
        onNoResponse()
    }

    override fun release() = onMain {
        if (!holding || done()) return@onMain
        holding = false
        if (bindingPending) {
            finish(SpeechEvent.Final(segments.full()))
            return@onMain
        }
        if (restartPending) {
            finish(SpeechEvent.Final(segments.full()))
            return@onMain
        }
        try {
            if (!asking) recognizer?.stopListening()
        } catch (_: RuntimeException) {
            handleError(SpeechRecognizer.ERROR_CLIENT)
        } finally {
            if (!done()) main.postDelayed(timeout, FINAL_WAIT_MS)
        }
    }

    override fun cancel() {
        if (!out.cancel()) return
        onMain {
            try { recognizer?.cancel() } catch (_: RuntimeException) {
            } finally { teardown() }
        }
    }

    private fun done() = out.finished || out.cancelled

    private fun open(preferOnDevice: Boolean) {
        if (done()) return
        teardown()
        answered = false
        reported = false
        val thisGeneration = generation
        val local = if (preferOnDevice && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            runCatching { SpeechRecognizer.createOnDeviceSpeechRecognizer(context) }.getOrNull()
        } else null
        usingOnDevice = local != null
        if (local != null) {
            startRecognizer(local)
            return
        }
        val named = attempts.getOrNull(attempt)?.let(ComponentName::unflattenFromString)
        fun begin() {
            if (done() || generation != thisGeneration) return
            val rec = runCatching { SpeechRecognizer.createSpeechRecognizer(context, named) }.getOrNull()
            if (rec == null) handleError(SpeechRecognizer.ERROR_CLIENT) else startRecognizer(rec)
        }
        val lease = if (compatibility && named != null) SpeechServiceLease.forService(context, named,
            onReady = {
                if (generation == thisGeneration && !done() && bindingPending) {
                    bindingPending = false
                    main.removeCallbacks(bindingTimeout)
                    begin()
                }
            },
            onUnavailable = {
                if (generation == thisGeneration && !done()) {
                    bindingPending = false
                    main.removeCallbacks(bindingTimeout)
                    handleError(SpeechRecognizer.ERROR_CLIENT)
                }
            },
        ) else null
        if (lease != null) {
            serviceLease = lease
            bindingPending = true
            main.postDelayed(bindingTimeout, NO_RESPONSE_MS)
            if (lease.start() || done() || generation != thisGeneration) return
            serviceLease = null
            bindingPending = false
            main.removeCallbacks(bindingTimeout)
            lease.close()
        }
        begin()
    }

    private fun startRecognizer(rec: SpeechRecognizer) {
        recognizer = rec
        try {
            rec.setRecognitionListener(listenerFor(rec))
            listen()
        } catch (_: RuntimeException) {
            handleError(SpeechRecognizer.ERROR_CLIENT)
        }
    }

    
    private fun handleError(error: Int) {
        if (done()) return
        if (usingOnDevice && SystemSpeech.languageMissing(error) && segments.full().isEmpty()) {
            heard(remember = false)
            if (!retag()) toOnline()
            return
        }
        if (usingOnDevice && holding && segments.full().isEmpty() && SystemSpeech.onDeviceFallsBack(error)) {
            android.util.Log.i(TAG, "on-device recognition failed with code $error; trying online recognition")
            heard(remember = false)
            toOnline()
            return
        }
        val outcome = SystemSpeech.afterError(error, holding, heard = segments.full().isNotEmpty(),
            canTryNext = compatibility && attempt + 1 < attempts.size)
        if (outcome == SystemSpeech.Outcome.NextService) {
            attempt++
            open(preferOnDevice = false)
            return
        }
        heard(remember = SystemSpeech.failureOf(error) == null)
        when (outcome) {
            SystemSpeech.Outcome.Retry -> emptySegment()
            SystemSpeech.Outcome.Finish -> finish(SpeechEvent.Final(segments.full()))
            is SystemSpeech.Outcome.Fail -> finish(SpeechEvent.Failed(explained(outcome.why)))
            SystemSpeech.Outcome.NextService -> Unit
        }
    }

    
    private fun explained(why: SpeechFailure): SpeechFailure {
        if (why != SpeechFailure.NoPermission) return why
        val named = attempts.getOrNull(attempt)?.let(ComponentName::unflattenFromString)?.packageName
        return serviceWithoutMic(named, usingOnDevice)?.let { SpeechFailure.ServiceNoPermission(it) } ?: why
    }

    private fun request(): Intent =
        Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, tag)
            putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, context.packageName)
            if (!usingOnDevice && onDevice) putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
        }

    private fun listen() {
        val intent = request()
        main.removeCallbacks(silence)
        main.postDelayed(silence, NO_RESPONSE_MS)
        try {
            recognizer?.startListening(intent)
        } catch (_: RuntimeException) {
            handleError(SpeechRecognizer.ERROR_CLIENT)
        }
    }

    
    private fun retag(): Boolean {
        val rec = recognizer ?: return false
        if (retagged || Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return false
        retagged = true
        val callback = object : RecognitionSupportCallback {
            override fun onSupportResult(support: RecognitionSupport) = answer(support.installedOnDeviceLanguages)
            override fun onError(error: Int) = answer(emptyList())

            private fun answer(installed: List<String>) {
                if (!asking || recognizer !== rec || done()) return
                asking = false
                main.removeCallbacks(askTimeout)
                val other = SystemSpeech.installedTag(tag, installed)
                if (other == null || other == tag) {
                    toOnline()
                    return
                }
                tag = other
                listen()
                afterSwitch()
            }
        }
        asking = runCatching { rec.checkRecognitionSupport(request(), context.mainExecutor, callback) }.isSuccess
        if (asking) main.postDelayed(askTimeout, NO_RESPONSE_MS)
        return asking
    }

    
    private fun toOnline() {
        tag = languageTag
        open(preferOnDevice = false)
        afterSwitch()
    }

    
    private fun afterSwitch() {
        if (holding || done()) return
        recognizer?.stopListening()
        main.removeCallbacks(timeout)
        main.postDelayed(timeout, FINAL_WAIT_MS)
    }

    private fun finish(e: SpeechEvent) {
        main.removeCallbacks(timeout)
        out.finish(e)
        teardown()
    }

    
    private fun emptySegment() {
        when (val d = restarts.onEmpty(android.os.SystemClock.elapsedRealtime())) {
            Restarts.Decision.GiveUp -> finish(SpeechEvent.Final(segments.full()))
            is Restarts.Decision.Restart -> {
                restartPending = true
                main.postDelayed(restart, d.delayMs)
            }
        }
    }

    
    private fun heard(remember: Boolean = true) {
        answered = true
        main.removeCallbacks(silence)
        if (remember && !reported) {
            reported = true
            onAnswered(if (usingOnDevice) null else attempts.getOrNull(attempt))
        }
    }

    private fun teardown() {
        generation++
        bindingPending = false
        main.removeCallbacks(bindingTimeout)
        main.removeCallbacks(timeout)
        main.removeCallbacks(silence)
        main.removeCallbacks(restart)
        main.removeCallbacks(askTimeout)
        asking = false
        restartPending = false
        val rec = recognizer
        recognizer = null
        usingOnDevice = false
        rec?.let { runCatching { it.destroy() } }
        val lease = serviceLease
        serviceLease = null
        lease?.close()
    }

    private fun onMain(block: () -> Unit) {
        if (Looper.myLooper() == Looper.getMainLooper()) block() else main.post(block)
    }

    private fun firstText(results: Bundle?): String =
        results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull().orEmpty()

    private fun listenerFor(rec: SpeechRecognizer) = object : RecognitionListener {
        private fun current() = recognizer === rec && !done()
        override fun onReadyForSpeech(params: Bundle?) { if (current()) heard() }
        override fun onBeginningOfSpeech() { if (current()) heard() }
        override fun onBufferReceived(buffer: ByteArray?) { if (current()) heard() }
        override fun onEndOfSpeech() { if (current()) heard() }
        override fun onEvent(eventType: Int, params: Bundle?) { if (current()) heard() }

        override fun onRmsChanged(rmsdB: Float) {
            if (!current()) return
            heard()
            out.send(SpeechEvent.Level(((rmsdB + 2f) / 12f).coerceIn(0f, 1f)))
        }

        override fun onPartialResults(partialResults: Bundle?) {
            if (!current()) return
            heard()
            val text = firstText(partialResults)
            if (text.isBlank()) return
            restarts.onSpeech()
            out.send(Segments.split(segments.partial(text)))
        }

        override fun onResults(results: Bundle?) {
            if (!current()) return
            heard()
            val text = firstText(results)
            segments.segmentDone(text)
            if (holding) {
                if (text.isBlank()) {
                    emptySegment()
                } else {
                    restarts.onSpeech()
                    out.send(Segments.split(segments.full()))
                    restartPending = true
                    main.post(restart)
                }
            } else {
                finish(SpeechEvent.Final(segments.full()))
            }
        }

        override fun onError(error: Int) {
            if (!current()) return
            handleError(error)
        }
    }

    init {
        onMain { open(onDevice && (attempts.firstOrNull() == null || null !in attempts)) }
    }

    companion object {
        private const val TAG = "EzerSystemSpeech"

        
        const val FINAL_WAIT_MS = 2_000L

        
        const val NO_RESPONSE_MS = 3_000L
    }
}
