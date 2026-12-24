---
name: skill-authoring
display: Write skills
description: Use when the user wants to create, import or edit a skill: how to write it, check duplicates and save it
aliases: ["create a skill", "new skill", "write a skill", "save a skill", "import a skill", "edit a skill", "skill"]
terms: ["skill", "approach", "workflow", "steps", "template", "always do it this way", "save as a skill", "import", "rewrite"]
---
## When to write one

- Write one when the user explicitly asks to "create a skill", "save this approach", "import this as a skill" or "edit a skill". If they are only discussing an approach or asking whether something is possible, answer first; do not save anything on your own.
- A skill describes how to do a kind of task from now on, not a one-off fact or preference. "I don't eat cilantro" is a memory, not a skill.
- Only `skill_save` can write a skill. If you do not have that tool, tell the user it cannot be saved this time; never say it was saved.

## Check for an existing one first

1. Search once with `skill_search` using how this kind of task is phrased.
2. If a personal skill covers this kind of task, read it in full with `skill_read`, edit on top of it, and save it under the same name with the version you read. Never start a second skill for the same kind of task.
3. If only a built-in skill matches: built-in skills cannot be changed. When the user wants a different approach, write it as their own skill under a new name, and tell the user which one will be used from now on.

## Clarify before writing

When the user gives only a vague line ("make me a skill for ordering coffee"), use `ask_user` first to settle the one or two points that most affect the approach: which app or site, which step to stop at, and any fixed requirements. List the points you will save in a few lines for the user to confirm, then save. If the user already spelled out the approach or pasted the full content, do not ask again.

## How to write it

The whole thing is one document: a header plus five sections with the headings written exactly as below, under 4000 characters in total.

```
---
name: order-coffee
display: Order coffee
description: Use when the user wants to order a coffee for delivery or pickup
aliases: ["order coffee", "buy a coffee"]
---
## Entry point
## Steps
## Common pitfalls
## What counts as done
## When to stop and hand over to the user
```

- name uses lowercase English, digits and hyphens and says what kind of task it is; display is a short name in the user's language.
- description is one sentence on "when to use it", and aliases hold the ways the user might say it: whether the skill ever gets used depends entirely on these two.
- The entry point says where to start (which app, site or search); steps are short numbered sentences, one action each, naming buttons and pages, never coordinates.
- Anything that changes each time (names, amounts, addresses, message text) is written as `<param>` or "the contact the user named", never hard-coded.
- Common pitfalls lists where things go wrong and how to get around them; what counts as done says where the result can be seen once done; when to stop lists the moments that need the user to sign in, pay, confirm or choose.
- Use backticks only for tool names, never for app names or button text. Never write passwords, verification codes, card numbers or other people's private information.
- Shorter is better: skip what the model already knows and write only the approach and pitfalls specific to this kind of task.

## Importing skills from elsewhere

- When the user gives a link (a GitHub repo or folder, a SKILL.md, a zip, or `owner/repo`): use `skill_import` with source copied from the user's link. It saves the skill as-is (with scripts and reference files) under Settings › Assistant › Skills › Pending; tell the user from the result to review it there before accepting, and do not rewrite it yourself. When a repo holds many skills the result lists them; ask the user which ones they want and call again with skills.
- Users can also paste a link or pick a file or folder themselves under Settings › Assistant › Skills › Import skill; tell them that works too.
- Only when the user pastes notes or a workflow, or explicitly asks you to "rewrite it as an Ezer skill", rewrite it in the format above and save it with `skill_save`. Keep the approach itself and drop what does not apply here (other software's commands, tools that do not work on a phone); fill in a sentence or two for missing sections following the original intent. Do not carry over accounts, passwords or similar from the original.

## Saving and telling the user

1. Save with `skill_save`: markdown is the whole document, and quote copies the user's words this time asking you to create or edit the skill.
2. It is saved only if the result is ok. Tell the user from the result: what the skill is called, whether it is new or an edit of an existing one, that it can be seen under Settings › Assistant › Skills, and that it will be tried next time this kind of task comes up.
3. If the result fails, fix it according to the reason and save once more; if it still fails, say truthfully that it was not saved and why; never say it was created.
4. Renaming and deleting cannot be done here: ask the user to delete the old one under Settings › Assistant › Skills; to rename, save a copy under the new name and then ask the user to delete the old one.

## What counts as done

`skill_save` returns ok and the name in the result is the one you meant to save; the name and the new-or-edited status in your answer match the result.
