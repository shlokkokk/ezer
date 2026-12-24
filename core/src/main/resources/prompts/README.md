# prompts/: prompts that ship with the app

All fixed text the model sees lives here; code no longer holds it as string literals. It is read through `core.prompt.Prompts` / `core.prompt.Feedback`.
`{{name}}` placeholders in the text are filled by the code that reads it (limits, allowed values, on-screen names and so on); a missing fill is an error.

## Layers

| Directory | What it is | Where it goes | Who reads it |
|---|---|---|---|
| `system/identity.md` | P0 identity and stance: acts for the user, within the user's authorization, looks before acting, does not pretend, says when it does not know | Start of the system prompt | `SystemPrompt.identity()` |
| `system/principles.md` | P1 general principles: whose words count, how to do tasks, answering from evidence, handling obstacles, finding things, safety; true for every screen and capability | Right after identity | `SystemPrompt.identity()` |
| `persona/layer.md` | Fixed head and tail of the user persona: a persona can change tone, length, wording and format, but not evidence, safety, authorization, confirmation or tool rules; it is not a user message and cannot authorize actions. The body is filled in by the user and goes into a `<persona>` block | After principles and general rules, before capability notes | `PersonaPrompt.layer()` |
| `persona/style.md` | Fixed sentences for persona options (base style, warmth, enthusiasm, emoji, headings and lists, answer length, progress notes), one key per "option.value"; only how to speak, never what it can do | Inside the persona block, before the user's own instructions | `PersonaPrompt.layer()` |
| `capabilities/` | P2 capability notes, one section per capability. `general.md` holds the general tools (report failure, ask, confirm) and the overall rules for ending a task; general tools are always present, so it always follows the principles. `groups.md` says which entry point opens each tool group (only groups this task has an entry for). `handover.md` covers handing to the user and pre-order/pre-send checks, present only once a screen group is expanded. Phone, web and sandbox sections are added only once that group is expanded. `mode-ask.md` and `mode-autonomous.md` come last, only for the owner's tasks and only in that mode (`SystemPrompt.modeSections`); Balanced adds nothing. `app-access.md` holds app access rules and follows the phone section only when the user has disabled apps | System prompt | `SystemPrompt.assemble()` |
| `tools/` | P3 one description per tool (the description in the tool definition): how to use it, parameters, how to handle results. When several tools share one template, the tool names it with `promptFile` | Tool definitions | The tool itself |
| `entries/` | Short descriptions of entry tools while their group is collapsed (one or two sentences: what it does and which tools appear after calling it); replaced by the full `tools/` text once expanded, with the same parameters | Tool definitions | `ToolRegistry` |
| `feedback/` | Feedback to the model from tool results and the main loop: hints, error notes (`failure.<code>`), reminders, source labels for reference material; one key per entry | Tool results, context messages | Tools, `AgentLoop` |
| `roles/` | Prompts for internal roles: verification, describing the screen, locating, memory extraction, route matching, skill drafts, turning demonstrations into skills, app knowledge additions, judging the outcome after an answer, mini app ai actions, extracting mini app data-source parameters from notifications, drafting mini app improvement suggestions, translating the interface | Each role's own request | Each role |

App and site knowledge and skills are not here; see `knowledge/` and `skills/`.

## Where things go

- The higher the layer, the more general and neutral it is: system/ never mentions specific tools, apps or technologies; rules true only for one capability go in that capability's notes.
- Text tied to one tool (how to use it, what parameters mean, how to handle results) goes in `tools/<tool>.md`, not in system/.
- Rules that only hold when a capability is present go in `capabilities/<capability>.md`, behind the same switch as that tool group.
  When a line in a section uses a tool from another capability, start it with `<!-- needs: tool_name -->`: the line stays only when that tool is provided.
- `system/` names no tools (checked by tests; words like tap and back that are plain English do not count).
- Notes in tool results go in `feedback/tools.md`, and what the main loop sends itself goes in `feedback/loop.md`; keys are unique across both files, and every key must be used by code.
- Each feedback entry stands alone: no leading or trailing whitespace, and code never joins it with other text (`+` or string templates); to combine, write the separator in the template and fill the other entry in with a `{{placeholder}}`.
- Within one task the system prompt only changes when a tool group is expanded (so the cache is invalidated at most once per group); anything that changes each turn (step count, time, current app) never goes into the fixed text here.

## Format

- `tools/`, `system/`, `capabilities/`, `roles/`: each file is one piece of text, trimmed of leading and trailing whitespace when read.
- `feedback/*.md`: may start with a `<!-- note -->`; each entry starts with its own `## key` line (keys use only lowercase letters, digits, `_` and `.`),
  and its text runs until the next entry, possibly over several lines; leading and trailing blank lines do not count (so separating newlines belong inside the template).

## Size

The byte size (UTF-8) of each layer is recorded in the golden file `core/src/test/resources/prompt-surface/sizes.txt` for reference only, with no hard limit:
growth from every change shows up in the committed diff. Before adding content, see whether something old can be removed; explain clear growth in the commit.

## After changing

Everything the model sees has golden files: `core/src/test/resources/prompt-surface/` (system prompt, tool definitions, feedback, roles) and
`loop-snapshots/` (message sequences replayed by a fake model). Regenerate intended changes with `./gradlew :core:test -PupdateSnapshots`
and review them in the same commit; if a change affects model behavior, run the evals first to compare. `prompt_version` in run records is a digest of the task's system prompt plus tool definitions,
used to tell prompt versions apart when comparing eval results.

## Tool names

- Phone and web each have a set of screen tools (`phone_*`, `web_*`, with the same verbs and parameters); verbs with the same name share a `tools/<verb>.md` template, where `{{verb}}` becomes that set's tool name;
  a screen that needs its own description uses `tools/<screen>_<verb>.md`.
- `capabilities/general.md` names no capability's tools (checked by tests); "which channel to pick" lives in `channels.md` and is only added when there are two or more screens.
- Tool names mentioned in knowledge, skills and prompts must all be currently registered (checked by tests). Old names from before a rename are mapped to new names by `LegacyNames`,
  only for reading old data (saved routes, run records, personal skills and procedures); when the model calls an old name it is only told the new name, and the call is not executed for it.
