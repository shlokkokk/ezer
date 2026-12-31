package com.shlok.ezer.chat

import com.shlok.ezer.core.agent.Turn
import com.shlok.ezer.core.engine.agent.talk.AttachedPage
import com.shlok.ezer.core.engine.agent.talk.AttachmentLines
import com.shlok.ezer.core.engine.agent.talk.QuoteMessage
import com.shlok.ezer.core.engine.miniapp.PageValues
import com.shlok.ezer.core.engine.screen.user.UserScreenMessage
import com.shlok.ezer.core.engine.web.WebUrlPolicy
import com.shlok.ezer.core.general.text.FoldedText
import com.shlok.ezer.core.safety.gate.SecretText
import java.io.File
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

data class ConversationHit(
    val id: String,
    val inTitle: Boolean,
    val snippet: String?,
    val score: Int,
    val target: ChatTarget? = null,
)

data class SearchResult(val hits: List<ConversationHit>, val truncated: Boolean = false)

/**
 * Searches titles and what was said, by any part of a word, without looking at accents. With an [index] only what changed since
 * the last search is read from disk. The list of conversations decides what can be found, so a deleted one is gone at once.
 */
class ConversationSearch(
    private val fileOf: (String) -> File,
    private val turnsOf: (File) -> List<Turn>?,
) {
    
    private data class Entry(val updatedAt: Long, val body: Body)

    
    private class Segment(val text: String, val target: ChatTarget) {
        val folded: FoldedText by lazy(LazyThreadSafetyMode.PUBLICATION) { FoldedText.of(text) }
    }

    
    private data class Body(val segments: List<Segment>, val firstUser: String?)

    private val lock = Any()
    private val cache = HashMap<String, Entry>()

    /** Set once by the app. Without it, as in tests, every conversation is read. */
    @Volatile var index: MessageIndex? = null

    
    fun titleMatches(query: String, candidates: List<ConversationSummary>): List<ConversationHit> {
        val terms = foldedTerms(query)
        if (terms.isEmpty()) return emptyList()
        val hits = candidates.mapNotNull { c ->
            val inTitle = inTitle(c.title, terms)
            if (inTitle.any { !it }) return@mapNotNull null
            ConversationHit(
                c.id, inTitle = true, snippet = null,
                score = score(titleAll = true, bodyAll = false, titleCount = terms.size, titlePrefix = prefix(c.title, terms.first())),
            )
        }
        return ranked(hits, candidates).take(MAX_HITS)
    }

    
    suspend fun search(query: String, candidates: List<ConversationSummary>): SearchResult {
        val terms = foldedTerms(query)
        if (terms.isEmpty()) return SearchResult(emptyList())
        index?.let { ix -> indexed(ix, terms, candidates)?.let { return it } }
        val hits = ArrayList<ConversationHit>(candidates.size)
        val alive = HashSet<String>(candidates.size)
        for (c in candidates) {
            currentCoroutineContext().ensureActive()
            alive += c.id
            val body = if (c.updatedAt == 0L) Body(emptyList(), null) else body(c)
            val inTitle = inTitle(c.title, terms)
            val inBody = terms.map { t -> body.segments.any { t in it.folded.text } }
            if (inTitle.indices.any { !inTitle[it] && !inBody[it] }) continue
            hits += hit(c, inTitle, inBody, terms).shown(c, body, terms)
        }
        synchronized(lock) { cache.keys.retainAll(alive) }
        val sorted = ranked(hits, candidates)
        return SearchResult(sorted.take(MAX_HITS), truncated = sorted.size > MAX_HITS)
    }

    private fun inTitle(title: String, terms: List<String>): List<Boolean> = FoldedText.fold(title).let { folded -> terms.map { it in folded } }

    private fun hit(c: ConversationSummary, inTitle: List<Boolean>, inBody: List<Boolean>, terms: List<String>) = ConversationHit(
        c.id, inTitle = inTitle.any { it }, snippet = null,
        score = score(inTitle.all { it }, inBody.all { it }, inTitle.count { it }, prefix(c.title, terms.first())),
    )

    /** The place to jump to and the words around it, except when they only repeat the title. */
    private fun ConversationHit.shown(c: ConversationSummary, body: Body, terms: List<String>): ConversationHit {
        val best = bestSegment(body.segments, terms) ?: return this
        val titleAll = inTitle(c.title, terms).all { it }
        val sameAsTitle = best.text == c.title || (best.text == body.firstUser && ChatTitleFormat.plainTitle(best.text) == c.title)
        return copy(snippet = if (titleAll && sameAsTitle) null else window(best), target = best.target)
    }

    /** Null when the index cannot answer: then the conversations are read. */
    private suspend fun indexed(ix: MessageIndex, terms: List<String>, candidates: List<ConversationSummary>): SearchResult? {
        update(ix, candidates.filter { it.updatedAt != 0L }.map { it.id })
        val found = ix.find(terms) ?: return null
        val hits = candidates.mapNotNull { c ->
            val inTitle = inTitle(c.title, terms)
            val inBody = found.byTerm.map { c.id in it }
            if (inTitle.indices.any { !inTitle[it] && !inBody[it] }) null else hit(c, inTitle, inBody, terms)
        }
        val byId = candidates.associateBy { it.id }
        val sorted = ranked(hits, candidates)
        return SearchResult(sorted.take(MAX_HITS).map { h ->
            currentCoroutineContext().ensureActive()
            val said = ix.said(h.id, terms)
            val first = said.firstOrNull { it.target == ChatTarget.Message(0, null) }?.text
            h.shown(byId.getValue(h.id), Body(said.map { Segment(it.text, it.target) }, first), terms)
        }, truncated = sorted.size > MAX_HITS)
    }

    /** Writes down what changed. Codes, passwords and keys are left out. */
    private suspend fun update(ix: MessageIndex, ids: List<String>) {
        val known = ix.stamps()
        for (id in ids) {
            currentCoroutineContext().ensureActive()
            val file = fileOf(id)
            val stamp = "${file.lastModified()}:${file.length()}"
            if (known[id] == stamp) continue
            val turns = runCatching { turnsOf(file) }.getOrNull() ?: continue
            val secrets = SecretText()
            ix.put(id, stamp, turns.flatMapIndexed { i, turn -> visibleText(turn, i) }.map { MessageIndex.Said(secrets.hide(it.text), it.target) })
        }
    }

    /** Makes the index ready before the first search, and drops conversations that are gone. [all]: also the archived ones. */
    suspend fun prepare(all: List<ConversationSummary>) {
        val ix = index ?: return
        val ids = all.map { it.id }
        (ix.stamps().keys - ids.toSet()).forEach(ix::forget)
        update(ix, ids)
    }

    /** Also what was deleted leaves the disk. */
    fun forget(id: String) {
        synchronized(lock) { cache.remove(id) }
        index?.forget(id)
    }

    fun clear() {
        synchronized(lock) { cache.clear() }
        index?.clear()
    }

    private fun body(c: ConversationSummary): Body {
        val cached = synchronized(lock) { cache[c.id] }
        if (cached != null && cached.updatedAt == c.updatedAt) return cached.body
        val turns = runCatching { turnsOf(fileOf(c.id)) }.getOrNull().orEmpty()
        val segments = ArrayList<Segment>()
        turns.forEachIndexed { index, turn -> segments += visibleText(turn, index) }
        val firstUser = turns.firstOrNull()?.let { shown(it.userText).first() }?.takeIf(String::isNotBlank)
        val body = Body(segments, firstUser)
        synchronized(lock) { cache[c.id] = Entry(c.updatedAt, body) }
        return body
    }

    
    private fun visibleText(t: Turn, turnIndex: Int): List<Segment> = buildList {
        fun put(s: String?, target: ChatTarget) {
            s?.takeIf(String::isNotBlank)?.let { add(Segment(it, target)) }
        }
        shown(t.userText).forEach { put(it, ChatTarget.Message(turnIndex, null)) }
        t.steers.forEachIndexed { index, steer ->
            shown(steer).forEach { put(it, ChatTarget.Message(turnIndex, index)) }
        }
        t.finishedReplies.forEachIndexed { index, reply ->
            put(reply, ChatTarget.Reply(turnIndex, index, interrupted = false))
        }
        t.interruptedReplies.forEachIndexed { index, reply ->
            put(reply, ChatTarget.Reply(turnIndex, index, interrupted = true))
        }
        put(t.outcome, ChatTarget.Status(turnIndex))
        put(t.note, ChatTarget.Status(turnIndex))
    }.distinctBy { it.text }

    
    private fun shown(text: String): List<String> {
        val paged = AttachedPage.parse(PageValues.plain(text))
        val quoted = QuoteMessage.parse(paged.words)
        val attached = AttachmentLines.parse(quoted.words)
        val words = UserScreenMessage.parse(attached.words).words
        val page = paged.page
        val files = attached.files.map { (path, _) -> path.substringAfterLast('/') }.filterNot(ChatTitleFormat::isPhotoFileName)
        return listOf(words) + listOfNotNull(page?.let { WebUrlPolicy.host(it.url) ?: it.url }, page?.selection, quoted.quote?.text) + files
    }

    
    private data class Best(val text: String, val target: ChatTarget, val index: Int, val length: Int)

    private fun bestSegment(segments: List<Segment>, terms: List<String>): Best? {
        var best: Best? = null
        var bestCount = 0
        for (seg in segments) {
            var count = 0
            var first = -1
            var firstLength = 0
            for (term in terms) {
                val i = seg.folded.text.indexOf(term)
                if (i < 0) continue
                count++
                val at = seg.folded.at(i)
                if (first < 0 || at < first) {
                    first = at
                    firstLength = seg.folded.at(i + term.length) - at
                }
            }
            if (count == 0) continue
            if (count > bestCount || (count == bestCount && (best == null || first < best.index))) {
                best = Best(seg.text, seg.target, first, firstLength)
                bestCount = count
            }
        }
        return best
    }

    
    private fun window(best: Best): String {
        val text = best.text
        val start = (best.index - SNIPPET_BEFORE).coerceAtLeast(0)
        val end = (best.index + best.length + SNIPPET_AFTER).coerceAtMost(text.length)
        val head = if (start > 0) "…" else ""
        val tail = if (end < text.length) "…" else ""
        val piece = text.substring(safeStart(text, start), safeEnd(text, end)).replace(SPACE, " ").trim()
        return head + piece + tail
    }

    
    private fun safeStart(text: String, index: Int): Int {
        var i = index.coerceIn(0, text.length)
        if (i in 1 until text.length && Character.isLowSurrogate(text[i]) && Character.isHighSurrogate(text[i - 1])) i--
        return i
    }

    
    private fun safeEnd(text: String, index: Int): Int {
        var i = index.coerceIn(0, text.length)
        if (i in 1 until text.length && Character.isLowSurrogate(text[i]) && Character.isHighSurrogate(text[i - 1])) i++
        return i
    }

    private fun score(titleAll: Boolean, bodyAll: Boolean, titleCount: Int, titlePrefix: Boolean): Int =
        (if (titleAll) 100 else if (titleCount > 0) 40 else 0) +
            (if (bodyAll) 30 else 0) +
            titleCount * 5 +
            (if (titlePrefix) 15 else 0)

    private fun prefix(title: String, term: String): Boolean = FoldedText.fold(title).startsWith(term)

    
    private fun ranked(hits: List<ConversationHit>, candidates: List<ConversationSummary>): List<ConversationHit> {
        val byId = candidates.associateBy { it.id }
        return hits.sortedWith(
            compareByDescending<ConversationHit> { it.score }
                .thenByDescending { byId[it.id]?.pinnedAt != null }
                .thenByDescending { byId[it.id]?.updatedAt ?: 0L }
                .thenBy { it.id },
        )
    }

    companion object {
        
        const val MAX_HITS = 100

        private const val MAX_TERMS = 8
        private const val SNIPPET_BEFORE = 24
        private const val SNIPPET_AFTER = 48
        private val SPACE = Regex("[\\s\\u3000\\u00A0]+")

        
        fun termsOf(query: String): List<String> =
            query.trim().split(SPACE).filter(String::isNotEmpty).distinct().take(MAX_TERMS)

        private fun foldedTerms(query: String): List<String> = termsOf(query).map(FoldedText::fold).filter(String::isNotEmpty).distinct()
    }
}
