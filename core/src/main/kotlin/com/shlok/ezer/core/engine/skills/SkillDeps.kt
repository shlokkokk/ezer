package com.shlok.ezer.core.engine.skills

import com.shlok.ezer.core.engine.knowledge.ScriptEntry
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject

object SkillDeps {
    const val NODE_PREFIX = "/opt/ezer"

    private const val PYTHON = "/usr/bin/python3"
    private const val NODE = "/usr/bin/node"
    private const val BASH = "/bin/bash"
    private const val SH = "/bin/sh"

    private val json = Json { ignoreUnknownKeys = true }

    private val COMMANDS: List<Pair<String, String>> = listOf(
        "soffice" to "apk:libreoffice",
        "libreoffice" to "apk:libreoffice",
        "pandoc" to "apk:pandoc",
        "ffmpeg" to "apk:ffmpeg",
        "ffprobe" to "apk:ffmpeg",
        "tesseract" to "apk:tesseract-ocr",
        "qpdf" to "apk:qpdf",
        "magick" to "apk:imagemagick",
        "chromium" to "apk:chromium",
        "sqlite3" to "apk:sqlite",
        "wkhtmltopdf" to "apk:wkhtmltopdf",
        "ghostscript" to "apk:ghostscript",
        "yt-dlp" to "apk:yt-dlp",
        "exiftool" to "apk:exiftool",
        "rsvg-convert" to "apk:rsvg-convert",
        "markitdown" to "py:markitdown",
        "bash" to "apk:bash",
    )

    private val PIP_NAMES = mapOf(
        "PIL" to "pillow", "cv2" to "opencv-python-headless", "yaml" to "pyyaml", "docx" to "python-docx", "pptx" to "python-pptx",
        "bs4" to "beautifulsoup4", "sklearn" to "scikit-learn", "fitz" to "pymupdf", "dateutil" to "python-dateutil",
        "Crypto" to "pycryptodome", "dotenv" to "python-dotenv", "magic" to "python-magic", "pdfplumber" to "pdfplumber",
        "pypdf" to "pypdf", "PyPDF2" to "PyPDF2", "fpdf" to "fpdf2", "markdown" to "markdown", "jwt" to "pyjwt", "attr" to "attrs",
        "google" to "google-api-python-client", "skimage" to "scikit-image", "serial" to "pyserial", "usb" to "pyusb",
    )

    private val NODE_BUILTINS = setOf(
        "fs", "path", "os", "url", "util", "child_process", "crypto", "http", "https", "stream", "events", "zlib", "buffer",
        "readline", "assert", "net", "tls", "dns", "querystring", "string_decoder", "timers", "worker_threads", "process", "module", "vm",
    )

    private val PY_STDLIB = setOf(
        "posixpath", "ntpath", "genericpath", "sre_compile", "sre_parse", "sre_constants", "_thread", "__main__",
        "__future__", "abc", "argparse", "array", "ast", "asyncio", "base64", "binascii", "bisect", "builtins", "bz2", "calendar", "cgi",
        "cmath", "codecs", "collections", "colorsys", "concurrent", "configparser", "contextlib", "copy", "csv", "ctypes", "dataclasses",
        "datetime", "decimal", "difflib", "dis", "email", "enum", "errno", "fcntl", "filecmp", "fileinput", "fnmatch", "fractions",
        "functools", "gc", "getopt", "getpass", "gettext", "glob", "gzip", "hashlib", "heapq", "hmac", "html", "http", "imaplib",
        "importlib", "inspect", "io", "ipaddress", "itertools", "json", "keyword", "locale", "logging", "lzma", "mailbox", "math",
        "mimetypes", "mmap", "multiprocessing", "numbers", "operator", "optparse", "os", "pathlib", "pickle", "pkgutil", "platform",
        "plistlib", "pprint", "profile", "pty", "queue", "random", "re", "reprlib", "resource", "sched", "secrets", "select", "selectors",
        "shelve", "shlex", "shutil", "signal", "site", "smtplib", "socket", "socketserver", "sqlite3", "ssl", "stat", "statistics",
        "string", "struct", "subprocess", "sys", "sysconfig", "tarfile", "tempfile", "termios", "textwrap", "threading", "time",
        "timeit", "token", "tokenize", "traceback", "tracemalloc", "tty", "types", "typing", "unicodedata", "unittest", "urllib",
        "uuid", "venv", "warnings", "wave", "weakref", "webbrowser", "xml", "xmlrpc", "zipfile", "zipimport", "zlib", "zoneinfo",
        "typing_extensions", "pip", "setuptools", "pkg_resources", "distutils", "this", "doctest", "graphlib", "tomllib", "curses",
    )

