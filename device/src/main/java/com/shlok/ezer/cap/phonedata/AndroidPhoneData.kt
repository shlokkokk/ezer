package com.shlok.ezer.cap.phonedata

import android.content.Context
import android.os.Build
import com.shlok.ezer.core.cap.appactions.AppActionsPort
import com.shlok.ezer.core.cap.phonedata.PhoneDataPort
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject

class AndroidPhoneData(
    context: Context,
    runner: () -> com.shlok.ezer.core.device.shell.ShellCommandRunner?,
    helper: () -> com.shlok.ezer.shell.IEzerShell?,
) : PhoneDataPort {
    private val app = context.applicationContext
    private val shell = ShellBroker(app, runner, helper)
    private val comms = CommsData(app, shell)
    private val calendar = CalendarData(app)
    private val health = HealthData(app)
    private val device = DeviceData(app, shell)
    private val notices = NotificationData(app, shell)
    private val audio = SystemAudioData(app, shell)

    /** Null where Android has no app actions. */
    val appActions: AppActionsPort? = if (Build.VERSION.SDK_INT < Build.VERSION_CODES.BAKLAVA) null
        else AndroidAppActions(shell::run, shell.user, app.packageName, AndroidAppActions.changes(app.packageManager))

    private fun accessFor(kind: String): Access = when {
        kind.startsWith("sms") -> Access.Sms
        kind.startsWith("call_log") -> Access.CallLog
        kind.startsWith("contact") -> Access.Contacts
        kind.startsWith("calendar") -> Access.Calendar
        kind.startsWith("health") -> Access.Health
        kind == "media" -> Access.Media
        kind == "location" -> Access.Location
        kind == "app_usage" || kind == "app_storage" -> Access.Usage
        kind == "apps" -> Access.Apps
        kind == "device_status" -> Access.Phone
        kind == "system_setting" -> Access.Settings
        else -> Access.None
    }

    private suspend fun run(kind: String, block: suspend () -> JsonObject): JsonObject = withContext(Dispatchers.IO) {
        val access = accessFor(kind)
        shell.ensure(access)
        ensureActive()
        try {
            block()
        } catch (e: CancellationException) {
            throw e
        } catch (e: SecurityException) {
            if (access == Access.None || !shell.ensure(access, recheck = true)) throw e
            ensureActive()
            block()
        }
    }

    override suspend fun read(kind: String, args: JsonObject): JsonObject = run(kind) {
        when (kind) {
            "sms" -> comms.sms(args)
            "sms_code" -> comms.smsCode(args)
            "sms_thread" -> comms.thread(args)
            "call_log" -> comms.calls(args)
            "contacts" -> comms.contacts(args)
            "contact" -> comms.contact(args)
            "calendar" -> calendar.search(args)
            "health" -> health.read(args)
            "media" -> device.media(args)
            "clipboard" -> device.clipboard()
            "device_status" -> device.status()
            "location" -> device.location()
            "app_usage" -> device.usage(args)
            "app_storage" -> device.storage(args)
            "apps" -> device.apps(args)
            "system_setting" -> device.settingRead(args)
            "notifications" -> notices.read(args)
            "system_audio" -> audio.record(args)
            else -> failResult("bad_kind", "Unknown kind $kind.")
        }
    }

    override suspend fun write(kind: String, args: JsonObject): JsonObject = run(kind) {
        when (kind) {
            "sms_insert" -> comms.smsInsert(args)
            "sms_mark_read" -> comms.smsMarkRead(args)
            "sms_delete" -> comms.smsDelete(args)
            "call_log_delete" -> comms.callDelete(args)
            "contact_save" -> comms.contactSave(args)
            "contact_delete" -> comms.contactDelete(args)
            "calendar_save" -> calendar.save(args)
            "calendar_delete" -> calendar.delete(args)
            "health_write" -> health.write(args)
            "clipboard" -> device.clipboardWrite(args)
            "system_setting" -> device.settingWrite(args)
            "toggle" -> device.toggle(args)
            "app" -> device.app(args)
            "screen" -> device.screen(args)
            else -> failResult("bad_kind", "Unknown kind $kind.")
        }
    }

    override suspend fun sendSms(to: String, text: String, sim: String?): JsonObject = run("sms_send") { comms.send(to, text, sim) }

    
    suspend fun mediaSource(id: String): Pair<android.net.Uri, String> = withContext(Dispatchers.IO) {
        shell.ensure(Access.Media)
        device.mediaSource(id) ?: throw IllegalArgumentException("No media item $id; use an id from phone_data_read kind=media.")
    }

    
    suspend fun grantAll(): List<String> = withContext(Dispatchers.IO) { shell.ensureAll() }

    
    fun status(): Map<String, Boolean> = Access.entries.filter { it != Access.None }.associate { a -> a.name to shell.permissionsOf(a).all(shell::has) }

    interface Owner {
        val phoneData: AndroidPhoneData
    }

    companion object {
        fun of(context: Context): AndroidPhoneData = (context.applicationContext as? Owner)?.phoneData
            ?: error("the Application (${context.applicationContext.javaClass.name}) must implement AndroidPhoneData.Owner")
    }
}
