# Taking over an app on the user's screen

When the user says "on this page…" or "in this app…", the model calls `phone_take_user_app`. It moves the whole task of the top app on the user's screen (the main display, display 0) into Ezer's virtual display, stopping on the page the user was looking at without reopening it. The model then reads, taps and types as usual, and the user's screen is free to keep using.

## Flow

1. **`phone_take_user_app`**: the built-in helper finds the top task on the main display and its package, skipping the launcher, system UI and Ezer itself. It then calls `moveTask(task, Ezer's display)`, waits until it is on top, and sets it as this task's target app (`_target`).
2. **Fallback**: if the system refuses the move or the task just disappeared, it falls back to the previous approach and opens the same app on Ezer's display (`openApp`), noting in the result that it "may not be on the page the user was on". If there is no app on the main display, it returns `no_user_app` and the model asks the user which app they mean.
3. **Done**: the prompt asks the model to use `ask_user` to ask "Put it back on your screen?". If the user agrees it calls `phone_present_to_user`. That step first releases the target (so the "target moved away" guard does not pull it back), then moves the task to the top of the main display; if the move fails it restores the target and reports the error truthfully.
4. **Not returned**: if the user does not want it back, the app is handled at the end of the task by the usual `phone_app_after_task` rules, staying in the background by default.

## Code

- core: `cap/phone/UserScreenTools.kt` (TakeUserApp, PresentToUser); `ScreenPort.takeUserApp` / `presentToUser` default to unsupported. AppAccessScreenPort and LazyPhoneScreen pass them through unchanged.
- app: `cap/phone/a11y/UserAppHandoff.kt`, owned by AndroidScreen.
- Existing paths are unchanged: `hand_to_user` (temporarily hand to the user and take back), ScreenSpill pulling back apps that Ezer itself pushed to the main display, and finishDisplay at the end of a task.

## Not done yet

Operating in place on the main display (tapping the user's screen without moving the task). All actions currently target Ezer's virtual display; acting on display 0 would require changing AgentDisplay and the whole screenshot and screen-reading chain, so for now the fallback is opening the app on Ezer's display as usual.
