---
name: google-calendar
display: Google Calendar
packages: ["com.google.android.calendar"]
aliases: ["Google Calendar", "Calendar", "gcal"]
sites: ["calendar.google.com"]
open: Google Calendar
description: Scheduling and time management: creating events, switching views and reminders
---
## What it is
Google Calendar is Google's official scheduling app, package `com.google.android.calendar`. For web knowledge see `calendar.google.com`. It creates events and tasks on the phone and shows the schedule.

## Layout
The top bar has the menu on the left, the current month title in the middle (tap to expand a month view and jump to a date), and on the right a "Today" button (a calendar icon with today's date), search and the account avatar.
- **Drawer**: switches the main view: Schedule, Day, 3 Days, Week and Month; below it lists each Google account and its calendars (personal events, work, Tasks, birthdays, holidays) with checkboxes.
- **Floating create button (+)**: the colored "+" at the bottom right offers Event and Task.
- **Event details**: tapping any event opens a full-screen page with the title, time range, location, Google Meet link, guest list (with responses: accepted, maybe, declined) and notes. A pencil edit icon and a three-dot menu with delete are at the top.

## Features
- **Viewing the schedule**:
  - To check a day's schedule, switch to Day or Schedule in the drawer and scroll the timeline to read events and conflicts.
- **Creating an event**:
  - Tap "+" at the bottom right, choose Event, and enter the title at the top.
  - **Time**: events are not all-day by default. For a specific time, set the start and end pickers precisely; for an all-day item, turn on "All-day".
  - **Location and notification**: enter an address in "Add location", and set a reminder such as 10 minutes or 1 day before in "Add notification".
  - Tap "Save" at the top right to create it.
- **Deleting and editing recurring events**:
  - Open the event, tap the three-dot menu at the top right and choose Delete. For a recurring event a dialog offers "This event", "This and following events" and "All events"; choose exactly what the task asks.

## Known behavior
- **Multiple accounts and hidden calendars**: with several Google accounts signed in, events may belong to different work or personal calendars. If an event is missing from the main view, open the drawer and make sure the target calendar is checked and visible.
- **Permission prompts**: first use may ask for the system calendar read and write permission.
