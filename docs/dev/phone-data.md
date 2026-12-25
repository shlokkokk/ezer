# Reading and writing phone data directly (phonedata)

The model reads and writes Android's own data without opening an app: SMS, call log, contacts, calendar, health (Health Connect), photos and files, notifications, clipboard, device status, location, screen time, installed apps and system settings. It can also flip toggles, manage apps and send SMS.

## Tools

| Tool | Risk | What it does |
|---|---|---|
| `phone_data_read` | Read only | `kind` picks one category: sms, sms_code, sms_thread, call_log, contacts, contact, calendar, health, media, clipboard, device_status, location, app_usage, app_storage, apps, system_setting, notifications, system_audio |
| `phone_data_write` | Write | sms_insert / sms_mark_read / sms_delete, call_log_delete, contact_save / contact_delete, calendar_save / calendar_delete, health_write, clipboard, system_setting, toggle (wifi, bluetooth, mobile_data, airplane, location, nfc, dnd, auto_rotate), app (force_stop, clear_data, disable, enable, uninstall, grant, revoke), screen |
| `sms_send` | Write | Sends SMS through SmsManager and waits for the system delivery receipt, up to 30 seconds |

- Deleting, uninstalling, clearing data and sending SMS are rated Irreversible; other writes are rated Change. Only uninstalling and clearing data ask the user first; sending an SMS and deleting a single message, call log entry, contact or event are done directly (tasks started from group chats, MCP and sub-tasks never do Irreversible ones).
- Every write result carries read-back fields: `before` / `after` / `expected`, `changed`, `verified`, and `state_change_unconfirmed`, so the model can tell whether the change actually happened.
- SMS verification codes: when a login needs a code, the model taps the app's "Get code" and then reads `kind=sms_code`. It first checks messages received in the last 2 minutes; if none match it checks every second for up to `seconds` seconds (60 by default), and returns the newest message containing a code: the code, sender and text. `query` can limit it to messages from one app or service. The model fills the code in itself. Code detection lives in `VerificationCode` (4 to 8 digits next to words such as code, OTP or verification code). The model gets a stand-in ("[code 1]") and types that; the real code is put in on the phone (see "Codes, passwords and keys" in `architecture.md`). This works on any Android phone and needs no setup.
- When `from` and `to` contain only a date they use the phone's time zone: `from` starts at midnight that day and `to` runs to the end of that day (`parseTimeEnd`). Passing the same date for both reads the whole day. Values with a time and timestamps are used as given (without a time zone they still use the phone's time zone).

## Notifications and system audio

- `kind=notifications` reads the notifications currently in the shade. When notification access is connected it reads from the listener service, regardless of whether proactive features are on; otherwise the built-in helper runs `dumpsys notification --noredact`.
- `kind=system_audio` records what the phone is playing, for 1 to 600 `seconds`. The built-in helper asks the media_projection service for a projection under the shell identity (no dialog) and records with AudioPlaybackCapture while the speaker keeps playing. If no projection is available it falls back to REMOTE_SUBMIX, and the speaker may go silent while recording. On an Android 14 Honor device the shell lacks MANAGE_MEDIA_PROJECTION, so REMOTE_SUBMIX is used.
  - The recorded WAV is saved in "Music/Ezer"; the model copies it into the workspace with copy_media_to_workspace and passes it to audio_transcribe.
  - Apps that declare they may not be captured (allowAudioPlaybackCapture=false) cannot be recorded.

## Direct app actions

Android 16 and later let apps offer actions that run without opening the app (AppFunctions). `core/cap/appactions/` turns them into two tools: `phone_actions_find` (read only) and `phone_action_run`.

