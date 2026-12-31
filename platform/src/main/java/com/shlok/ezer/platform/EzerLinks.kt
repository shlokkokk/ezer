package com.shlok.ezer.platform

import java.net.URLEncoder

object EzerLinks {
    const val REPO = "https://github.com/shlokkokk/Ezer"
    const val REPO_LABEL = "github.com/shlokkokk/Ezer"
    const val README = "$REPO#readme"
    const val RELEASES = "$REPO/releases"
    const val NEW_ISSUE = "$REPO/issues/new"
    const val X = "https://x.com/shlokkokk"
    const val X_HANDLE = "@shlokkokk"
    
    const val LATEST_RELEASE_API = "https://api.github.com/repos/shlokkokk/Ezer/releases/latest"

    
    data class Device(
        val manufacturer: String,
        val model: String,
        val androidRelease: String,
        val sdk: Int,
        val versionName: String,
        val build: String,
    )

    
    const val BUG_TEMPLATE = "bug_report.yml"

    
    fun issueFields(d: Device): Map<String, String> {
        return linkedMapOf(
            "ezer-version" to "${d.versionName} (${d.build})",
            "model" to com.shlok.ezer.core.engine.device.PhoneIdentityResolver.modelName(d.manufacturer, d.model),
            "system" to "${d.androidRelease} (SDK ${d.sdk})",
        )
    }

    
    fun issueUrl(d: Device): String =
        "$NEW_ISSUE?template=$BUG_TEMPLATE&" + issueFields(d).entries.joinToString("&") { (k, v) -> "$k=${encode(v)}" }

    private fun encode(s: String): String = URLEncoder.encode(s, "UTF-8").replace("+", "%20")
}
