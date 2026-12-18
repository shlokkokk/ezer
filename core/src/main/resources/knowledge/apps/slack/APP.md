---
name: slack
display: Slack
packages: ["com.Slack"]
aliases: ["Slack", "slack"]
open: Slack
description: Workspace communication: workspaces, channels, DMs and thread replies
---
## What it is
Slack is a team workspace communication app, package `com.Slack`. Content is separated by workspace, and inside each one organized into public and private channels, direct messages (DMs) and threads.

## Layout
The bottom navigation usually has four tabs: Home, DMs, Activity and You (some versions add Catch Up).
- **Home and channel list**: the current workspace icon and name at the top left (tap or swipe to open the workspace switcher and settings); a search bar or icon in the middle or on the right; below, grouped sections: unreads, Threads, public channels (prefixed `#`), private channels (with a lock 🔒), external shared channels and Canvases.
- **Channel chat**: the channel name, member count, search and the headphones icon (Huddle) at the top; the message timeline in the middle; the message input at the bottom, with shortcuts, `@` mentions, emoji reactions and the "+" attach button.
- **Thread view**: opened by tapping "X replies" under a message. The top says "Thread" with the channel name and a follow bell; the input at the bottom has an "Also send to #channel" checkbox.

## Features
- **Confirm the workspace and channel**:
  - The user may belong to several company or community workspaces. When the app opens, first check the workspace icon at the top left and the current channel title. If the target channel is in another workspace, tap the icon at the top left to open the sidebar and switch.
- **Thread replies**:
  - Team etiquette is to reply in threads. Long-press a message or tap its reply count to open the thread, then type and send; unless needed, **do not tick "Also send to #channel"**, to avoid flooding the channel.
- **Sending messages and formatting**:
  - The input supports bold, italic, strikethrough, code blocks and lists. Use `@` to mention a member, or `@here`/`@channel` to notify everyone.
- **Searching history**:
  - Global search supports filters: `in:#channel` limits to a channel, `from:@member` sets the sender, and `has:link` finds links.

## Known behavior
- **Leftover state and deep threads**: reopening often lands inside a thread or DM, hiding the channel list. Tap "←" at the top left to step back up.
- **Accidental huddles**: the headphones toggle at the top right of a channel starts a live voice room; tapping it turns on the microphone and plays a join sound, so do not tap it casually.
- **Permissions and archived channels**: a channel archived by an admin shows a read-only notice at the bottom, and nothing new can be typed.
- **2FA and SSO**: on first use or when a token expires, a browser or authenticator may open for SSO sign-in.
