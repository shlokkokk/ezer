# Setting up phone control, step by step

This guide walks you through "Set up phone control" in Ezer. No technical knowledge needed; just follow along. It takes about 3 to 5 minutes.

## Before you start

- **What you need**: an Android phone running Android 12 or later (Ezer installs on Android 10 and 11 but can't use apps there; Android 14 or later recommended), connected to any Wi-Fi network (internet access not required, just being connected is enough).
- **Why this is needed**: Ezer uses apps for you on an invisible "background screen", so you can keep using your own screen. To do that, Ezer borrows Android's built-in "Wireless debugging" to start a small built-in helper.
- **Everything happens on the phone**: no computer, no cable.
- **You do it once**: after pairing once, Ezer connects by itself. Even if the system later turns wireless debugging off, Ezer turns it back on, with your permission.
- **Optional**: web, files and chat work without it. You only need it for tasks that use apps on your phone.

> The paths below follow stock Android. Some phones name or place menus differently. If you can't find something, use the search box at the top of system Settings (search for "Build number", "Developer options" or "Wireless debugging").

## Where to find the wizard

- The first time you open Ezer, "Set up phone control" is the last step after setting up a model.
- If you tapped "Not now" back then, that's fine: open Ezer's Settings and tap the notice in the status card at the top, or go to Settings › Phone control and open "Wireless debugging" under "Connection". It shows the steps, ticks the ones that are done, and "Guided setup" takes you through the rest.
- If a task needs your phone before you've set it up, a line appears in the chat; tap "Open Settings".

When Ezer recognizes this phone's system settings, you only turn on accessibility and Ezer taps through the rest; see "[Turn on accessibility first, then Ezer taps for you](#turn-on-accessibility-first-then-ezer-taps-for-you)" below. Otherwise, or if you choose to set up manually, the wizard is a numbered checklist of six steps that you do yourself. **Each step ticks itself off when it's done**: Ezer checks the system switches by itself, so you usually don't need to press "Next". The current step is highlighted and has a button that takes you straight to the right system settings page; when you're done there, press Back to return to Ezer.

Some phones can't report these switches, or report them wrong: you've turned a setting on but Ezer stays on that step. Then tap "It’s on, next" under the step to carry on; the wizard never locks you in. What counts in the end is pairing and connecting: once Ezer connects, setup is done. You can also tap any ticked step to go back and redo it.

<!-- Screenshot: the six-step checklist in "Set up phone control" -->

## Turn on accessibility first, then Ezer taps for you

When Ezer recognizes this phone's system settings (stock Android, and vendor systems that have their own adaptation), the wizard doesn't start with a checklist. It shows one screen, "Let Ezer use the apps on your phone", with one button, "Turn on accessibility": **you only turn on accessibility, and Ezer taps through the rest**.

1. Tap "Turn on accessibility", find Ezer in the system's Accessibility settings, turn it on and confirm, then press Back to return to Ezer. If the switch is greyed out or you see "Restricted setting", tap the app-info button on that first screen, or follow "If you really want to turn it on by hand now" in step 3.
2. Back in Ezer, when you see "Accessibility is on", tap "Start automatic setup".
3. The screen changes to "Setting up" and ticks off Developer options, USB debugging, Wireless debugging, and Pair and connect. Ezer turns these on by itself, opens the "Pair device with pairing code" window, and reads the code to finish pairing. The bottom of the screen shows "Ezer is working…"; don't tap the screen meanwhile.
4. System confirmation prompts are yours to tap, such as verifying your screen lock, "Allow USB debugging?" and whether to allow wireless debugging on this network (tick "Always allow on this network"). When the bottom of the screen shows "Confirm the Android prompt", it's waiting for you.
5. Once paired, Ezer connects by itself. When you see "Phone control is ready", you're done.

It ends in one of three ways:

- **Ready**: you see "Phone control is ready"; tap "Start using Ezer" ("Done" if you came from Settings).
- **Couldn't finish automatically**: if Ezer can't continue partway (for example, the settings pages differ from what it knows), it comes back to Ezer and shows "Couldn’t finish automatically. Tap through the rest yourself." with the manual checklist. Finished steps are already ticked; follow the instructions for the remaining steps below. "Try automatic setup again" at the bottom lets Ezer try once more.
- **This phone has no "Wireless debugging"**: Ezer stops after turning on Developer options and USB debugging, comes back to Ezer and shows "Start once from a computer": connect the phone to a computer with a cable, copy the command on the screen and run it once on the computer, and when the phone asks "Allow USB debugging?", tick "Always allow". The screen turns to ready by itself afterwards. See "[Another way: start it from a computer](#another-way-start-it-from-a-computer-usb-cable)" below.

If you come back to Ezer partway, the screen waits on "Start automatic setup"; tap it to carry on, and steps already done are skipped. To do it yourself instead, tap "Stop, I’ll do it myself" while it's setting up, or "Set up manually" in the "⋯" menu at the top right, then follow steps 1 to 6 below.

---

## Step 1: Turn on Developer options

**In Ezer**: tap "Open About phone".

**In system settings**:

1. Go to Settings › About phone.
2. Scroll all the way down to "Build number".
3. **Tap "Build number" 7 times quickly in a row.** Along the way you'll see "You are now X steps away from being a developer". If your phone has a screen lock, you'll be asked for your PIN or password once.
4. When you see "You are now a developer!" (or similar), you're done.

<!-- Screenshot: "Build number" on the About phone page -->

**How to tell it worked**: back in Ezer, step 1 shows "On" with a tick.

**Common snags**:

- Can't find "Build number": on some phones it's inside "Software information" or "Version" under "About phone". You can also search Settings for "Build number".
- Nothing happens: tap in quick succession without long pauses.
- "No need, you are already a developer": it was already on; just go back to Ezer.
- It's on but Ezer stays on this step: tap "It’s on, next" to continue.

## Step 2: Turn on USB debugging

> Note: in Developer options, don't change any switch this guide doesn't mention. Setup only needs "USB debugging" here and "Wireless debugging" in step 4. Some switches can erase the phone: "Boot with 16 KB page size", for example, asks to erase all data on some phones. If you see a prompt to erase data, reformat or factory reset the phone, tap "Cancel", not "Erase all data".

**In Ezer**: tap "Open Developer options".

**In system settings**:

1. Go to Settings › System › Developer options (Ezer takes you there).
2. Scroll to "USB debugging" and turn it on.
3. When asked "Allow USB debugging?", tap "OK".

<!-- Screenshot: the "USB debugging" switch in Developer options -->

**No cable needed.** With it on, Ezer can keep working even when Wi-Fi is off, once pairing is done.

**How to tell it worked**: back in Ezer, step 2 is ticked.

**Common snags**:

- Can't find "Developer options": on stock Android it's under Settings › System; some phones put it under "Additional settings" or similar. Searching Settings for "Developer options" is fastest.
- **Keep USB debugging on** from now on. Turning it off stops phone control.
- It's on but Ezer stays on this step: tap "It’s on, next" to continue.

## Step 3: Turn on Ezer's accessibility (we suggest skipping this)

> This step is for when Ezer doesn't recognize this phone's system settings and accessibility is step 3. When accessibility is step one, see "Turn on accessibility first, then Ezer taps for you" above.

**Suggestion: just tap "Skip"**, the top button on this step.

Why we suggest skipping:

- Once pairing is done, Ezer turns on its own accessibility service **by itself**. You don't have to hunt for it in system settings.
- Doing it by hand can get stuck: if Ezer wasn't installed from an app store (for example, you downloaded the APK from a web page), Android marks accessibility as a "Restricted setting" and won't let you turn it on directly. When Ezer turns it on after pairing, this restriction doesn't get in the way.

The only cost of skipping: in the next steps you type the 6-digit pairing code yourself once (it's easy, see step 5).

<!-- Screenshot: the "Skip" button on the accessibility step -->

**If accessibility is already on**: this step ticks itself off and Ezer reads the pairing code by itself, which is even easier.

**If you really want to turn it on by hand now**: tap "Turn on", find Ezer in the list, turn it on and confirm. If the switch is greyed out or you see "Restricted setting":

1. Go back to Ezer and tap "Can't turn it on? Allow restricted settings in App info first" (or go to Settings › Apps › Ezer yourself).
2. On the "App info" page, tap ⋮ (three dots) at the top right and choose "Allow restricted settings", then confirm.
3. Go back to Accessibility settings and turn Ezer on.

<!-- Screenshot: "Allow restricted settings" in the ⋮ menu on App info -->

> Note: "Allow restricted settings" only appears in the ⋮ menu **after you've tried once** to turn on accessibility and the system blocked it.

If the system says "An app is obscuring a permission request" when you turn it on: close other apps' floating windows or bubbles (chat bubbles, floating buttons), then try again.

## Step 4: Turn on Wireless debugging

**First make sure the phone is on Wi-Fi** (internet access not required).

**In Ezer**: tap "Open Developer options".

**In system settings**:

1. In Developer options, scroll to "Wireless debugging" and turn on the **switch** on its right.
2. When the system asks "Allow wireless debugging on this network?": **tick "Always allow on this network"**, then tap "Allow". With that ticked, Ezer can turn wireless debugging on by itself on this Wi-Fi in future.

<!-- Screenshot: "Wireless debugging" in Developer options -->
<!-- Screenshot: the "Allow wireless debugging" dialog with the "Always allow on this network" checkbox -->

**How to tell it worked**: back in Ezer, step 4 is ticked.

**Common snags**:

- The switch turns itself off again: usually the phone isn't on Wi-Fi, or "Allow" wasn't tapped in the dialog. Join Wi-Fi and try again.
- The switch is on but Ezer stays on this step: some phones don't report this switch. Tap "It’s on, next" to continue.
- There's no "Wireless debugging" in Developer options at all: tap "Can’t find Wireless debugging?" in this step and start it from a computer instead (see [Another way](#another-way-start-it-from-a-computer-usb-cable) below).

## Step 5: Pair with a code

**The one thing that trips people up**: the pairing code only works while the system's pairing dialog is open. **As soon as the dialog closes (switching apps, pressing Back, locking the screen), the code is no longer valid.** So stay on the pairing dialog while you enter the code; don't switch apps.

**Before you start**: at this step Ezer asks for permission to send notifications. Please tap "Allow": without accessibility, the pairing code is entered in Ezer's notification. If notifications are off, the main button on this step is to turn them on first:

- Ezer isn't allowed to send notifications: the wizard says "The pairing code goes into a notification, so allow Ezer’s notifications first." Tap "Allow notifications".
- Allowed, but Ezer's "Pairing" notifications are turned off: tap "Turn on “Pairing” notifications" and turn them on in the system notification settings.
- "Pairing" notifications are set not to pop up: the wizard mentions it; tap "Turn on" and turn on "Pop on screen". You can also skip that and enter the code from the notification shade.

**In Ezer**: tap "Open Wireless debugging".

**In system settings**:

1. Ezer takes you to Developer options with the "Wireless debugging" row highlighted. **Tap the words "Wireless debugging"** (not the switch) to open its page.
2. Tap "Pair device with pairing code".
3. A dialog appears with a **6-digit pairing code** and an "IP address & port".

<!-- Screenshot: "Pair device with pairing code" on the Wireless debugging page -->
<!-- Screenshot: the pairing dialog showing the 6-digit code -->

Then one of two things happens:

### Case A: accessibility is already on: nothing to do

The wizard shows a hint: "When the code appears, wait a few seconds; Ezer reads it itself." Stay on the pairing dialog and **wait a few seconds**. Ezer reads the code and pairs by itself, and the dialog closes on its own.

Some phones pause Ezer's accessibility as soon as you open system Settings, and then Ezer can't read the code. If nothing happens after a few seconds, **swipe down from the top of the screen** and type the 6 digits into Ezer's "Enter pairing code" notification in the shade (same as in case B below). The pairing dialog stays open.

### Case B: accessibility is off (you skipped step 3): enter the code in the notification

The wizard shows this as three small steps: ① Tap “Pair device with pairing code” ② Ezer’s notification pops up at the top of the screen; if not, swipe down to open the notification shade ③ Tap “Enter code” and type the 6 digits. In detail:

1. **Don't leave the pairing dialog.** Note the 6 digits.
2. As soon as the pairing dialog opens, Ezer's notification "Enter pairing code" pops up at the top of the screen, saying "Type the 6 digits shown on screen here, no need to leave the pairing window". If nobody answers it, it pops up again a little later, at most three more times.
   - If it doesn't pop up, or disappears quickly: **swipe down from the top of the screen** to open the notification shade, and you'll find it there. Pulling down the shade doesn't close the pairing dialog.
3. Tap "Enter code" on the notification. An input box labelled "6 digits" appears.
4. Type the 6 digits and tap send (the arrow next to the box). Spaces, dashes or full-width digits are fine.
5. The notification changes to "Pairing…", then a few seconds later to "Paired", and goes away by itself.

<!-- Screenshot: Ezer's "Enter pairing code" notification with the input box in the notification shade -->

**Tips**:

- Allow Ezer's notifications first. If you haven't, the wizard shows a note and an "Allow notifications" button.
- If the wizard shows an orange note saying "Needs you" and "Task results" notifications won't pop up: that's about notifications during later tasks, not pairing. You can tap "Turn on", or ignore it for now.
- If what you typed isn't 6 digits, the notification says "Enter 6 digits, then try again" right away and keeps the input box; nothing is sent.
- If the code was wrong or expired, the notification says "Wrong or expired code: in the pairing window, tap “Pair device with pairing code” again to get a new code, then enter it again" and keeps the input box. The same goes if the pairing dialog has already closed: go back to "Wireless debugging" and tap "Pair device with pairing code" again to get a **new** code, then enter the new one.
- Still no notification? The wizard has "Enter code manually". But going back to Ezer closes the pairing dialog, so use **split screen**: the pairing dialog on one side, Ezer on the other. If Ezer hasn't found the pairing dialog yet, it asks for one more number: the digits after the colon in "IP address & port" in the pairing dialog.

**How to tell it worked**: back in Ezer, step 5 shows "Paired".

This step has no "Next": pairing has to actually happen. If neither the notification nor reading the code works, use "Enter code manually" described above.

## Step 6: Connect automatically

Nothing to do here. Once paired, Ezer connects and gets ready by itself, usually in a few seconds. When you see "Phone control is ready", you're done.

<!-- Screenshot: the wizard showing "Phone control is ready" -->

If you skipped step 3, Ezer now turns on its own accessibility service. You can see Ezer switched on in the system's Accessibility settings.

To find the Wireless debugging port, Ezer first tries the one it used last time, the one the system reports and the one announced on the local network. If none of these works (some routers block those announcements), it searches this phone itself; the wizard shows "Looking for the Wireless debugging port on this phone…" for up to about ten seconds. It only looks at this phone, never at other devices on the same Wi-Fi.

If it still can't find it, the "Connect automatically" step shows "Enter the Wireless debugging port": open the system's "Wireless debugging" page, look at the "IP address & port" line, enter **the number after the colon** (for example `41235` in `192.168.1.5:41235`) and tap "Connect". Ezer remembers it once connected. The number changes when you turn Wireless debugging off and on; Ezer can usually find the new one by itself, otherwise just enter it again.

While connecting and after a failed connection, "Not now" is always at the bottom, so you can leave at any time and continue later from Settings.

If pairing or connecting fails, Ezer uses what it could read to say which earlier step is the most likely cause (for example "“Wireless debugging” seems to be off" or "This phone doesn’t let Ezer read the “Wireless debugging” switch"), with a button such as "Back to “Turn on Wireless debugging”" that takes you back to redo that step.

## Another way: start it from a computer (USB cable)

If wireless pairing doesn't work (some vendor ROMs have no working "Wireless debugging" at all), or you'd like an AI agent on your computer to set things up, you can start the same built-in helper from a computer with adb over a USB cable. Both wireless pairing and USB startup provide the adb shell identity that the helper needs. USB debugging already provides that identity, so if the system has removed the "Wireless debugging" entry, there is no need to keep looking for a pairing page or code.

1. Open Ezer on the phone once (Ezer prepares the start file).
2. Do steps 1 and 2 (Developer options, USB debugging) and connect the phone to the computer with a cable; when the phone asks whether to allow USB debugging, tap "Allow". Confirm system security prompts yourself; do not let a tool simulate the taps.
3. On the computer, run (if more than one device is connected, add `-s <serial>` after each `adb`):

```
adb tcpip 5555; sleep 3; adb wait-for-device; adb shell sh /sdcard/Android/data/com.shlok.ezer/files/usb-start.sh
```

4. After you see `Ezer helper starting...`, the phone shows "Allow USB debugging?" once more: **tick "Always allow" and tap "Allow"**. This is Ezer asking, on the phone itself, for permission to start the helper by itself later.
5. Go back to Ezer and check that "Phone control" shows ready.

The `adb tcpip 5555` at the start of the command makes the phone open a local adb port that stays open until the next restart. Once you've allowed it in step 4, **until the phone restarts, Ezer restarts the helper through that port by itself if it stops or after a Ezer update, with no cable**. The port is only for Ezer's own use on the phone; the computer doesn't need to reach the phone over the network. What matters is that the command runs as adb's shell user, not that it comes from a computer: if the phone already has another channel that runs adb shell commands, running the same script through it works too.

The wizard doesn't show this option all the time. The same command, with a "Copy" button, appears in the current step as "Can’t use Wireless debugging on this phone? Start from a computer instead" when it's needed: the phone has no Wireless debugging, you tapped "Can’t find Wireless debugging?" in step 4, pairing or connecting failed, or the wizard has been waiting on step 4, step 5 (before the pairing window is found) or "Connect automatically" for about 45 seconds.

Good to know:

- **Run it again after a phone restart.** A restart closes the local port and the helper is gone. Without wireless pairing Ezer can't start it by itself, so it shows "Phone helper stopped", and "Set up phone control" shows this command with a "Copy" button instead of sending you to look for Wireless debugging. After a restart, open Ezer once (it prepares a fresh start file), then plug in and run the same command.
- If the phone has a working "Wireless debugging", pairing once (steps 4 and 5) lets Ezer reconnect by itself after restarts, with no computer. Phones without it need the command after every restart.
- After starting this way, steps 4 and 5 show as "Skipped" in the wizard, and Ezer doesn't ask you to turn on Wireless debugging while the helper is connected.
- If it says `Ezer helper did not start` or `is not running`, open Ezer once, then run the same command again.
- If you didn't tap "Allow" in step 4, or `adb tcpip` in the command didn't succeed, the helper still starts, just without the self-restart above: if it stops, plug in and run the command again.
- The start file holds a one-time code only while the helper isn't connected, and the code stops working once used; while the helper is connected, the file only says it's already running.

## Rooted phone: start it with root

If your phone is rooted (Ezer can find `su`), you can start the same built-in helper with root, with no pairing and no computer. Ezer shows the Root entry under Settings › App only when it detects `su`:

1. Go to Settings › App › Root and tap the “Start the phone helper with root” row to explicitly allow Ezer to use root.
2. When the system asks for root permission, allow Ezer.
3. Check that “Phone control” shows ready. Once authorized, root startup has no switch and is preferred automatically.

Good to know:

- **It comes back by itself after a restart.** When the phone restarts or the helper stops, Ezer starts it again with root, without pairing or a computer.
- **The helper's permissions don't change.** A helper started with root still runs as the same limited user as one started over Wireless debugging or from a computer, so Ezer can do exactly the same things.
- **Opening the app doesn't suddenly request permission.** You must approve the first request yourself. If root is denied or nobody answers, Ezer doesn't keep asking; Root settings explain what happened and tapping the row asks once more.
- **Revoked or unavailable root falls back.** Ezer still uses existing Wireless debugging pairing or USB startup where available; otherwise Root settings explain that you need to authorize again or choose another startup method.
- Some root managers hide `su` from apps by default. If you don't see this entry, allow Ezer in your root manager first.
- **Root commands (optional, off by default).** The same page has “Allow Ezer to run root commands”. After you turn it on and confirm the risk, Ezer can run commands as root when something you ask for really needs it (such as reading another app's data or tidying system files). Root commands can change or delete anything on the phone. Turning this on is your authorization: Ezer doesn't ask before each root command. Only in tasks that run while you're away, such as scheduled tasks, it won't run root commands that change or delete something; read-only commands (listing folders, viewing files, querying a database) still run. Leave it off if you don't need it.

## Phone with Shizuku: start it with Shizuku

Shizuku can start the same built-in helper, with no computer. Open Settings › Phone control › Connection and tap "Shizuku". Four steps show there, each ticks itself when it is done, and the one to do now is explained:

1. **Install Shizuku.** "Get Shizuku" opens its official site. Install it and come back to Ezer.
2. **Start Shizuku.** Stay on Wi-Fi and turn on Wireless debugging in Android's Developer options. In Shizuku, tap Pairing, then tap "Pair device with pairing code" on Android's Wireless debugging page and type the six digits into Shizuku's notification (Shizuku must be allowed to show notifications). Go back to Shizuku and start it. If you paired before, turn on Wireless debugging and start Shizuku; no new code is needed.
3. **Allow Ezer.** Tap "Allow" and confirm in Shizuku's window. If no window comes up, open Shizuku and turn Ezer on in its list of authorized apps.
4. **Connected.** Ezer connects by itself within a few seconds. If it can't, the step says why and offers "Try again".

There is nothing else to choose: Ezer prefers Shizuku whenever it's ready and falls back to Wireless debugging when it isn't.

Good to know:

- Started with Shizuku, phone control works on Wi-Fi or mobile data and doesn't need Wireless debugging.
- **Ezer never starts Shizuku itself.** After a phone restart, open Shizuku and start it first; Ezer then reconnects by itself. If your phone can only start Shizuku with Wireless debugging, turn Wireless debugging on just while starting Shizuku.
- If you see "Shizuku isn’t installed", "Shizuku is not running" or "Shizuku permission needed", follow the hint; when Shizuku isn't ready, Ezer falls back to Wireless debugging on its own.

---

## After setup

- **Choose how often Ezer asks** under Settings › Safety and privacy. It starts at "Balanced"; "Ask first" shows you every message before it is sent, which is a good way to get to know it. See [What Ezer asks first](modes.md).
- **Keep USB debugging on.** Turning it off stops phone control.
- **The system may turn wireless debugging off**: Android turns it off when Wi-Fi disconnects or changes, and after a restart. That's normal. Ezer doesn't need it day to day, only when restarting its built-in helper (for example after a phone restart or a Ezer update). Ezer turns it back on by itself while on Wi-Fi, with no new pairing code.
- **The first time on a new Wi-Fi network**: the system hasn't allowed wireless debugging on that network yet, so Ezer can't turn it on. Turn on "Wireless debugging" once yourself and, in the dialog, **tick "Always allow on this network"** and tap "Allow". After that, nothing more to do on that Wi-Fi.
- **To start over**: Settings › Phone control, under "Connection" open "Wireless debugging" and tap "Pair again".
- **To stop using it**: remove Ezer under Wireless debugging › Paired devices in system settings.

## Troubleshooting

| Symptom | What to do |
|---|---|
| Can't find "Developer options" | Do step 1 first (tap "Build number" 7 times in "About phone"). Once on, stock Android has it under Settings › System › Developer options; other phones may put it under "Additional settings" or similar. Search Settings for "Developer options". |
| Can't find "Build number" | Scroll down in "About phone"; on some phones it's inside "Software information" or "Version". Or search Settings for "Build number". |
| The Wireless debugging switch turns itself off | Make sure you're on Wi-Fi; in the dialog that appears when you turn it on, tap "Allow" and tick "Always allow on this network". After changing Wi-Fi, allow it once more on the new network. |
| No pairing notification from Ezer | Check that Ezer is allowed to send notifications and that "Pairing" notifications aren't turned off (the wizard reminds you and gives a button); swipe down from the top to open the notification shade; if it's still not there, use "Enter code manually" in the wizard together with split screen. |
| The pairing notification only shows in the shade and doesn't pop up | "Pairing" notifications are set not to pop up. Tap "Turn on" in the wizard and turn on "Pop on screen" in system settings; or just swipe down to the shade to enter the code. |
| "Wrong or expired pairing code" | The code changes each time the pairing dialog opens. Go back to "Wireless debugging", tap "Pair device with pairing code" again and enter the new 6 digits. |
| "The pairing window closed" | Keep the pairing dialog open while entering the code: don't switch apps, press Back or lock the screen. Open the dialog again and enter the code. |
| Pairing worked, but "Connect automatically" fails | Make sure "Wireless debugging" is still on and the phone is on Wi-Fi, then tap "Retry". If that doesn't help, tap "Pair again". If the wizard points at an earlier step, tap "Back to “…”" to redo it. |
| Stuck at "Connect automatically" / can't find the Wireless debugging port | Turn "Wireless debugging" off and on, then tap "Retry"; switch to a phone hotspot or your home Wi-Fi (some routers stop devices from discovering each other); or in "Enter the Wireless debugging port", enter the number after the colon in "IP address & port" on the "Wireless debugging" page and tap "Connect". |
| A switch is on but the wizard stays on that step | Some phones report switches wrong. Tap "It’s on, next" to continue; what counts in the end is pairing and connecting. |
| "Wireless debugging isn't allowed on this Wi-Fi yet" | Turn on "Wireless debugging" once yourself; in the dialog, tick "Always allow on this network" and tap "Allow". |
| "Not connected to Wi-Fi" | Join any Wi-Fi network (internet access not required); Ezer resumes by itself. |
| "Pairing expired" | Pair again. Turn on "Disable adb authorization timeout" in Developer options so it won't expire again. |
| "Phone helper stopped" | The helper was started with the USB start command and doesn't come back by itself after a phone restart. Open Ezer once, then plug in and run the [start command](#another-way-start-it-from-a-computer-usb-cable) again (you can copy it in "Set up phone control"); when the phone asks "Allow USB debugging?", tick "Always allow" and tap "Allow". If the phone has a working "Wireless debugging", you can also pair once so it comes back by itself after restarts. |
| "Root access was denied" or "Root didn't answer" | Go to Settings › App › Root, tap the “Start the phone helper with root” row to request permission again, and allow Ezer in the system prompt. If root startup is unavailable, existing Wireless debugging pairing continues to work. |
| "Root is no longer available" | Ezer can't find `su` anymore. Pair Wireless debugging or start from a computer instead; if already paired, Ezer falls back to Wireless debugging automatically. |
| Ezer's accessibility switch is greyed out / "Restricted setting" | Recommended: skip that step; Ezer turns it on after pairing. To do it by hand: try turning it on once so the system blocks it, then go to Settings › Apps › Ezer, tap ⋮ at the top right › Allow restricted settings, and go back to Accessibility settings to turn Ezer on. |
| Accessibility still off after pairing | Wait a few seconds; Ezer turns it on by itself. If it's still off, turn it on by hand as in the row above. |
| "An app is obscuring a permission request" when turning on accessibility | Close other apps' floating windows or bubbles (chat bubbles, floating buttons), then go back to Accessibility settings and turn Ezer on. |
| Stuck and nothing above fits | Tap "Copy diagnostics" at the bottom of the wizard (also inside the failed step, and under Settings › App › About › Full log). Look it over, then tap "Copy" or "Share" and attach it to a GitHub issue. It has the version, phone model, the state of each step and the last error; no API keys, chat content or screen content. |

## Set up but not working well: run the compatibility self-check

Pairing and connecting worked, but tasks can't open apps, taps don't land, or things freeze after a while? Open Settings › Phone control › **Check this phone** and tap "Start". In about 1 minute Ezer opens its own test page and system Settings (look only, no taps) on its own virtual display, tries reading the screen, tapping, typing, scrolling and going back, then checks the built-in browser and the sandbox. It doesn't touch your other apps, doesn't change settings and doesn't use the network. Please stay on that page while it runs.

Each check shows pass, partial, failed or skipped, and the ones that didn't pass say why and what to do next. When it finishes, tap "Report on GitHub": the report is copied and the "Device compatibility report" issue page opens; paste the report into "Self-check report" and submit. The report only has the phone model, system version and the result of each check, with no accounts, app lists or your content. You can read it before posting.
