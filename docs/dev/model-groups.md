# Model groups

A model group is an optional layer on top of "role → one or more specific models". Members of a group are picked by a strategy to answer; when one call fails, the next member of the group can take over instead of failing the whole task.

Single-model configuration is unchanged. Groups are only used when you want backup models for the main, vision or light model.

## Configuration

- Settings › Models › Advanced settings › Model groups: create, edit, delete.
- Each group has a name, a strategy and a member list; members can be enabled or disabled and reordered.
- A group can be selected for any of the three roles and is listed alongside specific models on the role picker.
- A main model group requires every enabled member to support tool calling; a vision group requires at least one member that can see images. Light groups are not restricted, and members without tool support are skipped when tools are needed.

Storage is still `files/settings/providers.json`:

```json
{
  "groups": [
    {
      "id": "g-...",
      "name": "Primary with fallback",
      "strategy": "failover",
      "sticky": true,
      "members": [
        {"config": "c-...", "priority": 0, "weight": 1},
        {"config": "c-...", "priority": 1, "weight": 1}
      ]
    }
  ],
  "uses": {
    "Main": {"use": "group", "group": "g-..."}
  }
}
```

Group members reference config ids in `providers`. Configs therefore have an extra "referenced by a group" lifecycle, and `ProviderStore.prune` counts group members as "in use".

## Strategies

- `failover` (default): ascending `priority`; the next member is used only when the previous one fails.
- `weighted`: a new conversation picks a member by weight and then sticks to it; this is not per-request rotation.
- `least-latency`: sorted by recent success rate and latency, keeping exploration for members with few samples.
- `cost-first`: by each member's cost tier; there is no UI for entering cost tiers yet, so priority is used for now.

`sticky` is on by default: a conversation stays on one member to protect the prefix cache, and switches only on failure.

## Failover

| Error | Retry same member | Switch member |
| --- | --- | --- |
| Rate limit, 5xx, network, broken stream, proxy unreachable | Only once when the group has several candidates | Yes |
| Authentication, quota, model missing or unavailable, no tool support, sign-in expired | No | Yes |
| Content moderation refusal | No | No (never looks for a more permissive provider) |
| Context too long | Handed to compaction | No |
| Malformed request, parse failure, cancelled | No | No |

When the rate limit wait (`Retry-After`, or backoff based on consecutive rate limits when absent) exceeds 5 seconds: if the group has another candidate it switches immediately without waiting; if this is the last candidate, a main model group with a configured backup hands over to the backup, otherwise it waits and retries as usual. Rate limit cooldown is tracked by model name, so when two members share a model name, the switched-to member still waits out the cooldown before sending.

Switching happens before a request starts. If a switch is needed after streaming already produced text, the preview in the UI is cleared first; half an answer never enters history. Tools that already ran are not repeated because of a model switch.

## Per-member context and private data

`ModelCaller` already keeps compaction state and usage anchors per model; groups only let it pick by member within one call. Once a member is picked, the compaction window, compaction trigger and image limit all use that member's own capabilities. The `vision` capability of a main model group comes from the first member: if the primary member cannot see images, screenshots stay off, so that a first image in history does not permanently exclude the primary member; requests that actually carry images still go only to members that can see them.

Reasoning content and private tool call fields from one provider must not be sent to another. `ModelCaller` records which member produced each assistant message and strips other providers' `Part.Thinking` and `Part.ToolCall.opaque` when switching. One-off calls that do not go through `ModelCaller` (titles, classification, verification, image description) use `GroupPool.complete`, which strips these fields only when a failover actually happens.

## Health and cooldown

`ModelHealthRegistry` tracks consecutive failures, cooldown expiry and recent latency per "provider + model"; it is shared within the process and cleared on restart. Rate limits use `Retry-After` (30 seconds when absent), authentication and quota errors cool down for 5 minutes, and other consecutive failures double up to 10 minutes. After cooldown, one request is let through first, and success restores the member.

Members in cooldown are not selected. When no member is available `ModelError.GroupUnavailable` is thrown, and the task ends as a model failure with the reason.

## Observability

- The usage ledger is unchanged: each member call is recorded under "provider × model × role".
- `ModelReply` in the run record gains `group`; a switch writes `RunEvent.State("model_route", "group memberA -> memberB reason")`. Message content is never recorded.
- The group edit page shows member state and strategy; run details show the model that actually answered.

## Not supported

- No answer merging or voting.
- No cross-provider tool schema conversion.
- No per-request rotation (it breaks the prefix cache); weighting is assigned per conversation.
- No parallel racing; the `ModelGroup.raceReadOnly` field is reserved for v3.

## Tests

- `core`: `ModelGroupTest`, `ModelCallerGroupTest`, `FailoverPolicyTest`, `StripForeignPrivateTest`.
- `app`: `ProviderStoreGroupTest` (storage round trip, prune, leaving groups, provider deletion, per-member context).
- Existing `ModelRouterTest`, `AgentLoopLightTest` and `PrefixStabilityTest` keep passing; single-model behavior is unchanged.

## Related files

- `core/src/main/kotlin/com/shlok/ezer/core/model/ModelGroup.kt`: groups, members, strategies, `ModelNeed`, `MemberKey`.
- `core/src/main/kotlin/com/shlok/ezer/core/agent/ModelPool.kt`: `ModelPool`, `SingleMemberPool`, `GroupPool`, health and stickiness, `FailoverPolicy`.
- `core/src/main/kotlin/com/shlok/ezer/core/agent/ModelCaller.kt`: routing by member, trying members in turn, preparing history when switching.
- `data/src/main/java/com/shlok/ezer/settings/ProviderStore.kt`: group storage, `RoleChoice.Group`, building pools in `modelFor`, prune.
- `feature/settings/src/main/java/com/shlok/ezer/settings/ui/models/ModelGroupScreen.kt`: group list and editing.

## Later (v2/v3)

v1 covers failover, stickiness, health cooldown, and the runtime basis for weighting and latency. The following are **not implemented**:

**v2**

- Member weight input on the group edit page, so "weighted" becomes real weighted assignment instead of per-conversation rotation.
- Per-member reasoning effort and cost tier editing (the fields exist, there is no UI).
- Group limit enforcement: RPM, concurrency and daily token/cost limits in `GroupLimits` are stored but not enforced.
- A group dimension in the usage ledger: it only records "provider × model × role", so the same model inside and outside a group cannot be told apart.
- Refined latency strategy: time to first token, recent windows, configurable exploration rate, half-open probing.
- Optional: persisting health and cooldown state so known bad members are still avoided after a restart.

**v3**

- User-entered cost tiers or unit prices to expose cost-first; provider price lists are never scraped.
- Parallel racing / best-of: only tool-free, read-only requests, enabled explicitly per group, off by default, and it must state that the same content goes to several providers.
- Aggregation / voting: not well defined with tool calls and not recommended; if built, limited to tool-free plain text and off by default.
- Group import/export/templates: group structure and member names only, never keys; members and a privacy notice are shown before import.
- Group cost budgets: depend on cost data.

**Explicitly out of scope**: switching models mid-stream, automatic cross-provider tool schema conversion, treating moderation refusals as a failover reason, and chat-page model switching, reasoning effort, skills or MCP mounting inside the model group work.
