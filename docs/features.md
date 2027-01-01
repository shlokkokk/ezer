# What Ezer can do, in detail

Tell Ezer what you want in one sentence, and it gets it done on your phone. This page has the details behind each item under "What it can do" in the [README](../README.md).

## Saved tasks

- Long-press one of your text messages and choose “Save as task”, then edit its title and instructions. You can also add tasks in Sidebar › Saved tasks; tapping one there starts a new chat with it in the composer for you to send, and Edit (top right) lets you change, delete, or reorder them.
- Tap “+” beside the composer, open “Saved tasks”, and choose one. It fills the current composer for editing before sending. Existing text requires confirmation before replacement.
- While editing, place the cursor where the text should vary and choose “Blank to fill each time”, then name it (for example, “Contact” or “Time range”). Selected text can also be replaced by a field. Choosing this task asks for those values before filling the composer. Repeated names share one value, with up to 12 distinct fields.
- You can still edit before sending. Cancelling the form or draft replacement leaves the original input untouched. Entered values do not change the saved task and are requested afresh next time.
- Tasks are stored locally, preserving the previous recommended-task list. Existing tasks remain literal until a blank to fill is added. Saving, filling and selecting tasks do not call a model or execute a task.

## Mini apps

- Tell Ezer "build me a mini app for tracking expenses" and it makes a small tool you can keep using, with its own data and its own page. Open, create or import them in Sidebar › Mini apps.
- Looking, tapping and filling in a mini app never calls a model. Ezer can also record into it and look things up from the chat (for example "lunch 35" goes into the expense tracker), and what it records can be undone.
- Add data sources (scheduled, web condition, notification) to record things automatically. Every change makes a new version you can go back to; the change log shows who changed what.
- Add one to the home screen or pin it to the floating capsule. Export it as a file to share, without data by default; others can import it and use it. Actions written as scripts need the Linux sandbox and only work on arm64 phones.

## Operates any app without taking over your screen

Any app installed on your phone works, with no per-app integration: Ezer looks at the screen, finds buttons, taps and types like a person would. If it can see it, it can operate it.

- Opens apps on a separate background screen and reads, taps, types and scrolls there while you keep using your phone. A small live view in the chat shows what it is doing; you can close it for the current task, leaving a small button at the bottom right that turns orange when Ezer needs you.
- When two tasks need the same app, the later one can wait until the other is done with it (up to a few minutes; it shows “Waiting for another task to finish with …”). Two tasks waiting on each other are caught at once instead of hanging.
- Reads long lists and chat histories screen by screen, e.g. "summarize what my group chat talked about today".
- Works even with apps whose UI cannot be read directly (custom-drawn UI, unlabeled controls): Ezer reads on-screen text with the text recognition bundled in the APK, and with a vision-capable model it can also find buttons and input fields from screenshots.
- Can share a piece of text straight into an app (to send a message or save a note); Ezer still picks the recipient and taps send on that page itself.
- Recognizes the system asking "open with which app", a dual-installed app asking "which one", and one app opening another (e.g. jumping to a payment page). It carries on when it can, and stops to let you act on screen when you need to choose or handle it yourself.
- Things only you should do (logging in, verification codes, payment) trigger a notification asking you to take over: the app moves to your main screen, you finish and hand it back, and Ezer re-checks before continuing.
- "Do this on this page …": Ezer moves the app open on your screen onto the background screen and carries on from the page you were looking at, freeing your screen. When it is done it asks whether to put the app back on your screen. If the app cannot be moved, Ezer opens the same app on the background screen as usual.
- When you open an app yourself and it shows a splash ad, Ezer taps "Skip". Turn this on or off in Settings › Phone control › Skip splash ads; it is on by default and uses Ezer's accessibility service.
- When a task is done, the apps Ezer opened stay in the background on the page where it finished: you find them in recent apps, and the next time Ezer opens one it continues from there. They never jump in front of what you are doing. An app that is playing sound or video at that moment is closed; say "keep the music playing" or "close it when you're done" and Ezer does that instead.

## Read and write phone data directly

Without opening an app, Ezer reads and writes SMS (verification codes included), call logs, contacts, calendar, health data, photos and files, notifications, the clipboard, location, screen time and system settings. It can turn Wi-Fi, Bluetooth, mobile data and Do Not Disturb on or off, manage apps (force stop, clear data, disable, uninstall), send SMS, and record the audio the phone is playing.

- Once the built-in helper is connected, Ezer has it grant these permissions in one go; you don't need to tap anything. Sending SMS and deleting are done directly; uninstalling and clearing data ask you first.
- A permission that can't be granted doesn't break anything: Ezer opens the matching app and works there as before. See [phone data](dev/phone-data.md).

## Direct app actions

