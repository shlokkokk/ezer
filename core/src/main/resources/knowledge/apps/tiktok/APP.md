---
name: tiktok
display: TikTok
packages: ["com.zhiliaoapp.musically"]
aliases: ["TikTok", "tiktok", "Tik Tok"]
open: TikTok
pace: careful
description: Short video and live streaming social app: For You feed, creating, search and messages
---
## What it is
TikTok is a globally popular short video and live streaming app, package `com.zhiliaoapp.musically`. It has strict automation detection, so browse at a moderate pace (`pace: careful`).

## Layout
The bottom navigation has five tabs: Home, Friends, + (create), Inbox and Profile.
- **Home**: the top middle switches between For You, Following, Friends and LIVE; search is at the top right. The body is a full-screen vertical feed of short videos.
- **Right-hand action column**: from top to bottom, the creator avatar (with a red follow plus), the heart (like count), the comment bubble (comment count), the yellow bookmark (save), the share arrow (repost, send in a message, copy link), and the spinning sound disc at the bottom right.
- **Search**: reached from the search icon at the top right of Home, with tabs for Top, Users, Videos, Sounds, LIVE and Hashtags.
- **Inbox**: DM conversations and online contacts at the top, with system notifications and activity (likes, comments, new followers) below.

## Features
- **Swiping through the feed**:
  - Swipe up for the next video and down for the previous one.
  - Tap anywhere on the screen to pause or resume.
- **Interacting and reading comments**:
  - Double-tap the video or tap the heart to like.
  - Tap the bubble to open the half-screen comment drawer; scroll through comments, like good ones, or write a reply in the "Add comment..." box at the bottom. Swipe the drawer down or tap "×" at the top left to close it.
- **Following creators and sounds**:
  - Tap the "+" under the creator's avatar to follow, or tap the avatar or username to open their profile with all their posts and pinned videos.
  - Tap the spinning disc at the bottom right to open that sound's page, with other popular videos using the same audio.

## Known behavior
- **Anti-automation and scrolling too fast**: rapid paging or repeated fast taps trigger stuck scrolling or a puzzle CAPTCHA, so follow `pace: careful`.
- **Forced sign-in prompts**: when signed out, after a few videos a "Log in to TikTok" full-screen page often appears that cannot be skipped (Google, Facebook or phone number sign-in).
- **Live rooms in the feed**: live rooms occasionally appear in the feed (marked with a red "LIVE" badge and a different layout); swipe up to move past them.
