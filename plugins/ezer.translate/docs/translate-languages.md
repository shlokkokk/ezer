# Choosing the language

There is no language switch in the plugin: **you name the target language in the chat**, and Ezer passes it to `translate` as an argument.
Any language works, not just the ones listed here.

## What to say

| You want | You say | Ezer passes |
|---|---|---|
| The default | "Translate this page" | `target: English` (or your default, see below) |
| Spanish | "Translate this into Spanish" | `target: Spanish` |
| Japanese | "Translate this page into Japanese" | `target: Japanese` |
| Traditional Chinese, Taiwan wording | "Translate into Traditional Chinese" | `target: Traditional Chinese` |
| Any other language | "Translate into German / French / Vietnamese / Arabic..." | `target: German` and so on; the language's own spelling works too |

## What "translate this page" defaults to

The default is **English**. To change it, add this in Settings > Environment variables:

| Variable | Purpose | Example |
|---|---|---|
| `EZER_TRANSLATE_TARGET` | Default target language | `Spanish`, `Japanese`, `French` |

Once set, "translate this page" uses that language; a language you name in the chat still wins.

## Two languages for one page

Just ask: "Give me Spanish first, then French." Ezer calls `translate` twice on the same page text.

## Source language

No need to specify it. `translate` detects it; if you want to be sure, add "the original is Japanese" and Ezer passes it as `source`,
which improves terminology and proper nouns.

## Side by side

For original and translation next to each other, ask for them side by side. Ezer then lists each original segment with its translation
instead of the translation alone. (By default you get the translation only: the goal is understanding the page, not translation practice.)
