package com.shlok.ezer.core.engine.proactive

import com.shlok.ezer.core.model.Author
import com.shlok.ezer.core.model.ChatModel
import com.shlok.ezer.core.model.Message
import com.shlok.ezer.core.model.ModelError
import com.shlok.ezer.core.model.Part
import com.shlok.ezer.core.model.Role
import com.shlok.ezer.core.prompt.Prompts
import com.shlok.ezer.core.screen.observation.Untrusted
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

enum class TriageDecision(val wire: String) {
    Ignore("ignore"),
    Remember("remember"),
    Surface("surface");

    companion object {
        fun ofWire(s: String?): TriageDecision? =
            entries.firstOrNull { it.wire.equals(s?.trim(), ignoreCase = true) }
    }
}

enum class TriageNote {
    NoVerdict,
    SurfaceCapped,
}

data class TriageVerdict(
    val decision: TriageDecision,
    val reason: String = "",
    val note: TriageNote? = null,
)

data class TriageItem(
    val record: NoticeRecord,
    val history: List<NoticeLine> = emptyList(),
)

sealed interface TriageResult {
    data class Judged(val verdicts: Map<String, TriageVerdict>) : TriageResult
    data class Failed(
        val unreachable: Boolean = false,
        val unreadable: Boolean = false,
        val unanswered: Boolean = false,
    ) : TriageResult
    data object BudgetExhausted : TriageResult
}

class NoticeTriage(
    private val model: ChatModel,
    private val language: String,
    private val timeoutMs: Long = TIMEOUT_MS,
) {
    suspend fun triage(items: List<TriageItem>): TriageResult {
        if (items.isEmpty()) return TriageResult.Judged(emptyMap())
        val system = Prompts.role(PROMPT)
        val input = buildInput(items, language)
        val ids = items.indices.map { idOf(it) }
        val reply = try {
            withTimeoutOrNull(timeoutMs) {
                model.complete(system, listOf(Message(Role.User, listOf(Part.Text(input)), Author.Ezer)), emptyList())
            } ?: return TriageResult.Failed(unanswered = true)
        } catch (e: CancellationException) {
            currentCoroutineContext().ensureActive()
            return TriageResult.Failed(unanswered = true)
        } catch (e: ModelError.ProactiveBudgetExceeded) {
            return TriageResult.BudgetExhausted
        } catch (e: ModelError.Network) {
            return TriageResult.Failed(unreachable = true)
        } catch (e: ModelError.Proxy) {
            return TriageResult.Failed(unreachable = true)
        } catch (e: IOException) {
            return TriageResult.Failed(unreachable = true)
        } catch (_: Exception) {
            return TriageResult.Failed()
        }

        val replyText = reply.parts.filterIsInstance<Part.Text>().joinToString("") { it.text }
        val verdicts = parse(replyText, ids) ?: return TriageResult.Failed(unreadable = true)
        return TriageResult.Judged(verdicts)
    }

    companion object {
        const val PROMPT = "notice_triage"
        const val TIMEOUT_MS = 30_000L
        const val MAX_BATCH = 8
        const val TITLE_MAX = 120
        const val TEXT_MAX = 300
        const val LINES_MAX = 5
        const val LINE_MAX = 200
        const val REASON_MAX = 120

        private val TAG = Regex("</?untrusted", RegexOption.IGNORE_CASE)

        fun idOf(index: Int): String = "n${index + 1}"

        internal fun neutralize(s: String): String = TAG.replace(s) { m ->
            if (m.value.startsWith("</")) "&lt;/untrusted" else "&lt;untrusted"
        }

        fun buildInput(items: List<TriageItem>, language: String): String {
            val sb = StringBuilder()
            sb.append("Language: ").append(language).append('\n')
            items.forEachIndexed { idx, item ->
                val r = item.record
                val body = buildString {
                    append("id=").append(idOf(idx))
                    append(" app=").append(NoticeFilter.appName(r.packageName))
                    if (r.title.isNotBlank()) {
                        append("\ntitle: ").append(neutralize(NoticeFilter.clean(r.title, TITLE_MAX)))
                    }
                    if (r.text.isNotBlank()) {
                        append("\ntext: ").append(neutralize(NoticeFilter.clean(r.text, TEXT_MAX)))
                    }
                    val lines = if (r.messages.isNotEmpty()) {
                        r.messages.takeLast(LINES_MAX).map { m ->
                            val who = if (!m.sender.isNullOrBlank()) "${m.sender}: " else ""
                            neutralize(NoticeFilter.clean(who + m.text, LINE_MAX))
                        }
                    } else {
                        item.history.takeLast(LINES_MAX).map { h ->
                            neutralize(NoticeFilter.clean(h.text, LINE_MAX))
                        }
                    }
                    if (lines.isNotEmpty()) {
                        append("\nlines:")
                        for (l in lines) append("\n- ").append(l)
                    }
                }
                sb.append('\n').append(Untrusted.wrap(body)).append('\n')
            }
            return sb.toString().trimEnd()
        }

        fun parse(raw: String, ids: List<String>): Map<String, TriageVerdict>? {
            val ending = ReplyJson.ending(raw)
            val element = (ending as? ReplyJson.Ending.Value)?.element ?: return null
            val arr = when (element) {
                is JsonArray -> element
                is JsonObject -> element["verdicts"] as? JsonArray ?: element["items"] as? JsonArray ?: return null
                else -> return null
            }
            val parsed = HashMap<String, TriageVerdict>()
            for (item in arr) {
                val obj = item as? JsonObject ?: continue
                val id = (obj["id"] as? JsonPrimitive)?.takeIf { it.isString }?.content ?: continue
                val decWire = (obj["decision"] as? JsonPrimitive)?.takeIf { it.isString }?.content
                val decision = TriageDecision.ofWire(decWire)
                if (decision == null) {
                    parsed[id] = TriageVerdict(TriageDecision.Ignore, "", TriageNote.NoVerdict)
                    continue
                }
                val reasonRaw = (obj["reason"] as? JsonPrimitive)?.takeIf { it.isString }?.content.orEmpty()
                val reason = NoticeFilter.clean(reasonRaw, REASON_MAX)
                parsed[id] = TriageVerdict(decision, reason, null)
            }
            val result = LinkedHashMap<String, TriageVerdict>(ids.size)
            for (id in ids) {
                result[id] = parsed[id] ?: TriageVerdict(TriageDecision.Ignore, "", TriageNote.NoVerdict)
            }
            return result
        }
    }
}
