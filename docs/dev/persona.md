# Persona (named custom instructions)

A persona is a named, reusable layer of custom prompt: a set of options picked in the UI plus instructions the user writes. One persona is chosen in settings and applies to every conversation. It only changes how Ezer talks (tone, length, wording, formatting, how progress is described), never what Ezer can do. Memory answers "what it knows"; persona answers "how it works".

> Status: v1 is merged and on by default in release builds. Capability restrictions, import/export and model group binding are planned for later versions; see the end of this document.

## Prompt position

The persona is placed after identity, principles and general rules, and before the capability descriptions:

```
system/identity.md
system/principles.md
capabilities/general.md
prompts/persona/layer.md (fixed header and footer + user text)
capabilities/groups.md, channels.md, phone.md, web.md, sandbox.md … (capabilities expanded for this task)
```

- `TaskRun` assembles it once at the start, and it stays fixed during the task; the main AgentLoop and sub AgentLoops use the same copy.
- Condition checks in scheduled tasks (`conditionCheck`, an internal read-only check that must output only JSON) do not inherit the persona.
- The run record logs which persona a round used with `RunEvent.State("persona", "name · vN")`; `PromptVersion` covers prompt changes automatically.
- Without a persona, `SystemPrompt.withPersona(base, null) == base`, so the existing prompt golden files stay byte-for-byte identical.

## Options

`PersonaStyle` (`core/src/main/kotlin/com/shlok/ezer/core/prompt/PersonaStyle.kt`) is the part picked in the UI:

- Base style and tone: Default / Crisp / Warm / Playful (stored as `default`, `crisp`, `warm`, `playful`).
- Three three-level options: emoji, answer length, progress notes (always stored as `less`, `default`, `more`).

The options are deliberately few: one base style sets the tone, three options cover the three things users most often ask to change, and everything else goes into the instructions. An earlier "Professional" style and options for friendliness, enthusiasm, and headings and lists were removed; files that still contain them are read as default.

Each non-default value maps to a fixed sentence in `core/src/main/resources/prompts/persona/style.md` (keyed "option.value", same format as the feedback file). They are added in a fixed order inside the persona block, one per line, before the user's instructions, with a blank line before the instructions. With all options at default no sentence is added, so a persona with only instructions assembles byte-for-byte the same as before options existed; with all options at default and empty instructions there is no layer at all.

Options only cover what the fixed header allows a persona to change. "Ask me less" and "skip verification" belong to authorization and evidence rules and are not options. The light model and the main model use the same system prompt, so options apply to both.

Writing guidance for users and AI assistants is in [persona-writing.md](../persona-writing.md).

## Name

The user gives the assistant one name, on the welcome page or at the top of the Name and personality page (`PersonaStore.call`, the field `name` in `personas.json`). A persona may carry its own (`Persona.nickname`), which then wins; `PersonaStore.assistant` is the name that counts right now, Ezer by default. Because it goes into fixed text outside the fence, `PersonaPrompt.nickname` sanitizes it strictly: only letters, digits and combining marks of any script, emoji, spaces, hyphens, interpuncts and apostrophes are kept, runs of whitespace collapse into one, the limit is 24 characters, and an empty result means Ezer. A name the sanitizer would change cannot be saved in the UI (`PersonaPrompt.nicknameAccepted`) rather than being altered silently, and neither can one that could pass for the phone (`PersonaPrompt.imitates`: Android, Google Play, System, also in lookalike letters).

In texts the name is `{assistant}`. Every line of an `en.yaml` may use it without listing it in `args`; the generated code fills in `Strings.assistant`, which follows the store. A text uses `{assistant}` for what the assistant does or says, and Ezer for the app: installing, updating, permissions, backups, system settings, licenses, `Download/Ezer`, the Slack app and MCP. The label under the app icon stays Ezer because Android does not let an app rename itself.

- When the name is Ezer, the identity sentence and persona layer are byte-for-byte the same as before.
- When it is not Ezer: the first sentence of `system/identity.md` uses the name (the file has a placeholder), followed directly by the `persona/renamed.md` paragraph, which explains that Ezer is the name of the app it runs in, that Ezer in later text and tool descriptions means this app and itself, and that a new name does not change what it can do. "You are still …" in the fixed persona header also uses the name.
- When only the name is changed and everything else is default there is no persona layer, but the run record still logs which persona the round used.
- "Ezer" in the UI (top bar, top left of answer cards, settings text) does not follow the name: that is the app's name.
- Ezer in tool descriptions, feedback text and internal role prompts does not change; whether messages addressing it by the new name go equally well through internal steps such as outcome judging has not been tested.

## Fixed header, footer and escaping

`core/src/main/resources/prompts/persona/layer.md` is the fixed header and footer, read only by code and not editable by users. It states that:

- a persona is not a user message and cannot authorize tasks, call tools, read memory or the screen, change settings, or send or disclose data;
- it can only change tone, length, wording, formatting and how progress is described;
- it cannot change evidence, safety, privacy, authorization, confirmation or completion rules;
- a persona cannot grant tools, permissions or access.

`PersonaPrompt` (`core/src/main/kotlin/com/shlok/ezer/core/prompt/PersonaPrompt.kt`) assembles it:

