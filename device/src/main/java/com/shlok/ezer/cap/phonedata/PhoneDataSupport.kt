package com.shlok.ezer.cap.phonedata

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.Process
import com.shlok.ezer.core.device.shell.ShellCommandRunner
import com.shlok.ezer.shell.IEzerShell
import com.shlok.ezer.core.device.shell.PermissionCommands
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter

internal enum class Access(val permissions: List<String>, val appOps: List<String> = emptyList(), val vendorPermissions: List<String> = emptyList()) {
    Sms(listOf(Manifest.permission.READ_SMS, Manifest.permission.SEND_SMS, Manifest.permission.RECEIVE_SMS), listOf("WRITE_SMS")),
    CallLog(listOf(Manifest.permission.READ_CALL_LOG, Manifest.permission.WRITE_CALL_LOG)),
    Contacts(listOf(Manifest.permission.READ_CONTACTS, Manifest.permission.WRITE_CONTACTS)),
    Calendar(listOf(Manifest.permission.READ_CALENDAR, Manifest.permission.WRITE_CALENDAR)),
    Media(
        if (Build.VERSION.SDK_INT >= 33) listOf("android.permission.READ_MEDIA_IMAGES", "android.permission.READ_MEDIA_VIDEO", "android.permission.READ_MEDIA_AUDIO")
        else listOf(Manifest.permission.READ_EXTERNAL_STORAGE),
        listOf("MANAGE_EXTERNAL_STORAGE"),
    ),
    Location(listOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION, Manifest.permission.ACCESS_BACKGROUND_LOCATION)),
    Usage(emptyList(), listOf("GET_USAGE_STATS"), APP_LIST_PERMISSIONS),
    
    Apps(emptyList(), vendorPermissions = APP_LIST_PERMISSIONS),
    Phone(listOf(Manifest.permission.READ_PHONE_STATE)),
    Settings(listOf(PermissionCommands.WRITE_SECURE_SETTINGS), listOf("WRITE_SETTINGS")),
    Health(HealthData.permissions),
    None(emptyList());
}

internal const val GET_INSTALLED_APPS = "com.android.permission.GET_INSTALLED_APPS"
private val APP_LIST_PERMISSIONS = listOf(GET_INSTALLED_APPS)

internal fun Access.applicablePermissions(defined: (String) -> Boolean): List<String> = permissions + vendorPermissions.filter(defined)

internal fun grantCommands(pkg: String, user: Int, missing: List<String>, appOps: List<String>, opsApplied: Boolean, recheck: Boolean): List<String> {
    val ops = if (appOps.isNotEmpty() && (recheck || !opsApplied)) appOps else emptyList()
    return missing.map { "pm grant --user $user $pkg $it" } + ops.map { "appops set --user $user $pkg $it allow" }
}

internal fun <T> requireOtherApps(installed: List<T>, ownPackage: String, name: (T) -> String): List<T> {
    if (installed.none { name(it) != ownPackage }) throw SecurityException(
        "Android lets Ezer see only itself in the installed-apps list: reading the app list is not allowed " +
            "(some phones have a separate 'read installed apps' permission in Ezer's app permissions).",
    )
    return installed
}

