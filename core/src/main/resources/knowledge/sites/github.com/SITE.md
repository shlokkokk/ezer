---
name: github.com
display: GitHub
description: Code hosting and collaboration site for browsing repositories, code, issues and pull requests
domains: ["github.com"]
aliases: ["GitHub", "github"]
apps: ["github"]
open: github.com
mode: desktop
---
## What it is
A code hosting and collaboration site; repositories hold code, docs, issues and pull requests.

## Pages and URLs
- Repository: `https://github.com/<owner>/<repo>`.
- A repository's issues and pull requests are at `/issues` and `/pulls` after the repository URL.
- Search: `https://github.com/search?q=<encoded terms>&type=repositories`; code, issues and other types can be searched too.

## Features
- **Repositories**: public repositories usually show files, README, commits, branches, issues and pull requests without sign-in; private ones need an account with access.
- **Star**: the Star button at the top right of a repository page bookmarks it and shows support, and needs sign-in. When the current account has starred it the button shows "Starred", so its state tells you whether it is starred.
- **Accounts**: what is visible and possible after sign-in depends on the account's permissions; button text follows the UI language.

## Known behavior
- When a repository does not exist, is private, or the account has no access, the page may only show a not found page.
- Star counts may be abbreviated like `1.2k`.
