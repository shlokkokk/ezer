---
name: discord
display: Discord
packages: ["com.discord"]
aliases: ["Discord", "discord", "DC"]
open: Discord
description: Communities with voice and text chat: servers, channels, DMs and friends
---
## What it is
Discord is a community chat app, package `com.discord`. Content is organized into servers (guilds) and channels, and it also has direct messages (DMs) and voice calls.

## Layout
The bottom navigation usually has four tabs: Servers, Messages, Notifications and You (profile); some versions have a separate search tab.
- **Server and channel drawer**: the server list is on the left (DMs at the top, joined server icons below, and "+" add and "Explore" at the bottom). Tapping a server expands its categories and channels (# text channels, 🔊 voice channels, 📢 announcements, 💬 forums).
- **Chat**: the top shows the current channel name (`#channel-name`) or DM partner, with a back/drawer button on the left and search, notifications and the member list on the right. The input area at the bottom has the attach "+", Nitro gift, GIF, stickers, and the text field "Message #...".
- **Messages page**: search and a "New message" button at the top, with friends' online status and recent DMs.

## Features
- **Work out where you are (do not be misled by leftover state)**:
  - The app often reopens exactly where it was left (a deep channel in some server, a post or a DM).
  - **Do not post unrelated messages or search unrelated things in whatever channel it opened on.** For a DM, switch to the Messages tab first; for another server, tap the back/drawer button at the top left to reach the server list, then switch.
- **Finding and posting channel messages**:
  - Pick a text channel from the server's channel list.
  - Type in the input field and send. To reply to a specific message, long-press it and choose "Reply".
- **Search scope**:
  - The search bar at the top of a channel searches the current channel (`in:#...`) or server by default.
  - To search people or servers globally, use the search/explore entry in the bottom navigation.
- **Voice channels**: tapping a voice channel opens a preview panel; tap "Join Voice" to connect. A green call bar stays at the top; tap the hang-up button at the top right to disconnect.

## Known behavior
- **Leftover state**: reopening lands in the last channel. Before a new task, check the title and the back button at the top left, and go back to the top level before navigating.
- **No permission to post**: in read-only channels (announcements, rules) the input becomes "You do not have permission to send messages in this channel" and is greyed out; do not try typing there.
- **Slow mode**: a countdown bar shows below the input, and you cannot post again until it reaches zero.
- **New server rules**: on joining a server a banner often says a few steps are needed before talking; tap "Complete" and agree to the rules to unlock typing.
- **Forums and threads**: in forum channels, open a specific post first to reply inside it.
- **Full-screen media picker**: after "+" opens the media picker, Back usually closes the picker first.
