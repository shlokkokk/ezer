---
name: app-functions
display: Built-in app functions
description: Android 16+ apps can expose callable functions (AppFunctions); prefer them over tapping through the UI
aliases: ["AppFunctions", "app function", "app functions"]
terms: ["AppFunctions", "app_function", "app functions", "without the UI", "run in background", "device state"]
---
## Entry point

On Android 16 (SDK 36) and later, some apps offer actions that can be run directly (AppFunctions): the system runs them in the background without opening the app and returns the result. When `phone_actions_find` is among your tools, this phone may have some. When it is not, operate the UI as usual.

## Steps

1. **Look**: `phone_actions_find` with the app's package name or a part of it. Without anything it lists the apps that offer actions. An app that is not listed offers none.
2. **Pick**: only an action whose name or description clearly does this step. Make no changes the user did not ask for.
3. **Run**: `phone_action_run` with app and action exactly as listed and the parameters as an object.
4. **Check**: confirm a change with a get or find action of the same app, or on its screen.

## Common pitfalls

- Parameters "not described": the error names the missing one, for example `Parameter [findNotesParams] cannot be null`. Pass it as an object and try once more. To change something, first read an existing item with a get or find action to see its shape.
- Actions that send, call, share or pay are refused: use the message or call tool or the app's screen, where the recipient is checked.
- Do not run app functions with `phone_system_command`; that is refused.
- Nothing changes on screen, so do not run an action again because the UI did not change.

## What counts as done (evidence)

The action returned a result, and a read action or the app's screen shows the change.

## When to stop and hand over to the user

`may_have_happened`: check first, and when that cannot be settled, tell the user that it is not certain. Ask the user when a parameter is something only they know (account, more than one possible person).
