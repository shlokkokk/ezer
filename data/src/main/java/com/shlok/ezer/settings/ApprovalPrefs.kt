package com.shlok.ezer.settings

import android.content.Context
import android.content.SharedPreferences
import com.shlok.ezer.core.action.ApprovalMode
import com.shlok.ezer.diag.EzerLog
import kotlinx.coroutines.flow.Flow
import java.io.File

/**
 * How often Ezer asks before it acts. Only the user changes it, on a page of Ezer: no tool, no other app and no computer can.
 *
 * [consent] is a file that is never part of a backup. [ApprovalMode.Autonomous] counts only while it is there, so data restored
 * from a backup never makes Ezer ask less than the user agreed to on this phone.
 */
class ApprovalPrefs(private val prefs: SharedPreferences, private val consent: File) {
    /** A preview belongs to one chat. As the setting for everything nothing would ever be done, so it asks instead. */
    fun mode(): ApprovalMode = allowed(ApprovalMode.saved(runCatching { prefs.getString(MODE, null) }.getOrDefault("?")))
        .let { if (it == ApprovalMode.Preview) ApprovalMode.Ask else it }

    /** The mode a chat chose for itself, else the one for everything. */
    fun mode(ofChat: ApprovalMode?): ApprovalMode = ofChat?.let(::allowed) ?: mode()

    fun changes(): Flow<ApprovalMode> = prefs.changesFlow(setOf(MODE), ::mode)

    fun setMode(mode: ApprovalMode) {
        if (mode == ApprovalMode.Autonomous) agree()
        prefs.edit().putString(MODE, mode.name).commit()
    }

    /** The user read what [ApprovalMode.Autonomous] means and chose it. */
    fun agree() {
        runCatching { consent.parentFile?.mkdirs(); consent.writeText("1") }
            .onFailure { EzerLog.w(TAG, "could not note the choice, Ezer keeps asking", it) }
    }

    fun forgetConsent() { consent.delete() }

    private fun allowed(mode: ApprovalMode) = if (mode == ApprovalMode.Autonomous && !consent.isFile) ApprovalMode.Balanced else mode

    companion object {
        private const val TAG = "ApprovalPrefs"
        private const val MODE = "approval_mode"

        fun get(context: Context) = context.applicationContext.let { ApprovalPrefs(FeatureFlags.sharedPrefs(it), File(it.noBackupFilesDir, "approval/autonomous")) }
    }
}
