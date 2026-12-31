# App access

Settings › Safety and privacy › App access controls Ezer's standard phone tools per package name. New apps and apps whose access was never set are allowed by default, including finance apps. Blocking applies only to the packages the user turned off; apps installed later are never blocked automatically. Clones and work profile copies with the same package name share the rule.

Once blocked, the standard phone tools refuse to read or operate the app automatically and return `app_blocked`. Changing access while a task runs also affects later calls. After `app_blocked`, the model first reassesses the route: if another app, a share target or a web path works, it continues. If the target app is required, it tells the user the app is blocked under Settings › Safety and privacy › App access and that they can allow it, instead of ending with the raw error code. Answers and error explanations use the language of the user's message. With an empty block list, a missing package name is never a reason to refuse. With a non-empty list and ownership that cannot be confirmed, it waits briefly and reads once more; if ownership still cannot be confirmed it returns `app_access_unverified` without changing access. If the access file is corrupt nobody knows which apps were blocked, so every app is refused with `app_access_unreadable` until the user resets the list on the settings page. Notifications are not taken in either, and those already kept stay. The task and the page both say why. A screen the user shares by hand still works, because that is their own act. Sensitive authorization screens return `app_access_protected` and are handed to the user.

When the App access page opens it only reads the apps this phone can launch, and sends nothing to any model. The page has an explanation, search and the list: blocked apps are grouped at the top under "Blocked" (shown only when there are any), and the rest are under "All apps", sorted by name. Each app has a switch, and tapping the whole row toggles it too. The "App access" row on the settings home says "N blocked" when apps are blocked. The earlier AI categorization (groups, reasons, editing categories, recommended blocks) has been removed: it only affected list order and never decided access, and categories saved by old versions are ignored when read. Page text follows the UI language.

When the user deliberately shares the screen of a blocked app, they can choose:

- **Allow screen sharing only**: they can share this app's screen from now on, while automatic reading and operation stay blocked; this can be revoked on the App access page.
- **Allow this app**: restores normal access and continues this share.
- **Cancel sharing**: nothing is captured or shared and access does not change.

A deliberate share includes the image and the text on the same screen. The source is confirmed before capture, and permission is checked again after capture and before sending; in multi-window mode every app involved must be covered. Allowing the app clears the separate share permission, and blocking it again requires granting again.

With an empty list, App access does nothing extra: no window checks and no App access rules in the system prompt. With a non-empty list, a screen read checks ownership using the window information that comes with that read; when the window has not changed, an immediately following read reuses that check (for up to 1 second).

When opening an app with `wait` to wait for another task to release it, the target is checked first: a blocked app returns `app_blocked` immediately instead of waiting. Waiting only looks at the occupancy registry, does not read the screen and skips the window check.

## Limits

This feature only constrains the standard phone tools. Shell commands, the sandbox and computer access (MCP) are not gated by it. Arbitrary Android shell and Linux commands keep their existing abilities and CommandSteer behavior. Scripts that call the standard phone tools are still gated; arbitrary commands themselves and file access under the same UID are not isolated in this version, so App access rules must not be described as protection against those paths. The prompt asks the AI to respect blocks, but that is not an enforced shell restriction.

Third-party apps can still launch a blocked app. The package check stops the standard tools from following up, but cannot recall input already submitted to Android, and does not promise zero races between the check and the input. History and content already sent to a model are not deleted retroactively. Detecting an app that was uninstalled and reinstalled depends on refreshing the list and is not an identity isolation guarantee.
