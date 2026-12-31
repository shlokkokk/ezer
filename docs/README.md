# Ezer documentation

All of Ezer's documentation lives here. If you're new, reading the "Getting started" docs in order is enough; look up the rest when you need it.

## Getting started (in order)

| Doc | What it covers | When to read it |
| --- | --- | --- |
| [Models and sign-in](models.md) | Adding a model provider, signing in with an account, reasoning effort, models on your own computer or LAN | First thing after installing |
| [Setting up phone control](setup-guide.md) | Pairing wireless debugging, accessibility, starting from a computer over USB, step by step | When you want Ezer to operate phone apps; skip it if you only chat, browse and work with files |
| [What Ezer asks first](modes.md) | Which steps Ezer asks you about first | Before you hand it real work |

## Using it

| Doc | What it covers |
| --- | --- |
| [Features in detail](features.md) | The details behind each item under "What it can do" in the README: background screen, browser, the screen you're looking at, schedules, interrupting, memory, sandbox and more |
| [FAQ](faq.md) | Questions about installing, phone control, models, computers, language and privacy |
| [For AI assistants: writing a persona](persona-writing.md) | Persona-writing rules for an AI assistant: what a persona can change, picking options, writing instructions, how to deliver |
| [Privacy](privacy.md) | What leaves the phone, to whom and when, what is kept, and how to delete it |
| [Disclaimer, data and privacy](disclaimer.md) | What to know first, risks of use, where your data is stored and where it goes |
| [Granted phone folders](granted-folders.md) | Granting phone folders so Ezer can find, import, read and write files in them |
| [Backup & data](backup-export-import.md) | Exporting everything to a ZIP and importing it on a new install: what is and isn't included, size and version limits |

## Using it from a computer

Start with [Use Ezer from a computer](computer.md): pick CLI + Skill or MCP, and USB or Wi-Fi / VPN. Then follow the matching doc below.

| Doc | What it covers |
| --- | --- |
| [Agent quick path](agent-quickstart.md) | For AI agents on your computer: fixed steps to install Ezer and connect the phone |
| [CLI / Skill: install, update and remove](computer-install.md) | Installing the `ezer` command or the Skill for your agent |
| [CLI and Skill: connection and task commands](cli.md) | Commands to connect to the phone, submit tasks, check progress, answer questions and add instructions |
| [Messaging channels](channels.md) | Message Ezer from Telegram, Discord or Slack: setup, pairing and remote unlock for each channel |
| [Computer access (MCP)](mcp.md) | Letting an MCP client hand tasks to Ezer: USB, Wi-Fi / VPN, tools, security |
| [Install with an AI agent on your computer](install-with-agent.md) | Installation steps written for an AI agent on your computer: with the phone on USB, hand it this doc and it sets things up for you |

## Developing Ezer

To contribute code or add usage knowledge for apps and websites, read the [contributing guide](../.github/CONTRIBUTING.md) first, then the [developer docs](dev/README.md) (architecture, capabilities, knowledge format and more).
