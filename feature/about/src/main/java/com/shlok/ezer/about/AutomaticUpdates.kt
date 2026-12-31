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
    private val connectivity = context.getSystemService(ConnectivityManager::class.java)
    private val prefs = context.getSharedPreferences("automatic-updates", Context.MODE_PRIVATE)
    private val _enabled = MutableStateFlow(prefs.getBoolean("enabled", true))
    val enabled = _enabled.asStateFlow()
    private val _ready = MutableStateFlow<ReleaseInfo?>(null)
    val ready = _ready.asStateFlow()
    private var dismissedUrl: String? = null
    private val question = DataQuestion(prefs)
    private val _onData = MutableStateFlow<ReleaseInfo?>(null)

    /** An update that waits for free Wi-Fi while the phone is on mobile data: the owner may take it now. */
    val onData = _onData.asStateFlow()

    fun setEnabled(enabled: Boolean) {
        prefs.edit().putBoolean("enabled", enabled).apply()
        _enabled.value = enabled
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

    
    fun willFetch(release: ReleaseInfo): Boolean = enabled.value && release.apkUrl != dismissedUrl && updater.refusal(release) == null

    fun dismiss(release: ReleaseInfo) {
        dismissedUrl = release.apkUrl
        if (_ready.value?.apkUrl == dismissedUrl) _ready.value = null
    }

    suspend fun watch(updates: StateFlow<UpdateState>) {
        combine(enabled, updates, wifiNetworks()) { on, state, wifi ->
            state.update?.takeIf { on && it.apkUrl != null } to wifi
        }.distinctUntilChanged().collectLatest { (release, wifi) ->
            if (_ready.value?.apkUrl != release?.apkUrl) _ready.value = null
            _onData.value = null
            if (release == null || release.apkUrl == dismissedUrl) return@collectLatest
            try {
                if (wifi != null) {
                    withContext(Dispatchers.IO) { updater.download(release, wifi) }
                }
                while (true) {
                    when (withContext(Dispatchers.IO) { updater.state(release).phase }) {
                        DownloadPhase.Ready -> {
                            if (enabled.value && release.apkUrl != dismissedUrl) _ready.value = release
                            break
                        }
                        DownloadPhase.Downloading, DownloadPhase.Paused -> delay(1000)
                        DownloadPhase.Idle, DownloadPhase.Failed -> {
                            if (wifi == null && network() != UpdateNetwork.Free && willFetch(release) && question.mayAsk(release)) _onData.value = release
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

    private fun wifiNetworks() = callbackFlow<Network?> {
        fun activeWifi(): Network? = connectivity.activeNetwork?.takeIf {
            connectivity.getNetworkCapabilities(it)?.isFreeWifi() == true
        }
        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onCapabilitiesChanged(network: Network, capabilities: NetworkCapabilities) {
                trySend(network.takeIf { capabilities.isFreeWifi() })
            }

            override fun onLost(network: Network) {
                trySend(activeWifi())
            }
        }
        connectivity.registerDefaultNetworkCallback(callback)
        trySend(activeWifi())
        awaitClose { connectivity.unregisterNetworkCallback(callback) }
    }.distinctUntilChanged()

    private fun NetworkCapabilities.isFreeWifi(): Boolean =
        hasTransport(NetworkCapabilities.TRANSPORT_WIFI) && hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN) &&
            hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED) // A hotspot is somebody's mobile data.

    interface Owner {
        val automaticUpdates: AutomaticUpdates
    }

    companion object {
        fun of(context: Context): AutomaticUpdates = (context.applicationContext as? Owner)?.automaticUpdates
            ?: error("the Application (${context.applicationContext.javaClass.name}) must implement AutomaticUpdates.Owner")
    }
}
