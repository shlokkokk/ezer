# Project experience

Classes of problems we have debugged: the signal that points to each one, the mechanism behind it, and how far the fix was verified.

| Mechanism | Signal | Verification scope |
| --- | --- | --- |
| [Task goal counts and action records](patterns/task-goal-progress.md) | A cross-app task stays at 0/N, or a whole run has actions but no score | Two runs separate a missing first checklist from later missing reports; scripted tests cover backfill, counting and wrap-up |
| [Linking playback frames to actual actions](patterns/task-playback-frames.md) | Back pressed right after a tap, several actions in one round, markers drawn on the result frame | Event-to-frame linking has unit tests; the original change was verified on one phone |
| [Compose device tests fail during input initialization](patterns/espresso-input-initialization.md) | Before a test touches the UI, Espresso reports that `InputManager.getInstance` does not exist | Reproduced on one SDK 37 phone; both tests passed after upgrading the test dependency |
| [The denominator of the cache hit rate](patterns/cache-report-coverage.md) | Mixed providers, missing cache fields, old records with only cumulative totals | Mixed reporting verified by unit tests; the scripted session display verified on one phone |
| [Live notifications and chat task progress](patterns/promoted-task-notifications.md) | No capsule on the home screen, "Working" shown forever, or task text moving on while the count stays at 0 | System display verified on an Android 16 device; a stuck stage label after switching apps seen on device; same-name interference and stalled AI stages reproduced in unit tests |
| [Progress checklist sent as a tool call](patterns/progress-as-tool-call.md) | A failed `task_progress` call in the first round while phone actions keep going | Device run captured 4 calls with that name and the checklist updated; scripts cover invalid arguments and parallel calls |
