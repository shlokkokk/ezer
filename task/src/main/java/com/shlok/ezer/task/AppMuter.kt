package com.shlok.ezer.task

import com.shlok.ezer.cap.phone.shell.AppAudioKey
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

class AppMuter(
    private val audio: AudioMute,
    
    private val mutable: (packageName: String) -> Boolean,
    
    private val onMainScreen: (packageName: String, user: Int?) -> Boolean,
    
    private val failed: (packageName: String) -> Unit,
    
    private val audible: (displayId: Int, keys: Set<String>) -> Set<String>? = { _, _ -> null },
) {
    
    private val muted = HashSet<String>()

    
    private val early = HashSet<String>()

    
    private val unmuted = HashSet<String>()

    
    private val forced = HashSet<String>()

    
    private var heardBefore: Set<String> = emptySet()

    
    private val loud = HashSet<String>()

    
    private val shaped = HashSet<String>()

    
    private val warned = HashSet<String>()

    private val _silenced = MutableStateFlow<Set<String>>(emptySet())

    
    val silenced: StateFlow<Set<String>> = _silenced.asStateFlow()

    
    private val _userUnmuted = MutableStateFlow<Set<String>>(emptySet())
    val userUnmuted: StateFlow<Set<String>> = _userUnmuted.asStateFlow()

    @Synchronized
    fun beforeOpen(packageName: String, user: Int?) {
        val key = AppAudioKey.of(packageName, user)
        if (key in muted || key in unmuted || !wanted(packageName) || onMainScreen(packageName, user)) return
        if (audio.mute(key)) {
            muted += key
            early += key
            publish()
        }
    }

    @Synchronized
    fun opened(packageName: String, user: Int?) {
        val key = AppAudioKey.of(packageName, user)
        early -= key
        if (key in muted || key in unmuted || !wanted(packageName)) return
        if (onMainScreen(packageName, user) || !audio.mute(key)) {
            failed(packageName)
            return
        }
        muted += key
        publish()
    }

    @Synchronized
    fun notOpened(packageName: String, user: Int?) {
        val key = AppAudioKey.of(packageName, user)
        if (!early.remove(key)) return
        if (audio.restore(key)) forget(key)
    }

    
    @Synchronized
    fun release(packageName: String, user: Int?): Boolean {
        val key = AppAudioKey.of(packageName, user)
        early -= key
        if (!audio.restore(key, force = true)) return false
        forget(key)
        forced -= key
        return true
    }

    
    @Synchronized
    fun releaseShownOnMain() {
        (muted - forced).forEach { key ->
            val (pkg, user) = AppAudioKey.parse(key) ?: return@forEach
            if (onMainScreen(pkg, user) && audio.restore(key, force = true)) {
                forget(key)
                early -= key
            }
        }
    }

    
    @Synchronized
    fun unmute(packageName: String, user: Int?): Boolean {
        val key = AppAudioKey.of(packageName, user)
        if (!audio.restore(key, force = true)) return false
        early -= key
        forget(key)
        forced -= key
        unmuted += key
        _userUnmuted.value = unmuted.toSet()
        return true
    }

    
    @Synchronized
    fun muteAgain(packageName: String, user: Int?): Boolean {
        val key = AppAudioKey.of(packageName, user)
        if (!audio.mute(key)) return false
        early -= key
        unmuted -= key
        muted += key
        forced += key
        loud -= key
        _userUnmuted.value = unmuted.toSet()
        publish()
        return true
    }

    
    fun check(displayId: Int) {
        val keys = synchronized(this) { muted.toSet() }
        val heard = audible(displayId, keys) ?: return
        val newcomers = synchronized(this) { heard - muted - heardBefore }
        newcomers.forEach { key -> AppAudioKey.parse(key)?.let { (pkg, user) -> opened(pkg, user) } }
        synchronized(this) {
            val confirmed = HashSet<String>()
            for (key in heard) {
                if (key !in muted) continue
                val pkg = AppAudioKey.parse(key)?.first ?: continue
                val twice = key in heardBefore
                if (twice) confirmed += key
                when {
                    key in shaped -> {
                        audio.silence(key)
                        if (twice) warn(key, pkg)
                    }
                    twice -> {
                        shaped += key
                        if (!audio.silence(key)) warn(key, pkg)
                    }
                }
            }
            loud.clear()
            loud += confirmed
            heardBefore = heard
            publish()
        }
    }

    private fun warn(key: String, packageName: String) {
        if (warned.add(key)) failed(packageName)
    }

    
    private fun forget(key: String) {
        muted -= key
        loud -= key
        shaped -= key
        publish()
    }

    private fun publish() {
        _silenced.value = muted - loud
    }

    private fun wanted(packageName: String) = mutable(packageName)
}