    private val PY_IMPORT = Regex("(?m)^[ \\t]*(?:from[ \\t]+|import[ \\t]+)([A-Za-z_]\\w*)")
    private val JS_IMPORT = Regex("(?:require\\(\\s*['\"]([^'\"]+)['\"]\\s*\\)|(?:^|\\s)(?:import|export)\\s[^'\"]*?from\\s*['\"]([^'\"]+)['\"])")
    private val PIP_INSTALL = Regex("pip3?[ \\t]+install[ \\t]+([^\\n`&|;]+)")
    private val NPM_INSTALL = Regex("npm[ \\t]+(?:install|i)[ \\t]+(?:-g[ \\t]+)?([^\\n`&|;]+)")
    private val INLINE_CODE = Regex("`([^`]+)`")
    private val COMMAND_WORDS = COMMANDS.map { (word, need) -> Regex("(?<![\\w/.-])" + Regex.escape(word) + "(?![\\w-])") to need }

    /** What runs this file: its ending says so, or else its first line. */
    fun interpreter(rel: String, bytes: ByteArray): String? {
        val first = bytes.copyOf(minOf(bytes.size, 200)).decodeToString().lineSequence().first().trimEnd().takeIf { it.startsWith("#!") }.orEmpty()
        return when (rel.substringAfterLast('/').substringAfterLast('.', "").lowercase()) {
            "py" -> PYTHON
            "js", "mjs", "cjs" -> NODE
            "bash" -> BASH
            "sh" -> if ("bash" in first) BASH else SH
            else -> when {
                "python" in first -> PYTHON
                "node" in first -> NODE
                "bash" in first -> BASH
                first.endsWith("/sh") || first.endsWith(" sh") -> SH
                else -> null
            }
        }
    }

    fun manifest(markdown: String, files: Map<String, ByteArray>): List<ScriptEntry> {
        val scripts = files.toSortedMap().filterKeys { path -> path.split('/').none { it == "node_modules" || it == "__pycache__" } }
            .mapNotNull { (path, bytes) -> interpreter(path, bytes)?.let { path to it } }
        if (scripts.isEmpty()) return emptyList()
        val needs = needs(markdown, files, scripts.map { it.second }.toSet())
        return scripts.map { (path, interpreter) -> ScriptEntry(file = path, runnable = true, needs = needs, interpreter = interpreter) }
    }

    /** What the scripts import, what the lists name, and what the commands in code call or install. Plain words are not commands. */
    fun needs(markdown: String, files: Map<String, ByteArray>, interpreters: Set<String>): List<String> {
        val found = LinkedHashSet<String>()
        if (BASH in interpreters) found += "apk:bash"
        val own = files.keys.flatMapTo(HashSet()) { it.removeSuffix(".py").split('/') }
        for ((path, bytes) in files) {
            val text = bytes.decodeToString()
            val name = path.substringAfterLast('/').lowercase()
            when {
                name == "requirements.txt" -> text.lines().map { it.substringBefore('#').substringBefore(';').filterNot(Char::isWhitespace) }
                    .filter { it.isNotEmpty() && !it.startsWith("-") }.mapTo(found) { "py:$it" }
                name == "package.json" -> (parseJsonObject(text)?.get("dependencies") as? JsonObject)?.keys?.mapTo(found) { "npm:$it" }
                name.endsWith(".py") -> PY_IMPORT.findAll(text).map { it.groupValues[1] }.filter { it !in PY_STDLIB && it !in own }
                    .mapTo(found) { "py:${PIP_NAMES[it] ?: it}=$it" }
                name.substringAfterLast('.') in setOf("js", "mjs", "cjs") -> JS_IMPORT.findAll(text)
                    .mapNotNull { nodePackage(it.groupValues[1].ifEmpty { it.groupValues[2] }) }.mapTo(found) { "npm:$it" }
            }
            if (interpreter(path, bytes) != null) addCommands(text, found) else if (name.endsWith(".md")) addCommands(code(text), found)
        }
        addCommands(code(markdown), found)
        return onceEach(found)
    }

