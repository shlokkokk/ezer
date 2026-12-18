---
name: mail.google.com
display: Gmail
description: Searching, reading, writing and labelling mail in Gmail on the web
domains: ["mail.google.com"]
aliases: ["Gmail", "Google Mail"]
apps: ["gmail"]
open: mail.google.com
mode: desktop
---
## What it is
Google's web mail, which needs a signed-in Google account.

## Pages and URLs
Entry point `https://mail.google.com/`. Layout: the search box at the top; on the left Compose plus Inbox, Sent, Drafts, Spam, Trash and custom labels; the mail list in the middle. The UI language follows the account setting, so button names are not always English. Appending `#search/<encoded query>` to the current account URL searches directly, and the account index in the URL (such as `u/0`) is the signed-in account. Search syntax is in `references/gmail-search-syntax.md`.

## Features
- **List and search**: each row has sender, subject, date and unread state, but no body. The list scrolls virtually: rows above are removed as you scroll down, so the number of rows scrolled past is not the total number of emails.
- **Email body**: opening an email shows the sender, subject, body, time and attachments. Opening an email may change its unread state.
- **Compose, reply, forward**: use Compose for a new email; open the email first to reply or forward. Replies fill in recipient and subject automatically. After sending, the email appears in Sent; a closed compose window does not mean it was sent.

## Known behavior
Signing in to a Google account and "Verify it's you" are two different checks.
