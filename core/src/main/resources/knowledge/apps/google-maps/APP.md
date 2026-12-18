---
name: google-maps
display: Google Maps
packages: ["com.google.android.apps.maps"]
aliases: ["Google Maps", "maps", "Maps", "gmaps"]
sites: ["maps.google.com"]
open: Google Maps
description: Maps and navigation, route planning, place search and exploring nearby
---
## What it is
Google Maps is Google's maps and navigation app, package `com.google.android.apps.maps`. For web knowledge see `maps.google.com`. It offers worldwide maps, place search, multi-mode route planning and live voice navigation.

## Layout
The global search box "Search here" is at the top, with a microphone and the account avatar on the right. Category chips (restaurants, gas, groceries, coffee, hotels and so on) sit below it.
- **Map controls**: the layers button at the top right of the map (default, satellite, terrain, transit, traffic), and on the lower right a compass and the "your location" crosshair.
- **Bottom navigation**: Explore, Go, Saved, Contribute and Updates.
- **Place sheet**: tapping a map pin or picking a search result slides up a half-screen card with the place name, rating and review count, open status, category, Directions, Start, Call, Save and Share. Dragging it up shows full opening hours, the website, menu, user photos and the popular times chart.
- **Route planning panel**: two inputs at the top (start defaults to "Your location", end is the destination), with travel mode icons below (drive, transit, walk, ride-hailing, bike). Each mode lists suggested routes with time, distance and traffic colors (green clear, yellow slow, red jammed).
- **Turn-by-turn navigation**: tapping the green "Start" opens a full-screen dark navigation view with the next turn arrow and distance at the top, remaining time, ETA and distance at the bottom, and mute, search along route and a red exit "X" on the side.

## Features
- **Clearing leftover state and overlays**:
  - If it opens on a large card for the last place or a route panel, the map is mostly covered. Tap "←" at the top left, or drag the handle at the top of the half-screen card down, to get back to global search.
- **Searching places and reading details**:
  - Type a business, building or full address in the search bar and tap the target in the suggestion list.
  - For hours and phone, swipe up to expand the place page and tap the "Hours" dropdown to see each day of the week.
- **Comparing route modes**:
  - Tap the blue "Directions" button to open planning, then tap transit, walk or drive as the task needs.
  - In transit mode, tap an option to expand transfer stops, departure times, walking directions and fares.
- **Starting and stopping navigation**:
  - "Start" begins live guidance; if you only need the directions without navigating, tap "Steps" (or "Steps & more") to read every step as text.
  - **Exiting navigation**: in the navigation view tap the "X" at the bottom left or right and confirm "Exit navigation"; do not do unrelated tasks while navigating.

## Known behavior
- **Location permission and GPS prompts**: without precise location permission, or with GPS off, a system dialog such as "To continue, turn on device location" often appears; tap "OK" or "While using the app".
- **Overlapping pins and multiple results**: searches in busy areas show many red pins; swipe the bottom card left and right to step through results.
- **Offline map suggestions**: on a weak network or for a first long route it may suggest downloading an offline map; tap "Later" to skip.