    /** The same package can be found twice: one place says which version, another which module to look for. Both are kept, in one line. */
    private fun onceEach(needs: Set<String>): List<String> {
        val same = needs.filter { it.startsWith("py:") }.groupBy { display(it).lowercase() }
        return needs.map { need ->
            val all = same[display(need).lowercase()].takeIf { need.startsWith("py:") } ?: return@map need
            val module = all.firstNotNullOfOrNull { moduleOf(it).ifEmpty { null } }
            val spec = all.firstOrNull { moduleOf(it).isEmpty() && it.length > "py:".length + display(it).length } ?: "py:${display(all.first())}"
            if (module == null) spec else "$spec=$module"
        }.distinct()
    }

    private fun addCommands(text: String, found: MutableSet<String>) {
        for ((word, need) in COMMAND_WORDS) if (word.containsMatchIn(text)) found += need
        fun add(command: Regex, valueOptions: Set<String>, prefix: String) = command.findAll(text)
            .flatMap { installArgs(it.groupValues[1], valueOptions) }
            .filter { SAFE_PKG.matches(it) && (it[0].isLetter() || (it[0] == '@' && prefix == "npm:")) }.mapTo(found) { prefix + it }
        add(PIP_INSTALL, PIP_VALUE_OPTIONS, "py:")
        add(NPM_INSTALL, NPM_VALUE_OPTIONS, "npm:")
    }

    private fun code(markdown: String): String {
        var fenced = false
        return markdown.lines().flatMap { line ->
            if (line.trimStart().startsWith("```")) {
                fenced = !fenced
                emptyList()
            } else if (fenced) listOf(line) else INLINE_CODE.findAll(line).map { it.groupValues[1] }.toList()
        }.joinToString("\n")
    }

    private val PIP_VALUE_OPTIONS = setOf(
        "-r", "--requirement", "-c", "--constraint", "-e", "--editable", "-i", "--index-url", "--extra-index-url",
        "-f", "--find-links", "-t", "--target", "--prefix", "--root", "--trusted-host",
        "--root-user-action", "--upgrade-strategy", "--progress-bar", "--only-binary", "--no-binary", "--platform", "--implementation",
        "--abi", "--src", "--cache-dir", "--log", "--report", "--exists-action", "-C", "--config-settings", "--global-option",
    )
    private val NPM_VALUE_OPTIONS = setOf("--prefix", "-w", "--workspace", "--omit", "--loglevel", "--tag", "--registry")

    private fun installArgs(text: String, valueOptions: Set<String>): List<String> {
        val out = mutableListOf<String>()
        var skip = false
        for (t in text.trim().split(Regex("\\s+"))) {
            if (t.startsWith("#")) break
            if (skip) skip = false else if (t in valueOptions) skip = true else out += t
        }
        return out
    }

    private val SAFE_PKG = Regex("^[A-Za-z0-9_.+<>=!~@:/\\[\\]-]+$")
    private val SAFE_PY_MOD = Regex("^[A-Za-z_][A-Za-z0-9_.]*$")

