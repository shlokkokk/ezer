# Compose device tests fail during input initialization

On their first run, two new device tests both failed during `Espresso.onIdle` initialization with `NoSuchMethodException: android.hardware.input.InputManager.getInstance`. Nothing had been tapped or long-pressed yet, so the result says nothing about the feature under test.

When diagnosing, check the Espresso version resolved in the **test APK**. Version 3.5.0, pulled in indirectly by the Compose test libraries, uses a reflection entry point that does not exist on SDK 37 devices; the [Espresso 3.7.0 release notes](https://developer.android.com/jetpack/androidx/releases/test#espresso-3.7.0) list the fix. Pin the fixed version in `androidTestImplementation` only, rebuild, reinstall the test APK over the old one and run the same test again; there is no need to change the phone's hidden API policy.

Verified once: on the same SDK 37 device and the same Dev app, replacing only the test package turned two initialization failures into two passes, including clipboard assertions for long press, drag selection, select all and copy all.

Scope: the stack trace above appears before the test body runs. A different failure happens during **clipboard read-back** right after a reinstall: the same phone's `ClipboardManager` accepts writes but refuses reads because the test window does not have focus yet, so the assertion gets null. Waiting for `Activity.hasWindowFocus()` in that test made "reinstall, then start the test immediately" pass. That timing problem is unrelated to Espresso initialization; if text is read but the range is wrong, check the selection in the reply component.
