---
name: github
display: GitHub
packages: ["com.github.android"]
aliases: ["GitHub", "github"]
sites: ["github.com"]
open: GitHub
description: Code hosting and open source collaboration: repositories, issues, pull requests and notifications
---
## What it is
GitHub is a code hosting and project collaboration app for developers, package `com.github.android`. For web knowledge see `github.com`.

## Layout
The bottom navigation has four tabs: Home, Notifications, Explore and Profile.
- **Home**: "My Work" shortcuts: Issues, Pull Requests, Discussions, Repositories, Organizations and Starred, with pinned repositories below.
- **Repository page**: owner/name and a branch switcher at the top, with Code, Issues, Pull Requests and Discussions tabs below.
- **Notifications**: split into Inbox, Saved and Done; swipe to mark a notification Done or save it for later.
- **Pull request and issue details**: title, status badge (Open, Merged, Closed), author and timestamp, the timeline conversation, review status (Reviewers) and Checks. PR details also have Files Changed and Commits.

## Features
- **Browsing code and branches**:
  - In a repository, tap the branch dropdown to switch to a branch or tag. Tap through directories in the file tree and open source files to read rendered code or Markdown.
- **Handling and replying to issues and PRs**:
  - Type a reply in the comment box at the bottom of an issue or PR and tap "Comment".
  - Maintainers tap "Close issue" at the bottom to close an issue; on a PR that meets merge requirements with all CI green, tap "Merge pull request" and confirm.
- **Two-factor sign-in (2FA / GitHub Mobile)**:
  - When signing in to GitHub on a computer, the phone often shows a full-screen "Are you trying to sign in?" prompt with a two-digit number match; tap the number that matches the computer to approve.

## Known behavior
- **Leftover state**: reopening often lands on the last viewed issue or a code diff; tap "←" at the top left to step back to the repository home.
- **Collapsed CI checks**: when a PR has several workflows, the Checks section shows only a summary (such as "13/14 passed"); tap the row to see which one failed.
- **Choosing a merge method**: when a repository allows several merge strategies, tapping Merge pull request shows "Create a merge commit", "Squash and merge" and "Rebase and merge"; pick the intended one.
