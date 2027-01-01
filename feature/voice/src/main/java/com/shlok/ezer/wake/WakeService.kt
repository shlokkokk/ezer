package com.shlok.ezer.wake

import android.Manifest
import android.app.KeyguardManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.media.AudioManager
import android.media.AudioRecordingConfiguration
import android.os.BatteryManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import com.shlok.ezer.assist.EzerVoiceInteractionService
import com.shlok.ezer.assistant.AssistantRole
import com.shlok.ezer.assistant.AssistantSession
import com.shlok.ezer.assistant.LockedWords
import com.shlok.ezer.core.voice.VoicePrint
import com.shlok.ezer.core.voice.WakePhrase
import com.shlok.ezer.core.voice.WakeRules
import com.shlok.ezer.core.voice.WakeSituation
import com.shlok.ezer.core.voice.WakeState
import com.shlok.ezer.core.voice.WakeWhen
import com.shlok.ezer.diag.EzerLog
import com.shlok.ezer.platform.AppLaunch
import com.shlok.ezer.platform.enterForeground
import com.shlok.ezer.settings.WakePrefs
import com.shlok.ezer.strings.S
import com.shlok.ezer.strings.voice
import com.shlok.ezer.voice.VoicePlayback
import com.shlok.ezer.voice.VoicePlayer
import com.shlok.ezer.voice.wake.WakeEar
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * Listens for the wake-up phrase while [WakeRules] allow it. Android starts a microphone service from the background only for
 * the app that is the assistant, so this is offered only then. It starts again by itself after a restart of the phone, when
 * the system connects to [EzerVoiceInteractionService].
 */
