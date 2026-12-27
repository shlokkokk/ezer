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
    private val FENCE = Regex("(?s)```.*?```")
    private val INLINE_CODE = Regex("`([^`\\n]+)`")

    fun interpreter(rel: String, bytes: ByteArray): String? {
        val ext = rel.substringAfterLast('/', rel).substringAfterLast('.', "").lowercase()
        when (ext) {
            "py" -> return PYTHON
            "js", "mjs", "cjs" -> return NODE
            "bash" -> return BASH
            "sh" -> {
                val head = headString(bytes)
                return if (head.startsWith("#!") && "bash" in head.lineSequence().first().lowercase()) BASH else SH
            }
        }
        val head = headString(bytes)
        if (head.startsWith("#!")) {
            val first = head.lineSequence().first().lowercase()
            return when {
                "python" in first -> PYTHON
                "node" in first -> NODE
                "bash" in first -> BASH
                "/sh" in first || " sh" in first -> SH
                else -> null
            }
        }
        return null
    }

    fun manifest(markdown: String, files: Map<String, ByteArray>): List<ScriptEntry> {
        val candidates = LinkedHashMap<String, String>()
        for ((rel, bytes) in files) {
            if ("node_modules" in rel || "__pycache__" in rel) continue
            val interp = interpreter(rel, bytes) ?: continue
            candidates[rel] = interp
        }
        if (candidates.isEmpty()) return emptyList()
        val required = needs(markdown, files, candidates.values.toSet())
        return candidates.entries
            .map { (file, interp) ->
                ScriptEntry(file = file, runnable = true, needs = required, interpreter = interp)
            }
            .sortedBy { it.file }
    }

    fun needs(markdown: String, files: Map<String, ByteArray>, interpreters: Set<String>): List<String> {
        val out = LinkedHashSet<String>()
        if (BASH in interpreters) out.add("apk:bash")

        val localPyModules = files.keys
            .filter { it.endsWith(".py") }
            .flatMap { path ->
                val base = path.substringAfterLast('/').removeSuffix(".py")
                val pkg = path.substringBeforeLast('/', "").substringAfterLast('/').ifEmpty { null }
                listOfNotNull(base, pkg)
            }
            .toSet()

        val pySpecs = LinkedHashMap<String, String>()
        fun addPy(spec: String, module: String? = null) {
            val clean = spec.trim()
            if (clean.isEmpty() || clean.startsWith("-")) return
            val base = pipBase(clean).lowercase()
            if (base.isEmpty()) return
            val value = if (module != null) "$clean=$module" else clean
            val existing = pySpecs[base]
            if (existing == null || ('=' !in existing && '=' in value)) {
                pySpecs[base] = value
            }
        }

        val combinedText = StringBuilder(markdown).append('\n')
        for ((rel, bytes) in files) {
            if ("node_modules" in rel || "__pycache__" in rel) continue
            val name = rel.substringAfterLast('/').lowercase()
            val text = bytes.toString(Charsets.UTF_8)
            when {
                name == "requirements.txt" -> {
                    for (raw in text.lineSequence()) {
                        val line = raw.substringBefore('#').trim()
                        if (line.isNotEmpty() && !line.startsWith("-")) addPy(line)
                    }
                }
                name == "package.json" -> {
                    parseJsonObject(text)?.get("dependencies")?.let { deps ->
                        if (deps is JsonObject) {
                            for (dep in deps.keys) {
                                if (dep.isNotBlank()) out.add("npm:$dep")
                            }
                        }
                    }
                }
                rel.endsWith(".py") -> {
                    for (m in PY_IMPORT.findAll(text)) {
                        val mod = m.groupValues[1]
                        if (mod in PY_STDLIB || mod in localPyModules) continue
                        val pkg = PIP_NAMES[mod] ?: mod
                        addPy(pkg, module = mod)
                    }
                    combinedText.append(text).append('\n')
                }
                rel.endsWith(".js") || rel.endsWith(".mjs") || rel.endsWith(".cjs") || rel.endsWith(".ts") -> {
                    for (m in JS_IMPORT.findAll(text)) {
                        val spec = m.groupValues[1].ifEmpty { m.groupValues[2] }
                        val pkg = nodePackage(spec) ?: continue
                        out.add("npm:$pkg")
                    }
                    combinedText.append(text).append('\n')
                }
                else -> {
                    val interp = interpreter(rel, bytes)
                    if (interp == SH || interp == BASH) {
                        combinedText.append(text).append('\n')
                    }
                }
            }
        }

        val allText = combinedText.toString()
        for ((cmd, dep) in COMMANDS) {
            val escaped = Regex.escape(cmd)
            val regex = Regex("(?<![A-Za-z0-9_-])$escaped(?![A-Za-z0-9_-])")
            if (regex.containsMatchIn(allText)) out.add(dep)
        }

        val npmSpecs = LinkedHashSet<String>()
        val codeSnippets = buildList {
            for (m in FENCE.findAll(markdown)) add(m.value)
            for (m in INLINE_CODE.findAll(markdown)) add(m.groupValues[1])
        }
        for (snippet in codeSnippets) {
            for (m in PIP_INSTALL.findAll(snippet)) {
                for (tok in installArgs(m.groupValues[1], PIP_VALUE_OPTIONS)) {
                    if (tok.isNotEmpty() && !tok.startsWith("-") && tok.first().isLetter() && SAFE_PKG.matches(tok)) addPy(tok)
                }
            }
            for (m in NPM_INSTALL.findAll(snippet)) {
                for (tok in installArgs(m.groupValues[1], NPM_VALUE_OPTIONS)) {
                    if (tok.isNotEmpty() && !tok.startsWith("-") && (tok.first().isLetter() || tok.startsWith("@")) && SAFE_PKG.matches(tok)) npmSpecs.add("npm:$tok")
                }
            }
        }

        for (v in pySpecs.values) out.add("py:$v")
        out.addAll(npmSpecs)
        return out.toList()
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

    fun installScript(needs: List<String>): String {
        val apks = needs.filter { it.startsWith("apk:") }
            .map { it.removePrefix("apk:") }
            .filter { !it.startsWith("-") && SAFE_PKG.matches(it) }
            .distinct()
        val pys = needs.filter { it.startsWith("py:") }
            .map { it.removePrefix("py:") }
            .filter { spec ->
                val hasMod = '=' in spec && SAFE_PY_MOD.matches(spec.substringAfterLast('='))
                val pip = if (hasMod) spec.substringBeforeLast('=') else spec
                val mod = if (hasMod) spec.substringAfterLast('=') else ""
                !pip.startsWith("-") && SAFE_PKG.matches(pip) && (mod.isEmpty() || SAFE_PY_MOD.matches(mod))
            }
            .distinct()
        val npms = needs.filter { it.startsWith("npm:") }
            .map { it.removePrefix("npm:") }
            .filter { !it.startsWith("-") && SAFE_PKG.matches(it) }
            .distinct()

        fun q(s: String): String = "'" + s.replace("'", "'\\''") + "'"

        return buildString {
            appendLine("#!/bin/sh")
            appendLine("set -f")
            appendLine("fail='' want='' pyrest=''")
            appendLine("export PIP_DISABLE_PIP_VERSION_CHECK=1 PIP_BREAK_SYSTEM_PACKAGES=1")
            if (apks.isNotEmpty() || pys.isNotEmpty()) {
                appendLine("apk update -q >/dev/null 2>&1 || true")
            }
            for (pkg in apks) {
                val qp = q(pkg)
                appendLine("apk info -e $qp >/dev/null 2>&1 || want=\"\$want $pkg\"")
            }
            for (spec in pys) {
                val hasMod = '=' in spec && SAFE_PY_MOD.matches(spec.substringAfterLast('='))
                val pip = if (hasMod) spec.substringBeforeLast('=') else spec
                val mod = if (hasMod) spec.substringAfterLast('=') else ""
                val base = pipBase(pip)
                val qBase = q(base)
                val check = if (mod.isNotEmpty()) {
                    "python3 -c ${q("import $mod")} >/dev/null 2>&1"
                } else {
                    "python3 -m pip show -q $qBase >/dev/null 2>&1"
                }
                appendLine("if ! $check; then")
                appendLine("  cand=${q("py3-${base.lowercase().replace('_', '-')}")}")
                appendLine("  if apk search -e \"\$cand\" 2>/dev/null | grep -qx \"\$cand\"; then")
                appendLine("    want=\"\$want \$cand\"")
                appendLine("  else")
                appendLine("    pyrest=\"\$pyrest $pip\"")
                appendLine("  fi")
                appendLine("fi")
            }
            appendLine("if [ -n \"\$want\" ]; then")
            appendLine("  apk add -q \$want >/dev/null 2>&1 || {")
            appendLine("    for p in \$want; do")
            appendLine("      apk add -q \"\$p\" >/dev/null 2>&1 || case \"\$p\" in py3-*) ;; *) fail=\"\$fail apk:\$p\" ;; esac")
            appendLine("    done")
            appendLine("  }")
            appendLine("fi")
            appendLine("for pip in \$pyrest; do")
            appendLine("  if ! python3 -m pip install -q \"\$pip\" >/dev/null 2>&1; then")
            appendLine("    apk add -q build-base python3-dev musl-dev linux-headers libffi-dev >/dev/null 2>&1 || true")
            appendLine("    python3 -m pip install -q \"\$pip\" >/dev/null 2>&1 || fail=\"\$fail py:\$pip\"")
            appendLine("  fi")
            appendLine("done")
            if (npms.isNotEmpty()) {
                appendLine("mkdir -p ${q(NODE_PREFIX)}")
                for (n in npms) {
                    val qn = q(n)
                    appendLine("npm install --prefix ${q(NODE_PREFIX)} --no-audit --no-fund --silent $qn >/dev/null 2>&1 || fail=\"\$fail npm:$n\"")
                }
            }
            appendLine("[ -z \"\$fail\" ] || { echo \"MISSING:\$fail\"; exit 3; }")
        }
    }

    fun display(need: String): String = when {
        need.startsWith("apk:") -> need.removePrefix("apk:")
        need.startsWith("npm:") -> need.removePrefix("npm:")
        need.startsWith("py:") -> pipBase(need.removePrefix("py:").substringBefore('='))
        else -> need
    }

    private fun pipBase(spec: String): String =
        spec.split('<', '>', '=', '!', '~', ';', '[', ' ').first().trim()

    private fun headString(bytes: ByteArray): String =
        bytes.copyOfRange(0, minOf(bytes.size, 200)).toString(Charsets.UTF_8)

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
