package com.shlok.ezer.mcp.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.graphics.Color
import com.shlok.ezer.settings.McpHealth
import com.shlok.ezer.settings.McpServerConfig
import com.shlok.ezer.ui.components.GroupLabel
import com.shlok.ezer.ui.components.EzerSwitch
import com.shlok.ezer.ui.components.PageIntro
import com.shlok.ezer.core.cap.mcp.McpCatalog
import com.shlok.ezer.core.cap.mcp.McpPreset
import com.shlok.ezer.i18n.AppLanguage
import com.shlok.ezer.ui.components.GroupCard
import com.shlok.ezer.ui.components.KeyboardDismissArea
import com.shlok.ezer.ui.components.ListRow
import com.shlok.ezer.ui.components.LocalPlainList
import com.shlok.ezer.ui.components.PageBackground
import com.shlok.ezer.ui.components.RowChevron
import com.shlok.ezer.ui.components.RowValue
import com.shlok.ezer.ui.components.SearchField
import com.shlok.ezer.ui.components.SelectChip
import com.shlok.ezer.ui.components.TileTone
import com.shlok.ezer.ui.components.TopBar
import com.shlok.ezer.ui.theme.EzerIcons
import com.shlok.ezer.ui.theme.EzerRadius
import com.shlok.ezer.ui.theme.EzerTheme
import com.shlok.ezer.ui.theme.EzerType
import com.shlok.ezer.strings.S
import com.shlok.ezer.strings.design
import com.shlok.ezer.strings.mcp

internal object McpCategory {
    const val ALL = "all"
    const val AI = "ai"
    const val DATA = "data"
    const val DEV = "dev"
    const val COMM = "comm"
    const val PROD = "prod"
    const val DESIGN = "design"
    const val CLOUD = "cloud"
    const val WEB = "web"
    const val MAPS = "maps"
    const val LOCAL = "local"

    
    val order = listOf(AI, DATA, DEV, COMM, PROD, DESIGN, CLOUD, WEB, MAPS, LOCAL)

    private val fineToCoarse = mapOf(
        "llm" to AI, "vector" to AI, "memory" to AI,
        "database" to DATA, "analytics" to DATA, "files" to DATA,
        "code" to DEV, "git" to DEV, "ci" to DEV, "security" to DEV,
        "chat" to COMM, "email" to COMM, "crm" to COMM,
        "tasks" to PROD, "docs" to PROD, "calendar" to PROD, "time" to PROD, "payments" to PROD,
        "design" to DESIGN, "media" to DESIGN,
        "cloud" to CLOUD,
        "search" to WEB, "browser" to WEB, "web" to WEB,
        "maps" to MAPS,
    )

    fun of(preset: McpPreset): String =
        if (preset.transport == "stdio") LOCAL else (fineToCoarse[preset.category] ?: PROD)

    fun icon(category: String): ImageVector = when (category) {
        AI -> EzerIcons.Spark
        DATA -> EzerIcons.Chart
        DEV -> EzerIcons.Code
        COMM -> EzerIcons.Chats
        PROD -> EzerIcons.ListChecks
        DESIGN -> EzerIcons.Photo
        CLOUD -> EzerIcons.Globe
        WEB -> EzerIcons.Search
        MAPS -> EzerIcons.Route
        LOCAL -> EzerIcons.Terminal
        else -> EzerIcons.Link
    }

    fun labelRes(category: String): String = when (category) {
        AI -> S.mcp.categoryAi
        DATA -> S.mcp.categoryData
        DEV -> S.mcp.categoryDev
        COMM -> S.mcp.categoryComm
        PROD -> S.mcp.categoryProd
        DESIGN -> S.mcp.categoryDesign
        CLOUD -> S.mcp.categoryCloud
        WEB -> S.mcp.categoryWeb
        MAPS -> S.mcp.categoryMaps
        LOCAL -> S.mcp.categoryLocal
        else -> S.mcp.categoryAll
    }
}