    /** Installs what is missing and says what could not be. Only plain package names get into it: they come from someone else's text. */
    fun installScript(needs: List<String>): String {
        fun wanted(prefix: String) = needs.filter { it.startsWith(prefix) }.map { it.removePrefix(prefix) }
            .filter { it.isNotEmpty() && !it.startsWith("-") && SAFE_PKG.matches(it) }.distinct()
        val apk = wanted("apk:")
        val py = wanted("py:")
        val npm = wanted("npm:")
        return buildString {
            appendLine("#!/bin/sh")
            appendLine("set -f")
            appendLine("fail=''; want=''; pyrest=''")
            appendLine("export PIP_DISABLE_PIP_VERSION_CHECK=1 PIP_BREAK_SYSTEM_PACKAGES=1")
            if (apk.isNotEmpty() || py.isNotEmpty()) appendLine("apk update -q >/dev/null 2>&1")
            for (p in apk) appendLine("apk info -e '$p' >/dev/null 2>&1 || want=\"\$want $p\"")
            if (py.isNotEmpty()) appendLine(PY_FUNCTIONS)
            for (p in py) {
                val module = moduleOf("py:$p")
                val pip = if (module.isEmpty()) p else p.substringBeforeLast('=')
                val base = pipBase(pip)
                val plain = base.lowercase().replace('_', '-').replace('.', '-')
                val names = listOfNotNull(plain, plain.removePrefix("python-"), module.ifEmpty { null }).distinct().joinToString(" ") { "'py3-$it'" }
                appendLine("find_py '$base' '$module' '$pip' $names")
            }
            appendLine(INSTALL_FOUND)
            if (py.isNotEmpty()) appendLine(PIP_REST)
            if (npm.isNotEmpty()) appendLine("mkdir -p $NODE_PREFIX")
            for (p in npm) {
                val folder = if ('@' in p.drop(1)) p.substringBeforeLast('@') else p
                appendLine("[ -d '$NODE_PREFIX/node_modules/$folder' ] || { echo 'installing $folder'; npm install --prefix $NODE_PREFIX --no-audit --no-fund --silent '$p' >/dev/null 2>&1 || fail=\"\$fail npm:$p\"; }")
            }
            appendLine("[ -z \"\$fail\" ] || { echo \"MISSING:\$fail\"; exit 3; }")
        }
    }

    private val PY_FUNCTIONS = """
        has_py() { if [ -n "${'$'}2" ]; then python3 -c "import ${'$'}2" >/dev/null 2>&1; else python3 -m pip show -q "${'$'}1" >/dev/null 2>&1; fi; }
        find_py() {
          has_py "${'$'}1" "${'$'}2" && return
          pyrest="${'$'}pyrest ${'$'}1|${'$'}2|${'$'}3"
          shift 3
          for a in "${'$'}@"; do apk search -e "${'$'}a" 2>/dev/null | grep -q "^${'$'}a-[0-9]" && { want="${'$'}want ${'$'}a"; return; }; done
        }
    """.trimIndent()

    private val INSTALL_FOUND = """
        if [ -n "${'$'}want" ]; then
          echo "installing${'$'}want"
          apk add -q ${'$'}want >/dev/null 2>&1 || for p in ${'$'}want; do apk add -q "${'$'}p" >/dev/null 2>&1 || case "${'$'}p" in py3-*) ;; *) fail="${'$'}fail apk:${'$'}p";; esac; done
        fi
    """.trimIndent()

    /** What the system packages did not bring. Building one can need a compiler, which is fetched only then. */
    private val PIP_REST = """
        for e in ${'$'}pyrest; do
          base="${'$'}{e%%|*}"; r="${'$'}{e#*|}"; mod="${'$'}{r%%|*}"; pip="${'$'}{r#*|}"
          has_py "${'$'}base" "${'$'}mod" && continue
          echo "installing ${'$'}base"
          python3 -m pip install -q "${'$'}pip" >/dev/null 2>&1 && continue
          apk add -q build-base python3-dev musl-dev linux-headers libffi-dev >/dev/null 2>&1
          python3 -m pip install -q "${'$'}pip" >/dev/null 2>&1 || fail="${'$'}fail py:${'$'}base"
        done
    """.trimIndent()

    fun display(need: String): String = need.substringAfter(':').let { if (need.startsWith("py:")) pipBase(it) else it }

    /** The module in "pillow>=10=PIL", but not the version in "pillow==10". */
    private fun moduleOf(need: String): String =
        need.substringAfterLast('=', "").takeIf { SAFE_PY_MOD.matches(it) && need.substringBeforeLast('=').last() !in "=<>!~" }.orEmpty()

    private fun pipBase(spec: String) = spec.split('<', '>', '=', '!', '~', ';', '[', ' ').first().trim()

    private fun nodePackage(spec: String): String? {
        if (spec.isEmpty() || spec.startsWith(".") || spec.startsWith("/") || spec.startsWith("node:")) return null
        val pkg = if (spec.startsWith("@")) {
            val parts = spec.split('/')
            if (parts.size >= 2) "${parts[0]}/${parts[1]}" else spec
        } else {
            spec.substringBefore('/')
        }
        return if (pkg in NODE_BUILTINS) null else pkg
    }

    private fun parseJsonObject(text: String): JsonObject? = try {
        json.parseToJsonElement(text) as? JsonObject
    } catch (_: Exception) {
        null
    }
}
