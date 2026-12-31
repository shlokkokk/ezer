package com.shlok.ezer.core.engine.model

import kotlinx.serialization.SerializationException
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/** A sign-in with ChatGPT, saved in place of a key. After signing out the account stays known, but no token. */
@Serializable
data class ChatGptSession(
    val clientId: String, val sub: String, val email: String = "", val accessToken: String = "", val refreshToken: String = "", val idToken: String = "",
    val expiresAtMs: Long = 0, val scopes: List<String> = emptyList(),
) {
    val signedIn: Boolean get() = accessToken.isNotEmpty() || refreshToken.isNotEmpty()

    /** May use the quota of the user's plan. */
    val planUsage: Boolean get() = ChatGptAuth.PLAN_SCOPE in scopes

    fun signedOut(): ChatGptSession = copy(accessToken = "", refreshToken = "", idToken = "", expiresAtMs = 0)
    fun toJson(): String = saved.encodeToString(this)

    /** Without the tokens, so that no log can hold them. */
    override fun toString() = "ChatGptSession(sub=$sub, signedIn=$signedIn, expiresAtMs=$expiresAtMs, scopes=$scopes)"

    companion object {
        fun fromJson(text: String?): ChatGptSession? = read(text)
    }
}

/** A sign-in with another account, saved in the same way. */
@Serializable
data class AccountSession(
    val provider: String, val accountId: String = "", val label: String = "", val accessToken: String = "", val refreshToken: String = "", val expiresAtMs: Long = 0,
    val scopes: List<String> = emptyList(), val apiBase: String = "", val clientId: String = "", val issuer: String = "", val tokenUrl: String = "",
) {
    val signedIn: Boolean get() = accessToken.isNotEmpty() || refreshToken.isNotEmpty()

    fun signedOut(): AccountSession = copy(accessToken = "", refreshToken = "", expiresAtMs = 0)
    fun toJson(): String = saved.encodeToString(this)
    override fun toString() = "AccountSession(provider=$provider, accountId=$accountId, signedIn=$signedIn, expiresAtMs=$expiresAtMs, scopes=$scopes)"

    companion object {
        fun fromJson(text: String?): AccountSession? = read(text)
    }
}

private val saved = Json { ignoreUnknownKeys = true }

/** Null for an ordinary key, which stands in the same place. */
private inline fun <reified T> read(text: String?): T? = try {
    text?.takeIf { it.trimStart().startsWith("{") }?.let { saved.decodeFromString<T>(it) }
} catch (e: SerializationException) {
    null
} catch (e: IllegalArgumentException) {
    null
}
