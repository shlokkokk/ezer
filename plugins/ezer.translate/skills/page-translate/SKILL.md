---
name: page-translate
description: Translate the page open in the Ezer browser into the language the user wants (English by default, or any other language such as Spanish, Japanese or Korean). Use when the user says "translate this page", "what does this page say", "translate this into Spanish", or asks to translate a passage in another language. Also for translating just a short selection.
---

# Page Translate

The `ezer.translate` plugin is installed. The tool `tool_ezer_translate_translate` (the user approves it once, on the first call in a task) does the splitting and translation;
this skill covers reading the page, translating it, and presenting the result.

## 1. Read the page

Try these in order and stop at the first that works:

1. **The user selected text**: translate only the selection (pass it straight to step 2, do not read the whole page).
2. `web_read_page` (`maxChars` set to `30000`): reads the whole text of the current tab. When the text exceeds 30000 characters, continue with the returned `nextOffset`.
3. `web_read_page` unavailable (returns `background_read_unavailable` or `page_not_loaded`): fetch the HTML with `run_command` and strip it to text:
   ```
   curl -sL --max-time 30 "<page url>" | sed -e 's/<script[^>]*>.*<\/script>//g' -e 's/<[^>]*>/ /g' | tr -s ' \n' ' \n'
   ```
   Pages that need a signed-in session return no text this way; tell the user "This page needs a login, so I can't translate it from the chat. Paste the passage here."

Do not use screenshots and image reading: slow and inaccurate.

## 2. Translate

Pick the target language first: **use what the user said; if they said nothing, leave it empty** (the default applies):

- "Translate this page" with no language: leave `target` empty
- "Translate into Spanish / Japanese / Korean / German..." : pass their word as is, e.g. `target: Spanish`, `Japanese`, `한국어`
- Two languages at once ("Spanish and French please"): call twice with the same text and a different `target`

Do not translate the language name yourself; pass what the user said. The script normalizes common aliases
(Chinese variants, Japanese, Korean, English) and hands any other language to the model as given.

Call `tool_ezer_translate_translate`:

- `text`: the page text, **passed whole** (do not split it yourself; the plugin splits at natural boundaries, one endpoint call per segment).
- `target`: per the rules above; leave empty only when the user named no language (the script falls back to `EZER_TRANSLATE_TARGET`, then English).
- `source`: fill in when you can tell (`English`, `Japanese`), otherwise leave empty.
- `style`: usually empty; `literal` when the user wants a literal translation, `polish` when they want it to read smoothly.

Call it once per task (twice when the user wants two languages). **Do not** split the text into many calls: splitting and pacing happen in the plugin.

There are two kinds of result:

- `mode: "translated"`: use the `translation` field directly.
- `mode: "segments"`: the user has not configured a translation endpoint. **Translate it yourself**: join each segment's translation in order of `n`,
  keep terminology and proper nouns consistent, and leave URLs, code and names untouched. Then add at the end of the reply:
  "This was translated by the chat's main model. To keep page text out of the chat and make it faster and cheaper, set the three environment variables described in `translate_setup`."

On errors, check `error`:

- `api_failed`: relay the HTTP status and server response from `message` **verbatim** (usually an invalid key or a wrong model name),
  then ask whether they want to reconfigure; do not retry the same error over and over.
- `too_long`: the page is too long; page through with the `offset` of `web_read_page`, about 20,000 characters at a time, then read the next part.
- `empty_text`: no text was read; go back to step 1.

## 3. Presenting it

The user wants to understand the page, not a report. By default:

1. Start with **one sentence** on what the page is about (judge from the title and first paragraph; do not invent anything the page does not say).
2. Then the translation, following the original sections and paragraphs. **For long pages (over 3000 characters) do not paste everything**: give the first 3 to 5 paragraphs in full plus one sentence per later section,
   and end by asking "Which section should I translate in full?"
3. Short pages (up to 3000 characters) can be pasted in full, keeping the original headings and lists.
4. Numbers, URLs, code and product model names from the original stay **exactly** as they are.

**Don't**: say "I can't access web pages" (try step 1 first); paste large blocks of the original followed by the translation (the user wants the translation);
add your own commentary to the translation; summarize with filler like "This article discusses...". Just translate.

## 4. After translating

- The user says "save this for later": write the translation to a workspace file with `write_file` and give the filename in the reply.
- The same page again: mention "I just translated this page" and give the previous result.
- The user asks how to make it faster or keep text out of the chat: call `tool_ezer_translate_translate_setup` and walk them through the three environment variables.
- The user asks which languages work or how to change the default: call `tool_ezer_translate_translate_languages` and answer from it.
