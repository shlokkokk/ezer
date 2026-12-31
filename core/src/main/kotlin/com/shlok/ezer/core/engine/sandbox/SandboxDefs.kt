package com.shlok.ezer.core.engine.sandbox

import com.shlok.ezer.core.engine.prompt.Prompts
import com.shlok.ezer.core.tool.ToolDef
import com.shlok.ezer.core.tool.bool
import com.shlok.ezer.core.tool.int
import com.shlok.ezer.core.tool.str
import com.shlok.ezer.core.tool.strArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

// What the model reads about the tools of the sandbox. Names and fields appear in saved conversations and stay.

private fun definition(name: String, required: List<String>, vararg fields: Pair<String, JsonObject>) = ToolDef(name, Prompts.tool(name), linkedMapOf(*fields), required)

private fun text(description: String, max: Int) = buildJsonObject {
    put("type", "string"); put("description", description); put("minLength", 1); put("maxLength", max)
}

internal val runCommandDef = definition("run_command", listOf("command"),
    "command" to text("The shell command, 1-20000 characters.", max = 20000),
    "timeoutSec" to int("Time limit in seconds, 1-600 (default 60). The command is stopped when it runs out.", min = 1, max = 600),
    "cwd" to str("Optional working directory, a relative path under /workspace."),
    "background" to bool("Start it in the background and return a jobId at once (default false); timeoutSec does not apply. Use for servers and long builds."),
)

internal val runBundledScriptDef = definition("run_bundled_script", listOf("source", "script"),
    "source" to str("Directory the script ships in, under /opt/ezer/skills: the scriptSource from knowledge_read or skill_read, e.g. skills/documents."),
    "script" to str("Path of the script inside that directory, e.g. scripts/extract_pdf.py."),
    "args" to strArray("Arguments, at most 50, each passed unchanged.", max = 50),
    "timeoutSec" to int("Time limit in seconds, 1-600 (default 60). The command is stopped when it runs out.", min = 1, max = 600),
)

internal val readFileDef = definition("read_file", listOf("path"),
    "path" to str("Workspace/skill path, or a /folders file returned by list_device_files."),
    "offset" to int("Byte offset to start at (default 0).", min = 0),
    "limit" to int("Bytes to read, 1-262144 (default 65536).", min = 1, max = 262144),
    "startLine" to int("Read by lines instead of bytes: first line to return, 1-based. Not for /folders paths.", min = 1),
    "lineCount" to int("With startLine: lines to return, 1-5000 (default 200).", min = 1, max = 5000),
)

internal val writeFileDef = definition("write_file", listOf("path", "content"),
    "path" to str("Workspace path, or a file in a granted /folders directory returned by list_device_files."),
    "content" to str("The text to write, at most 1 MB."),
    "append" to bool("Append instead of replacing (default false)."),
    "expectedSha256" to str("sha256 from the file's latest read_file result; the write is refused if the file changed since. Required for an existing /folders file; omit only to create a new file there."),
)

internal val editFileDef = definition("edit_file", listOf("path", "old", "new"),
    "path" to str("Workspace path, or a file in a granted /folders directory returned by list_device_files."),
    "old" to str("The exact text to replace, including whitespace and line breaks."),
    "new" to str("The replacement text (may be empty to delete)."),
    "count" to int("How many times old must occur; all of them are replaced (default 1).", min = 1, max = 10000),
    "expectedSha256" to str("Optional sha256 from the latest read_file; the edit is refused if the file changed since."),
)

internal val listFilesDef = definition("list_files", listOf(),
    "path" to str("Directory to list (default /workspace), under /workspace or /opt/ezer/skills."),
    "glob" to str("Optional name filter, e.g. *.csv; with a slash it matches the path relative to path, e.g. **/*.py."),
    "recursive" to bool("Include subdirectories (default false)."),
    "maxEntries" to int("At most this many entries, 1-1000 (default 200).", min = 1, max = 1000),
)

internal val searchFilesDef = definition("search_files", listOf("pattern"),
    "pattern" to str("Regular expression to search for."),
    "path" to str("Directory or file to search (default /workspace)."),
    "glob" to str("Optional file name filter, e.g. *.csv or **/*.py."),
)

internal val shareFileDef = definition("share_file", listOf("path"),
    "path" to str("Sandbox path of the file under /workspace."),
    "name" to str("Optional file name to save as (default: the file's own name)."),
    "download" to bool("true only when the user asks to save the file to the phone's Download/Ezer folder (default false: it goes into this conversation)."),
    "folderPath" to str("Optional destination /folders path for a UTF-8 text file up to 1 MiB, instead of handing the file over."),
    "expectedSha256" to str("Required when folderPath already exists; use sha256 from its latest read_file result."),
)

internal val viewImageDef = definition("view_image", listOf("path"),
    "path" to str("Sandbox path of the image, absolute or relative to /workspace."),
    "question" to str("What to look for in the image, 1-300 characters."),
)

internal val jobStatusDef = definition("job_status", listOf(),
    "jobId" to str("jobId returned by run_command with background true. Omit to list all background commands of this task."),
)

internal val jobOutputDef = definition("job_output", listOf("jobId"),
    "jobId" to str("jobId returned by run_command with background true."),
    "offset" to int("Byte offset to read from: 0, or nextOffset from the previous job_output (default 0).", min = 0),
    "limit" to int("Bytes to return, 1-65536 (default 16384).", min = 1, max = 65536),
    "waitSec" to int("Wait up to this many seconds, 0-30, for new output or for the command to end (default 0).", min = 0, max = 30),
)

internal val jobStopDef = definition("job_stop", listOf("jobId"),
    "jobId" to str("jobId returned by run_command with background true."),
)
