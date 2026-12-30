package com.shlok.ezer.core.engine.skills

import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import org.apache.commons.compress.compressors.gzip.GzipCompressorInputStream
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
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
        val link = source.trim()
        github(link)?.let { return fromGitHub(it, now, kind ?: SkillOrigin.KIND_GITHUB) }
        require(link.startsWith("https://") || link.startsWith("http://")) { "unsupported source" }
        val name = link.substringBefore('?').substringBefore('#').trimEnd('/').substringAfterLast('/')
        return fromBytes(name, get(link, null, MAX_DOWNLOAD), now, kind ?: SkillOrigin.KIND_URL, link)
    }

    /** An archive, or one text. The names of a branch and a commit are only good to know, so a skill still comes when GitHub does not tell them. */
    private fun fromGitHub(at: GitHubRef, now: Long, kind: String): Fetched {
        require(at.ref == null || ".." !in at.ref) { "unsupported source" }
        val api = "https://api.github.com/repos/${at.owner}/${at.repo}"
        val ref = at.ref ?: ifTold { json.parseToJsonElement(get(api, "application/vnd.github+json", MAX_ANSWER).decodeToString()).let { ((it as? JsonObject)?.get("default_branch") as? JsonPrimitive)?.contentOrNull } }
        val commit = ifTold { get("$api/commits/${ref ?: "HEAD"}", "application/vnd.github.sha", MAX_ANSWER).decodeToString().trim().takeIf(SHA::matches) }
        val archive = get("https://codeload.github.com/${at.owner}/${at.repo}/zip/${commit ?: ref ?: "HEAD"}", null, MAX_DOWNLOAD)
        val tree = stripRoot(unpack(archive) ?: throw IOException("not a zip archive"))
        val path = at.path.trim('/')
        val focus = if (path.substringAfterLast('/').equals(ImportCandidate.SKILL_FILE, ignoreCase = true)) path.substringBeforeLast('/', "") else path
        return Fetched(tree, focus, SkillOrigin(kind = kind, url = "https://github.com/${at.owner}/${at.repo}", ref = ref, commit = commit, importedAt = now))
    }

    private fun ifTold(ask: () -> String?): String? = try {
        ask()
    } catch (_: IOException) {
        null
    } catch (_: SerializationException) {
        null
    }

    fun fromBytes(name: String, bytes: ByteArray, now: Long, kind: String = SkillOrigin.KIND_FILE, url: String? = null): Fetched {
        val origin = SkillOrigin(kind = kind, url = url ?: name, importedAt = now)
        unpack(bytes)?.let { return Fetched(it, "", origin) }
        val last = name.substringAfterLast('/').substringAfterLast('\\')
        val file = last.takeIf { SkillTree.safe(it) && it.substringAfterLast('.').lowercase() in TEXT_ENDINGS } ?: ImportCandidate.SKILL_FILE
        return Fetched(mapOf(file to bytes), file, origin)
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

    fun fromFolder(name: String, files: Map<String, ByteArray>, now: Long): Fetched =
        Fetched(files.filterKeys(::keeps), "", SkillOrigin(kind = SkillOrigin.KIND_FOLDER, url = name, importedAt = now))

    private fun get(url: String, accept: String?, limit: Long): ByteArray {
        val request = Request.Builder().url(url).header("User-Agent", "Ezer").apply { if (accept != null) header("Accept", accept) }.build()
        return http.newCall(request).execute().use { answer ->
            if (!answer.isSuccessful) throw IOException("HTTP ${answer.code}")
            val body = answer.body ?: throw IOException("empty response")
            if (body.contentLength() > limit) throw IOException("too large")
            readBounded(body.byteStream(), limit, "too large")
        }
    }

    companion object {
        const val MAX_DOWNLOAD: Long = 64L shl 20
        const val MAX_UNPACKED: Long = 200L shl 20
        const val MAX_ENTRIES: Int = 20_000

        private const val MAX_ANSWER = 256L shl 10
        private val TEXT_ENDINGS = setOf("md", "mdc", "markdown")
        private val json = Json { ignoreUnknownKeys = true }
        private val SHA = Regex("[0-9a-f]{40}")
        private val OWNER_REPO = Regex("([A-Za-z0-9][A-Za-z0-9-]{0,38})/([A-Za-z0-9_.-]{1,100}?)(?:\\.git)?(?:@(\\S+))?")
        private val SKIP = setOf("node_modules", ".git", "__pycache__", ".venv", "venv")

        fun github(source: String): GitHubRef? {
            val s = source.trim().removeSuffix("/")
            OWNER_REPO.matchEntire(s)?.let { m ->
                return GitHubRef(m.groupValues[1], m.groupValues[2], m.groupValues[3].ifEmpty { null }, "")
            }
            val u = s.removePrefix("https://").removePrefix("http://").removePrefix("www.")
            val parts = u.substringBefore('?').substringBefore('#').split('/')
            return when (parts.firstOrNull()) {
                "github.com" -> {
                    if (parts.size < 3) return null
                    val repo = parts[2].removeSuffix(".git")
                    val mode = parts.getOrNull(3)
                    val link = s.startsWith("https://") || s.startsWith("http://")
                    val sub = parts.drop(4)
                    if (mode == "tree" || mode == "blob") GitHubRef(parts[1], repo, parts.getOrNull(4), parts.drop(5).joinToString("/"))
                    else if (mode == "archive") GitHubRef(
                        parts[1], repo,
                        sub.drop(if (sub.firstOrNull() == "refs") 2 else 0).joinToString("/")
                            .removeSuffix(".zip").removeSuffix(".tar.gz").ifEmpty { null },
                        "",
                    )
                    else if (link && mode == "releases" && (sub.firstOrNull() == "download" || sub.take(2) == listOf("latest", "download"))) null
                    else GitHubRef(parts[1], repo, null, "")
                }
                "raw.githubusercontent.com" -> if (parts.size < 5) null
                else GitHubRef(
                    parts[1], parts[2],
                    parts[3].takeIf { it != "refs" } ?: parts.getOrNull(5),
                    parts.drop(if (parts[3] == "refs") 6 else 4).joinToString("/"),
                )
                else -> null
            }
        }

        fun unpack(bytes: ByteArray): Map<String, ByteArray>? =
            unpackBounded(bytes, MAX_ENTRIES, MAX_UNPACKED)

        internal fun unpackBounded(
            bytes: ByteArray,
            maxEntries: Int = MAX_ENTRIES,
            maxUnpacked: Long = MAX_UNPACKED,
        ): Map<String, ByteArray>? {
            fun starts(vararg first: Int) = bytes.size > first.size && first.indices.all { bytes[it] == first[it].toByte() }
            val input = ByteArrayInputStream(bytes)
            return when {
                starts('P'.code, 'K'.code) -> ZipInputStream(input).use { zip ->
                    collect(zip, maxEntries, maxUnpacked, generateSequence { zip.nextEntry }.map { it.name to !it.isDirectory })
                }
                starts(0x1f, 0x8b) -> TarArchiveInputStream(GzipCompressorInputStream(input)).use { tar ->
                    collect(tar, maxEntries, maxUnpacked, generateSequence { tar.nextEntry }.map { it.name to (it.isFile && !it.isSymbolicLink && !it.isLink) })
                }
                else -> null
            }
        }

        private fun collect(input: InputStream, maxEntries: Int, maxUnpacked: Long, entries: Sequence<Pair<String, Boolean>>): Map<String, ByteArray> {
            val out = LinkedHashMap<String, ByteArray>()
            var left = maxUnpacked
            for ((written, isFile) in entries) {
                val name = written.replace('\\', '/').removePrefix("./")
                if (!isFile || !keeps(name)) continue
                if (out.size == maxEntries) throw IOException("too many files")
                out[name] = readBounded(input, left, "archive too large").also { left -= it.size }
            }
            return out
        }

        /** Takes away the one folder everything is in. */
        fun stripRoot(tree: Map<String, ByteArray>): Map<String, ByteArray> {
            val root = tree.keys.firstOrNull()?.substringBefore('/', "")?.ifEmpty { null } ?: return tree
            return if (tree.keys.all { it.startsWith("$root/") }) tree.mapKeys { it.key.removePrefix("$root/") } else tree
        }

        private fun keeps(path: String) = SkillTree.safe(path) && !path.startsWith("__MACOSX/") && path.split('/').none { it in SKIP }

        internal fun readBounded(input: InputStream, maxBytes: Long, message: String): ByteArray {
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
