package com.shlok.ezer.settings

import com.shlok.ezer.strings.S
import com.shlok.ezer.strings.data

/** The provider name shown to the user, with the nickname or the Cloudflare account when there is one. */
fun providerLabel(p: Provider): String {
    val base = if (p.signIn == ProviderStore.OPENROUTER_SIGN_IN) S.data.signinOpenrouterName(provider = p.name) else p.name
    p.nickname?.let { return S.data.providerNameWithNote(provider = base, note = it) }
    if (p.name == "Cloudflare Workers AI" && p.baseUrl.contains("/accounts/")) {
        val acc = p.baseUrl.substringAfter("/accounts/").substringBefore("/").trim()
        if (acc.isNotEmpty() && !acc.contains("{")) {
            val shortId = if (acc.length >= 8) "${acc.take(4)}…${acc.takeLast(4)}" else acc
            return S.data.providerNameWithNote(provider = base, note = shortId)
        }
    }
    return base
}
