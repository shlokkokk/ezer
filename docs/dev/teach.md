# Teach Ezer

The input is a human demonstration, and the output is a **knowledge skill awaiting review**: when it applies, entry clues and preconditions, the strategy, reasons the user gave, and what success looks like. It never records coordinate macros and never replays a demonstration as step-by-step taps.

This is separate from learning from completed tasks. `RunLearning` / `LearnGate` / experience routes only digest runs Ezer did itself. Demonstration capture never writes into that path and never changes route replay.

## Entry points

The feature is named "Teach Ezer".

- "Teach Ezer" in the row of three tiles at the top of the sidebar (Browser, Teach Ezer, AI calls).
- In the panel opened by "+" in the chat composer.
- On the idle card of the expanded floating capsule. The entry is tucked behind the arrow above the input, collapsed by default; "Teach Ezer" appears only after tapping the arrow, and tapping again collapses it. The "Learning" overlay during capture is not here, and pausing and ending are never collapsed.
- In the capsule's arc launcher: replace one of the four fixed slots with "Teach Ezer" under Settings › Floating capsule › Entries after tapping the capsule.

An entry point for when a task is stuck is not in this version. A demonstration cannot start while a task is running; while a demonstration is in progress (capturing or paused) no new task starts, and the next queued task stays in the queue.

## Capture

Before starting, the user writes or confirms a one-sentence goal. Unsent text in the input can be prefilled, but Ezer never guesses a sentence and starts on its own. The first screen explains: steps stay on this phone; when the draft is generated and a model is configured, a **redacted summary** is sent to the current model. Without a model the draft is assembled locally only. "Stored on this phone" must never be described as "never goes online".

Capture starts only after the user taps "Start demonstration". Ezer does not operate the phone during capture. An accessibility overlay at the top of the screen shows "Learning" or "Paused" with pause, resume and end. It uses the same kind of window as the floating capsule and requests neither notification permission nor "Display over other apps". A notification may exist but is never the only way out; capture can be stopped without notification permission. If the overlay cannot be added, recording does not start. If the overlay disappears midway or accessibility is turned off, the demonstration becomes stopped, recording ends, and the reason is shown. Nothing is captured while paused, before starting or across an app restart. After a restart, a demonstration that was capturing or paused is marked stopped, and capture resumes only after the user taps continue; continuing also requires adding the overlay first. The overlay stays when switching to another app or back to Ezer, and does not depend on the UI staying on a particular page.

Events come from the existing accessibility events: click, long click, text change, scroll and window change. Apps blocked under App access are not recorded. Consecutive scrolls, consecutive text changes in the same field and rapid repeated taps are merged. One event is never assumed to be one action. Full screenshots, recordings and full screen text are never saved.

Passwords, verification codes, card numbers and the like are never written to steps, logs or skills; goals or corrections that hit the sensitive filter are not persisted either. Steps without a reliable node are marked as insufficient information, and coordinates are never invented. Events from Ezer's own UI are dropped so the overlay does not pollute the trace. An entry point the demonstration did not reach must never be written down as "does not exist".

## Review and draft

After ending the demonstration the user can edit key steps and delete accidental taps. A one-sentence addition is requested only when information is insufficient, it is unclear what was tapped, and the window cannot be identified either. Sources are split into observed, stated by the user, and inferred by the model.

The draft uses the existing five sections and `SkillDrafter.validate`, with `source: demonstrated`, in the awaiting review state. It never calls `skill_save`; before it is accepted it is not in the catalog and the model cannot read it. After acceptance it is still on trial: the body states that it has not yet run successfully, and when the current UI does not show the entry or preconditions it stops applying and falls back to the usual looking and asking.

Abandoning, rejecting the draft, deleting the skill or accepting it all delete the local trace. The trace keeps only merged steps, never raw events.

## Not in this version

No automatic replay before saving, so nothing is paid for, sent or ordered just to verify. Unverified is never written as a successful trial run.
