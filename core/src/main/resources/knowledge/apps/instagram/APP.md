---
name: instagram
display: Instagram
packages: ["com.instagram.android"]
aliases: ["Instagram", "instagram", "IG", "insta"]
sites: ["instagram.com"]
open: Instagram
pace: careful
description: Photo and Reels social network: feed, stories, explore and direct messages
---
## What it is
Instagram is a global photo and short video social app, package `com.instagram.android`. For web knowledge see `instagram.com`. The platform has strict anti-automation measures, so browse at a moderate pace (`pace: careful`).

## Layout
The bottom navigation has five tabs: Home (feed), Search & Explore, + (create), Reels and Profile.
- **Home**: the Instagram wordmark at the top left, and the notifications heart and direct messages entry (paper plane / Messenger icon) on the right. A horizontally scrolling row of Stories avatars is at the top, above a single-column feed of photos and videos.
- **Post card**: poster avatar, username, location and a three-dot menu on top; a single image, a carousel (with dot indicators below) or a video in the middle; then like (heart), comment (bubble), share (paper plane) and save (bookmark), followed by the like count, the caption and "View all X comments".
- **Explore**: a grid of popular photos and videos, with the global search box at the top.
- **Reels**: a full-screen vertical video feed, with like, comment, share, save and the original audio entry stacked on the right.
- **Direct messages**: reached from the paper plane at the top right of Home, with recent chats, active followers and a search box.

## Features
- **Leftover state and backing out**:
  - If the app opens on full-screen Reels or deep inside a DM, the bottom navigation may be hidden. Tap "←" at the top left or press Back to leave that module and return to Home.
- **Watching Stories**:
  - Tap an avatar circle to open stories. Each one plays for a few seconds and moves on; tap the right half of the screen to skip ahead, the left half to go back, and swipe down from the top to close.
- **Carousels**:
  - For carousel posts with dot indicators, **swipe left across the image** to see the following images or videos.
- **Liking and commenting**:
  - Double-tap the image or tap the heart to like; tap the bubble to open the comment drawer, type in the input at the bottom and tap "Post".

## Known behavior
- **Screenshots and all-black screens (FLAG_SECURE)**:
  - Most ordinary feed and public post pages screenshot normally on most phones, so try screenshots and visual analysis as usual.
  - In Vanish Mode DMs, View Once media, or strict privacy modes on some phones, the system enables `FLAG_SECURE` screenshot protection and screenshots come out all black.
  - **An all-black screenshot is not a crash or a freeze**: switch to reading the accessibility node text (`interfaces`) to identify UI elements and text, or press Back to leave the protected screen. Screenshotting View Once media in DMs may notify the other person, so avoid it unless necessary.
- **Rate limits (pace careful)**: rapid repeated likes, fast frequent scrolling or many DMs in a short time trigger "Try again later" action blocks; leave gaps between actions.
- **The DM entry is not in the bottom bar**: there is no separate DM tab; the entry is fixed at the top right of Home. If you are not on the Home tab, switch to the first bottom tab to see it.
- **Save login and contact sync prompts**: after signing in or updating, full-screen prompts such as "Save your login info?" and "Find your Facebook friends" often appear; tap "Not now" to skip.
- **Full-screen create mode**: the "+" in the middle opens a full-screen camera or gallery picker; tap "×" at the top left to cancel and exit.
