---
name: spotify
display: Spotify
packages: ["com.spotify.music"]
aliases: ["Spotify", "spotify"]
open: Spotify
description: Music and podcast streaming: playback, playlists, search and library
---
## What it is
Spotify is a music and podcast streaming app, package `com.spotify.music`. It covers songs, albums, user and recommended playlists worldwide, and all kinds of podcasts.

## Layout
The bottom navigation usually has three tabs: Home, Search and Your Library (some versions have four, including Create).
- **Home**: the avatar at the top left (settings and profile), with "All", "Music" and "Podcasts" filter chips; the body is a grid of recently played albums and playlists and personalized recommendations.
- **Search**: the search bar "What do you want to listen to?" at the top opens the input screen; browse categories (pop, podcasts, charts and so on) are tiled below.
- **Your Library**: filters for Playlists, Podcasts, Artists and Albums at the top, showing Liked Songs, your playlists and followed podcasts. The "+" at the top right creates a playlist.
- **Mini player**: floats above the bottom navigation, with the current cover, title, artist and play/pause.
- **Full-screen player**: a large cover at the top, then the song and artist name with the add/heart icon, then the progress bar, shuffle, previous, play/pause, next and repeat. Swipe up for synced lyrics.

## Features
- **Full-screen player in the way**:
  - If the full-screen player was open when the app was last closed, it may reopen there and **cover the bottom navigation**. Tap the down arrow "v" at the top left or swipe down from the top to shrink it to the mini player before you can reach Search and Your Library.
- **Searching and playing precisely**:
  - Type a song or artist in the search bar. On the results page use the chips at the top to switch to Songs, Artists, Playlists or Albums, to avoid tapping the wrong thing in mixed results.
  - An artist page lists Popular tracks at the top.
- **Playlists and likes**:
  - The three-dot menu next to a song offers Add to playlist, Add to Liked Songs, Go to artist and Go to album.
  - In Your Library tap "+", enter a playlist name and tap "Create" to make a playlist.
- **Devices**: the device icon (speaker/monitor) in the mini player or full-screen player switches audio output (this phone, Bluetooth headphones, speakers on the network).

## Known behavior
- **Free tier limits**: on mobile, free accounts tapping a song usually start Shuffle mode and cannot play arbitrary songs on demand; skips are capped per hour (usually 6), after which Next is greyed out.
- **Audio and video ads**: free accounts get full-screen ads between songs or periodically, which cannot be skipped or scrubbed.
- **Premium promotions**: full-screen offers such as a free month or "Upgrade to Premium" pop up often; close them with the "×" at the top right or "No thanks/Skip" at the bottom.
- **Offline downloads**: downloading songs or playlists for offline listening is a Premium feature; for free accounts the download toggle is greyed out or shows an upgrade prompt.
