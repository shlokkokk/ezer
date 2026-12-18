---
name: gmail
display: Gmail
packages: ["com.google.android.gm"]
aliases: ["Gmail", "Google Mail", "gmail"]
sites: ["mail.google.com"]
open: Gmail
description: Google's email app for sending and receiving mail, organizing by category and label, plus meetings
---
## What it is
Gmail is Google's email app, package `com.google.android.gm`. Other email accounts can be added and managed alongside.

## Layout
Two bottom tabs: Mail and Meet.
- **Mail**: the menu button ("Open navigation drawer") at the top left, the "Search in mail" box in the middle, and the avatar ("Account and settings") on the right. The list starts with the current inbox name (such as "Primary"), then summary rows for categories such as Updates and Promotions (with new mail counts), then the mail; a "Compose" button sits at the bottom right.
- **Drawer**: inbox categories (Primary, Promotions, Social, Updates); under "All labels": Starred, Snoozed, Important, Sent, Scheduled, Outbox, Drafts, All mail, Spam, Trash, Manage subscriptions, Create new label, plus custom labels; under "Google apps": Calendar and Contacts; "Settings" and "Help & feedback" are at the very bottom and need scrolling to see.
- **Meet**: "New meeting" and "Join with a code".

## Features
- **Mail list**: one row per email; the element name joins "Unread", sender, subject and snippet; the date and star are separate elements. Tapping the sender avatar selects the email rather than opening it.
- **Search**: tap the search box at the top; it has a back button, an input and filter chips: Labels, From, To, Attachment.
- **Accounts**: tapping the avatar opens the account sheet: Manage your Google Account, switch account, Add another account, Manage accounts on this device, storage usage.
- **Settings**: at the bottom of the drawer; the first level is "General settings", one row per account, and "Add account".

## Known behavior
- On first open or after an update, these appear in turn: a "Gmail has a new look" intro ("Got it"), a page for managing all email addresses ("Take me to Gmail"), the system notification permission prompt ("Don't allow", "Allow"), a Meet intro card ("Learn more", "Got it"), and a tip card at the top of the list ("Dismiss").
- The system notification permission prompt has no readable elements and Back does not close it; tap the buttons on screen.
- The first visit to the Meet tab shows "Allow Gmail to make and manage phone calls" ("Cancel", "Grant permission"), with no readable elements.
- The account sheet has no readable elements; rely on the screenshot.
- When the drawer or search page is open, the mail list behind it stays in the element list, with drawer items listed after the mail.
- Pressing Back in the mail list exits the app.
