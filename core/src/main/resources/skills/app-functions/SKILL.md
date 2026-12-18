---
name: app-functions
display: Built-in app functions
description: Android 16+ apps can expose callable functions (AppFunctions); prefer them over tapping through the UI
aliases: ["AppFunctions", "app function", "app functions"]
terms: ["AppFunctions", "app_function", "app functions", "without the UI", "run in background", "device state"]
---
## Entry point

On Android 16 (SDK 36) and later, some apps declare functions that can be called directly (AppFunctions): the system starts the app in the background to run them, without opening its UI, and returns the result directly. Before operating an app, check whether it has a suitable function; if it does not, or the phone is below Android 16, operate the UI as usual.

## Steps

1. **List functions**: use `phone_system_command` to run `cmd app_function list-app-functions --package <package>`. The output gives each function's id (like `package#functionName`), parameters and return value description. If you do not know the package name, look it up from the app name first.
2. **Pick a function**: only pick functions whose description clearly does this step. Read and lookup functions (`get*`, `search*`, `list*`) can be used directly; treat functions that change data or settings like doing the same thing in the UI: make no changes the user did not ask for.
3. **Run it**: `cmd app_function execute-app-function --package <package> --function '<function id>' --parameters '<JSON parameters>'`. Write the parameters as one line of JSON following the description, wrapped in single quotes.
4. **Check the result**: the result is structured; on an error, read the message, fix the parameters and try once more, and if it still fails go back to the UI.

## Common pitfalls

- `cmd app_function` missing or an empty list: the phone is below Android 16 or this app offers no functions; go straight to the UI and do not keep trying other spellings.
- Write the full function id (with the package and `#`), and match parameter names and types to the description.
- Functions run in the background, so nothing changes on screen; do not run one again just because the UI did not change.
- Do not call functions of apps the user has blocked Ezer from accessing.

## What counts as done (evidence)

The function returns success, and its result (or a follow-up call to a read function) proves the step was done; open the app to take a look when needed.

## When to stop and hand over to the user

Ask the user first when a parameter is something only they know (account, amount, more than one possible recipient), or when the action cannot be undone, such as paying or deleting.