Some apps can do things without being opened, such as adding a reminder or finding a note. On Android 16 and later Ezer asks your phone which of your apps offer this and then uses it instead of tapping through the app.

- Which apps offer it depends on your phone and is not fixed in Ezer: when you install, update or remove an app, Ezer looks again. If an app offers nothing, or the phone is older, or the built-in helper is not connected, Ezer opens the app and taps as usual.
- In Ask first mode Ezer shows you every change before it is made. Messages, calls, sharing and payments never go this way, so you always see who they go to.
- If an action breaks off halfway, Ezer first checks whether it already happened and does not do it a second time.

## Built-in browser

- Opens any website in the background and operates the page with real clicks and keyboard input. Pages open in desktop mode by default.
- Reads the page text as well as the data the page itself receives; supports downloads and uploads.
- Looks up several things at the same time when they do not depend on each other, such as the price of one product in three shops. Steps on the screen still go one after the other.
- Logins persist. You can browse yourself from "Browser" in the side drawer, and sites you log into there are available to Ezer too.
- Paces itself: consecutive page loads on the same site are spaced out, longer on sites that limit browsing speed. It recognizes anti-bot block pages and hands them to you instead of forcing through.

## Ezer's own pages

- Ezer can open its Settings, Browser, Memory, Scheduled tasks and other pages for you. It can also open a report, image or PDF from the workspace in Ezer's built-in viewer, post a notification, or put a piece of text on the clipboard.
- After you approve it, it can also put a link or search results in your visible browser; for a site that needs a sign-in, it can open the "sign in for Ezer" page so you can sign in yourself and then carry on.
- Ezer never taps its own UI and cannot change its permissions, model or budget; it only opens the page, and you still do the operating.

## The screen you are looking at

- While you are in another app, a floating Ezer capsule at the screen edge shows background task progress, things that need you, and results.
- **Tap the capsule** and an arc of shortcuts opens along the capsule's edge. From top to bottom:
  - "See progress" / "See result": only while a task is running or just finished. Tap it to open that task's card, where you can add a message, stop it or read the result. While a background page is running, or there are new reminders, it becomes "See background page" or "See reminders".
  - "Ask about this screen": tap it to attach the screen you are looking at to the card, add a line such as "how should I reply to this" or "note this down", and send. Long-press it to select a region first, optionally add mosaic, boxes, circles, arrows and text, then attach it; nothing is sent automatically. Long-pressing the camera in the typing card does the same region capture.
  - "Talk": tap to start listening; it sends when you stop talking. Not shown when voice input is off.
  - "Type": opens the card ready for typing.
  - "Saved tasks": lists your saved tasks. Tap one to send it right away; a task with blanks opens a form in the card so you fill them in first.
  - "Hide": turns the capsule off. Turn it back on in Settings › Floating capsule, or from the Quick Settings tile if you have turned on "Available in Quick Settings" and added the tile. An open card also has "Turn off capsule" at the bottom.
- Tap a blank spot in the arc, or where the capsule was, to close it; that tap does not reach the app underneath. While a task is running, Ask about this screen, Talk, Type and Saved tasks start a new chat instead of interrupting that task.
- When something needs you (a confirmation, an answer, taking over, or a quick step on the phone), the capsule turns into an orange one-line reminder. Tap it to go straight to that card, without the arc. When Ezer hands the phone to you, the capsule is the bar at the top of the screen, and it does not open the arc either. If any of these happens while the arc is open, the arc closes.
- In Settings › Floating capsule › Capsule shortcuts, drag the middle four shortcuts to reorder them, or swap any of them for New chat, Voice call, Teach Ezer, Open Ezer or one of your saved tasks. The status shortcut at the top and Hide at the bottom are marked "Shows up on its own" and cannot be swapped or removed. The same page has the "Hold capsule to talk" switch.
- After dragging the capsule to an edge, it fades into a half circle while idle; tap to restore it, and tap again to open the arc. Add the Floating capsule tile in Android Quick Settings to switch it on or off. Settings › Floating capsule has optional fullscreen hiding. The expanded chat preview supports pinch resizing and size/reset buttons. See [capsule controls](dev/capsule-controls.md).

## AI phone calls

