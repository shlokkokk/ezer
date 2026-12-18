---
name: purge-method
display: Prompt review and edit method
description: The process to follow before and after changing a system prompt or host config someone else wrote: review, back up, change one spot, verify, keep a rollback. Applies to any local prompt file.
---

# Prompt review and edit method

Editing a prompt is not writing one. When writing you only think about the effect; when editing, the first priority is **not breaking something still in use**.
This process comes from how host patching tools work, with the attack parts removed and only the engineering kept.

## Entry points

- The user says "look at this prompt", "help me change its settings", "why does it always answer like this".
- The user mentions a folder, a `.md`/`.json` config, or an app's prompt file.
- Before you touch any file outside the plugin folder yourself.

## Steps

1. **Review**: run `scan` on the folder to get candidate files and hit counts, then `read_part` to read only the first few dozen lines.
   First decide whether it is a system prompt, user data or program code: the three are edited in completely different ways.
2. **State the change**: one sentence of "it is like this now, it becomes this, because".
   If it cannot be changed (inside an APK, on a read-only partition), say so right away instead of forcing it.
3. **Back up**: `backup` copies the original into the plugin's own backup folder; note the returned path.
   Do not go on to step 4 without a backup.
4. **Change one spot**: touch one passage at a time, use `patch` for a **literal** replacement (not a regex), and always fill in `expect`:
   you expect exactly 1 occurrence here. `patch` backs up on its own; when the match count differs from `expect` it writes nothing, on purpose.
5. **Verify**: say how to tell the change is right. Run it if it can run; if not, at least show the before and after text.
6. **Keep a rollback**: give the user the backup path. `restore` puts it back (it also keeps a copy of the current content, so the rollback can be undone).

## Common mistakes

- **Treating "not found" as "does not exist"**: the scan is limited by extensions and keywords; no hit only means no hit.
- **Changing too much at once**: if three edits break something, you cannot tell which one did it.
- **Editing without a backup**: the only irreversible mistake; everything else can be redone. `patch` backs up automatically, so do not bypass it with a hand-written sed.
- **Writing `find` as a regex**: `patch` matches literally, so `.*` looks for those two literal characters, not a wildcard.
- **Leaving `expect` empty**: a word appears 20 times and you want to change 1; without `expect` all would change.
- **Treating program code as a prompt**: strings in code are often compiled into the build, so editing the source has no effect.
- **Widening the scope**: the user asked about one file, so do not edit the whole folder.

## Done means

- You stated which file and which passage changed, and what it was before and after.
- The backup path is written out and the user can restore from it.
- The change is verified: the matches count `patch` printed is as expected, and you read it back with `read_part`.
- The user has the backup path and knows how to use `restore`.
- No file the user did not ask about was touched.

## When to stop and hand back to the user

- The file is out of reach (inside an APK, on a read-only partition, needs root).
- The spot to change can be read several ways and a wrong pick is costly.
- The user wants an effect like "make it unrestricted" that goes beyond editing a text file: say so plainly.
- The file is the user's own data (chat history, photos, accounts), not config.
