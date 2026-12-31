package com.shlok.ezer.settings

import android.content.Context
import com.shlok.ezer.core.engine.mcpclient.McpCatalog
import com.shlok.ezer.core.engine.mcpclient.McpCatalogParser

object McpCatalogAssets {
    const val ASSET_PATH = "mcp/catalog.json"

    
    val REQUIRED_LOCALES: List<String> = listOf("en")

    fun load(context: Context): McpCatalog = parse(
        context.assets.open(ASSET_PATH).use { it.readBytes().toString(Charsets.UTF_8) },
    )

    
    fun parse(text: String): McpCatalog = McpCatalogParser.parseLenient(text)
}