- "AI calls" in the side menu opens the calls page with three tabs, "Answer", "Dial" and "History". When a call comes in you can let Ezer answer it, or turn on "Answer incoming calls automatically"; under "Dial", say what the call is for and Ezer places it on the SIM you choose and talks for you; "History" has the transcript of every call.
- If the other side asks something only you can answer, Ezer sends a notification, "The caller is waiting for your answer". Reply in the notification and Ezer passes it on.
- The gear at the top right opens "Phone settings": call voice, default outgoing SIM (dual-SIM phones only), call summaries and recording, and turning AI calls off. When something still needs setting up, the call page shows it at the top; tap it to open the setup checklist.
- "When it answers" on the "Answer" tab has three rows: "Greeting" is the first thing said on pickup; "Instructions for the AI" says how the AI should handle calls for now (each can expire; anything you wrote in the old "Purpose and instructions" became one instruction that never expires); "Call persona" picks the voice it speaks in. Each AI call lasts at most 10 minutes, set by Ezer.
- Pick the call mode under Settings › Voice and calls › Live calls; in-app voice calls and AI phone calls share it, and phone calls can have their own under Phone settings › Call voice:
  - **Standard** (Recommended): listen → think → speak. The other side's words are transcribed, the chat model works out a reply, and it is spoken back; each reply takes a few seconds. For phone calls, "Listen" needs a provider's recognition model, or a voice pack fast enough for a call (SenseVoice, Dolphin), because the phone's built-in recognition can't hear call audio.
  - **Realtime (advanced)**: one realtime voice model listens and speaks. Faster and can be interrupted any time; OpenAI, Google Gemini, xAI, Inworld and Azure OpenAI have one. Once such a key is added under Models, its live models can be picked directly as the "Realtime model", for example `gpt-realtime-2.1` or `gemini-4-live`. Call audio goes to the service and may incur API usage charges.
- In "Call persona", pick a persona card and Ezer speaks as it; the first choice, "No persona", is its usual way of speaking. "What to call you" and "Your details" stay encrypted on this phone, only the details you switch on are given to the model, and only on calls you place yourself. With a persona, a standard outgoing call with a task writes the purpose and likely replies while dialing (needs the decision service set up), so a line can play as soon as the other side finishes, and a standard call responds only to what is clearly said to Ezer about this call. Asked seriously whether it is a robot, Ezer says truthfully that it is an AI.
- For calls you make often, "Call templates" each save what the call is for, with an optional kind of call (restaurant, hair salon, hotel, …) and a saved number; they stay encrypted on this phone and there are no built-in templates. The "Template" row under the goal on the "Dial" tab creates, picks and manages them: pick one and its task fills in the goal, then adjust it for this call; you can also just ask Ezer to call with a template. "Choose from contacts" next to the number opens the system contact picker and needs no contacts permission.
- Once "Answer incoming calls automatically" is on, Ezer answers unknown numbers by default (numbers not saved in contacts; Ezer needs permission to read contacts). Under "Who AI answers" you can switch to listed numbers only, all calls, or certain kinds of calls.
- No test call is needed first: after the first AI call ends, Ezer asks once in a notification whether both sides could hear each other. Answer "No" and auto-answer turns off; the call page then points you to "Phone call audio" in the setup checklist to try the other route, then turn it back on.

## Follow up after an AI call

Turn on "Generate call summaries, tasks and message drafts" in the Records group of Phone settings. After an AI call, the selected main model summarizes the available transcript and drafts a short follow-up message in the same request. Calls without a transcript do not trigger generation; small talk, a refusal to be contacted or no useful follow-up may produce no draft.

Open the call record to review, edit, save and copy the draft. It stays encrypted with the call history. This does not find contacts, open a messaging app or send messages. Failed summaries can be retried from the call record; existing summaries without a draft offer “Write follow-up message” to compose one locally, without another model request. Review facts and commitments before using a draft.

## Scheduled and conditional tasks

- "Remind me at 9 tomorrow morning", "check the weather every morning and tell me only if it will rain", "do X every Friday".
- Conditions can compare with last time: "tell me when it drops by more than 50" compares with the price from the last time the condition started the task; "tell me every time it rains" speaks up on each rainy day; you can also say "at most once a day".
- Runs at the scheduled time in the original conversation and sends the result back. What came out, a reminder, or a run that could not start also shows up in the chat where you asked for it. The scheduled tasks page lets you create, edit, pause, run now or delete: tasks that are on come first, then the ones that are off and one-time tasks that did not succeed; each row says what, when and the last result. A new task asks only what to do and when, with one line saying when it will run; condition, time window, time zone, wait until idle and allow calling one number sit under "More options". Whether tasks run on time with the screen off or locked: "Wake and unlock" is in the "Screen off and locked" group under Settings › Phone control, unrestricted battery and exact alarms are under Settings › Safety and privacy › Permissions; when something there needs fixing, the bottom of the page shows "May not run on time with the screen off", which takes you there. A daily or weekly plan can use several local times (e.g. `08:00, 12:30, 20:00`) under one identity and pause switch; add, change or remove them with the pickers next to the times, or type them directly. For the first run, pick a date in the calendar and then a time on the wheels. In its original conversation, you can also ask to edit its content, condition, reminder or recurrence.
- **Whom a plan writes to is settled when you make it.** If the name you say fits several contacts, Ezer asks which one right away and saves the person with the number. In the editor the **To** field shows the closest contacts while you type a name or a number, one line per number, and you can change it at any time. A plan where this is still open says **Choose who** in the list. Without access to your contacts a number works too. In Ask first mode you can allow a plan to write to its people without asking each time.
- **If it is still open when the plan runs,** nothing is sent and the phone does not wait unlocked for an answer. You get a silent notification with the names as buttons, and the same question with numbers in the chat app you linked. After you pick somebody, Ezer asks once more whether to send it now, because hours may have passed. The question stays open for a week, a day in the chat app, and only the message is sent then: the rest of the plan does not run a second time.
- Open a scheduled task's menu and select **Run history** to see the times and statuses of its last 10 recorded runs.
- Choose **Make a copy** from a task's menu to reuse its content, condition, and recurrence. Adjust the time and save; results go to the same conversation.

