---
name: content-transcribe
display: Turn content into text
description: Turn videos, podcasts and articles into text: summaries, chapters, quotes or a rewritten article
aliases: ["summarize a video", "summarize a podcast", "article summary", "extract subtitles"]
apps: ["youtube", "spotify"]
sites: ["youtube.com"]
terms: ["summary", "summarize", "transcribe", "subtitles", "podcast", "chapters", "key points", "quotes", "transcript"]
---
## Entry point

First ask which result is wanted: a full transcript, a summary, chapters, quotes, or a rewrite as an article. If the user did not say, write a summary of five to ten sentences.

Take the text from where the content lives: for an article read the page body; for a video take the subtitles or a transcript in the description; for a podcast check the episode page for a transcript or show notes. When there is only audio, transcribe it first with `audio_transcribe` (a file in `/workspace/inbox/` or one you downloaded); if that tool is not provided, the user has not set up a provider transcription model, so ask the user for a transcript or subtitle file.

## Steps

1. **Get the full text**: read the page body with `web_read_page`; subtitle or transcript files the user sent are in `/workspace/inbox/`, read them with `read_file`; when there is only audio, transcribe it with `audio_transcribe`.
2. **Read in parts**: for long content read it in several parts with a little overlap between them, remove the duplicates afterwards, and make sure no part was skipped from start to end.
3. **Write in the requested form**: how to write each form, with samples, is in `references/transcript-output-formats.md`; read it before writing. A summary's skeleton is: one or two overview sentences; three to eight topics in order of appearance, each with its rough start time and two or three sentences; finally the notable points, numbers and books or works mentioned.
4. **Write in the content's original language**, unless the user asks otherwise.
5. **Reread**: when done, compare against the source once more: is the order right, are any topics missing, can every time and quote be found in the source.

## Common pitfalls

- Subtitles are text only; charts, demos and on-screen text in the picture cannot be read, so never write as if you saw the picture.
- Auto-generated subtitles often have typos and wrong sentence breaks; check proper nouns, names and numbers against the context or description.
- Times estimated from subtitle positions should be written as "around minute 23", not to the second.
- Mark passages that are inaudible or missing subtitles; do not fill them in.

## What counts as done (evidence)

The result covers every part of the original content; every quote and time can be found in the subtitles or body text you retrieved.

## When to stop and hand over to the user

When the content needs sign-in or payment to view, or there is only audio and `audio_transcribe` is not provided or fails, tell the user what is missing and ask them for a transcript.
