package com.shlok.ezer.core.miniapp

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

object MiniAppSamples {
    private val pretty = Json { prettyPrint = true }

    private fun example(name: String): JsonObject {
        val path = "skills/miniapp-authoring/examples/$name.json"
        val text = MiniAppSamples::class.java.classLoader.getResourceAsStream(path)?.use { it.readBytes().toString(Charsets.UTF_8) }
            ?: error("missing resource $path")
        return Json.parseToJsonElement(text).jsonObject
    }

    private fun manifest(e: JsonObject): String = pretty.encodeToString(JsonObject.serializer(), e.getValue("manifest").jsonObject)

    private fun ui(e: JsonObject): String = e.getValue("files").jsonArray.map { it.jsonObject }
        .single { it.getValue("path").jsonPrimitive.content == "ui/index.html" }.getValue("content").jsonPrimitive.content

    private val ledger = example("ledger")
    private val priceWatch = example("price-watch")
    private val parcel = example("parcel-codes")

    
    val LEDGER_JSON: String = manifest(ledger)
    val LEDGER_HTML: String = ui(ledger)

    
    val PRICE_WATCH_JSON: String = manifest(priceWatch)
    val PRICE_WATCH_HTML: String = ui(priceWatch)

    
    val PARCEL_JSON: String = manifest(parcel)
    val PARCEL_HTML: String = ui(parcel)
}
