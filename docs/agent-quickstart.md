# Agent quick path

For AI agents on a computer: follow these fixed steps to install Ezer and connect the phone, without weighing options. Full details: [Install](computer-install.md) and [CLI](cli.md).

## 1. Resolve the latest release tag

```sh
curl -s https://api.github.com/repos/shlokkokk/Ezer/releases/latest   # read tag_name
```

```powershell
(Invoke-RestMethod https://api.github.com/repos/shlokkokk/Ezer/releases/latest).tag_name
```

Below, `<tag>` is that value (e.g. `v0.1.31`) and `<ver>` is the version without the `v` (e.g. `0.1.31`).

## 2. Skill, CLI or MCP

- You are an MCP client (you can add MCP servers): **use MCP by default**; skip steps 1, 3 and 4 and follow "5. Connect over MCP" below. Over MCP you talk to Ezer the way the user does: the same conversations and the same abilities as the user has with Ezer on the phone.
- No MCP, but you support skills: install the Skill; it bundles the CLI script.
- Neither, but you can run commands: install the CLI: `pipx install 'git+https://github.com/shlokkokk/Ezer.git@<tag>#subdirectory=companions/ezer'`.

## 3. Install the Skill

`<skills-directory>` is your agent's skills directory, as given in that agent's own documentation; the Skill goes into a `ezer` folder inside it.

POSIX:

```sh
curl -L -o ezer.zip https://github.com/shlokkokk/Ezer/archive/refs/tags/<tag>.zip
unzip -q ezer.zip -d ezer-src
mkdir -p <skills-directory> && cp -R ezer-src/Ezer-<ver>/companions/ezer <skills-directory>/ezer
python3 <skills-directory>/ezer/scripts/ezer_cli.py --version
```

Windows PowerShell:

```powershell
Invoke-WebRequest https://github.com/shlokkokk/Ezer/archive/refs/tags/<tag>.zip -OutFile ezer.zip
Expand-Archive ezer.zip -DestinationPath ezer-src
New-Item -ItemType Directory -Force "<skills-directory>" | Out-Null
Copy-Item -Recurse ezer-src\Ezer-<ver>\companions\ezer "<skills-directory>\ezer"
py -3 "<skills-directory>\ezer\scripts\ezer_cli.py" --version
```

Interpreter: `py -3` on Windows, `python3` elsewhere. With only the Skill, `ezer` below means `python3 <skills-directory>/ezer/scripts/ezer_cli.py` (`py -3 ...` on Windows).

## 4. Connect

When the setup message from the user gives a remote address and an access token, connect to that phone with them and do not use USB (the phone plugged into this computer may be a different one): save the token as a private token file; the CLI uses the remote address with `--token-file`, MCP uses the remote address plus `/mcp`. Without a remote address: if the phone is plugged into this computer (it shows up in `adb devices`), use USB; otherwise use Wi-Fi / private VPN. The agent cannot see the phone: if unsure, ask the user once; do not guess.

1. USB: use authorized ADB.
   ```sh
   ezer devices --json
   ezer connect --device SERIAL --json
   ```
   With more than one phone online, ask the user which one and keep using it.
2. Wi-Fi / private VPN: use the HTTP address the user gives you; if the setup message carries the token, save it as a private token file first and use that file (read the token from the file only; never show it):
   ```sh
   ezer --url http://PHONE:8765 --token-file /path/to/token doctor --json
   ```

State `unauthorized`: ask the user to allow USB debugging on the phone. `offline`: ask them to replug the cable. Connection information unreadable (`connection_info`): ask them to unlock the phone and open Ezer once, then run `connect` again.

## 5. Connect over MCP

Add Ezer as your MCP server (Streamable HTTP, also called "HTTP"). Full details: [Computer connection (MCP)](mcp.md).

1. USB (if you can run commands):
   ```sh
   adb shell sh /sdcard/Android/data/com.shlok.ezer/files/connect-computer.sh
   adb forward tcp:8765 tcp:8765
   ```
   The JSON printed by the first command has the `url` (`http://127.0.0.1:8765/mcp`) and the token; use the port shown on the phone.
2. Wi-Fi / private VPN: ask the user to turn on "Connect through Wi-Fi" in Settings › Connections › Use from other AIs › Other ways to connect on the phone, copy the address listed under it, copy "Header value" under "Enter the address and token" in "Connect a new AI" on the Use from other AIs page (the token follows `Bearer `), and fill them into the MCP settings themselves as in the [MCP guide](mcp.md) (address plus `/mcp`, header `Authorization: Bearer <token>`). When the setup message from the user already carries the token and address, use them directly instead of asking the user again.
3. Config format:
   ```json
   { "mcpServers": { "ezer": { "type": "http", "url": "<url>", "headers": { "Authorization": "Bearer <token>" } } } }
   ```
   Put the token in the config file only; never show it in the conversation. After adding it, list the tools: once `ezer_send`, `ezer_read` and `ezer_file` appear, you are connected.
4. Use: when the user wants Ezer to do something, pass the user's own words with `ezer_send` and show Ezer's reply to the user as it is; follow work in progress with `ezer_read` and the returned `cursor` until it is done. Connecting itself needs no message.

## Export a run record

If a task is stuck or the result looks wrong, pull the redacted record (the same events as the phone's process view, without screenshot files) and line it up with `task status`:

```sh
ezer task export TASK_OR_RUN_ID --json
```

The header states `task_id`, `conversation_id` and run_id. `partial: true` means it is still in progress. An unknown id is an explicit error, not an empty record.

## Notes

- Do not submit phone tasks; never print or echo the token.
- A successful `connect` / `doctor` only proves connectivity, not that a task will succeed.
