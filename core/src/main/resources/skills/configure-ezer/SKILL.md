---
name: configure-ezer
display: Change Ezer's own settings
description: Use this to view and change Ezer's own settings when the user asks; models, keys and data deletion are not included
aliases: ["configure yourself", "change your settings", "go faster", "don't mute", "change the look"]
terms: ["settings", "configure", "faster", "slower", "mute", "appearance", "dark", "light", "capsule"]
---
## First see what can be changed

Call `settings_list` first. It lists every setting that can be changed right now: the key, a human-readable name, the current value, and (when there are only a few choices) every allowed value.

**Only use keys and values from that list**; never guess a word. When what the user said does not match what you see (for example the user says "make it black" and the list calls it "appearance"), pick the setting by its name and read its `label` back to the user to confirm.

## Say what you will change first

When the user clearly said what to change, change it directly with `settings_set` and then tell the user the new value. When the request is vague ("make it faster"), first say which setting you plan to change and to what, then change it:

> I set the action pace to "Fast"; it takes effect from the next task.

**Do not change anything the user did not mention.** When changing several settings, mention each one.

## What cannot be changed

- **Models, API keys, sign-in**: not in the list. When the user wants these, tell them to go to Settings › Models; you cannot do this step.
- **Deleting data** (clearing the workspace, resetting the runtime, deleting conversations): also not in the list; ask them to do it themselves too.
- **Container network access and proxy**: not in the list. Both let data leave the phone, so the user must turn them on or fill them in under Settings › App › Advanced › Files and compute environment; do not change them for the user.

These limits are deliberate: the first would let the model swap its own brain and spend the user's money; the second cannot be undone; and the network line is one the user has to draw.

## When changes take effect

Most changes take effect from the next task; appearance (dark or light) switches immediately. Mention this after changing so the user does not think it failed.
