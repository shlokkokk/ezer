package com.shlok.ezer.task

import com.shlok.ezer.diag.EzerLog
import com.shlok.ezer.core.engine.workspace.DamagedFiles
import com.shlok.ezer.core.engine.workspace.FileSaver as AtomicFiles
import com.shlok.ezer.core.run.ChannelPeer
import com.shlok.ezer.core.run.Delivery
import com.shlok.ezer.core.run.DeliveryRecord
import com.shlok.ezer.core.run.DeliveryState
import com.shlok.ezer.core.run.OutboxStore
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import java.io.File
import com.shlok.ezer.strings.S
import com.shlok.ezer.strings.taskEngine

class FileOutboxStore(
    private val file: File,
    
    private val maxEnded: Int = LEDGER_MAX_ENDED,
    
    private val kept: () -> Set<String> = { emptySet() },
) : OutboxStore {
    private val records = linkedMapOf<String, DeliveryRecord>()

    init {
        if (file.isFile) runCatching {
            Json.parseToJsonElement(file.readText()).jsonArray.forEach { item ->
                val o = item.jsonObject
                val id = o.getValue("id").jsonPrimitive.content
                val threadId = o.getValue("threadId").jsonPrimitive.content
                val peer = ChannelPeer(o.getValue("channelId").jsonPrimitive.content,
                    o.getValue("peerId").jsonPrimitive.content, threadId, o["group"]?.jsonPrimitive?.contentOrNull,
                    o["replyReference"]?.jsonPrimitive?.contentOrNull)
                val text = o["text"]?.jsonPrimitive?.contentOrNull.orEmpty()
                val delivery: Delivery = when (o.getValue("kind").jsonPrimitive.content) {
                    "ask" -> Delivery.Ask(id, threadId, o.getValue("askId").jsonPrimitive.content,
                        Delivery.Ask.Kind.valueOf(o.getValue("askKind").jsonPrimitive.content), text)
                    "result" -> Delivery.Result(id, threadId, text,
                        o["restored"]?.jsonPrimitive?.content == "true", o["title"]?.jsonPrimitive?.contentOrNull ?: S.taskEngine.notifResultTitle)
                    "progress" -> Delivery.Progress(id, threadId, text)
                    "image" -> Delivery.Image(id, threadId, o.getValue("uri").jsonPrimitive.content,
                        o.getValue("name").jsonPrimitive.content, o.getValue("size").jsonPrimitive.content.toLong(),
                        o["sha256"]?.jsonPrimitive?.contentOrNull)
                    else -> Delivery.Notice(id, threadId, text)
                }
                records[id] = DeliveryRecord(peer, delivery, DeliveryState.valueOf(o.getValue("state").jsonPrimitive.content))
            }
        }.onFailure {
            EzerLog.e("EzerOutbox", "outbox could not be read; preserving damaged file", it)
            DamagedFiles.quarantine(file, DamagedFiles.Quarantine.CopyCorrupt)
            records.clear()
        }
    }

    @Synchronized override fun get(id: String): DeliveryRecord? = records[id]
    @Synchronized override fun all(): List<DeliveryRecord> = records.values.toList()

    @Synchronized override fun save(record: DeliveryRecord) = saveAll(listOf(record))

    @Synchronized override fun saveAll(records: List<DeliveryRecord>) {
        if (records.isEmpty()) return
        val merged = LinkedHashMap(this.records)
        records.forEach { merged[it.delivery.id] = it }
        val next = retainRecent(merged, maxEnded, records.map { it.delivery.id } + kept()) {
            it.state != DeliveryState.Pending && it.state != DeliveryState.Attempting
        }
        file.parentFile?.mkdirs()
        val json = JsonArray(next.values.map { r -> buildJsonObject {
            val d = r.delivery
            put("id", d.id); put("threadId", d.threadId)
            put("channelId", r.peer.channelId); put("peerId", r.peer.peerId)
            r.peer.group?.let { put("group", it) }
            r.peer.replyReference?.let { put("replyReference", it) }
            put("state", r.state.name)
            when (d) {
                is Delivery.Ask -> {
                    put("kind", "ask"); put("askId", d.askId); put("askKind", d.kind.name)
                    put("text", d.text)
                }
                is Delivery.Result -> {
                    put("kind", "result"); put("text", d.text); put("restored", d.restored); put("title", d.title)
                }
                is Delivery.Progress -> { put("kind", "progress"); put("text", d.text) }
                is Delivery.Image -> {
                    put("kind", "image"); put("uri", d.uri); put("name", d.name); put("size", d.size)
                    d.sha256?.let { put("sha256", it) }
                }
                is Delivery.Notice -> { put("kind", "notice"); put("text", d.text) }
            }
        } }).toString()
        check(AtomicFiles.write(file, json, durable = true, move = AtomicFiles.Move.Rename)) { "outbox rename failed" }
        this.records.clear()
        this.records.putAll(next)
    }
}
