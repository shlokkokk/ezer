package com.shlok.ezer.about

import android.content.Context
import com.shlok.ezer.core.engine.workspace.FileSaver as AtomicFiles
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import com.shlok.ezer.core.engine.net.NetProxy
import com.shlok.ezer.platform.EzerLinks
import okhttp3.OkHttpClient
import java.io.File
import java.util.concurrent.TimeUnit

enum class CheckStatus { Idle, Checking, Done, Failed }

data class UpdateState(
    val latest: ReleaseInfo? = null,
    val update: ReleaseInfo? = null,
    val status: CheckStatus = CheckStatus.Idle,
    val manualRounds: Int = 0,
) {
    val hasUpdate: Boolean get() = update != null
}

object UpdateSchedule {
    const val MIN_GAP_MS = 2 * 60 * 1000L

    fun due(lastAttempt: Long?, now: Long): Boolean = lastAttempt == null || now - lastAttempt >= MIN_GAP_MS || now < lastAttempt
}

class UpdateChecker(
    private val file: File,
    private val currentVersion: String,
    private val client: OkHttpClient = defaultClient(),
    private val releaseApi: String = EzerLinks.LATEST_RELEASE_API,
    private val releasesUrl: String = EzerLinks.RELEASES,
    private val now: () -> Long = System::currentTimeMillis,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
    
    private val deviceAbis: List<String> = emptyList(),
) {
    private val _state = MutableStateFlow(UpdateState())
    val state: StateFlow<UpdateState> = _state.asStateFlow()

    private val mutex = Mutex()
    private var lastAttempt: Long? = null
    private var loaded = false

    
    fun autoCheckInBackground() = scope.launch { autoCheck() }

    
    fun checkInBackground() {
        scope.launch { check(manual = true) }
    }

    
    suspend fun load() = mutex.withLock { loadLocked() }

    
    suspend fun autoCheck(): Boolean {
        val due = mutex.withLock {
            loadLocked()
            UpdateSchedule.due(lastAttempt, now()).also { if (it) lastAttempt = now() }
        }
        if (due) check(manual = false)
        return due
    }

    suspend fun check(manual: Boolean) {
        mutex.withLock {
            loadLocked()
            if (manual) _state.update { it.copy(status = CheckStatus.Checking) }
            var found = false
            try {
                fetchLatest()?.let { release ->
                    found = true
                    val previous = _state.value.latest
                    val same = previous != null && AppVersion.compare(release.version, previous.version) == 0
                    _state.update { it.withLatest(if (same) mergeRelease(previous!!, release) else release) }
                }
            } finally {
                if (manual) _state.update {
                    it.copy(status = if (found) CheckStatus.Done else CheckStatus.Failed, manualRounds = it.manualRounds + 1)
                }
                save()
            }
        }
    }

    private suspend fun fetchLatest(): ReleaseInfo? = withContext(Dispatchers.IO) {
        withTimeoutOrNull(PROBE_TIMEOUT_MS) {
            try {
                UpdateProbe.fetch(client, releaseApi, releasesUrl, deviceAbis, "Ezer/$currentVersion")
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                null
            }
        }
    }

    /** The same version seen twice: keeps the better file and the details that only one of the two answers had. */
    private fun mergeRelease(previous: ReleaseInfo, candidate: ReleaseInfo): ReleaseInfo {
        val clearsGuess = candidate.apkListKnown && candidate.apkUrl == null &&
            !previous.apkListKnown && previous.apkSize == null && previous.apkDigest == null
        val previousPreference = Releases.apkPreference(previous.apkUrl, deviceAbis)
        val candidatePreference = Releases.apkPreference(candidate.apkUrl, deviceAbis)
        fun completeness(release: ReleaseInfo) = (if (release.apkDigest != null) 2 else 0) + (if (release.apkSize != null) 1 else 0)
        val selected = when {
            clearsGuess -> candidate
            previous.apkListKnown && previous.apkUrl == null && !candidate.apkListKnown -> previous
            candidate.apkUrl == null -> previous
            previous.apkUrl == null -> candidate
            candidatePreference == 0 && previousPreference > 0 -> previous
            previousPreference == 0 && candidatePreference > 0 -> candidate
            completeness(candidate) != completeness(previous) -> if (completeness(candidate) > completeness(previous)) candidate else previous
            candidatePreference != previousPreference -> if (candidatePreference > previousPreference) candidate else previous
            else -> candidate
        }
        val other = if (selected === previous) candidate else previous
        val sameApk = selected.apkUrl != null && selected.apkUrl == other.apkUrl
        // The newest answer wins when both name the same file; the other one only fills gaps.
        fun <T> of(read: (ReleaseInfo) -> T?): T? = when {
            selected.apkUrl == null -> null
            sameApk -> read(candidate) ?: read(previous)
            else -> read(selected)
        }
        return candidate.copy(
            name = candidate.name.takeUnless { it.isBlank() || it == candidate.version } ?: previous.name,
            notes = candidate.notes.ifBlank { previous.notes },
            date = candidate.date ?: previous.date,
            apkUrl = selected.apkUrl,
            apkListKnown = selected.apkListKnown,
            apkSize = of { it.apkSize },
            apkDigest = of { it.apkDigest },
        )
    }

    private fun UpdateState.withLatest(r: ReleaseInfo?): UpdateState =
        copy(latest = r, update = r?.takeIf { AppVersion.isNewer(it.version, currentVersion) })

    private fun loadLocked() {
        if (loaded) return
        loaded = true
        val o = runCatching { Json.parseToJsonElement(file.readText()).jsonObject }.getOrNull() ?: return
        lastAttempt = (o["lastAttempt"] as? JsonPrimitive)?.longOrNull
        // Older versions could save what a download mirror said ("false"), or not say where it came from.
        val origin = (o["latestOfficial"] as? JsonPrimitive)?.content
        val latest = (o["latest"] as? JsonObject)?.let(Releases::fromJson)?.let {
            when (origin) {
                "true" -> it
                null -> it.copy(apkSize = null, apkDigest = null)
                else -> null
            }
        }
        _state.update { it.withLatest(latest) }
    }

    private fun save() {
        val o = buildJsonObject {
            lastAttempt?.let { put("lastAttempt", it) }
            _state.value.latest?.let {
                put("latest", Releases.toJson(it))
                put("latestOfficial", true)
            }
        }
        runCatching {
            file.parentFile?.mkdirs()
            AtomicFiles.write(file, o.toString(), durable = false, move = AtomicFiles.Move.Rename, fallback = AtomicFiles.Fallback.WriteDirect)
        }
    }

    interface Owner {
        val updates: UpdateChecker
    }

    companion object {
        fun of(context: Context): UpdateChecker =
            (context.applicationContext as? Owner)?.updates
                ?: error("Application (${context.applicationContext.javaClass.name}) must implement UpdateChecker.Owner")
        
        private const val PROBE_TIMEOUT_MS = 12_000L

        
        fun defaultClient(): OkHttpClient = NetProxy.shared.client(OkHttpClient.Builder()
            .connectTimeout(5, TimeUnit.SECONDS)
            .readTimeout(8, TimeUnit.SECONDS)
            .callTimeout(10, TimeUnit.SECONDS))
    }
}
