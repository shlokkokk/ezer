package com.shlok.ezer.about.ui

import com.shlok.ezer.diag.EzerLog
import com.shlok.ezer.about.CheckStatus
import com.shlok.ezer.platform.EzerLinks
import com.shlok.ezer.about.UpdateState
import com.shlok.ezer.strings.S
import com.shlok.ezer.strings.about
import com.shlok.ezer.strings.design

object AboutCopy {
    val TITLE: String get() = S.design.settingsAbout
    val TAGLINE: String get() = S.about.tagline
    const val BETA = "Beta"

    val CHECK: String get() = S.design.aboutCheck
    val UP_TO_DATE: String get() = S.about.upToDate
    val UP_TO_DATE_TOAST: String get() = S.about.upToDateToast
    val OFFLINE: String get() = S.about.offline
    val OFFLINE_TOAST: String get() = S.about.offlineToast
    val CHANGELOG: String get() = S.about.changelog
    val CHANGELOG_EMPTY: String get() = S.about.changelogEmpty
    val CHANGELOG_ALL: String get() = S.about.changelogAll

    val FEEDBACK: String get() = S.about.feedback
    val FEEDBACK_SHEET_SUB: String get() = S.about.feedbackSheetSub
    val FEEDBACK_GITHUB: String get() = S.about.feedbackGithub
    val FEEDBACK_GITHUB_SUB: String get() = S.about.feedbackGithubSub


    val FOLLOW: String get() = S.about.follow

    val DIAGNOSTICS: String get() = S.design.diagnosticsCopy
    val DIAGNOSTICS_SUB: String get() = S.about.diagnosticsCopySub
    val DIAGNOSTICS_TITLE: String get() = S.about.diagnosticsTitle
    val DIAGNOSTICS_NOTE: String get() = S.about.diagnosticsNote
    val DIAGNOSTICS_COPY: String get() = S.about.diagnosticsCopyButton
    val DIAGNOSTICS_SHARE: String get() = S.about.diagnosticsShare
    val DIAGNOSTICS_COPIED: String get() = S.design.diagnosticsCopied
    val FULL_LOG: String get() = S.about.fullLog
    val FULL_LOG_SUB: String get() = S.about.fullLogSub
    val DIAGNOSTICS_LOG_SHARE: String get() = S.about.diagnosticsLogShare
    val DIAGNOSTICS_LOG_NOTE: String get() = if (EzerLog.detailed) S.about.diagnosticsLogNoteTest else S.about.diagnosticsLogNote
    val DIAGNOSTICS_LOG_FAILED: String get() = S.about.diagnosticsLogFailed
    val DIAGNOSTICS_LOADING: String get() = S.about.diagnosticsLoading

    val REPO: String get() = S.about.repo
    val GUIDE: String get() = S.about.guide

    val DATA_NOTE: String get() = S.about.dataNote
    val LICENSE_LINK: String get() = S.about.licenseLink
    val AUTHOR: String get() = S.about.author
    val LICENSE_TITLE: String get() = S.about.licenseTitle

    val UPDATE_DOWNLOAD: String get() = S.about.updateDownload
    val UPDATE_LATER: String get() = S.about.updateLater

    fun version(versionName: String): String = S.about.version(version = versionName)

    fun buildLabel(build: String): String = S.about.build(build = build)

    fun available(version: String): String = S.about.available(version = version)
    fun updateTitle(version: String): String = S.about.updateTitle(version = version)

    
    fun updateSub(current: String, beta: Boolean, date: String?): String =
        S.about.current(version = current + if (beta) " $BETA" else "") + (date?.let { S.about.releasedOn(date = it) } ?: "")

    
    data class CheckValue(val text: String?, val dot: Boolean = false, val spinner: Boolean = false, val highlight: Boolean = false)

    fun checkValue(s: UpdateState): CheckValue = when {
        s.status == CheckStatus.Checking -> CheckValue(null, spinner = true)
        s.update != null -> CheckValue(available(s.update.version), dot = true, highlight = true)
        s.status == CheckStatus.Failed -> CheckValue(OFFLINE)
        s.latest != null -> CheckValue(UP_TO_DATE)
        else -> CheckValue(null)
    }

    
    fun settingsValue(updateVersion: String?, versionName: String): CheckValue =
        if (updateVersion != null) CheckValue(available(updateVersion), dot = true, highlight = true)
        else CheckValue(versionName.takeIf { it.isNotEmpty() })

}
