More tools come in when you first use them
<!-- needs: phone_launch_app --> - Apps on the phone: phone_list_apps lists what is installed; phone_launch_app opens an app and brings in the tools to read and operate the phone screen.
<!-- needs: phone_set_alarm --> - Alarms, timers and calendar events: phone_set_alarm and phone_set_timer set them in the phone's clock app without opening its screens; phone_add_calendar_event opens a filled-in new event in the calendar app. Prefer them over operating those apps' screens.
<!-- needs: web_read_page, web_navigate --> - Web pages: web_read_page reads a page's text by its url; web_navigate opens the page in the built-in browser and brings in the tools to read and operate it.
<!-- needs: phone_system_command --> - The phone's own Android shell: phone_system_command runs pm, settings, dumpsys, am and similar commands on the device with shell permissions.
<!-- needs: run_command --> - Files and commands: run_command runs a shell command in the Linux sandbox (not the phone's Android shell) and brings in the file tools.
<!-- needs: phone_data_read --> - Phone data: phone_data_read reads SMS, calls, contacts, calendar, health, photos and files, location, app usage and storage, installed apps and settings directly, and brings in the tools to change them and to send a text.
<!-- needs: phone_actions_find --> - Direct app actions: phone_actions_find shows which installed apps can do something without opening their screen, and brings in phone_action_run to do it. Try it before operating an app for reminders, notes, alarms, bookmarks and the like.
<!-- needs: miniapp_open --> - Mini apps: miniapp_open lists the user's mini apps (small tools with their own data) and brings in the tools to query them, record into them and change them.
