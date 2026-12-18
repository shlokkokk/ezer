---
name: miniapp-authoring
display: Build mini apps
description: Use when the user wants a small ongoing tool (ledger, list, tracker): manifest, UI assembly, incremental edits
aliases: ["build a mini app", "make a small tool", "make a ledger", "make a list", "make a tracker", "edit a mini app", "add a feature to a mini app", "mini app"]
terms: ["mini app", "small tool", "ledger", "list", "tracker", "habit check-in", "log", "price watch", "pickup code", "add a field", "change the UI"]
---
## When to build one

- Build a mini app when the user wants a small tool they will log into and look at again and again (ledger, list, habit check-in, tracker, price watch, parcel pickup codes), or when the user says "turn what we just did into a mini app".
- For a one-off result (working out a sum, tidying a table, making a file), just give it; do not build a mini app. The user's preferences and facts ("I don't eat cilantro") go into memory; how to do a kind of task from now on is a skill.
- If an existing mini app can do the job, use it (it is in the mini app index at the start, or `miniapp_open` without an id lists them all); to add a feature, change it rather than creating another one for the same thing.
- Building and editing only go through `miniapp_save`. If you do not have that tool, tell the user truthfully it cannot be changed this time; never say it is done.

## Two things to settle first

When the user gives only one line ("make me something to track spending"), use `ask_user` to settle the one or two points that most affect the design; do not ask about what the user already made clear:

