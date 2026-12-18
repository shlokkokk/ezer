---
name: documents
display: Work with PDF documents
description: Read PDF text, extract by page, inspect document info, split or merge, and hand files to the user
aliases: ["read a PDF", "PDF to text", "merge PDFs"]
terms: ["PDF", "document", "extract text", "by page", "merge", "split", "scanned"]
---
## Entry point

First see where the document is:
- A public link online: open it with `web_navigate`; if the built-in browser can display it, reading the page is enough.
- An attachment the user sent: in `/workspace/inbox/`.
- A file downloaded from a web page: in `/workspace/downloads/`; `web_downloads` lists the download history.

## Steps

1. For text PDFs, use `run_bundled_script` to run `scripts/extract_pdf.py` with `source` set to `skills/documents` and file paths relative to `/workspace`:
   - Full text: `args: ["inbox/a.pdf"]`
   - Specific pages (counting from 1; `3`, `1-5` or `1,4,7-9`): `args: ["inbox/a.pdf", "--pages", "1-5"]`
   - Title, author, page count and other info (JSON): `args: ["inbox/a.pdf", "--metadata"]`
   - Long documents: save as text first with `args: ["inbox/a.pdf", "--out", "a.txt"]`, then read it in parts with `read_file`, or find keywords with `search_files`.
   - Password-protected: add `--password` and the password.
2. Each page in the output starts with `--- page N ---`; cite page numbers from it.
3. To split, merge or extract pages, use `run_command` to write a short Python script that calls pypdf; put new files under `/workspace`.
4. Hand finished files to the user with `share_file`.

## Common pitfalls

- Exit code 3 with a note that there is no extractable text means it is an image-based scanned PDF; there is no text recognition here, so look at page images or tell the user so. When only some pages have no text, the script reports those pages separately.
- Tables and multi-column layouts often come out in the wrong order; check the original page before quoting numbers from a table.
- A page range past the end of the document makes the script fail; check the page count with `--metadata` first.

## What counts as done (evidence)

The text you give maps back to the original pages in the script output, with page numbers; for handed-over files `share_file` succeeded, and the page count and content match expectations (run `--metadata` on the new file to check the page count).

## When to stop and hand over to the user

Ask the user first when the document has a password they did not give, or when they need to decide which pages to keep or the order to merge in.