@Composable
fun McpServerListScreen(
    catalog: McpCatalog,
    onOpenPreset: (String) -> Unit,
    onCustomServer: () -> Unit,
    onBack: () -> Unit,
    servers: List<McpServerConfig> = emptyList(),
    health: Map<String, McpHealth> = emptyMap(),
    testing: Boolean = false,
    onToggle: (McpServerConfig, Boolean) -> Unit = { _, _ -> },
    onEdit: (McpServerConfig) -> Unit = {},
) {
    val context = LocalContext.current
    val langTag = remember(context) { AppLanguage.resolved(context).tag ?: "en" }
    val logos = remember(context) { McpLogos.load(context) }
    var query by rememberSaveable { mutableStateOf("") }
    var category by rememberSaveable { mutableStateOf(McpCategory.ALL) }
    val c = EzerTheme.colors
    val addedPresetIds = servers.mapNotNull { it.presetId }.toSet()

    val availableCategories = remember(catalog) {
        val cats = catalog.presets.map { McpCategory.of(it) }.toSet()
        McpCategory.order.filter { it in cats }
    }
    val q = query.trim()
    val filtered = remember(catalog, q, category, langTag) {
        catalog.presets.filter { p ->
            val cat = McpCategory.of(p)
            (category == McpCategory.ALL || cat == category) &&
                (q.isEmpty() || p.name.contains(q, ignoreCase = true) ||
                    p.summary.resolve(langTag).contains(q, ignoreCase = true))
        }
    }

    KeyboardDismissArea {
        PageBackground {
            Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.navigationBars).imePadding()) {
                TopBar(S.design.mcpServersTitle, EzerIcons.Back, onBack, S.design.back)
                LazyColumn(
                    Modifier.weight(1f).fillMaxWidth(),
                    contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 24.dp),
                ) {
                    item(key = "intro") { PageIntro(S.mcp.serversEmptySub) }
                    item(key = "custom") {
                        GroupCard {
                            ListRow(
                                EzerIcons.Link,
                                S.mcp.catalogCustom,
                                first = true,
                                titleColor = c.ink,
                                tone = TileTone.Accent,
                                onClick = onCustomServer,
                                modifier = Modifier.testTag("mcp-catalog-custom"),
                            ) { RowChevron() }
                        }
                    }
                    if (servers.isNotEmpty()) {
                        item(key = "added-label") {
                            GroupLabel(S.mcp.serversAdded(count = servers.size), Modifier.padding(top = 12.dp))
                        }
                        item(key = "added") {
                            GroupCard {
                                servers.forEachIndexed { i, server ->
                                    val state = health[server.id]
                                    val address = if (server.transport == "stdio") server.command else server.url
                                    val (icon, brandTile) = mcpServerIcon(server, logos)
                                    val (detail, detailColor) = when {
                                        testing && server.enabled -> S.mcp.serversTesting to c.ink3
                                        state != null && !state.ok -> S.mcp.serversStatusFail(reason = state.message.orEmpty()) to c.bad
                                        !server.enabled -> S.design.stateOff to c.ink3
                                        state?.ok == true -> S.mcp.serversStatusOk(count = state.tools.size) to c.ok
                                        else -> null to Color.Unspecified
                                    }
                                    ListRow(
                                        icon = icon,
                                        title = server.name,
                                        subtitle = address.ifBlank { null },
                                        first = i == 0,
                                        brandTile = brandTile,
                                        detail = detail,
                                        detailColor = detailColor,
                                        onClick = { onEdit(server) },
                                        titleMaxLines = 1,
                                        modifier = Modifier.testTag("mcp-server-${server.id}"),
                                    ) {
                                        EzerSwitch(server.enabled, { on -> onToggle(server, on) })
                                        RowChevron()
                                    }
                                }
                            }
                        }
                    }
                    item(key = "catalog-label") {
                        GroupLabel(S.mcp.catalogSection(count = catalog.presets.size), Modifier.padding(top = 12.dp))
                    }
                    item(key = "search") {
                        SearchField(
                            query,
                            { query = it },
                            S.mcp.catalogSearchHint,
                            Modifier.testTag("mcp-catalog-search"),
                            onClear = { query = "" },
                        )
                    }
                    item(key = "chips") { CategoryChips(availableCategories, category) { category = it } }
                    if (filtered.isEmpty()) {
                        item(key = "empty") {
                            Column(
                                Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 28.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                            ) {
                                Text(
                                    S.mcp.catalogNoResults,
                                    style = EzerType.Body,
                                    color = c.ink3,
                                    textAlign = TextAlign.Center,
                                )
                                Text(
                                    S.mcp.catalogNoResultsSub,
                                    Modifier.padding(top = 6.dp),
                                    style = EzerType.Hint,
                                    color = c.ink3,
                                    textAlign = TextAlign.Center,
                                )
                            }
                        }
                    } else {
                        itemsIndexed(filtered, key = { _, p -> p.id }) { i, p ->
                            val logo = logos.logo(p.id)
                            Box(
                                Modifier.fillMaxWidth().clip(rowShape(i, filtered.size)).background(c.surface),
                            ) {
                                ListRow(
                                    logo ?: McpCategory.icon(McpCategory.of(p)),
                                    p.name,
                                    subtitle = p.summary.resolve(langTag),
                                    first = i == 0,
                                    brandTile = logos.tile(p.id),
                                    onClick = { onOpenPreset(p.id) },
                                    modifier = Modifier.testTag("mcp-preset-${p.id}"),
                                    titleMaxLines = 1,
                                ) {
                                    if (p.id in addedPresetIds) {
                                        RowValue(S.mcp.catalogAdded)
                                    }
                                    RowChevron()
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun CategoryChips(categories: List<String>, selected: String, onSelect: (String) -> Unit) {
    LazyRow(
        Modifier.fillMaxWidth().padding(top = 10.dp, bottom = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        item(key = McpCategory.ALL) {
            SelectChip(
                S.mcp.categoryAll,
                selected == McpCategory.ALL,
                { onSelect(McpCategory.ALL) },
                small = true,
            )
        }
        items(categories, key = { it }) { cat ->
            SelectChip(
                McpCategory.labelRes(cat),
                selected == cat,
                { onSelect(cat) },
                small = true,
            )
        }
    }
}

@Composable
private fun rowShape(i: Int, n: Int): RoundedCornerShape {
    val r = if (LocalPlainList.current) 22.dp else EzerRadius.Card
    return RoundedCornerShape(
        topStart = if (i == 0) r else 0.dp,
        topEnd = if (i == 0) r else 0.dp,
        bottomStart = if (i == n - 1) r else 0.dp,
        bottomEnd = if (i == n - 1) r else 0.dp,
    )
}
