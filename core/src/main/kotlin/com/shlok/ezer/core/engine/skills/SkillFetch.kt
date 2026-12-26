package com.shlok.ezer.core.engine.skills

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import okhttp3.OkHttpClient
import okhttp3.Request
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.util.zip.GZIPInputStream
import java.util.zip.ZipInputStream

class SkillFetch(private val http: OkHttpClient) {
    data class GitHubRef(
        val owner: String,
        val repo: String,
        val ref: String?,
        val path: String,
    )

    data class Fetched(
        val tree: Map<String, ByteArray>,
        val focus: String,
        val origin: SkillOrigin,
    )

    fun fetch(source: String, now: Long, kind: String? = null): Fetched {
        val trimmed = source.trim()
        val gh = github(trimmed)
        if (gh != null) {
            require(SAFE_GH_SEGMENT.matches(gh.owner) && SAFE_GH_SEGMENT.matches(gh.repo)) { "invalid repository" }
            val ref = gh.ref ?: defaultBranch(gh.owner, gh.repo)
            require(SAFE_GH_REF.matches(ref) && !ref.contains("..")) { "invalid ref" }
            val commit = commitSha(gh.owner, gh.repo, ref)
            val zipUrl = "https://codeload.github.com/${gh.owner}/${gh.repo}/zip/$ref"
            val bytes = download(zipUrl)
            val raw = unpack(bytes) ?: throw IOException("not a zip archive")
            val stripped = stripRoot(raw)
            return Fetched(
                tree = stripped,
                focus = gh.path,
                origin = SkillOrigin(
                    kind = kind ?: SkillOrigin.KIND_GITHUB,
                    url = "https://github.com/${gh.owner}/${gh.repo}",
                    ref = ref,
                    commit = commit,
                    path = gh.path.ifEmpty { null },
                    importedAt = now,
                ),
            )
        }
        if (trimmed.startsWith("https://")) {
            val bytes = download(trimmed)
            return fromBytes(
                name = trimmed.substringAfterLast('/').substringBefore('?').ifEmpty { ImportCandidate.SKILL_FILE },
                bytes = bytes,
                now = now,
                kind = kind ?: SkillOrigin.KIND_URL,
                url = trimmed,
            )
        }
        throw IllegalArgumentException("unsupported source")
    }

    fun fromBytes(
        name: String,
        bytes: ByteArray,
        now: Long,
        kind: String = SkillOrigin.KIND_FILE,
        url: String? = null,
    ): Fetched {
        val unpacked = unpack(bytes)
        if (unpacked != null) {
            val stripped = stripRoot(unpacked)
            return Fetched(
                tree = stripped,
                focus = "",
                origin = SkillOrigin(kind = kind, url = url, path = name.ifEmpty { null }, importedAt = now),
            )
        }
        val rawName = name.substringAfterLast('/').substringAfterLast('\\')
        val safeName = if (SkillTree.safe(rawName)) rawName else ImportCandidate.SKILL_FILE
        return Fetched(
            tree = mapOf(safeName to bytes),
            focus = safeName,
            origin = SkillOrigin(kind = kind, url = url, path = safeName, importedAt = now),
        )
    }

    fun fromText(
        text: String,
        now: Long,
        kind: String = SkillOrigin.KIND_PASTE,
    ): Fetched = Fetched(
        tree = mapOf(ImportCandidate.SKILL_FILE to text.toByteArray(Charsets.UTF_8)),
        focus = ImportCandidate.SKILL_FILE,
        origin = SkillOrigin(kind = kind, importedAt = now),
    )

    fun fromFolder(
        name: String,
        files: Map<String, ByteArray>,
        now: Long,
    ): Fetched {
        val clean = LinkedHashMap<String, ByteArray>()
        for ((rel, b) in files) {
            if (!SkillTree.safe(rel)) continue
            if (rel.split('/').any { it in SKIP }) continue
            clean[rel] = b
        }
        return Fetched(
            tree = clean,
            focus = "",
            origin = SkillOrigin(kind = SkillOrigin.KIND_FOLDER, path = name.ifEmpty { null }, importedAt = now),
        )
    }

