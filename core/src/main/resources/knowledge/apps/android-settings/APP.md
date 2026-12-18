---
name: android-settings
display: Android Settings
packages: ["com.android.settings"]
aliases: ["System settings", "Phone settings", "Android Settings", "Settings"]
sites: []
open: Settings
description: Android system settings for network, display, permissions, accounts and system info
---
## What it is
The built-in Android settings app, package `com.android.settings`.

## Layout
The home page is a list of categories with a search box at the top; categories lead to nested sub-pages and detail pages. Setting names, categories and nesting vary by Android version and phone maker, and some makers add their own entries. The back button's text and look change from page to page; judge whether you are back on the home page by the page title and structure.

## Features
- **Searching settings**: the search box at the top finds a setting by name directly.
- **Toggle settings**: Wi-Fi, Bluetooth, airplane mode, location and so on. A toggle's state is sometimes shown only by color and position, and the UI tree may have no explicit "on/off" text.
- **About phone**: model, Android version and so on; the same page may also show identifiers such as the serial number, IMEI and device name.
- **Permissions, developer options, accounts, security, system updates, install sources, reset**: changes here really change the device state.

## Known behavior
Tapping a toggle switches it immediately, so when you only want the current state, read the accessibility properties or look at a screenshot instead of tapping.

On Ezer's task screen, some phones' home list items do nothing when tapped: tested on a Huawei Mate X2 (HarmonyOS 4.2), rows such as "About phone", "Battery" and "System & updates" could not be opened by element or by coordinate; the search box at the top does open, and typing the item name and tapping the search result gets in.
