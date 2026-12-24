package com.shlok.ezer.settings

import com.shlok.ezer.data.R
import com.shlok.ezer.i18n.tr

/** The provider name shown to the user, with the nickname or the Cloudflare account when there is one. */
fun providerLabel(p: Provider): String {
    val base = if (p.signIn == ProviderStore.OPENROUTER_SIGN_IN) tr(R.string.signin_openrouter_name, p.name) else p.name
    p.nickname?.let { return tr(R.string.provider_name_with_note, base, it) }
    if (p.name == "Cloudflare Workers AI" && p.baseUrl.contains("/accounts/")) {
        val acc = p.baseUrl.substringAfter("/accounts/").substringBefore("/").trim()
        if (acc.isNotEmpty() && !acc.contains("{")) {
            val shortId = if (acc.length >= 8) "${acc.take(4)}…${acc.takeLast(4)}" else acc
            return tr(R.string.provider_name_with_note, base, shortId)
        }
    }
    return base
}