1. **What to record and what to see**: which fields each record has (amount, category, date, note...), and which summaries or charts they want.
2. **Where the data comes from**: the user logs it in the UI, asks Ezer to log it in chat, or it is logged automatically (checking a web page or app on a schedule, or logging when a certain app's notification arrives). Only automatic logging needs data sources (feeds).

Once settled, build it; do not read the whole manifest back for confirmation.

## The manifest app.json

The whole manifest is one JSON object. Unknown keys are rejected; default values need not be written.

- schema: write 1.
- name: a short human-readable name. description: one sentence for people.
- forEzer: one or two sentences for Ezer on "when to use it and which action to use"; it goes into the starting index and only the first 60 characters are shown, so put what matters first. When there are amounts, say which currency (such as "amounts are in USD").
- tables: table name → `{"columns": {column name → column declaration}}`. Table and column names start with a lowercase letter, use only lowercase letters, digits and underscores, and are at most 40 long. Every table automatically has _id, _created, _updated (milliseconds) and _source (who wrote it); do not declare them.
- Column declaration: type is required; required (whether it must be filled, default false); default (default value; time may be "now", date may be "today"); values (allowed values for enum, required); ref (which table of this app a ref column points to).
- actions: action name → action declaration (action names follow the same naming rule). Data is written only through actions: the same goes for the UI, Ezer, data sources and scripts.
- feeds: data sources (omit if none).
- uses: extra capabilities used (omit if none).
- ui: the UI entry point, default ui/index.html. lib: the component library version, default 1, no need to write it.

### Column types

| type | Stored as | Given when written through an action |
|---|---|---|
| text | text | string |
| number | number | number |
| money | integer, hundredths of the main unit (called "cents" below: 12.5 is stored as 1250) | main unit (dollars, euros, rupees...), such as 12.5 |
| bool | 0 / 1 | true / false |
| time | millisecond timestamp | "now", local time "2026-11-30T12:00", milliseconds, or just a date or "today" (midnight that day; as a filter bound it compares against the whole day, see filters) |
| date | yyyy-MM-dd text | "2026-11-30" or "today" |
| enum | one of values | one of values |
| ref | _id of a row in another table | integer |
| json | JSON text | any JSON |
| file | relative path under data/files/ | relative path (the UI picks it with ezer.ui.pickFile) |

### Action kinds

Every action needs a title (a human-readable name) and a kind.

| kind | What it does | What to write |
|---|---|---|
| insert | Inserts a row, validated per column, with defaults for missing columns | table; params optional: accept only these columns (omit to accept all); if given, it must include required columns without defaults |
| update | Changes the given columns by _id | table; params optional: only these columns may change |
| delete | Deletes a row by _id | table |
| query | Fetches rows by conditions | table, filters, orderBy, limit (1 to 1000) |
| aggregate | Grouped summaries | table, groupBy, count: true, sum / avg / min / max (lists of columns), filters; output columns are count, sum_<col>, avg_<col>... |
| ask_ezer | Hands goal to Ezer as a task with the user present | goal, params; uses must include task |
| ai | Calls a lightweight model once | prompt, params; then optional: the model's JSON reply is passed as parameters to that write action; uses must include ai |
| script | Runs a Python script from the package in the sandbox | file, inputs, writes; uses must include script |

- filters: parameter name → "<column> <comparison>", where the comparison is = != < <= > >= like, such as `"from": "at >="`; each parameter given in a call adds its condition. When a time column's bound is only a date, the comparison is literal and covers the whole day: < is before that day, <= up to the end of that day, > after that day, >= from midnight that day; so to include the day in "up to a day" write <= (`"to": "at <="`). orderBy is "<column>" or "<column> desc".
- In goal and prompt, {{parameter}} is filled with this call's parameters. **Every {{name}} must be listed in that action's params**, or it cannot be saved. Templates only fill values and cannot build SQL.
- ask_ezer is for UI buttons (ezer-ask): Ezer calling it itself is rejected, so just do the work directly. In goal, say where to look, which write action to call with `miniapp_run` afterwards, and how to fill the parameters.
- When ai has then, the prompt must ask the model to reply with only one JSON object whose keys are that write action's parameters.
- script: file is a Python file under scripts/ in the package, saved along with files. inputs maps names to read-only SQL, run in advance and written together with the call parameters to a JSON file whose path is the script's first argument, with the content {"params": …, "inputs": {name: {"columns": […], "rows": […]}}}. The script never touches the database; it only prints {"writes": [{"action": write action, "params": {…}}], "message": "one-line note"} on the last line of standard output. Only write actions listed in the declaration's writes may appear in writes; the whole run is one batch with a 60-second limit. money in inputs is in cents; convert back to the main unit in the parameters you write. For UI buttons use <ezer-run>: phones without a sandbox cannot run scripts, and it greys itself out and says why automatically, which hand-written buttons cannot do.

### Data sources (feeds)

Each entry has: id (naming rule), title, on (exactly one of the three kinds below), then (which write action writes it), fill (fixed parameters, optional; keys must be columns the then action accepts, not internal columns such as _created; for notification feeds the values must also convert: categories must be in the enum's values, amounts must be numbers, and _id for update and delete must be an integer row id. Bad values that a regex or the model cannot override are reported on save; the rest are checked when actually written). Every feed is off when installed, and **only the user can turn it on**: they open the mini app, tap "Data sources" in the menu and turn each one on; notification feeds also need notification access for Ezer there (that page has a button), and the user can choose which apps' notifications to log. You cannot turn them on, whatever tool you use, through system settings or by tapping the screen, so do not try; when the user wants one on, tell them where to tap.

1. **Scheduled**: `"on": {"schedule": {"dailyAt": ["09:00", "21:00"]}}` (weekdays may be added, 1 to 7 for Monday to Sunday) or `{"schedule": {"everyMinutes": 60}}` (at least 15). goal is required: what Ezer, with nobody present, should go do (which web page or app to open and what to look at); once it has the data it writes through then.
2. **Web condition**: `"on": {"webCheck": {"condition": "Open a page and check whether it is in stock", "everyMinutes": 60}}` (at least 15). condition is a read-only check, and goal runs only when it is met; goal is required.
3. **Notification**: `"on": {"notification": {"apps": [], "match": "regex"}}`. The regex's named groups (?<column>…) become the write action's parameters directly (amounts captured are in the main unit); leave apps empty, and the user picks them after installing. With "ai": true, columns the regex did not capture (required or optional, except those with defaults) are filled by a lightweight model from the notification text, and uses must include ai; once the required ones are present, columns the model could not fill are written empty. Notification text is outside input and is only used as parameter values. Every required parameter of the then action (insert columns that are required without a default; _id for update and delete) needs a source: written in fill, captured by a named regex group, or "ai": true (the last two only for columns the action accepts); otherwise saving fails. Notifications can only update or delete the one row fixed in fill; to log one entry per notification, use insert.

### uses

- ai: ai actions, and ai filling for notification feeds.
- task: ask_ezer actions.
- script: script actions.
- net: the page sends its own https requests. Prefer data sources for outside data so Ezer fetches it; declare this only when the page itself really needs to call an https endpoint.

When someone imports another person's mini app, the user sees each of these capabilities, so do not declare ones you do not use.

## The UI

The entry file (ui/index.html) is one HTML page **assembled only from the component library**: no frameworks, and no other scripts, fonts or images. Skeleton:

```html
<!doctype html>
<html lang="en">
<head>
  <meta charset="utf-8">
  <meta name="viewport" content="width=device-width, initial-scale=1">
  <title>Ledger</title>
  <link rel="stylesheet" href="https://lib.ezer.local/1/ezer-ui.css">
  <script src="https://lib.ezer.local/1/ezer-ui.js"></script>
</head>
<body>
  …components…
</body>
</html>
```

- **By default the page has no network**: only two locations load, the package's own files (https://app.ezer.local/) and the component library (ezer-ui.js and ezer-ui.css under https://lib.ezer.local/1/); requests to anything else (fetch, CDNs, web images and fonts) are blocked. Links on the page open in the system browser when tapped. Prefer data sources for outside data so Ezer fetches it; only when the page itself really needs to call an https endpoint, declare net in uses; then the page can send https requests, and users see this when importing.
- Colors, fonts, corner radii and dark or light mode follow Ezer's theme, so do not write your own color scheme; for layout, keep a little CSS in the page and use variables such as var(--ezer-fg) and var(--ezer-accent) for colors. Fixed text inside components is supplied by Ezer in the user's language; titles and labels you write on the page use the user's language.
- A component's query is raw read-only SQL and sees stored values: **money columns are in cents**, so to show the main unit write amount / 100.0 in the SQL; time is in milliseconds. Declared actions used through action already return the main unit. **Components never convert amounts themselves**: ezer-list, ezer-stat, ezer-chart and ezer-calendar show exactly what the query returns; amounts entered in ezer-form are in the main unit and passed to the write action as-is.
- Include _id and _source in list queries: deletion and source badges depend on them. A source badge's "Undo this" needs to know which table the row is in: it uses the table of action, then of the delete action, and otherwise the outermost FROM table in the SQL.
- Components refresh themselves when data changes, so do not write refresh code. If the components are enough, write no script; if you must, use only the ezer interface below, and keep it short.

### Components

| Tag | Attributes | What it does |
|---|---|---|
| <ezer-list> | query="SQL" or action="query action"; item="template"; delete="delete action" | Lists rows, with {{column}} in item replaced by the row's value (time columns shown as local time); without item it joins columns with ·; tapping a row expands all columns; deleting needs two taps; every row has a source badge |
| <ezer-form> | table="table"; action="write action"; fields="col,col"; labels="name,name" (optional, matching fields one to one; column names shown if omitted) | Builds inputs from the table structure (number inputs for money and numbers, a dropdown for enum, a switch for bool, pickers for time and date, a text box for text); unfilled columns get defaults; the button is the action's title; clears and shows a notice after submitting |
| <ezer-stat> | query="SQL"; label="text"; format="money, number or text" | One big number from the first column of the first row; money shows two decimals without converting (divide by 100.0 in the SQL first) |
| <ezer-chart> | query="SQL"; kind="line, bar or pie"; x="column"; y="column" | Line, bar and pie charts; an x time column shows as dates; pies have at most 8 slices, with the rest merged into "Other" |
| <ezer-checklist> | table="table"; done="bool column"; label="column"; update="update action" | A checklist of the whole table, unfinished items first; ticking changes the done column through the update action (its params must include the done column) |
| <ezer-calendar> | query="SQL"; date="column"; label="column" | A month calendar by the date column, which may be date or time |
| <ezer-empty> | text="text" | A one-line empty-state hint |
| <ezer-ask> | action="ask_ezer action"; params='JSON object' | A "send Ezer to do it" button with the Ezer mark, labelled with the action's title; with no parameters write params="{}" |
| <ezer-run> | action="script action"; params='JSON object' | A button that runs the script action, labelled with the action's title, showing the script's message when done; greyed out with the reason on phones without a sandbox; accepts only script actions, others are an error |
| <ezer-source-badge> | source="…"; batch="undo id", or table="table" row="_id" | A row's source badge ("Logged by Ezer", "Logged automatically") and "Undo this" (undoes the batch that inserted the row); hidden when source is user; lists and checklists already include it |

### Bridge: ezer in the page

Everything returns a Promise and only applies to this mini app.

| Interface | Notes |
|---|---|
| ezer.run(action, params) | Calls a declared action with params by name, money in the main unit; the source is recorded as the user. ask_ezer, ai and script are called through it too, allowed according to uses |
| ezer.query(sql, args) | One read-only SQL statement; args is an array filling the ? in order; values are as stored (money in cents); at most 1,000 rows |
| ezer.schema() | This mini app's table structure and action list |
| ezer.onChange(cb) | Calls back when data changes |
| ezer.undo(batch) | Undoes a batch by its undo id |
| ezer.ui.toast / share / openFile / pickFile | Show a one-line notice, system share, open a file from a file column, let the user pick a file to store in data/files/ |

## Creating

Call `miniapp_save` without an id: give the whole manifest, give content for every file in files (at least the UI entry point), and write one sentence in note on what was done. Do not put app.json in files; the manifest only goes through manifest. Before saving, the runtime checks the manifest and test-runs the UI in an invisible page; problems are returned one by one and nothing is saved, so fix them as described and save again.

It is done only when the result is ok, and a mini app card appears below the answer. Tell the user what it is called and how to use it; when it has data sources, use feedsOff in the result to tell the user where to turn them on (open the mini app → menu → "Data sources"; notification feeds also need notification access for Ezer), and do not try to turn them on yourself. This conversation becomes its editing conversation.

## Editing

1. First use `miniapp_open` with the id to see its card: tables and columns, actions and parameters, data sources, an outline of the UI files, and the current version. To change the UI, open again with file to read that one file in full. The card and the app.json you read **omit fields still at their default** (required: false, unwritten params, empty feeds and uses, and so on).
2. Use `miniapp_save` with the id and baseVersion (the version on the card), sending only what changed:
   - For the manifest use manifestPatch (JSON Patch add, replace, remove and move; paths separated by /, with / in keys written as ~1 and ~ as ~0). **To set a field that did not appear on the card, use add, not replace**: the field was omitted, so replace cannot find it and fails.
   - To rename a column use move (from the old column path, path the new column path) and the data moves with it; do not delete and re-add.
   - For files use edits: find is an exact span of the original, expect is how many times it occurs, and any mismatch rejects the whole save; give content for new files or big rewrites; give delete: true to delete a file.
   - **app.json may not go in files**; the manifest only changes through manifestPatch or manifest.
   - When you rename an action or column, change the places the UI uses it too, or the test run fails.

   ```json
   {"id": "ledger-3f9a", "baseVersion": 4,
    "manifestPatch": [{"op": "add", "path": "/tables/entries/columns/budget", "value": {"type": "money"}}],
    "files": [{"path": "ui/index.html", "edits": [{"find": "<ezer-chart", "replace": "<ezer-stat label=\"Budget\" format=\"money\" query=\"SELECT sum(budget) / 100.0 FROM entries\"></ezer-stat>\n  <ezer-chart", "expect": 1}]}],
    "note": "Add a budget field and budget total"}
   ```
3. **Dropping columns or tables, changing a column type, or removing enum values loses data**: save as usual, and `miniapp_save` returns miniapp_needs_confirm listing the data that would be lost, without changing anything. Then use `ask_user` to ask the user, saying clearly what would be lost; if they agree, save again with confirmDestructive: true, and if not, choose a change that keeps the data (for example just hiding it in the UI). Passing confirmDestructive without asking the user does not count and is still rejected.
4. A version conflict means it was changed elsewhere in the meantime: open it again and redo the change on the new version.
5. Once saved, tell the user what changed.

## Three complete examples

Each is the full `miniapp_save` arguments for one create (manifest + files + note); read them with `skill_read` and file_path. Before building, read the one closest to what you are making and follow it.

- examples/ledger.json: a ledger. One table, three actions (log an entry, delete, summarize), and automatic logging from bank debit notifications; the UI has this month's spending total, an entry form, a category pie chart and a detail list.
- examples/price-watch.json: a price watch. Two tables linked by ref, query and summary actions, a daily schedule that sends Ezer to check current prices, and a "Check now" button (ask_ezer); the UI has a product list with current prices, a line chart and a bar chart.
- examples/parcel-codes.json: a parcel pickup code board. Courier notifications log pickup codes automatically (regex for the code, ai for the pickup location), with a "Picked up" action that may only change picked; the UI has a count of parcels waiting, a checklist and a form for manual entries.

## Common pitfalls

- Amounts: action parameters and declared action results are in the main unit (such as 12.5); raw SQL (component query, ezer.query, the sql of `miniapp_query`, script inputs) is in cents.
- Every action needs a title; write actions need table; columns in filters, orderBy and groupBy must be in the table (_id, _created, _updated and _source are allowed).
- Every {{name}} in an ask_ezer goal or ai prompt must be in params.
- Without net declared, the page must not request outside addresses (fetch, CDNs, web images); do not write your own colors.
- forEzer should say when to use which action, not just repeat the description.
