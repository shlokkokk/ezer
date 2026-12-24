# Plugin examples

The plugin system accepts one kind of package today: `kind: "capability"`, a capability pack that bundles skills and, optionally, tools.

Use the official plugins in this repo as working references:

| Plugin | What it shows |
|---|---|
| [`ezer.translate`](../ezer.translate/) | Tool plugin: `.sh` scripts, a JSON argument file, environment-variable credentials, and a skill that drives the tools |
| [`com.ezer.purge-lite`](../com.ezer.purge-lite/) | Skills plus a `rewrite-prompt` hook, with backup/restore scripts |

## Building and installing

1. Build the zips:

   ```bash
   python plugins/build.py
   ```

   Output lands in `plugins/dist/`.

2. In the app, open Settings > App > Advanced > Plugins > Install plugin and pick the zip.
3. Once enabled, `skill_search` finds the plugin's skills in the next task, `skill_read` can read them, and their text is marked as a third-party plugin skill.

## Validation rules

- Tool scripts must be `.sh` (`script_not_sh`).
- Permissions are limited to `run-scripts` and `rewrite-prompt` (`invalid_permission`).
- `kind: "connector"` manifests are rejected; external connectors run outside the app and are not installed as plugins.

## Safety conventions

- Skills and tools cannot change global app settings, models/keys, personal skills or other plugins' data.
- Webhooks and secrets must not be written to logs or the conversation; read them from arguments or environment variables.
- Scripts call only the endpoints they document, do not retry blindly, and do not follow arbitrary redirects.
