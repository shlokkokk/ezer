---
name: netflix
display: Netflix
packages: ["com.netflix.mediaclient"]
aliases: ["Netflix", "netflix"]
open: Netflix
description: Movie and TV streaming: searching titles, choosing episodes and My List
---
## What it is
Netflix is a global movie and TV streaming app, package `com.netflix.mediaclient`. It streams and downloads movies, series, documentaries and anime.

## Layout
On first open or when switching back, a "Who's watching?" profile picker often appears.
- **Home**: "Shows", "Movies" and "Categories" chips at the top, with the cast icon and search at the top right. A featured title poster sits at the top, followed by rows such as "Continue Watching", top picks, "Top 10 Today" and "My List".
- **Bottom navigation**: Home, New & Hot, and My Netflix (downloads and lists).
- **Title page**: a trailer or poster at the top, then the title, year, maturity rating, number of seasons and quality (HD/4K), followed by two large buttons: a white "Play" and a grey "Download". Lower down are episodes (with a season dropdown), similar titles and cast and crew.
- **Full-screen player**: tap the screen to show controls: pause/play, back 10 seconds and forward 10 seconds in the middle; the progress bar at the bottom; and a toolbar with Lock, Episodes, Audio & Subtitles, Playback speed (0.5x to 1.5x) and Next Episode.

## Features
- **Choosing a profile**:
  - If it opens on the profile grid, tap the target profile to enter its home. If the profile has a 4-digit PIN, enter it on the keypad.
- **Searching titles and genres**:
  - Tap search at the top right and enter the title in its original or local name, or an actor or director. Results show as a poster grid.
- **Choosing episodes and seasons**:
  - On a series page, scroll down to Episodes, tap the "Season 1" dropdown to switch seasons, then tap an episode row to play.
- **Audio and subtitles**:
  - In the player controls tap "Audio & Subtitles" to open the panel, then choose the audio track (such as English 5.1) and subtitles (such as English). Apply at the top right.

## Known behavior
- **DRM black screen (FLAG_SECURE)**: because of copy protection, the video area is all black in screenshots. **This is normal protection, not a loading failure or crash.** Use the element tree and screen controls for the UI.
- **Leaving the player**: in full-screen playback, press Back or tap "←" at the top left to return to the title page.
- **Download limits**: some titles have no download button for licensing reasons; on mobile data it may say downloads are Wi-Fi only, which is a setting, not an error.