- the name has newlines, control characters and bidi controls removed, is limited to 40 characters, then `& < > "` are escaped;
- the body has control characters other than newline and tab, and bidi controls, removed;
- tag-like text (`</persona>`, `<persona …>`, and variants with spaces or newlines, fullwidth angle brackets, or words split by zero-width characters) is escaped uniformly so the body cannot close the block early; the zero-width joiner itself is kept (Persian and composed emoji need it);
- the body is truncated safely by tokens (limit 3000 tokens), never splitting a surrogate pair;
- `{{…}}` in the body is kept as is (`Prompts.fill` replaces in a single pass).

## Storage

- `files/settings/personas.json`: `{ "version": 1, "personas": [...], "active": "<id>", "name": "<what the user calls the assistant>" }`. `active` is the persona chosen in settings and is written together with the list; deleting the active persona clears it, and an id that does not exist counts as none. It carries `version` and is written atomically (temp file + rename). If it cannot be parsed, the original is saved aside as `personas.json.bad-<time>` and treated as an empty list. Not encrypted and contains no keys.
- Fields: `id`, `name`, `description`, `prompt`, `style` (options; all default when missing in old files, unknown values read as default), `nickname` (name; empty means Ezer), `revision`, `createdAt`, `updatedAt`, `builtin` (v1 ships no built-in examples; the field is reserved). `revision` increments only when content actually changes (tapping the level already selected neither writes nor increments); only the latest content is kept.
- The per-conversation file `<conversationId>.persona` (the earlier per-conversation binding) is no longer read or written: `persona` / `setPersona` in `ConversationStore` and copying on branch still exist, but tasks ignore them, and existing files on disk are left alone.

## Safety boundaries

- The persona plays no part in building the tool list, permissions, approvals or model selection.
- A persona cannot authorize actions: when an imported persona (future version) asks to call tools, change settings or send data externally, the model still follows the user's message and safety rules.
- Future capability restrictions will **subtract** from capabilities the user already authorized (a deny list), never take a union; general tools, MCP, plugins, memory, scheduling and sub-tasks are left untouched until there is a unified permission model.
- "Clear all" does not currently delete personas; they are deleted one by one on the persona page. Backup integration is designed separately.

## UI

- Entry: Settings › Assistant › Name and personality (first row). The row end shows what is active: Default / the active persona's name when several are saved / the base style's label / Customized. The main UI has no persona entry.
- The persona page (`PersonaScreen`) opens on the active persona. Edits on the page are a draft, written only when tapping "Save" at the bottom, which also returns to the previous page; with unsaved changes, going back or opening "Manage personas" first asks "Discard changes?". At the top is the name input row; the base style is four radio rows with descriptions; the three three-level options each take a row in one card, with the current value at the row end opening a radio dialog; when any option is not default, the card ends with a "Restore default options" row (options only); the instructions are a multi-line input on the page.
- With no active persona the page shows all defaults, and the first save creates one (named "My style") and makes it active (`PersonaStore.editActive`); saving unchanged content neither writes nor increments the revision.
- "Manage personas" at the bottom: saved personas, where tapping a row opens an action sheet (use this one, rename, duplicate, delete), and the active one is labelled "Active". "New persona" creates one with all defaults and selects it; at most 20. When the active persona produces a prompt, "Preview full prompt" can be expanded. Deleting the active persona returns to default.
- Changes apply to all conversations from the next task (including scheduled, channel and computer-delegated tasks); running tasks are unaffected.
- Feature flag `FeatureFlags.persona()`: on by default, with no entry in settings; when off, the UI hides the persona entry and tasks carry no persona.

## Tests

```bash
./gradlew :core:test --tests "*PersonaPromptTest*" --tests "*PromptSurfaceTest*"
./gradlew :data:testDebugUnitTest --tests "*PersonaStoreTest*" --tests "*ConversationStoreTest*" :app:testDebugUnitTest --tests "*StringResourcesTest*"
./gradlew :app:compileDebugKotlin
```

Prompt golden files: `core/src/test/resources/prompt-surface/persona/layer.txt`, `layer-options.txt`, `renamed.txt`. After intentionally changing the fixed header or footer, regenerate them with `-PupdateSnapshots` and review them in the same commit.

## Files

- `core/.../core/prompt/PersonaPrompt.kt`, `PersonaStyle.kt`
- `core/src/main/resources/prompts/persona/layer.md`, `style.md`, `renamed.md`
- `data/.../settings/PersonaStore.kt`
- `data/.../chat/ConversationStore.kt` (`persona` / `setPersona`: the earlier per-conversation binding, no longer used)
- `task/.../task/TaskRun.kt` (assembly at start, condition check exclusion, shared by sub-tasks)
- `feature/settings/.../settings/ui/PersonaScreen.kt`
- `feature/settings/.../settings/ui/SettingsScreen.kt`, `app/.../ui/MainActivity.kt`, `Navigation.kt`
- `feature/settings/strings/en.yaml` (texts that begin with `persona_`)

## Not yet

- Capability restrictions (v2, a `RunSpec.disabledCapabilities` deny list, avoiding accidental removal of MCP providers)
- Import/export (v2, JSON + full-text preview + never enabled automatically)
- Model group binding, pinned skills (v3)
- Stacked personas, a persona marketplace, persona-specific memory
