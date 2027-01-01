package com.shlok.ezer.about

import com.shlok.ezer.diag.EzerLog
import com.shlok.ezer.download.DownloadPhase
import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.withContext

class AutomaticUpdates(context: Context, private val updater: ApkUpdater) {
    private val app = context.applicationContext
    private val connectivity = context.getSystemService(ConnectivityManager::class.java)
    private val prefs = context.getSharedPreferences("automatic-updates", Context.MODE_PRIVATE)
    private val _enabled = MutableStateFlow(prefs.getBoolean("enabled", true))
    val enabled = _enabled.asStateFlow()
    private val _ready = MutableStateFlow<ReleaseInfo?>(null)
    val ready = _ready.asStateFlow()
    /** The owner deleted this download. It does not come back by itself, also not after a restart. */
    private var refusedUrl: String?
        get() = prefs.getString("refusedUrl", null)
        set(value) = prefs.edit().putString("refusedUrl", value).apply()
    /** Already told on the page that is open now. */
    private var seenUrl: String? = null
    private val question = DataQuestion(prefs)
    private val _onData = MutableStateFlow<ReleaseInfo?>(null)

    /** An update that waits for free Wi-Fi while the phone is on mobile data: the owner may take it now. */
    val onData = _onData.asStateFlow()

    fun setEnabled(enabled: Boolean) {
        prefs.edit().putBoolean("enabled", enabled).apply()
        _enabled.value = enabled
        UpdateJob.keep(app, enabled)
        if (!enabled) {
            _ready.value = null
            _onData.value = null
        }
    }

    /** The question is answered or has gone by. [no]: not for this version any more. Wi-Fi still brings the update. */
    fun dataAnswered(release: ReleaseInfo, no: Boolean) {
        question.asked(release)
        if (no) question.saidNo(release)
        _onData.value = null
    }


    fun willFetch(release: ReleaseInfo): Boolean = enabled.value && release.apkUrl != null && release.apkUrl != refusedUrl && updater.refusal(release) == null

    /** The note that it is ready was seen. */
    fun seen(release: ReleaseInfo) {
        seenUrl = release.apkUrl
        if (_ready.value?.apkUrl == seenUrl) _ready.value = null
    }

    /** The owner does not want this file, or it was a wrong one. */
    fun dismiss(release: ReleaseInfo) {
        refusedUrl = release.apkUrl
        seen(release)
    }

    /** The owner asks for it after all. */
    fun wanted(release: ReleaseInfo) {
        if (refusedUrl == release.apkUrl) refusedUrl = null
        prefs.edit().remove("told").apply()
    }

    /** With every start of the app, because a new version or a cleared job list may have lost it. */
    fun planAhead() = UpdateJob.keep(app, enabled.value)

    /** Looks for an update and fetches it while nobody has the app open. Ends when there is nothing left to do here. */
    internal suspend fun inBackground(updates: UpdateChecker) {
        if (!enabled.value) return
        updates.autoCheck()
        val release = updates.state.value.update ?: return
        if (!willFetch(release)) return
        val net = freeNetwork()
        if (net != null) withContext(Dispatchers.IO) { updater.download(release, net) }
        // Android goes on alone and calls when it is done. What the app fetches itself is waited for.
        while (updater.inApp && updater.state(release).phase == DownloadPhase.Downloading) delay(1000)
        tellReady(release)
    }

    /** The download is over: a good one is told, unless the owner is looking at the app, which says it itself. */
    internal suspend fun tellReady(release: ReleaseInfo) = withContext(Dispatchers.IO) {
        if (!updater.checked(release) || prefs.getString("told", null) == release.apkUrl) return@withContext
        if (enabled.value && UpdateNotice.onScreen()) return@withContext
        if (UpdateNotice.show(app, release)) prefs.edit().putString("told", release.apkUrl).apply()
    }

    suspend fun watch(updates: StateFlow<UpdateState>) {
        combine(enabled, updates, freeNetworks()) { on, state, free ->
            state.update?.takeIf { on && it.apkUrl != null } to free
        }.distinctUntilChanged().collectLatest { (release, free) ->
            if (_ready.value?.apkUrl != release?.apkUrl) _ready.value = null
            _onData.value = null
            if (release == null || release.apkUrl == refusedUrl) return@collectLatest
            try {
                if (free != null) {
                    withContext(Dispatchers.IO) { updater.download(release, free) }
                }
                while (true) {
                    when (withContext(Dispatchers.IO) { updater.state(release).phase }) {
                        DownloadPhase.Ready -> {
                            if (enabled.value && release.apkUrl != seenUrl && withContext(Dispatchers.IO) { updater.checked(release) }) _ready.value = release
                            break
                        }
                        DownloadPhase.Downloading, DownloadPhase.Paused -> delay(1000)
                        DownloadPhase.Idle, DownloadPhase.Failed -> {
                            if (free == null && network() != UpdateNetwork.Free && willFetch(release) && question.mayAsk(release)) _onData.value = release
                            break
                        }
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                EzerLog.w("EzerAutoUpdate", "Could not download update ${release.version}", e)
            }
        }
    }

    fun network(): UpdateNetwork {
        val active = connectivity.activeNetwork ?: return UpdateNetwork.Free
        if (!connectivity.isActiveNetworkMetered) return UpdateNetwork.Free
        val mobile = connectivity.getNetworkCapabilities(active)?.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) == true
        return if (mobile) UpdateNetwork.MobileData else UpdateNetwork.Limited
    }

    fun networks() = callbackFlow {
        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onCapabilitiesChanged(network: Network, capabilities: NetworkCapabilities) {
                trySend(network())
            }

            override fun onLost(network: Network) {
                trySend(network())
            }
        }
        connectivity.registerDefaultNetworkCallback(callback)
        trySend(network())
        awaitClose { connectivity.unregisterNetworkCallback(callback) }
    }.distinctUntilChanged()

    private fun freeNetwork(): Network? = connectivity.activeNetwork?.takeIf { connectivity.getNetworkCapabilities(it)?.isFree() == true }

    private fun freeNetworks() = callbackFlow<Network?> {
        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onCapabilitiesChanged(network: Network, capabilities: NetworkCapabilities) {
                trySend(network.takeIf { capabilities.isFree() })
            }

            override fun onLost(network: Network) {
                trySend(freeNetwork())
            }
        }
        connectivity.registerDefaultNetworkCallback(callback)
        trySend(freeNetwork())
        awaitClose { connectivity.unregisterNetworkCallback(callback) }
    }.distinctUntilChanged()

    /** Wi-Fi or a cable, also through a VPN, which names what is below it. A hotspot is somebody's mobile data. */
    private fun NetworkCapabilities.isFree(): Boolean =
        hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED) && !hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR)

    interface Owner {
        val automaticUpdates: AutomaticUpdates
    }

    companion object {
        fun of(context: Context): AutomaticUpdates = (context.applicationContext as? Owner)?.automaticUpdates
            ?: error("the Application (${context.applicationContext.javaClass.name}) must implement AutomaticUpdates.Owner")
    }
}
