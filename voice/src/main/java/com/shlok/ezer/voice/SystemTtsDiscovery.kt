package com.shlok.ezer.voice

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Settings
import android.speech.tts.TextToSpeech
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.util.Locale

data class SystemTtsEngineInfo(
    val packageName: String,
    val label: String,
    val isDefault: Boolean = false,
)

data class SystemTtsVoiceInfo(
    val name: String,
    val locale: Locale? = null,
    val displayName: String = name,
)

object SystemTtsDiscovery {
    
    const val VOICES_TIMEOUT_MS = 5_000L

    
    suspend fun engines(context: Context): List<SystemTtsEngineInfo> = withContext(Dispatchers.IO) {
        val pm = context.packageManager
        val intent = Intent(TextToSpeech.Engine.INTENT_ACTION_TTS_SERVICE)
        val services = try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.queryIntentServices(intent, PackageManager.ResolveInfoFlags.of(0))
            } else {
                @Suppress("DEPRECATION")
                pm.queryIntentServices(intent, 0)
            }
        } catch (e: RuntimeException) {
            emptyList()
        }
        val defaultPackage = try {
            Settings.Secure.getString(context.contentResolver, Settings.Secure.TTS_DEFAULT_SYNTH)
        } catch (e: RuntimeException) {
            null
        }
        val engines = services.mapNotNull { info ->
            val pkg = info.serviceInfo?.packageName ?: return@mapNotNull null
            val label = runCatching { info.loadLabel(pm).toString() }.getOrNull()?.takeIf { it.isNotBlank() } ?: pkg
            SystemTtsEngineInfo(pkg, label, isDefault = pkg == defaultPackage)
        }.distinctBy { it.packageName }
        sortEngines(engines)
    }

    internal fun sortEngines(engines: List<SystemTtsEngineInfo>): List<SystemTtsEngineInfo> =
        engines.sortedWith(compareByDescending<SystemTtsEngineInfo> { it.isDefault }.thenBy { it.label.lowercase() })

    
    suspend fun voices(context: Context, enginePackage: String, preferred: Locale?): List<SystemTtsVoiceInfo> =
        withContext(Dispatchers.Main) {
            val ready = CompletableDeferred<Int>()
            val listener = TextToSpeech.OnInitListener { ready.complete(it) }
            val tts = try {
                if (enginePackage.isBlank()) TextToSpeech(context.applicationContext, listener)
                else TextToSpeech(context.applicationContext, listener, enginePackage)
            } catch (e: RuntimeException) {
                return@withContext emptyList()
            }
            try {
                val status = withTimeoutOrNull(VOICES_TIMEOUT_MS) { ready.await() }
                if (status != TextToSpeech.SUCCESS) return@withContext emptyList()
                val voices = try {
                    tts.voices.orEmpty().filterNot { it.notInstalled() }.map { v ->
                        val language = v.locale?.displayName?.takeIf { it.isNotBlank() }
                        SystemTtsVoiceInfo(v.name, v.locale, if (language != null) "$language · ${v.name}" else v.name)
                    }
                } catch (e: RuntimeException) {
                    emptyList()
                }
                sortVoices(voices, preferred)
            } finally {
                runCatching { tts.shutdown() }
            }
        }

    internal fun sortVoices(voices: List<SystemTtsVoiceInfo>, preferred: Locale?): List<SystemTtsVoiceInfo> =
        voices.sortedWith(
            compareByDescending<SystemTtsVoiceInfo> { preferred != null && it.locale?.language == preferred.language }
                .thenBy { it.displayName.lowercase() },
        )
}