class WakeService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val main = Handler(Looper.getMainLooper())
    private val prefs by lazy { WakePrefs.get(this) }
    private val audio by lazy { getSystemService(AudioManager::class.java) }
    private var ear: WakeEar? = null
    private var listeningFor: Pair<String, VoicePrint?>? = null
    private var plugged = false
    private var othersRecord = false
    private var quietUntil = 0L
    private var failures = 0
    private var watching = false
    private var silenced = false

    private val recordings = object : AudioManager.AudioRecordingCallback() {
        override fun onRecordingConfigChanged(configs: List<AudioRecordingConfiguration>) {
            val own = ear?.session
            othersRecord = configs.any { it.clientAudioSessionId != own }
            check()
        }
    }
    private val events = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            when (intent.action) {
                Intent.ACTION_POWER_CONNECTED -> plugged = true
                Intent.ACTION_POWER_DISCONNECTED -> plugged = false
            }
            if (intent.action == Intent.ACTION_USER_PRESENT) LockedWords.take()?.let(EzerVoiceInteractionService::goOn)
            check()
        }
    }
    private val thermal = PowerManager.OnThermalStatusChangedListener { main.post(::check) }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_OFF) prefs.setChoice(WakeWhen.Off)
        val shown = enterForeground(
            NOTIFICATION, ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE, Build.VERSION_CODES.R,
            { EzerLog.w(TAG, "the system did not allow listening", it) },
        ) { notification(state.value) }
        if (!shown) {
            _state.value = WakeState.NoMic
            stopSelf()
            return START_NOT_STICKY
        }
        // Asked again, perhaps from the open app, and then the system gives sound again.
        silenced = false
        watch()
        check()
        // Started again by the assistant service, which may use the microphone. A restart by the system may not.
        return START_NOT_STICKY
    }

    private fun watch() {
        if (watching) return
        watching = true
        val filter = IntentFilter().apply {
            for (a in listOf(Intent.ACTION_POWER_CONNECTED, Intent.ACTION_POWER_DISCONNECTED, Intent.ACTION_USER_PRESENT, Intent.ACTION_SCREEN_OFF,
                Intent.ACTION_SCREEN_ON, PowerManager.ACTION_POWER_SAVE_MODE_CHANGED)) addAction(a)
        }
        registerReceiver(events, filter)
        // Whether the battery is filling up comes later than the cable and stops when it is full, so the cable counts.
        plugged = (registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))?.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) ?: 0) != 0
        othersRecord = audio.activeRecordingConfigurations.isNotEmpty()
        audio.registerAudioRecordingCallback(recordings, main)
        getSystemService(PowerManager::class.java).addThermalStatusListener(mainExecutor, thermal)
        scope.launch { prefs.changes().collect { check() } }
        scope.launch { visible(this@WakeService).collect { open -> if (open && silenced) sync(this@WakeService) else check() } }
        (applicationContext as? VoicePlayer.Owner)?.voicePlayer?.let { player -> scope.launch { player.state.collect { check() } } }
    }

    private fun situation(): WakeSituation {
        val power = getSystemService(PowerManager::class.java)
        val mode = audio.mode
        val speaks = (applicationContext as? VoicePlayer.Owner)?.voicePlayer?.state?.value
        return WakeSituation(
            prefs.choice(),
            micAllowed = checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED,
            isAssistant = AssistantRole.held(this),
            phraseUsable = WakePhrase.usable(prefs.phrase()) && (WakeEar.supported() || prefs.voice() != null),
            appOpen = visible(this).value,
            charging = plugged,
            locked = getSystemService(KeyguardManager::class.java).isKeyguardLocked,
            whileLocked = prefs.whileLocked(),
            batterySaver = power.isPowerSaveMode,
            hot = power.currentThermalStatus >= PowerManager.THERMAL_STATUS_MODERATE,
            micInUse = othersRecord,
            inCall = mode == AudioManager.MODE_IN_CALL || mode == AudioManager.MODE_IN_COMMUNICATION || mode == AudioManager.MODE_RINGTONE,
            ezerSpeaks = speaks is VoicePlayback.Playing || speaks is VoicePlayback.Loading,
            silenced = silenced,
        )
    }

    private fun check() {
        if (!watching) return
        val now = WakeRules.state(situation())
        if (now != state.value) {
            _state.value = now
            runCatching { getSystemService(NotificationManager::class.java).notify(NOTIFICATION, notification(now)) }
        }
        when {
            WakeRules.gone(now) -> { quiet(); stopSelf() }
            now != WakeState.Listening || listeningFor != null && listeningFor != wanted() -> { quiet(); if (now == WakeState.Listening) listen() }
            else -> listen()
        }
    }

    private fun wanted() = prefs.lines() to prefs.voice()

    private fun quiet() {
        ear?.stop()
        ear = null
        listeningFor = null
    }

    private fun listen() {
        if (ear != null) return
        val wait = quietUntil - android.os.SystemClock.elapsedRealtime()
        if (wait > 0) {
            main.removeCallbacks(again)
            main.postDelayed(again, wait)
            return
        }
        val wanted = wanted()
        val keyguard = getSystemService(KeyguardManager::class.java)
        val mine = WakeEar(applicationContext)
        ear = mine
        listeningFor = wanted
        Thread({
            android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_BACKGROUND)
            val end = mine.listen(wanted.first, wanted.second, careful = keyguard::isKeyguardLocked)
            main.post { ended(mine, end) }
        }, "ezer-wake").start()
    }

    private val again = Runnable { check() }
    private val soundAgain = Runnable { silenced = false; check() }

    /** The panel comes up, or it is tried once more: right after the screen turned on the system may still be busy. */
    private fun open(last: Boolean = false) {
        val asked = android.os.SystemClock.elapsedRealtime()
        val taken = EzerVoiceInteractionService.wake()
        main.postDelayed({
            val shown = AssistantSession.shownAt >= asked
            EzerLog.i(TAG, "after the phrase: asked $taken, shown $shown")
            if (!shown && !last) open(last = true)
        }, OPENS_MS)
    }

    /** The phrase was said in a new way. It is kept when a request followed, because then it was no mistake. */
    private fun learnLater(before: VoicePrint?, news: VoicePrint) {
        val asked = android.os.SystemClock.elapsedRealtime()
        main.postDelayed({
            if (AssistantSession.wordsAt < asked || prefs.voice() != before) return@postDelayed
            EzerLog.i(TAG, "learned one more way to say the phrase")
            prefs.setVoice(news)
        }, LEARNS_MS)
    }

    private fun ended(which: WakeEar, end: WakeEar.End) {
        if (ear !== which) return
        ear = null
        listeningFor = null
        when (end) {
            WakeEar.End.Heard -> {
                failures = 0
                pause(AFTER_HEARD_MS)
                lightUp()
                open()
                which.news?.let { learnLater(prefs.voice(), it) }
            }
            WakeEar.End.Stopped -> Unit
            WakeEar.End.Silenced -> {
                EzerLog.w(TAG, "the system hands over silence")
                silenced = true
                main.removeCallbacks(soundAgain)
                main.postDelayed(soundAgain, SILENCED_MS)
            }
            // Another app may hold the microphone without the system telling. Try again, less and less often.
            WakeEar.End.NoMic -> pause((RETRY_MS shl failures++.coerceAtMost(5)))
            WakeEar.End.NoModel -> { _state.value = WakeState.NoPhrase; stopSelf(); return }
        }
        check()
    }

    /** The answer to the phrase must be seen, and the lock screen goes dark again after a few seconds. */
    private fun lightUp() {
        val power = getSystemService(PowerManager::class.java)
        if (power.isInteractive && !getSystemService(KeyguardManager::class.java).isKeyguardLocked) return
        @Suppress("DEPRECATION")
        runCatching { power.newWakeLock(PowerManager.SCREEN_BRIGHT_WAKE_LOCK or PowerManager.ACQUIRE_CAUSES_WAKEUP, "ezer:wake-phrase").acquire(LIGHT_MS) }
            .onFailure { EzerLog.w(TAG, "the screen did not turn on", it) }
    }

    private fun pause(ms: Long) { quietUntil = android.os.SystemClock.elapsedRealtime() + ms }

    private fun notification(state: WakeState): Notification {
        val manager = getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(NotificationChannel(CHANNEL, S.voice.wakeTitle, NotificationManager.IMPORTANCE_MIN).apply { setShowBadge(false) })
        val open = PendingIntent.getActivity(this, NOTIFICATION, AppLaunch.mainPage(this).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), PendingIntent.FLAG_IMMUTABLE)
        val off = PendingIntent.getService(this, NOTIFICATION, Intent(this, WakeService::class.java).setAction(ACTION_OFF), PendingIntent.FLAG_IMMUTABLE)
        return Notification.Builder(this, CHANNEL)
            .setSmallIcon(com.shlok.ezer.design.R.drawable.ic_notification)
            .setContentTitle(if (state == WakeState.Listening) S.voice.wakeSay(phrase = prefs.phrase()) else S.voice.wakePaused)
            .setContentText(WakeCopy.state(state))
            .setContentIntent(open)
            .setOngoing(true)
            .setShowWhen(false)
            .addAction(Notification.Action.Builder(null, S.voice.wakeTurnOff, off).build())
            .build()
    }

    override fun onDestroy() {
        quiet()
        main.removeCallbacksAndMessages(null)
        if (watching) {
            watching = false
            runCatching { unregisterReceiver(events) }
            audio.unregisterAudioRecordingCallback(recordings)
            getSystemService(PowerManager::class.java).removeThermalStatusListener(thermal)
        }
        scope.cancel()
        if (!WakeRules.gone(state.value)) _state.value = WakeState.Off
        super.onDestroy()
    }

    /** Whether a page of the app is on the screen. */
    interface AppVisible { val appVisible: StateFlow<Boolean> }

    companion object {
        private const val TAG = "WakeService"
        private const val CHANNEL = "ezer_wake"
        private const val NOTIFICATION = 90_127
        private const val ACTION_OFF = "com.shlok.ezer.wake.OFF"
        private const val AFTER_HEARD_MS = 3_000L
        private const val RETRY_MS = 2_000L
        private const val LIGHT_MS = 20_000L
        private const val SILENCED_MS = 60_000L
        private const val OPENS_MS = 1_500L
        private const val LEARNS_MS = 60_000L

        private val _state = MutableStateFlow(WakeState.Off)
        val state: StateFlow<WakeState> = _state.asStateFlow()

        private val never = MutableStateFlow(false)
        private fun visible(context: Context): StateFlow<Boolean> = (context.applicationContext as? AppVisible)?.appVisible ?: never

        /** Starts listening when the user turned it on. Safe to call at any time. */
        fun sync(context: Context) {
            val choice = WakePrefs.get(context).choice()
            if (choice == WakeWhen.Off || !AssistantRole.held(context) ||
                context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) return
            runCatching { context.startForegroundService(Intent(context, WakeService::class.java)) }
                .onFailure { EzerLog.w(TAG, "could not start listening", it) }
        }
    }
}
