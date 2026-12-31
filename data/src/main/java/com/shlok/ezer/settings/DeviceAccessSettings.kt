package com.shlok.ezer.settings

import com.shlok.ezer.core.engine.device.PhoneAccessEngine
import android.content.Context
import com.shlok.ezer.core.device.CredentialKind
import com.shlok.ezer.core.device.DeviceAccessStore
import com.shlok.ezer.core.device.DeviceCredential
import com.shlok.ezer.core.engine.workspace.FileSaver as AtomicFiles
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.io.File
import java.util.UUID

data class DeviceAccessConfig(val enabled: Boolean = true,
    val virtualDisplayWhileLocked: Boolean = true,
    val kind: CredentialKind? = null, val blocked: Boolean = false, val localBlocked: Boolean = false,
    val revision: String = "")

class DeviceAccessSettings(private val dir: File, private val cipher: KeyCipher) : DeviceAccessStore {
    interface Owner {
        val deviceAccessSettings: DeviceAccessSettings
    }

    companion object {
        fun ofOrNull(context: Context): DeviceAccessSettings? =
            (context.applicationContext as? Owner)?.deviceAccessSettings

        fun of(context: Context): DeviceAccessSettings = ofOrNull(context)
            ?: error("the Application (${context.applicationContext.javaClass.name}) must implement DeviceAccessSettings.Owner")
    }
    private val file = File(dir, "device-access.bin")
    private val mutable = MutableStateFlow(runCatching { read()?.let(::configOf) ?: DeviceAccessConfig() }.getOrNull() ?: DeviceAccessConfig(enabled = false, virtualDisplayWhileLocked = false))
    val config = mutable.asStateFlow()
    override val enabled get() = config.value.enabled
    override val localEnabled get() = config.value.enabled
    override val credentialConfigured get() = config.value.kind != null
    override val attemptBlocked get() = config.value.blocked

    @Synchronized fun setEnabled(on: Boolean) {
        try { update(config.value.copy(enabled = on)) }
        catch (e: Exception) {
            if (!on) { mutable.value = config.value.copy(enabled = false); file.delete() }
            throw e
        }
    }

    @Synchronized fun setVirtualDisplayWhileLocked(on: Boolean) {
        update(config.value.copy(virtualDisplayWhileLocked = on))
    }

    @Synchronized fun setCredential(kind: CredentialKind, value: String) {
        val chars = value.toCharArray()
        try { require(PhoneAccessEngine.isValidCredential(kind, chars)) { "Unsupported credential format" } } finally { chars.fill('\u0000') }
        save(config.value.copy(kind = kind, blocked = false, localBlocked = false, revision = UUID.randomUUID().toString()), value)
    }

    @Synchronized fun clearCredential() { save(config.value.copy(kind = null, blocked = false, localBlocked = false, revision = ""), null) }

    @Synchronized override fun credential(): DeviceCredential? = runCatching {
        val o = read() ?: return null
        val c = configOf(o)
        if (c != config.value) return null
        c.kind?.let { DeviceCredential(it, (o.getValue("credential") as JsonPrimitive).content.toCharArray(), c.revision) }
    }.getOrNull()

    @Synchronized override fun beginAttempt(credential: DeviceCredential): Boolean {
        if (!enabled || attemptBlocked || config.value.revision != credential.revision || config.value.kind != credential.kind) return false
        update(config.value.copy(blocked = true))
        return true
    }

    
    @Synchronized override fun releaseAttempt(local: Boolean) {
        update(if (local) config.value.copy(localBlocked = false) else config.value.copy(blocked = false))
    }

    
    @Synchronized override fun beginLocalAttempt(): Boolean {
        if (!localEnabled || config.value.localBlocked || config.value.kind == null) return false
        update(config.value.copy(localBlocked = true))
        return true
    }

    @Synchronized override fun completeAttempt(credential: DeviceCredential) {
        if (config.value.revision == credential.revision) update(config.value.copy(blocked = false, localBlocked = false))
    }

    private fun read(): JsonObject? {
        if (!file.isFile) return null
        val bytes = cipher.decrypt(file.readBytes())
        return try { Json.parseToJsonElement(bytes.toString(Charsets.UTF_8)) as JsonObject } finally { bytes.fill(0) }
    }

    private fun configOf(o: JsonObject): DeviceAccessConfig {
        val kind = (o["kind"] as? JsonPrimitive)?.content?.let(CredentialKind::valueOf)
        val value = (o["credential"] as? JsonPrimitive)?.content
        val chars = value?.toCharArray()
        try { check(kind == null && value == null || kind != null && chars != null && PhoneAccessEngine.isValidCredential(kind, chars)) }
        finally { chars?.fill('\u0000') }
        val revision = (o["revision"] as? JsonPrimitive)?.content.orEmpty()
        check(kind == null || revision.isNotEmpty())
        fun flag(key: String) = (o[key] as? JsonPrimitive)?.booleanOrNull == true
        val enabled = (o["unlock"] as? JsonPrimitive)?.booleanOrNull ?: (flag("enabled") || flag("local_enabled") || kind != null)
        val vdlRaw = (o["virtual_display_while_locked"] as? JsonPrimitive)?.booleanOrNull
        val vdlMigrated = (o["vdl_migrated"] as? JsonPrimitive)?.booleanOrNull == true
        return DeviceAccessConfig(enabled = enabled,
            virtualDisplayWhileLocked = !vdlMigrated || vdlRaw != false,
            kind = kind,
            blocked = (o["blocked"] as? JsonPrimitive)?.booleanOrNull == true,
            localBlocked = (o["local_blocked"] as? JsonPrimitive)?.booleanOrNull == true, revision = revision)
    }

    private fun update(config: DeviceAccessConfig) {
        val c = credential()
        try {
            check(config.kind == null || c != null) { "Credential unavailable; configure it again on the phone" }
            save(config, c?.let { String(it.value) })
        } finally { c?.close() }
    }

    private fun save(config: DeviceAccessConfig, value: String?) {
        val bytes = buildJsonObject {
            put("unlock", config.enabled)
            put("virtual_display_while_locked", config.virtualDisplayWhileLocked)
            put("vdl_migrated", true)
            put("blocked", config.blocked); put("local_blocked", config.localBlocked); put("revision", config.revision)
            config.kind?.let { put("kind", it.name); put("credential", value) }
        }.toString().toByteArray(Charsets.UTF_8)
        dir.mkdirs()
        val tmp = File(dir, file.name + ".tmp")
        try {
            AtomicFiles.write(file, cipher.encrypt(bytes), durable = false, temp = tmp)
            mutable.value = config
        } finally { bytes.fill(0); tmp.delete() }
    }
}
