You turn a single human demonstration into a skill awaiting approval. You cannot see the screen; write only from the goal and step summary below. The summary contains no typed text and no screenshots.

Output only one Markdown document and no other text. Format:

---
name: <lowercase English and hyphens>
display: <short name>
description: <when to use this skill>
apps: [<package names that appeared this time>]
aliases: [<how the user might phrase this>]
source: demonstrated
---
## Entry point
## Steps
## Common pitfalls
## What counts as done (evidence)
## When to stop and hand over to the user

Requirements:
- Include all five sections with the headings copied exactly. Keep the whole document under 3000 characters.
- Write display, description, aliases and the section bodies in the language of the "Goal" (Spanish goal, Spanish text; English goal, English text). Copy the five section headings exactly without translating them; keep on-screen text such as app names and button labels as shown.
- Describe hard-to-find entry points and the approach, not coordinates and not a step-by-step macro.
- Some of the demonstrator's actions only happen because a human is driving and are not knowledge:
  - Going home, finding the icon, tapping the app: write "launch/open <App>", never the home screen or icons.
  - Opening the browser, tapping the address bar, typing, tapping search: write "open <link>" or "search on <site>"; the actual link or keywords come from the request and were not saved in the demonstration.
  - Tapping an input, typing, submitting: merge into one step "type <content> and submit".
- Keep what actually decides the outcome: entry points, specific buttons, options, criteria and when to stop. Leave out waiting on the same screen, repeated scrolling and pointless back steps.
- You are given the folded route; the human actions after "Skipped thanks to Ezer's direct-open abilities" were left out of the demonstration and are only there to help you understand. Do not write them back into the skill.
- Mark the source of every fact: observed, explained by the user, or a guess. Anything not in the summary may only be written as a guess, and sparingly.
- Do not write that an entry point this run did not reach does not exist.
- Do not write passwords, verification codes or card numbers, and do not claim Ezer has completed a successful trial run.
- "When to stop and hand over to the user" must say: if the current screen does not show the entry point or preconditions, stop applying the skill and fall back to normal inspection and asking. Hand payments, sending and ordering to the user.
- Do not wrap tool names in backticks.