    private fun defaultBranch(owner: String, repo: String): String {
        val body = getText("https://api.github.com/repos/$owner/$repo", "application/vnd.github+json")
        val obj = json.parseToJsonElement(body) as? JsonObject
        val branch = (obj?.get("default_branch") as? JsonPrimitive)?.content
        return branch?.takeIf { it.isNotBlank() } ?: throw IOException("no default branch")
    }

    private fun commitSha(owner: String, repo: String, ref: String): String {
        if (SHA.matches(ref)) return ref
        val body = getText("https://api.github.com/repos/$owner/$repo/commits/$ref", "application/vnd.github.sha").trim()
        return body.takeIf { it.isNotEmpty() } ?: throw IOException("no commit")
    }

    private fun getText(url: String, accept: String): String {
        val req = Request.Builder()
            .url(url)
            .header("Accept", accept)
            .header("User-Agent", "Ezer")
            .build()
        http.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) throw IOException("HTTP ${resp.code}")
            return resp.body?.string() ?: throw IOException("empty response")
        }
    }

    private fun download(url: String): ByteArray {
        val parsed = java.net.URI.create(url)
        val host = parsed.host?.lowercase() ?: throw IllegalArgumentException("missing host")
        if (parsed.scheme != "https") throw IllegalArgumentException("https required")
        if (isDisallowedHost(host)) throw IllegalArgumentException("disallowed host")
        val req = Request.Builder()
            .url(url)
            .header("User-Agent", "Ezer")
            .build()
        http.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) throw IOException("HTTP ${resp.code}")
            val body = resp.body ?: throw IOException("empty response")
            val contentLength = body.contentLength()
            if (contentLength > MAX_DOWNLOAD) throw IOException("too large")
            body.byteStream().use { input ->
                return readBounded(input, MAX_DOWNLOAD, "too large")
            }
        }
    }

    companion object {
        const val MAX_DOWNLOAD: Long = 64L shl 20
        const val MAX_UNPACKED: Long = 200L shl 20
        const val MAX_ENTRIES: Int = 20_000

        private val json = Json { ignoreUnknownKeys = true }
        private val SHA = Regex("[0-9a-f]{40}")
        private val SAFE_GH_SEGMENT = Regex("^[A-Za-z0-9][A-Za-z0-9_.-]{0,99}$")
        private val SAFE_GH_REF = Regex("^[A-Za-z0-9][A-Za-z0-9_./-]{0,199}$")
        private val OWNER_REPO = Regex("([A-Za-z0-9][A-Za-z0-9-]{0,38})/([A-Za-z0-9_.-]{1,100}?)(?:\\.git)?(?:@(\\S+))?")
        private val SKIP = setOf("node_modules", ".git", "__pycache__", ".venv", "venv")

        private fun isDisallowedHost(host: String): Boolean {
            if (host == "localhost" || host.endsWith(".localhost") || host.endsWith(".local")) return true
            val addrs = try {
                java.net.InetAddress.getAllByName(host)
            } catch (_: Exception) {
                return false
            }
            return addrs.any { addr ->
                addr.isLoopbackAddress || addr.isLinkLocalAddress || addr.isSiteLocalAddress || addr.isAnyLocalAddress
            }
        }

        fun github(source: String): GitHubRef? {
            val s = source.trim()
            if (s.contains("releases/download", ignoreCase = true)) return null
            if (s.startsWith("https://raw.githubusercontent.com/") || s.startsWith("http://raw.githubusercontent.com/")) {
                val parts = s.substringAfter("raw.githubusercontent.com/").split('/')
                if (parts.size < 4) return null
                return GitHubRef(parts[0], parts[1], parts[2], parts.drop(3).joinToString("/"))
            }
            if (s.startsWith("https://github.com/") || s.startsWith("http://github.com/") || s.startsWith("github.com/")) {
                val rest = s.substringAfter("github.com/").trim('/')
                val parts = rest.split('/')
                if (parts.size < 2) return null
                val owner = parts[0]
                val repo = parts[1].removeSuffix(".git")
                return when {
                    parts.size == 2 -> GitHubRef(owner, repo, null, "")
                    parts[2] == "tree" || parts[2] == "blob" -> {
                        if (parts.size < 4) return null
                        GitHubRef(owner, repo, parts[3], parts.drop(4).joinToString("/"))
                    }
                    parts[2] == "archive" -> {
                        val rawRef = parts.drop(3).joinToString("/")
                            .removePrefix("refs/heads/")
                            .removePrefix("refs/tags/")
                            .removeSuffix(".zip")
                            .removeSuffix(".tar.gz")
                        GitHubRef(owner, repo, rawRef.ifEmpty { null }, "")
                    }
                    else -> GitHubRef(owner, repo, null, parts.drop(2).joinToString("/"))
                }
            }
            val m = OWNER_REPO.matchEntire(s) ?: return null
            return GitHubRef(m.groupValues[1], m.groupValues[2], m.groupValues[3].ifEmpty { null }, "")
        }

        fun unpack(bytes: ByteArray): Map<String, ByteArray>? =
            unpackBounded(bytes, MAX_ENTRIES, MAX_UNPACKED)

        internal fun unpackBounded(
            bytes: ByteArray,
            maxEntries: Int = MAX_ENTRIES,
            maxUnpacked: Long = MAX_UNPACKED,
        ): Map<String, ByteArray>? {
            if (bytes.size >= 2 && bytes[0] == 'P'.code.toByte() && bytes[1] == 'K'.code.toByte()) {
                return unpackZip(bytes, maxEntries, maxUnpacked)
            }
            if (bytes.size >= 2 && bytes[0] == 0x1f.toByte() && bytes[1] == 0x8b.toByte()) {
                return unpackTarGz(bytes, maxEntries, maxUnpacked)
            }
            return null
        }

        fun stripRoot(tree: Map<String, ByteArray>): Map<String, ByteArray> {
            if (tree.isEmpty()) return tree
            val roots = tree.keys.map { k ->
                val idx = k.indexOf('/')
                if (idx <= 0) return tree
                k.substring(0, idx)
            }.toSet()
            if (roots.size != 1) return tree
            val prefix = "${roots.first()}/"
            val out = LinkedHashMap<String, ByteArray>(tree.size)
            for ((k, v) in tree) out[k.removePrefix(prefix)] = v
            return out
        }

        private fun unpackZip(bytes: ByteArray, maxEntries: Int, maxUnpacked: Long): Map<String, ByteArray> {
            val out = LinkedHashMap<String, ByteArray>()
            var total = 0L
            var entries = 0
            ZipInputStream(ByteArrayInputStream(bytes)).use { zis ->
                while (true) {
                    val entry = zis.nextEntry ?: break
                    entries++
                    if (entries > maxEntries) throw IOException("too many files")
                    if (entry.isDirectory) continue
                    val name = entry.name
                    if (!shouldKeep(name)) continue
                    val data = readBounded(zis, maxUnpacked - total, "archive too large")
                    total += data.size
                    if (total > maxUnpacked) throw IOException("archive too large")
                    out[name] = data
                }
            }
            return out
        }

        private fun unpackTarGz(bytes: ByteArray, maxEntries: Int, maxUnpacked: Long): Map<String, ByteArray> {
            val out = LinkedHashMap<String, ByteArray>()
            var total = 0L
            var entries = 0
            GZIPInputStream(ByteArrayInputStream(bytes)).use { gz ->
                TarArchiveInputStream(gz).use { tis ->
                    while (true) {
                        val entry = tis.nextEntry ?: break
                        entries++
                        if (entries > maxEntries) throw IOException("too many files")
                        if (!entry.isFile || entry.isSymbolicLink || entry.isLink) continue
                        val name = entry.name
                        if (!shouldKeep(name)) continue
                        val data = readBounded(tis, maxUnpacked - total, "archive too large")
                        total += data.size
                        if (total > maxUnpacked) throw IOException("archive too large")
                        out[name] = data
                    }
                }
            }
            return out
        }

        private fun shouldKeep(name: String): Boolean {
            if (!SkillTree.safe(name)) return false
            if (name.startsWith("__MACOSX/")) return false
            if (name.split('/').any { it in SKIP }) return false
            return true
        }

        internal fun readBounded(input: java.io.InputStream, maxBytes: Long, message: String): ByteArray {
            val out = ByteArrayOutputStream()
            val buf = ByteArray(8192)
            var total = 0L
            while (true) {
                val n = input.read(buf)
                if (n < 0) break
                total += n
                if (total > maxBytes) throw IOException(message)
                out.write(buf, 0, n)
            }
            return out.toByteArray()
        }
    }
}