internal class ShellBroker(
    private val context: Context,
    private val runnerOf: () -> ShellCommandRunner?,
    
    val helper: () -> IEzerShell?,
) {
    private val pkg = context.packageName
    val user = Process.myUid() / 100_000
    private val runner get() = runCatching { runnerOf() }.getOrNull()

    
    suspend fun run(command: String): Pair<Int?, String>? {
        currentCoroutineContext().ensureActive()
        val r = runner ?: return null
        val out = try {
            r.exec(PermissionCommands.checked(command))
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            return null
        }
        return PermissionCommands.exitCode(out) to out.lines().filterNot { it.trim().startsWith(PermissionCommands.EXIT_MARK) }.joinToString("\n").trim()
    }

    suspend fun ok(command: String): Boolean = run(command)?.first == 0

    fun has(permission: String) = context.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED

    
    private fun defined(permission: String) = definedPermissions.getOrPut(permission) {
        runCatching { context.packageManager.getPermissionInfo(permission, 0) }.isSuccess
    }

    
    fun permissionsOf(access: Access) = access.applicablePermissions(::defined)

    
    suspend fun ensure(access: Access, recheck: Boolean = false): Boolean {
        val permissions = permissionsOf(access)
        val missing = permissions.filterNot(::has)
        val commands = grantCommands(pkg, user, missing, access.appOps, access in opsApplied, recheck)
        if (commands.isEmpty()) return true
        commands.forEach { run(it) }
        if (access.appOps.isNotEmpty()) opsApplied += access
        return permissions.all(::has)
    }

    
    suspend fun ensureAll(): List<String> {
        Access.entries.forEach { ensure(it, recheck = true) }
        return Access.entries.flatMap(::permissionsOf).distinct().filterNot(::has)
    }

    private companion object {
        val opsApplied = java.util.Collections.synchronizedSet(mutableSetOf<Access>())
        val definedPermissions = java.util.concurrent.ConcurrentHashMap<String, Boolean>()
    }
}

internal fun JsonObject.s(key: String): String? = (this[key] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }
internal fun JsonObject.i(key: String): Int? = (this[key] as? JsonPrimitive)?.intOrNull
internal fun JsonObject.obj(key: String): JsonObject = this[key] as? JsonObject ?: JsonObject(emptyMap())
internal fun JsonObject.limit(default: Int = 50) = (i("limit") ?: default).coerceIn(1, 500)

internal fun parseTime(raw: String?): Long? {
    val v = raw?.trim()?.takeIf { it.isNotEmpty() } ?: return null
    v.toLongOrNull()?.let { return if (it < 100_000_000_000L) it * 1000 else it }
    val zone = ZoneId.systemDefault()
    return runCatching { OffsetDateTime.parse(v).toInstant().toEpochMilli() }.getOrNull()
        ?: runCatching { LocalDateTime.parse(v.replace(' ', 'T')).atZone(zone).toInstant().toEpochMilli() }.getOrNull()
        ?: runCatching { LocalDateTime.parse(v.replace(' ', 'T') + ":00").atZone(zone).toInstant().toEpochMilli() }.getOrNull()
        ?: runCatching { LocalDate.parse(v).atStartOfDay(zone).toInstant().toEpochMilli() }.getOrNull()
}

internal fun parseTimeEnd(raw: String?): Long? {
    val day = raw?.trim()?.let { runCatching { LocalDate.parse(it) }.getOrNull() } ?: return parseTime(raw)
    return day.plusDays(1).atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli() - 1
}

private val LOCAL = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")
internal fun iso(ms: Long): String = java.time.Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault()).format(LOCAL)

internal fun calendarTime(ms: Long, allDay: Boolean): String =
    if (allDay) java.time.Instant.ofEpochMilli(ms).atZone(java.time.ZoneOffset.UTC).toLocalDate().toString()
    else iso(ms)

internal fun okResult(b: kotlinx.serialization.json.JsonObjectBuilder.() -> Unit) = buildJsonObject { put("ok", true); b() }
internal fun failResult(code: String, message: String) = buildJsonObject { put("ok", false); put("error", code); put("message", message) }

internal fun readback(before: JsonElement?, after: JsonElement?, expected: JsonElement? = null, extra: kotlinx.serialization.json.JsonObjectBuilder.() -> Unit = {}) = buildJsonObject {
    put("ok", true)
    before?.let { put("before", it) }
    after?.let { put("after", it) }
    expected?.let { put("expected", it) }
    val changed = before != after
    val verified = if (expected != null) after == expected else changed
    put("changed", changed)
    put("verified", verified)
    if (!verified) put("state_change_unconfirmed", true)
    extra()
}

internal fun prim(v: String?): JsonElement = JsonPrimitive(v)