- **No list of apps or phones in the code.** `AndroidAppActions` asks the phone it runs on with `cmd app_function list-app-functions`, through the same shell connection as the rest of this page, because Android lets no ordinary app call these actions. The list can be longer than one answer may be (64 KB), so it comes gzipped and in pieces.
- **Kept until something changes.** The list is read when the helper connects and again after an app was installed, updated or removed, after an action turned out to be gone, and after 30 minutes. On a phone below Android 16, or one that has answered that it has none, the tools are not offered at all.
- **What an action does is judged by its name** (`AppActionKind`), because apps say nothing else that is the same everywhere: looking up, showing, changing, final. An unknown name counts as final. When the app also gives a public name for the action, the stricter one counts. In Ask first mode every change is asked about, with its parameters.
- **Actions that reach a person or cost money are refused.** An app names people by numbers of its own, so neither the check for the right person nor the owner could see who a message goes to. They go through `sms_send`, the call tools or the app's screen. Running them with `phone_system_command` is refused as well.
- **Never twice.** `AppActionAnswer` tells "did not happen" (refused, wrong parameter, switched off) from "may have happened" (timeout, app crashed, connection lost). After the second, the same action stays closed for the rest of the task, and the model has to check first. An action that is refused three times is given up for the task.
- Apps switched off under App access are neither shown nor run. Names, descriptions and results come from other apps and are marked as untrusted text.
- Many apps do not describe the parameters in the list. The phone's error names the missing one, and the model adds it.

## Permissions: add capability, never regress

- The manifest declares the needed permissions (READ_SMS, SEND_SMS, call log, contacts, location, media, MANAGE_EXTERNAL_STORAGE, PACKAGE_USAGE_STATS, WRITE_SETTINGS, QUERY_ALL_PACKAGES, health.*).
- Before each call, `ShellBroker.ensure` has the built-in helper (the shell identity from wireless debugging or Shizuku) fill in missing permissions with `pm grant` or `appops set`. Once granted, later calls no longer go through the helper.
- An app op that was set once is remembered and not set through the helper again; when a read or write hits a SecurityException, that record is not trusted, and it grants and retries once more (the user or system may have turned it off again).
- When reading installed apps (`apps`, `app_storage`), a list containing only Ezer itself does not count as a successful read: every Android has at least some system components, so seeing only itself means the system is blocking the app list. In that case a SecurityException is thrown and the grant-and-retry path above runs; if it still fails it reports `permission_missing`.
- Some systems add a separate "read app list" runtime permission (`com.android.permission.GET_INSTALLED_APPS`, on Nubia, Xiaomi and others). When the system defines it, the `Apps` and `Usage` groups include it and the helper grants it with `pm grant`; stock Android has no such permission and it is skipped. Tested on Nubia with Android 16: without the grant, `getInstalledApplications` returns only the app itself, while `queryIntentActivities` (launcher entries) is unaffected.
- Every time the built-in helper connects, `PhoneDataAutoGrant` grants all permission groups through it in one pass. The "Phone data" row under Settings › Phone control only says "Can read directly" or "Connect the built-in helper first" depending on whether the helper is connected.
- Anything the standard APIs cannot write is done by the helper under the shell identity, for example writing the SMS database from a non-default SMS app, `settings put`, `svc`, `pm`, `cmd` and `dumpsys notification`.
- When a permission cannot be granted and the helper is not available, it truthfully returns `permission_missing` / `shell_unavailable`, and the model goes back to operating the app's UI. The existing tools (phone_add_calendar_event, phone_system_command, notices_read) are unchanged.

## Code

- Direct app actions: `core/cap/appactions/` for the list, the kinds, the tools and the answers; `AndroidAppActions` for the shell.
- core: `core/cap/phonedata/PhoneData.kt`, containing the tools, PhoneDataPort and capability descriptions; prompts are in `prompts/{tools,entries,capabilities}/phone*`.
- app: `cap/phonedata/`, where AndroidPhoneData dispatches, ShellBroker handles grants, and CommsData, CalendarData, HealthData, DeviceData and NotificationData each handle one kind of data.
- Health data uses the Health Connect built into Android 14, with no extra dependency. The permission rationale page uses the `.HealthPermissionsRationale` activity-alias. When a vendor keeps data only in its own app the result is empty, and the model opens that app instead.