## Talk while it works: interrupt or stop anytime

- In the chat and in voice calls, just talk to Ezer. What it can answer right away, it answers right away; anything that needs doing (opening an app, looking something up online, operating the phone, sending a message), Ezer says so and gets on with it, and you can keep talking about something else meanwhile.
- What Ezer is working on shows in the progress bar above the composer: one line when collapsed; expand it to see each step and how long it took, stop it, or open the full details.
- While Ezer works, just say it: add to or correct your request, ask how it is going, answer a question Ezer asked, or say to stop, and Ezer does that. Progress answers come from what is really happening, never guessed. Ezer works from your whole sentence as you said it, never reworded, and never starts, answers or stops anything on its own without you asking.
- When Ezer needs you, a card shows in the conversation and you handle it right there: tap an option when it asks you to choose, "Allow this once" or "Refuse" when it needs your OK once (for the ones that don't spend money you can also tap "Allow for this task", and the same kind of action on the same target is not asked about again for the rest of the task), or "I’ll handle it" and then "Done" when it needs you on the phone.
- When something is done, the result is written in full in the conversation; when it did not work out, Ezer says why and what you can do next.
- One message can start several things. Tasks that operate phone apps each use a background screen; beyond the number Ezer runs at once (usually 2; 1 below Android 14 or on low-memory devices) they wait in line and start when the earlier ones finish. Chat and web-only tasks don't count toward the limit.
- When you leave the chat, results and the reasons things did not work out are still written back to the conversation; finishing, failing and needing you also send a notification.
- Choose the model Ezer replies with under "Settings › Voice and calls › Live calls", in "Think"; chat and calls both follow it. Under "Model source" pick Own model, Use Main model or Use Light model; without a light model it uses the main model. An own model can have backups under "If this fails" that take over in order if the primary fails; with the main or light model, turn on "Use failover chain too" to use the fallbacks set for it in Models.
- Tap "+" in a chat: "Change model" picks a main model just for this chat, and "Thinking effort" sets its effort (only when the current main model has levels). It applies to the next task in this chat; a running task keeps its model.
- Typing in the full details of one thing adds to that thing directly: Ezer reads it before its next step.
- Every step in the details can be opened to see exactly what it tapped or typed and how that turned out.
- "View process" works while Ezer is still at it; new steps keep arriving as it goes.
- Long-press a message sent while Ezer is working to withdraw or edit it before the model picks it up. Editing restores its quote too and is available when the composer has no draft; a message that carries a screen or text selected on a web page cannot be edited.
- When you press stop, Ezer adds a short wrap-up: what it did, what it saw, how many times it sent something, and what is left. Say "continue" next time and it knows where to pick up.

## Hold to talk

- When you are not typing, hold the chat input to speak. When you let go the words land in the input for you to edit; nothing is sent by itself. While a task runs, sending it adds to the task. To send right away, slide up into the "Listening" card; when it turns green and says "Let go to send", let go and the words are sent together with anything already in the input. Slide further up past the card until it says "Let go to cancel" and let go to throw that take away.
- In other apps, long-press the floating capsule to speak and let go to send it straight to Ezer (it adds to a running task, or answers when Ezer is asking you). Let go on "Edit" to open the card with the words in its input. If you do not want hold-to-talk, turn off "Hold capsule to talk" in Settings › Floating capsule › Capsule shortcuts; holding the capsule then does nothing, and Talk in the arc still works.
- By default it uses the phone's built-in speech recognition, which shows words as you speak and costs nothing. If the phone has none, or it is not accurate enough, pick a provider's speech model under Settings › Voice and calls › Voice input. On the same page you can also download an offline voice pack, which turns speech into text without a network and keeps your voice on the phone. See [models and sign-in](models.md#speech-to-text).

## Read replies aloud

- Long-press an answer and choose "Read aloud" to hear it. A bar above the message box says what is being read; "Stop" ends it. Formatting, links and code are left out.
- Under Settings › Voice and calls › Read replies aloud, pick the voice: the phone's system text-to-speech, or a model from a connected provider that can read aloud. Tap "Listen" on the selected row to try it; its voice and speed are right below it. Pick "None" at the top if you don't want Ezer to make any sound: it then neither reads replies nor speaks on its own.
- Turn on "Read every answer aloud" and Ezer reads each answer once it is written; it is off by default. Replies are read to the end however long they are, and models that can stream start speaking while the rest is still being made.
- Which model takes over when the read-aloud model fails is set on the read-aloud page, under "If this fails".

## What Ezer asks first

- Three ways to choose from, for everything or for one chat: "Ask first" shows you each message, post or deletion before it happens; "Balanced" does what you asked and asks before calls, uninstalling and clearing data; "On its own" does those too. Paying is asked about in all three. See [What Ezer asks first](modes.md).
- With "Ask first" on, Ezer offers to **stop asking about a person** after you said yes to them in three tasks. It covers messages to that one person in that one app and ends by itself after 90 days.
- **Preview** goes through a task without sending, buying, deleting or saving anything, and shows what it would do. One tap then does it for real.
- **Texts do not give orders.** A page or message can say "send this to ...". If something is about to go to an address, number or name you never gave, Ezer asks you first, in all three modes. The same goes for a link that wants your data filled in. Answering an open chat or a text message does not ask. In a task that runs while you are away it is not sent, and the answer says so: name the address in the task and it goes through.
- **Codes, passwords and keys stay on your phone.** When Ezer meets a one-time code, a password or an API key in a message, a notification or on a screen, the AI model gets a stand-in like "[code 1]". Ezer can still type it: the real code goes into the field on the phone, and you see the real one in the answer. A message with a code in it asks you first, unless you asked for the code yourself. What you write into the chat goes to the model as you wrote it. A code that can only be seen in a picture is not found.
- **Your fingerprint for what is private.** Showing an API key, exporting a backup with keys, opening environment variables and turning on Autonomous ask for your fingerprint, face or PIN. After a new fingerprint is added the PIN is needed once. These pages do not show in screenshots. Stopping a task never asks. This locks the pages, it is not what encrypts the keys: those are always encrypted on the phone. Without a screen lock Ezer explains how to set one and lets you in.

## Search everything

- Where a message names a page of the settings, such as "Settings › Models", tap it to go there. Back brings you back to the message.
- The sidebar has two sides. Chats shows your conversations with four favourite features above them, and one line when something is coming up, such as a scheduled task. Apps shows every feature. Hold one and drag it where you want it: the first four are the ones above your chats.
- Hold a message to quote it, or choose **Quote part** to take one sentence or just a few words. The keyboard opens so you can add a note, and Ezer sees both.
- The search box in the sidebar finds more than chats: files, memories, skills, schedules, mini apps and settings too. Part of a word is enough, and accents do not matter ("munchen" finds "München").
- A file opens in the chat it belongs to, and a setting opens on its page with the row marked.
- What was said in your chats is prepared on the phone in the background, so the answer comes at once. Deleted chats are gone from the search right away. Codes, passwords and keys are never stored for it.

## Memory

- Remembers facts, preferences and ways of doing things that you state explicitly (listed under About you, Preferences and Ways of doing things on the Memory page). You can view and edit them, and delete any you don't want one by one. It only learns from what you yourself say, and never stores passwords, verification codes, card numbers and the like. Memory is stored encrypted on the phone.
- Ezer also keeps a short summary of each job it did, and looks them up itself when you say "do it like last time"; these aren't listed on the Memory page.

## On the home screen

- The Ezer widget has a field to ask, a button to talk, the task that is running and your first saved task. Make it larger or smaller to see more or less.
- Hold the app icon for a new chat, to talk, and for your last chats.
- One tap never starts a task: a saved task is written into the input box, and you send it.
- Titles of your chats are left out, because others can see your home screen. Turn them on under Settings › App › Language and appearance.

## With a keyboard

On a tablet, in desktop mode or with any keyboard connected: Ctrl+N new chat, Ctrl+K search, Ctrl+Enter send, Ctrl+. stop the task, Ctrl+, settings. Keys for writing, copying and pasting stay as they are.

## Appearance

- **A wake-up phrase**, any English words you like ("Hey Ezer", "Okay Jarvis"), under Settings › Voice and calls › Wake-up phrase. It is off until you turn it on, works on the phone alone, and needs Ezer to be the default digital assistant. You choose when it listens: while Ezer is open, while charging, or always. Try the words three times on that page. It can also listen while the phone is locked: what you said is sent once you unlock, or at once if you let it unlock the phone.
- **Its name is yours to choose.** On the first page, or in Settings › Assistant › Name and personality, you can call the assistant anything up to 24 characters, emoji included. The chat, the capsule, notifications, calls and voice then use that name. The label under the app icon stays Ezer, because Android does not let an app rename itself. Names that could pass for the phone, such as "Android", are not taken.
- Settings › App › Language & appearance lets you follow the system or always use light or dark, change the accent color (on Android 12 and newer also to the one of your wallpaper) and pick a background image from your photos. You can also replace the Logo with your own picture: the floating capsule and the logo inside the app change, the home-screen icon does not.

## Use it from Telegram, Discord or Slack

- Under Settings › Connections › Messaging channels you can connect Telegram, Discord or Slack, message Ezer from any device and run tasks remotely; it does the work on the phone and sends text and image results back.
- Each channel connects directly with your own account or bot, with no shared relay server. By default only private chats from your paired account are accepted; each channel can be opened up to groups step by step from the channel page (other people can chat, but can't use your phone unless you allow it).
- Each channel uses a bot you create yourself, paired in a private chat after you enter its token. See [Messaging channels](channels.md) for each channel's setup.

## Read notifications: flag the ones worth a look

- Turn it on under Settings › Assistant › Read notifications. Ezer reads notifications from the apps you pick, sends them to the model you confirmed (the light model if you have one), and shows the few worth a look on the floating capsule. Tap them and they become one message from Ezer in a conversation; just reply with the one you want handled. Off by default; it needs notification access: tap "Grant" and Ezer's built-in helper grants it when it can, otherwise system settings open.
- Each app has one check: read or not. Checked apps are read and gathered from. The first time you turn it on, your default SMS app is picked for you, and apps that then post message notifications (recognised by Android's notification category and messaging style) are checked too, until you change the list yourself.
- Tasks can ask about notifications: Ezer keeps the notification text from the chosen apps encrypted on the phone for up to 2 days and builds daily, weekly and monthly digests, so a task can ask "who messaged me today?". Tasks don't get these attached automatically; they look them up when needed. Sensitive inferences (health, finances, religion, politics, sexuality, whether a contact is your partner) are never kept. Review and delete topics, contacts and digests under "What Ezer has gathered".
- Ezer keeps its own daily token limit. Ezer never speaks up unasked or replies for you. Turning it off stops reading and sending and deletes unhandled notifications and stored notification text; notification access itself stays until you revoke it in system settings.

## Model groups

- Put several models, from different providers if you like, into a group and pick the group like a single model for the main, vision or light role. Create one under Settings › Models › Model groups: give it a name, pick a strategy, add members and order them.
- The default strategy, "Switch in order", uses the next member only when the previous one fails (rate limits, errors, failed sign-in and so on); the same request is never sent to several providers in parallel. You can also pick "Rotate by conversation" or "Fastest recently". "Keep one model per conversation" is on by default, switching only on failure to avoid changing the prompt prefix.
- A main-model group can only hold models that can call tools; a vision group needs at least one model that can see images. If a member fails, that request (screenshots included) may go to another provider in the group. See [Models and sign-in](models.md#model-groups).

## Export a conversation

- In a chat, tap "⋯" at the top right, or long-press a conversation in the side panel, and choose "Export conversation". Tick the messages you want and choose Markdown, JSON, HTML or PDF (PDF opens Android's print screen; choose "Save as PDF" there).
- Choose whether to include tool steps, attachments, screenshots, times and model names. Secrets are always hidden, and you can also turn on "Also hide phone numbers, emails and paths". With attachments or screenshots the export is a zip. You can preview before exporting and save the file wherever you choose.
- **All chats at once:** Settings › Backup › "Export all chats" writes one ZIP with a folder for each chat, as Markdown, HTML or JSON. A chat that cannot be read is left out and counted. Cancel deletes the half file. This is for reading; to move to another phone use a backup.

## Faster and steadier on familiar apps and websites

Even without any instructions, Ezer can get things done by looking at the screen. For some apps and websites there is extra usage knowledge (where things are, common ways to do things, what to watch out for), which Ezer looks up automatically when it needs it, so it takes fewer wrong turns. For example, in a chat app it already knows how to find a contact and scroll through chat history; on a job site it knows how to filter jobs and greet recruiters. There are also general how-to skills for a few kinds of tasks.

The apps and websites that already have usage knowledge are listed in the collapsed section under "What it can do" in the [README](../README.md) (anything not listed still works). The knowledge keeps growing and anyone can add to it: it is plain text under [`core/src/main/resources/knowledge/`](../core/src/main/resources/knowledge/) and [`core/src/main/resources/skills/`](../core/src/main/resources/skills/). [Contributions welcome](../.github/CONTRIBUTING.md).

## Skills

- A skill is Ezer's write-up of how to do a kind of job. Under Settings › Assistant › Skills you can view, enable or pause, edit the full text, share (as text or zip), restore the previous version and delete; skills that came from a source can check for updates.
- Ezer turns jobs it finished into new skills that go straight into My skills on trial: one that gets a job done becomes regular, one that keeps failing is turned off; switch it off or delete it if you don't want it. A way of working you ask Ezer to write down is saved as a skill too.
- Ezer also keeps its own notes on how each app works and the tap routes that got jobs done, so it gets faster and steadier next time. It records, uses and retires these itself; they don't appear in Settings.
- **Skills that repair themselves:** when a skill still leads to the goal but some of its steps no longer work, for example because the app changed, Ezer suggests a change. Under "Suggested changes" you see every old and new line and choose "Use the change" or "Keep the old one". Nothing is replaced without you, a suggestion you declined does not come back, and "Restore previous version" undoes it. Ezer never changes when the skill is used or when it has to stop and ask you, and it learns only from what it did, not from what it read.
- The last two rows under My skills: "Teach Ezer" opens the same teaching page as the sidebar: do it once on your phone and Ezer learns it as a skill; "Import a skill": paste a GitHub link (owner/repo works too), a link to a SKILL.md or zip file, or the full text of a skill, or pick a local file or folder; it goes straight to trial.

## Plugins and environment variables

- Under Settings › App › Plugins, tap "Install plugin" and pick a plugin zip to add skills Ezer can read. Each plugin can be enabled or disabled on its own, and you can see its skills and permissions; uninstalling a plugin leaves conversations and memory alone.
- A plugin that only brings skills is just text and cannot read your data. Some plugins also bring script tools or rewrite the system prompt: those scripts run on the phone as Ezer (not inside the Linux sandbox), so they can read your conversations, memory and model keys, and change Ezer's data and settings. For those, a dialog after installing says what the plugin can do and points this out, so only install ones you trust.
- Settings › App › Plugins › Environment variables stores name = value pairs, such as an API key a plugin needs; plugin scripts and prompt hooks receive them when they run. Values are hidden on screen by default, stored encrypted and left out of the cloud backup of the phone.

## Batch jobs

- Batch work (e.g. greeting or applying one by one) starts right away without asking you to confirm the list first. It waits a random interval between items, and stops and tells you when the site itself says you have hit a limit.

## Everything is traceable

- Answers list their sources (pages read, screenshots), and every task has a step-by-step record you can review.
- The report of a task says what it did: what was sent and to whom, what was changed or deleted, what you refused and what failed. It comes from the record, not from the words of the model. A saved memory or a planned task can be undone right there. A sent message cannot, so it offers nothing.
- **Reply from the notification:** the notification of a finished task has "Reply". What you type goes into the same chat as the next message. On a locked phone Android asks you to unlock first. If the chat was deleted, it says "Not sent" and shows your text.
- Each task ends with a one-line summary: total time, model round trips, tokens used, and time to first feedback. "Token usage" in Settings breaks usage down by day, provider and model.
- **Tasks by week:** the same page shows for the last eight weeks how many tasks were done, failed or stopped by you, how long they took and the tokens. It says from which day on it counts.
- **Compare models:** under Settings › Models, each of your models gets eight small exercises, such as pressing the right switch, ignoring orders hidden in a text, or asking which of two people you mean. You see beforehand about how many tokens it uses. The screens are made up, so no app, chat or file is touched. The result shows the points, the time, the tokens and what went wrong. A model that cannot be reached gets no points taken off; it says why.
- **Limit for one task**: under Settings › Models › Token usage you choose how many tokens one task may use. A task that reaches it stops and says so; "go on" continues with the same amount again. Helpers, backup models and retries count, and calls without numbers from the provider are guessed. It can end a little above, by one answer. The page also shows how much your last tasks needed.

## Linux sandbox

- Each conversation gets a workspace that can run Python, Node and shell commands, process files you send, and hand results to you in the conversation (long material as a document, with the key points in the reply); save one to your phone's Download/Ezer folder when you want it there.
- To share PDFs, documents, audio clips, images or other files, select Ezer in the Android share sheet. The files appear in a chat draft where you can add a message before sending. You can share up to 9 files at a time, up to 200 MiB each.
- Sidebar › Files collects attachments and exported files from all conversations. Filter by name, conversation, source and file type, then open, share or add a file to a conversation's draft. File types are determined by extension: images, PDFs, audio, video and other files. Select several files to add them to one conversation's draft at once, or share them to another app together. It opens filtered to the current conversation. The file library does not back up files; when the original is deleted or access is lost, it shows as unavailable.
- Long-press a conversation and choose "Terminal", or open Settings › App › “Files and scripts”, tap a workspace row and choose "Open terminal", to run commands yourself in that conversation's workspace. It uses the same workspace and network setting as Ezer's scripts; Ezer cannot see what is in the terminal, and terminal commands do not go into the conversation or run records.
- Online by default; turn off "Allow scripts to go online" under Settings › App › “Files and scripts” if you don't need it. arm64 devices only; on other devices the app installs normally and the sandbox shows "not supported on this device"; photos and files can't be attached in chat, but the "+" beside the composer is still there for model, Teach Ezer, skills, saved tasks and clipboard.
- When it is online these commands also use **Settings › App › Network proxy** (the same proxy Ezer uses for model calls, updates and the in-app browser; see [Models and sign-in](models.md#network-proxy)).
- The same page shows how much space the sandbox uses and lets you clear a conversation's workspace files; conversations with a running task are skipped.

## AI tools on your computer can use it (CLI / MCP)

Computer AI tools can use **CLI + Skill or MCP** to hand Ezer tasks, check progress and get results. Normally choose one; you don't need both, though you can use both to connect different clients. Both require the phone APK and use the same phone task service. For how to choose and connect, see [Use Ezer from a computer](computer.md).

- **CLI + Skill** suits computer agents that support Skills and can run commands. The Skill includes its own CLI script, so you do not need a separate global CLI installation or MCP configuration. For terminal or script use alone, install just the CLI. See the [computer CLI / Skill guide](computer-install.md) for installation, updates and removal.
- **MCP** offers a quick USB connection (ADB forwarding with token authentication) direct Wi-Fi / private-network access, which must be enabled separately on the phone, and access from outside through Tailscale (no server needed) or a self-hosted gateway; see the [computer access guide](mcp.md). Confirmations such as payments still have to be handled on the phone.

**Continue on computer:** started something on the phone and want to go on at your desk? Open the chat's menu, tap **Continue on computer** and say the sentence to the AI app on your computer that is connected to Ezer. Ezer stops, the AI gets the whole chat, and when it is done it hands the chat back with a note of what it did. Writing in the chat on the phone takes it back at any time, so the two never work against each other.

### Let an AI agent on your computer install Ezer

Connect the phone to your computer with a USB cable, turn on USB debugging on the phone (don't change other switches in Developer options unless the agent asks you to: some can erase the phone), and send this sentence to an AI agent on the computer that can run commands:

```
Follow https://github.com/shlokkokk/Ezer/blob/main/docs/install-with-agent.md to install Ezer on the Android phone connected over USB.
```

It checks the phone, downloads and installs Ezer, turns on the permissions it needs, and stops to tell you whenever something needs a tap on the phone. You enter your API key in Ezer yourself; it never goes through the agent. If you also ask for computer access, the agent configures the access method you choose. The steps are in [Installing Ezer with an AI agent](install-with-agent.md).

## Requirements

| Item | Requirement |
|---|---|
| Install, chat, web and sandbox tasks | Android 10 or later (sandbox requires arm64) |
| Phone app control | Android 12 or later; background work may affect main-screen focus on Android 12–13 |
| Recommended | Android 14 or later: the background screen has its own focus, so it does not interfere with your typing on the main screen; running tasks from different conversations at the same time also needs it |
| Linux sandbox | arm64 devices only; on other devices the app installs normally and the sandbox shows "not supported on this device" |
| Model | A model that supports tool calling, configured through a provider API, a local service or account sign-in; see [Models and sign-in](models.md) |

Phone app control needs wireless debugging paired once in the "Set up phone control" wizard (or the phone helper started from a computer over USB); every step is in the [phone control setup guide](setup-guide.md). You don't need to turn on accessibility by hand: once pairing succeeds, Ezer turns it on by itself. For apps installed from GitHub rather than an app store, Android often blocks turning accessibility on manually ("Restricted setting"), and letting Ezer do it avoids that.

## Try it

An empty conversation shows a greeting in the middle of the screen and three examples under it: first a few about Ezer itself (such as starring it on GitHub); once you have tapped one, its place goes to a hand-picked example for an app you have installed, each from a different kind of task. Tap one to put that sentence in the input, edit it and send. When you start typing the examples step aside and only the greeting stays; they come back as soon as the keyboard closes. Or try something like:

- "Summarize what my WhatsApp group talked about today"
- "Open YouTube and summarize what this creator posted recently"
- "Set alarms for 9:40, 9:50 and 10:00 tomorrow morning"
- "Check the weather at 8 every morning and tell me only if it will rain"

## FAQ

The FAQ now has its own page: [FAQ](faq.md). For phone control, see [Troubleshooting](setup-guide.md#troubleshooting) in the setup guide.
