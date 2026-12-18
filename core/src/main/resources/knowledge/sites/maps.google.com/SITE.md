---
name: maps.google.com
display: Google Maps
description: Look up place details and driving, transit and walking routes
domains: ["maps.google.com"]
aliases: ["Google Maps", "gmaps"]
apps: ["google-maps"]
open: maps.google.com
mode: desktop
---
## What it is
Google's web maps, for place information and routes, usually without sign-in. The actual URLs live under `google.com/maps`, sharing the google.com domain with Google Flights and others.

## Pages and URLs
- Search: `https://www.google.com/maps/search/<encoded query>`.
- Directions: `https://www.google.com/maps/dir/<encoded start>/<encoded destination>`.

## Features
- **Places**: name, address, rating and review count, open status, full hours and phone. Hours and phone need to be expanded in the details to be seen.
- **Directions**: open the directions panel, enter start and destination, and switch the travel mode (driving, transit, walking and so on). Each mode lists several options, each with time, distance, roads or transit lines and notes.

## Known behavior
- A place name in the URL does not mean the page has that place selected; many branches share a name, so check the name, address and city on the page.
- Pressing Enter in the start or destination field may pick the current location, a recent search or another place with the same name; tapping from the suggestion list is more reliable.
- Switching travel mode or opening another option card refreshes the whole page, so earlier readings belong to the previous state.
