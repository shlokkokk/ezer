package com.shlok.ezer.settings

import android.content.Context
import android.content.SharedPreferences
import com.shlok.ezer.core.device.shell.A11yLoss
import com.shlok.ezer.core.device.shell.A11yLossRecord
import com.shlok.ezer.core.device.shell.RecoveryCapability
import com.shlok.ezer.core.device.shell.RecoveryConsent
import com.shlok.ezer.core.device.shell.RecoveryConsentStore
import com.shlok.ezer.core.device.shell.RestoreOutcome
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

class RecoverySettings(private val prefs: SharedPreferences) : RecoveryConsentStore, com.shlok.ezer.cap.phone.setup.RecoveryAccess {
    private val _consent = MutableStateFlow(read())
    override val consent: StateFlow<RecoveryConsent> = _consent.asStateFlow()

    private val _lastRestore = MutableStateFlow(readOutcome())
    override val lastRestore: StateFlow<RestoreOutcome?> = _lastRestore.asStateFlow()

    private val _lastA11yLoss = MutableStateFlow(readLoss())
    
    override val lastA11yLoss: StateFlow<A11yLossRecord?> = _lastA11yLoss.asStateFlow()

    
    override var accessibilitySeen: Boolean
        get() = prefs.getBoolean(A11Y_SEEN, false)
        set(v) { if (v != accessibilitySeen) prefs.edit().putBoolean(A11Y_SEEN, v).apply() }

    override fun recordA11yLoss(record: A11yLossRecord) {
        prefs.edit().putString(A11Y_LOSS, record.loss.name).putLong(A11Y_LOSS_AT, record.atMs).apply()
        _lastA11yLoss.value = record
    }

    private fun readLoss(): A11yLossRecord? {
        val loss = prefs.getString(A11Y_LOSS, null)?.let { n -> A11yLoss.entries.firstOrNull { it.name == n } } ?: return null
        return A11yLossRecord(loss, prefs.getLong(A11Y_LOSS_AT, 0))
    }

    @Synchronized override fun save(consent: RecoveryConsent) {
        val restore = RecoveryCapability.RestoreAfterReboot
        val restoreChanged = consent.isApplied(restore) != _consent.value.isApplied(restore)
        prefs.edit().apply {
            for ((c, key) in KEYS) {
                putBoolean(key, consent.isApplied(c))
                putBoolean(key + DECLINED, !consent.wants(c))
            }
            if (restoreChanged) remove(LAST_RESTORE)
        }.commit()
        _consent.value = consent
        if (restoreChanged) _lastRestore.value = null
    }

    override fun recordRestore(outcome: RestoreOutcome) {
        prefs.edit().putString(LAST_RESTORE, outcome.name).commit()
        _lastRestore.value = outcome
    }

    private fun read() = RecoveryConsent(
        applied = KEYS.filter { (_, key) -> prefs.getBoolean(key, false) }.keys,
        declined = emptySet(),
    )

    private fun readOutcome(): RestoreOutcome? =
        prefs.getString(LAST_RESTORE, null)?.let { n -> RestoreOutcome.entries.firstOrNull { it.name == n } }

    companion object {
        private const val PREFS = "builtin_shell_recovery"
        private val KEYS = mapOf(
            RecoveryCapability.Accessibility to "accessibility",
            RecoveryCapability.BatteryWhitelist to "battery_whitelist",
            RecoveryCapability.RestoreAfterReboot to "restore_after_reboot",
            RecoveryCapability.AutoWirelessDebugging to "auto_wireless_debugging",
        )
        private const val DECLINED = "_declined"
        private const val LAST_RESTORE = "last_restore"
        private const val A11Y_SEEN = "a11y_seen"
        private const val A11Y_LOSS = "a11y_loss"
        private const val A11Y_LOSS_AT = "a11y_loss_at"

        
        fun prefs(context: Context): SharedPreferences = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    }
}
