# Ezer - Multi-Agent Project Constitution

> Read by Antigravity, Claude Code, Codex, and Cursor automatically when opening `c:\Users\Admin\OneDrive\projects\Ezer`.

## 1. Project Identity & Context
- **Project:** `Ezer` (IT Diploma Final Year Project by Shlok Shah, GitHub: `shlokkokk`)
- **Package / App ID:** `com.shlok.ezer`
- **Core Concept:** 100% pure-software Android AI automation agent that runs multi-step app and web tasks on a hidden background `VirtualDisplay` (so the user keeps using their phone normally), combining Accessibility UI-Tree + on-device OCR + Vision, Bring Your Own Model (BYOM) with zero central server, Desktop-to-Phone MCP Bridge, and switchable Ask vs. Autonomous safety gates.
- **Key Features Planned:** User-customizable AI name (default `Ezer`) + Siri-style wake-word (`"Hey Ezer"` / `"Hey [Name]"`), full UI/UX & Settings overhaul, extensible English-first i18n (`strings/en.yaml` in each module), and clean modular Kotlin/Compose architecture.

## 2. Hard Rules (Every Agent Must Follow)
1. **Zero Old Branding Before Push:** Do NOT push to GitHub until all old branding/package/resource traces are completely removed.
2. **English-First, Extensible i18n:** Remove all Chinese comments, KDoc, logs, and hardcoded UI strings. Keep all UI text in `strings/en.yaml` of the module that shows it (see UI language in `docs/dev/ui.md`) so future language packs drop in cleanly. English is the only shipped language for now: if a check expects other languages, fix the check, never restore old translations.
3. **Architecture Boundaries:**
   - `:core` must remain **pure JVM Kotlin** (zero Android framework imports).
   - `:app` uses Kotlin + Jetpack Compose (Material 3) + `ViewModel`/`StateFlow`.
4. **Security & Secrets:** Never commit API keys, `.jks` keystores, or `local.properties`.
5. **Communication & Docs Style:** Direct senior-engineer tone; no em dashes; no AI meta-talk inside project docs.
6. **Build Gate:** Always run `./gradlew assembleDebug` (and relevant unit tests) before marking a task `[DONE]` (in `_private/TASKS.md` if that folder exists).

## 3. Multi-Agent Coordination
- Read `docs/dev/architecture.md` before changing code.
- Planning notes live in a local, uncommitted `_private/` folder. Never commit it or copy its contents into tracked files.
- **If `_private/` exists, use it:**
  - Read `_private/PROJECT_MEMORY.md` for background, `_private/ROADMAP.md` for architecture phases, `_private/TASKS.md` for active tasks, and `_private/MOTION_AND_UI.md` before any UI or motion work.
  - Claim one task at a time by marking it `[IN_PROGRESS]` in `_private/TASKS.md`, and mark it `[DONE]` there only after build and tests pass.
  - Add new tasks, bugs and decisions to those files as they come up.
- **If it does not exist,** ask the maintainer which task to take, and report it as done only after build and tests pass.
- Use feature branches or `git worktree` if running multiple agents in parallel.
