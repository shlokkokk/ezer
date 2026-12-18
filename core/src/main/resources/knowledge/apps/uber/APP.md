---
name: uber
display: Uber
packages: ["com.ubercab"]
aliases: ["Uber", "uber"]
sites: []
open: Uber
description: Ride types, prices and trips
---
## What it is
Uber is a ride-hailing app, package `com.ubercab`.

## Layout
The bottom tabs are Home, Services, Activity and Account. "Where to?" on Home sets up a trip; entries such as Later schedule a trip for a set time.

## Features
- **Price estimates**: after entering pickup and destination you get a list of ride types with names, estimates in the local currency, ETAs, capacity and surge pricing. Prices usually need sign-in to show.
- **Trips**: Activity holds past and current trips; a booked trip shows the driver, license plate and arrival time.

## Known behavior
- The default pickup is the device GPS location, but it can be changed to an address in another city; there is a "Search another city" entry.
- Address fields have an X clear button; after typing, pick the match from the suggestion list.
- Airport addresses ask follow-ups such as "Which airline", which can be skipped with Skip.
- Field contents can change while typing, so read them again afterwards.
