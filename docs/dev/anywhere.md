# Read-only web console: phone-side read-only endpoints (Ezer Anywhere P0)

This is the first phase of "Ezer Anywhere". This document covers only the **phone side**: three read-only endpoints used by the web console. The browser page and gateway sessions live in the gateway (`companions/relay/console.go`); deployment and session details are in [`companions/relay/CONSOLE.md`](../../companions/relay/CONSOLE.md).

Read only: no dispatching, answering or cancelling, and no changes to any setting on the phone.

## Scope

- **Three new read-only endpoints on the phone**: the conversation list, the turns of one conversation (paged), and running tasks.
- **No change to the execution path**: no new tools, no relaxed approvals, nothing touching payments or takeover; answering, dispatching and cancelling still go through the existing task API.
- **Gateway side**: the `/app` page, login sessions and the `/web/api` read-only proxy are in `companions/relay/console.go`; the phone only provides the endpoints below.

## Trust boundary

```text
Browser ──HTTPS/Cookie──> relay gateway ──WSS (paired device channel)──> Phone
                                   │
                    The gateway keeps the phone token for the session in memory
```

- The phone still only accepts `Authorization: Bearer <phone access token>` and **rejects requests carrying `Origin`** (against DNS rebinding). The gateway strips the `Origin` and cookies sent by the browser, adds the token it holds, and forwards.
- The gateway therefore goes from "transparent forwarding only" to "holding the phone token during a session". The token is never written to disk and is gone when the gateway restarts. The gateway can still see forwarded content (as with the existing CLI / MCP, this is not end-to-end encrypted), so running your own trusted gateway is a prerequisite.
- These three endpoints add no new trust decisions: they go through the same `RemoteAccess` as the existing `/api/v1`, with unchanged failure cooldown and private address restrictions.

## HTTP contract

Authentication is the same as the task API (`RemoteAccess`), with unchanged failure cooldown and private address restrictions. The read-only endpoints live under `/api/v1`:

### `GET /api/v1/conversations?limit=20`

`limit` is 1 to 50, 20 by default. Most recent first; conversations without content are not listed.

```json
{
  "conversations": [
    { "conversation": "8f…", "title": "Book a train ticket", "updated_at_ms": 1762400000000,
      "pinned_at_ms": 1762400001000, "turn_count": 6 }
  ]
}
```

### `GET /api/v1/conversations/{id}?from=0&limit=10`

- `limit` is 1 to 10, 8 by default; without `from` the last page is returned (opening a conversation shows the latest turns first).
- The returned `from` is the actual start and `total` is the total number of turns; to page back use `from = current from − limit`.
- Overlong fields are truncated and flagged with `truncated`: the user's message at 2,000 characters, the answer at 4,000, notes at 500, each interjection at 500, and at most 10 interjections. Truncation is by code point and never splits an emoji.
- A page has at most 10 turns and about 35 KB per turn in total (estimated at 3 bytes per character for CJK text), so a full page stays within the relay's 1 MiB frame.

```json
{
  "conversation": "8f…", "title": "Book a train ticket", "total": 6, "from": 4,
  "turns": [
    { "index": 4, "user_text": "Change it to the afternoon", "outcome": "Done…", "status": "succeeded",
      "run_id": "…", "steers": ["Pick a window seat too"], "truncated": false }
  ]
}
```

`status` matches the conversation file: `succeeded` / `unverified` / `failed` / `cancelled`.

### `GET /api/v1/running`

Tasks that are running, queued or waiting for the user right now, **including those started on the phone**. `status` uses the task API terms (`running`, `queued`, `paused`, `waiting_for_answer`, `waiting_on_phone`); `needs_you` means the user must be present to act (answer, confirm, take over). Goals are capped at 1,000 characters and progress at 500, with `truncated` when cut; at most 20 entries.

```json
{
  "running": [
    { "conversation": "8f…", "goal": "Collect the to-dos from yesterday's meeting", "status": "running", "run_id": "…",
      "step": 4, "progress": "Reading the meeting notes", "needs_you": false, "truncated": false }
  ]
}
```

The `capabilities` of `/api/v1` gain `conversations` and `running`.

## Gateway side

The browser page, login sessions and the `/web/api` read-only proxy are in `companions/relay/console.go`; see [`CONSOLE.md`](../../companions/relay/CONSOLE.md). Key points: the browser logs in once with the same phone access token, which is kept only in gateway memory; only these read-only paths and only GET are allowed; the console is enabled only when `conversations` and `running` appear in the phone's `/api/v1` `capabilities`, and otherwise asks for a phone-side upgrade.

## Safety red lines (this phase and later)

- Payment confirmations and takeover stay on the phone only; remote runs always start in Ask mode.
- Model keys, OAuth tokens, the lock screen PIN and ADB keys are never sent to the browser.
- A web session can never enable or widen phone capabilities (accessibility, wireless debugging, root, sandbox network access, the App access list).
- The console can only read; these endpoints cannot dispatch, answer, interject or cancel.

## Known limits

- Read only: no sending messages, dispatching, answering, interjecting, cancelling or changing settings.
- No screen view, files, file cards, run process, scheduled tasks, or memory and skill settings.
- Conversation content is read as stored: screen markers and attachment lines the user sent remain in the text; each turn is truncated (see the limits above), and the full content stays on the phone.
- No streaming output; the caller only sees an answer once it is written to the conversation.
- The list is sorted by the conversation file's modification time; there is no search, pinned-first sorting or filtering by task yet.

## Verification

```sh
# Kotlin read-only API and app reader
./gradlew :core:test --tests "com.shlok.ezer.core.remote.CompanionApiTest" \
  :data:testDebugUnitTest --tests "com.shlok.ezer.chat.RemoteConversationReaderTest"

# Compile
./gradlew :app:compileDebugKotlin
```

## Next

P1 lets the browser send messages, dispatch, interject, answer and cancel. Beyond a controlled POST allow list and CSRF protection in the gateway, it first needs a decision on how the task API operates ordinary conversations on the phone: the existing remote entry only accepts conversations prefixed `mcp-` and cannot write directly into conversations on the phone. Screen previews, chunked files and SSE come later.
