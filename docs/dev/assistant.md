# Default digital assistant

Users can choose Ezer as the "Default digital assistant" in Android settings. Then a long press on the power or home button (or the vendor's corner swipe gesture) calls up Ezer, and the system hands over the current screen at the same time, without the floating capsule. This is an **additional entry point**: the capsule, "Ask about this screen" in the capsule arc, hold to talk and the phone's built-in speech recognition all work the same whether or not Ezer is the default digital assistant.

## Components

- **Entry** (`feature/voice/assist/`; the full names registered in the manifest must not change):
  - `EzerVoiceInteractionService`: the assistant service the system recognizes. It does nothing itself and only declares (`res/xml/voice_interaction.xml`: session service, recognition service, `supportsAssist`; not shown on the lock screen).
  - `EzerVoiceSessionService`: creates a new `AssistantSession` each time it is called up.
  - `EzerRecognitionService`: a placeholder recognition service. Android requires an assistant to ship a recognition service, and choosing the assistant also switches the "Default voice recognition" to it. It does not recognize anything and returns a client error immediately.
- **Feature** (`feature/voice/assistant/`):
  - `AssistantSession`: the session itself, drawn in the session window the system provides (no overlay permission needed); the UI is in `assistant/ui/AssistantPanel.kt`.
  - `AssistScreen`: turns the screen handed over by the system into the same `CapturedScreen` the capsule uses.
  - `AssistantRole` / `ui/AssistantRoleRow.kt`: the row in settings.

## After it is called up

1. `onPrepareShow` checks whether the system provides the screen structure (`SHOW_WITH_ASSIST`) and screenshot (`SHOW_WITH_SCREENSHOT`) this time, and starts assembling the screen once both arrive (or after at most 2.5 seconds). If the user turned off "Use text from screen / screenshot" in system settings, neither is provided.
2. Assembly (`AssistScreen.build`):
   - App: the `activityComponent` of the foreground window, or the package name the system provides; if it is Ezer itself, no screen is attached.
   - Screenshot: if the system provides none, or it is almost entirely black (a protected page), it is treated as "this screen cannot be seen", the same as when the capsule cannot capture. The image is saved as JPEG.
   - Text: text and descriptions are taken level by level from `AssistStructure` and converted to absolute screen positions (window offset + node position − parent scroll); centers are mapped to 0 to 999, and password fields (input type or autofill hint is password) are only marked "password" without reading their text. The pure logic is in `core/screen/user/AssistScreenText.kt` and shares `UserScreenText.lines` with the capsule.
   - When no text can be obtained (many apps do not fill the structure), the UI tree is read the capsule way (`MainScreenCapture.build`) if the accessibility service is on, otherwise on-device text recognition runs on the screenshot (at most 4 seconds).
   - If the app is not open to Ezer (App access rules), the panel asks right away whether to allow it, with the same choices as the capsule.
3. Panel: a thumbnail labelled "Will include this screen from X", with a "Don't include" option. Below are the input field, microphone and send. Tapping the microphone dictates into the input; holding it for about 300 milliseconds is hold to talk, and releasing sends. Dictation uses the same `HoldTalk` as the capsule, and the notices for permissions, an unresponsive recognition service and so on are the capsule's.
4. Sending (`CapsuleController.handIn`, in `capsule/CapsuleHandIn.kt`): goes to the conversation of the card that `expand()` would open (the one opened by status entries in the arc or by tapping the capsule when something is urgent), the same as sending one line with the screenshot button on that card (interjecting while a task runs, answering when Ezer asked a question, and continuing the latest conversation or starting a new one when idle). This differs from "Ask about this screen" in the arc, which starts a new conversation while a task is still unfinished instead of joining it. When the card is not accepting input right now (takeover, confirmation in progress), this path sends to the conversation that would be used when idle. When a screen is attached, `chat/UserScreenSend.kt` saves the image, checks access again and assembles the message; the capsule now calls it too. While learning a skill it is blocked with the capsule's notice. After sending the panel closes and a short notice says where it went.

## Interaction with speech recognition

Once chosen as the assistant, the system's "Default voice recognition" becomes Ezer's placeholder service. So that Ezer's own dictation is unaffected:

- `SystemSpeech.services` and `SpeechServiceMic` never count Ezer's own service.
- When the default recognizer is Ezer itself (`SystemSpeech.defaultIsSelf`, reading `voice_recognition_service` from `Settings.Secure`), `SystemSpeech.attempts` skips the default entry and names the other services registered on the phone directly (even if there is only one), so the phone's built-in recognition keeps working.
- Known limit: **other apps** that use the system default recognizer fail immediately until the user switches the assistant back or picks another default recognizer in system settings.

## Settings

At the top of Settings › Voice and calls is a "Set as default digital assistant" group. It shows whether Ezer currently is the assistant (`RoleManager.isRoleHeld(ROLE_ASSISTANT)`, rechecked when returning to the page). Tapping it opens the system "Assist and voice input" page, or "Default apps" if that does not exist, or the settings home otherwise. Regular apps cannot request this role themselves; when the built-in helper (shell) is connected and the role is not yet set, an extra row "Set up with the built-in helper" runs `cmd role add-role-holder android.app.role.ASSISTANT <package>`, with the same effect as the user choosing it in system settings.

## The panel

`AssistantPanel` comes up from below. The microphone (`MicDisc`) is its one large thing and always says its state (`PanelMic`) with a symbol, a colour and words: on it is blue and moves with the voice, off it is grey with a line through it, while the speech model works a part of a ring turns, and before words go out by themselves the ring runs empty. A tap does the obvious: on turns off, off turns on, and during the last two it stops, so the words stay in the field. Only a microphone that is off can be held to talk. A long press on one that is on turns it off like a short one and never sends. Called up by the phrase it grows out of the middle and sends one ring outwards.

## The wake-up phrase

Off by default. The row is below "Default digital assistant", because Android lets only the assistant start a microphone service from the background.

- **Settings** (`WakePrefs`): the words, and when to listen (always, while charging, while the app is open). Without words of their own the phrase is "Hey" and the name of the assistant. The two settings are separate.
- **Rules** (`WakeRules` in `core/src/main/kotlin/com/shlok/ezer/core/voice`): the one place that decides. It pauses while the phone is locked (unless allowed), in calls, while anything else records, while Ezer reads something aloud, in the battery saver (unless charging or set to always) and when the phone is warm.
- **Listening** (`WakeEar`): a small sherpa-onnx keyword model (GigaSpeech, 3.3M parameters, about 5 MB, in `voice/src/main/assets/wake/`). `WakePhrase` cuts any English words into the pieces that model knows, so a new phrase needs no training. It is used until the user taught the phrase. `Loudness` brings quiet speech up to what the model knows. `SoundGate` keeps the model asleep in a quiet room.
- **Your voice** (`WakeLessons`, `VoiceLesson`, `VoicePrint`): the user says the phrase three times and once more as a check, in one recording that stays in memory. Turning the phrase on starts this lesson. `VoiceShape` turns sound into 96 numbers for every 80 ms with Google's speech embedding network (330 000 weights, `core/src/main/resources/wake/voice.bin`), written in plain Kotlin, so it runs on every phone and cannot end the process. It works on each piece of sound once and only while `SoundGate` is open. `VoiceMatcher` compares the microphone with what was taught, so accents, languages and made-up names work. Only those numbers are saved (`wake_voice`), and they belong to one phrase. With a voice it alone decides, and the keyword model is not loaded. Sounds that are no speech (a sneeze, a knock) do not count: a small linear check on the same numbers finds them. No take is taken as the right one. The largest group of takes that sound alike counts, so a wrong take at any place costs one more try and nothing else. The check at the end becomes a fourth example and raises the limit a little when it only just misses. After that Ezer learns from use, like the big assistants do: when the phrase was heard clearly, in a way not known yet, and a request followed, that way is kept too. At most four are kept, and each is measured against what was taught, so it cannot drift to another word.
- **What the log says**: how close each sound came to the phrase when it was anywhere near, the limit, and whether the panel really came up. Never words or sound.
- **When the system gives no sound**: an app that may not listen right now gets zeros instead of an error. `WakeEar` asks after five seconds of zeros whether it is muted, the row says so, and listening starts again when the app is opened or a minute later.
- **When the library fails** (`LoadGuard`): sherpa-onnx ends the whole process when it does not like a file, and listening starts together with the app. A note on the disk says that the model is loading. If the app dies there twice in a row, the model is not loaded again until an update. `LoadGuardTest` checks that the model knows every piece it can be given.
- **Privacy**: sound stays in memory for about a second and is never written down or sent before the phrase is heard. Android shows the microphone dot the whole time.
- **After the phrase**: the phone vibrates shortly, the panel opens and listens. When it did not come up after 1.5 seconds, it is asked once more. The screen is shown but not attached, and the words stay readable for 2.5 seconds before they are sent, because a phrase can be heard by mistake. Touching the text or closing the panel stops it.
- **On the locked phone**: one choice of three (`WhileLocked`). With "Listen, then wait for me" the screen turns on and the panel listens. The words wait in `LockedWords`, in memory and for two minutes, and are sent after the user unlocked. With "Listen and unlock" they are sent at once, and the task uses the same unlocking as every other one ("Wake and unlock"). That yes needs the fingerprint or screen lock, and belongs to the PIN saved at that moment (`WakePrefs.mayUnlock`): another PIN, or a backup on another phone, starts without it. `AssistantSession.send` checks it for everything sent from the panel, not only for the phrase.
- **Restart**: `EzerVoiceInteractionService.onReady` starts it again after a restart of the phone. If the system refuses, the settings row says that it is not listening.

## Not done

- Content an app actively hands to the assistant (URLs, structured data) is not used.
- Cannot be opened by hand on the lock screen, only by the phrase.
- The manifest's `voice-interaction-service` has no attribute to separately switch "screen structure / screenshot" on or off; whether they are provided depends on how it was called up and on system settings.

## Verification

```sh
adb shell cmd role add-role-holder android.app.role.ASSISTANT com.shlok.ezer
adb shell cmd role get-role-holders android.app.role.ASSISTANT
adb shell cmd voiceinteraction show      # or long-press the power / home button
adb shell cmd role remove-role-holder android.app.role.ASSISTANT com.shlok.ezer
```

After removing the role, the system default voice recognition does not necessarily switch back; reselect it in system settings if needed.
