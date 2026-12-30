package com.shlok.ezer.settings.ui.models

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.shlok.ezer.settings.Ability
import com.shlok.ezer.settings.Provider
import com.shlok.ezer.settings.Vendor
import com.shlok.ezer.settings.Vendors
import com.shlok.ezer.settings.WebSearchConfig
import com.shlok.ezer.settings.canGenerateImages
import com.shlok.ezer.strings.S
import com.shlok.ezer.strings.settings
import com.shlok.ezer.ui.components.BrandTile
import com.shlok.ezer.ui.components.GroupCard
import com.shlok.ezer.ui.components.GroupLabel
import com.shlok.ezer.ui.components.Hairline
import com.shlok.ezer.ui.components.ListRow
import com.shlok.ezer.ui.components.PillTone
import com.shlok.ezer.ui.components.RowChevron
import com.shlok.ezer.ui.components.SearchField
import com.shlok.ezer.ui.components.SelectChip
import com.shlok.ezer.ui.components.StatusPill
import com.shlok.ezer.ui.components.pressScale
import com.shlok.ezer.ui.theme.EzerIcons
import com.shlok.ezer.ui.theme.EzerShapes
import com.shlok.ezer.ui.theme.EzerSize
import com.shlok.ezer.ui.theme.EzerTheme
import com.shlok.ezer.ui.theme.EzerType
import com.shlok.ezer.voice.model.SttSelectionController
import com.shlok.ezer.voice.model.VoiceAccount
import com.shlok.ezer.voice.model.VoiceCatalogSnapshot
import com.shlok.ezer.voice.model.VoiceVendors
import kotlinx.coroutines.flow.MutableStateFlow

private val VOICE = setOf(Ability.Listen, Ability.Speak, Ability.Realtime)

@Composable
internal fun abilityName(a: Ability): String = (when (a) {
        Ability.Chat -> S.settings.vendorAbilityChat
        Ability.Image -> S.settings.vendorAbilityImage
        Ability.Video -> S.settings.vendorAbilityVideo
        Ability.Listen -> S.settings.vendorAbilityListen
        Ability.Speak -> S.settings.vendorAbilitySpeak
        Ability.Realtime -> S.settings.vendorAbilityRealtime
        Ability.Search -> S.settings.vendorAbilitySearch
    })

@Composable
internal fun abilityLine(list: List<Ability>): String =
    S.settings.vendorCan(abilities = list.map { abilityName(it) }.joinToString(" · "))

internal fun Provider.keyAbilities(): List<Ability> = Vendors.of(this)?.let { v -> v.abilities.filter(v::sharesKey) }
    ?: listOfNotNull(Ability.Chat, Ability.Image.takeIf { canGenerateImages() })

object VendorDirectoryRequest {
    
    data class Ask(val ability: Ability, val vendor: String? = null)

    val pending = MutableStateFlow<Ask?>(null)
}

@Composable
internal fun UnconnectedVendors(
    ability: Ability, providers: List<Provider>, onAsk: (VendorDirectoryRequest.Ask) -> Unit,
    
    ownKeyPage: (Vendor) -> Boolean = { false }, added: (Vendor) -> Boolean = { false },
) {
    val missing = Vendors.offering(ability).filter { v ->
        (v.presets.isNotEmpty() || ownKeyPage(v)) && providers.none { Vendors.of(it) == v } && !added(v)
    }
    GroupLabel(S.settings.vendorUnconnected)
    GroupCard {
        missing.forEachIndexed { i, v ->
            VendorRow(v, abilityLine(v.abilities), first = i == 0,
                onClick = { onAsk(VendorDirectoryRequest.Ask(ability, v.id)) }, modifier = Modifier.testTag("unconnected-${v.id}"))
        }
    }
}

internal class AddedVendors(val providers: List<Provider>, val voice: VoiceCatalogSnapshot?, val search: WebSearchConfig?) {
    
    val voiceServices = voice?.services.orEmpty().filter {
        it.account is VoiceAccount.VoiceOwned && it.id != SttSelectionController.SYSTEM_STT_SERVICE.id
    }

    
    val searches = search?.entries.orEmpty().filter { (p, e) ->
        (e.apiKey.isNotBlank() || (p.needsEndpoint && e.endpoint.isNotBlank())) &&
            Vendors.bySearch(p).let { v -> v == null || providers.none { Vendors.of(it) == v } }
    }.keys.toList()

    fun has(v: Vendor): Boolean = providers.any { Vendors.of(it) == v } ||
        voiceServices.any { s -> VoiceVendors.forService(s.id)?.id == v.voice && v.voice != null } ||
        (v.search != null && searches.contains(v.search))
}

@Composable
internal fun VendorProvidersSection(
    ui: ModelSetupUi, actions: ModelSetupActions, added: AddedVendors,
    directory: VendorDirectoryActions, initialFilter: VendorFilter = VendorFilter.All,
) {
    GroupCard {
        if (ui.providers.isEmpty()) {
            ListRow(null, S.settings.vendorEmpty, ModelSetupCopy.LEAD, first = true, modifier = Modifier.testTag("vendor-empty"))
        } else ListRow(EzerIcons.Phone, S.settings.vendorDevice, abilityLine(listOf(Ability.Listen, Ability.Speak)),
            first = true, onClick = actions.openVoiceCatalog, modifier = Modifier.testTag("vendor-row-device")) {
            if (actions.openVoiceCatalog != null) RowChevron()
        }
        ui.providers.forEach { p ->
            val line = if (ui.signedOut(p)) ModelsCopy.CHATGPT_SIGNED_OUT else ModelsCopy.providerLine(p, ui.listing[p.id], ui.rolesOf(p))
            val warning = ModelsCopy.UNVERIFIED.takeIf {
                ui.unverified(p).isNotEmpty() || (ui.untested(p) && ui.rolesOf(p).isNotEmpty())
            }
            ProviderRow(p, abilityLine(p.keyAbilities()) + "\n" + line, first = false, warning = warning) { actions.openProvider(p.id) }
        }
        added.voiceServices.forEach { s ->
            val vendor = VoiceVendors.forService(s.id)?.let { Vendors.byVoice(it.id) }
            val abilities = vendor?.abilities?.filter { it in VOICE } ?: listOf(Ability.Listen, Ability.Speak)
            ListRow(EzerIcons.Sound, s.name, abilityLine(abilities), onClick = actions.openVoiceCatalog,
                modifier = Modifier.testTag("vendor-row-voice-${s.id}")) { if (actions.openVoiceCatalog != null) RowChevron() }
        }
        added.searches.forEach { p ->
            ListRow(EzerIcons.Search, Vendors.bySearch(p)?.name ?: p.wire, abilityLine(listOf(Ability.Search)),
                onClick = actions.openWebSearch, modifier = Modifier.testTag("vendor-row-search-${p.wire}")) { if (actions.openWebSearch != null) RowChevron() }
        }
    }
    ProbeNote(ui, actions)
    GroupLabel(ModelsCopy.ADD_PROVIDER)
    VendorDirectoryContent(added, initialFilter, directory)
    com.shlok.ezer.ui.components.FooterNote(ModelsCopy.KEY_NOTE)
}

enum class VendorFilter(val abilities: Set<Ability>) {
    All(Ability.entries.toSet()), Chat(setOf(Ability.Chat)), Image(setOf(Ability.Image)), Video(setOf(Ability.Video)),
    Voice(VOICE), Search(setOf(Ability.Search));

    companion object {
        fun of(a: Ability?): VendorFilter = when (a) {
            null -> All
            Ability.Chat -> Chat
            Ability.Image -> Image
            Ability.Video -> Video
            Ability.Search -> Search
            else -> Voice
        }
    }
}

@Composable
internal fun filterName(f: VendorFilter): String = when (f) {
    VendorFilter.All -> S.settings.vendorFilterAll
    VendorFilter.Voice -> S.settings.vendorFilterVoice
    VendorFilter.Chat -> abilityName(Ability.Chat)
    VendorFilter.Image -> abilityName(Ability.Image)
    VendorFilter.Video -> abilityName(Ability.Video)
    VendorFilter.Search -> abilityName(Ability.Search)
}

class VendorDirectoryActions(
    val pick: (Vendor) -> Unit,
    val signIn: () -> Unit,
    val local: () -> Unit,
    val custom: () -> Unit,
)

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun VendorDirectoryContent(added: AddedVendors, initial: VendorFilter, actions: VendorDirectoryActions, firstVisit: Boolean = false) {
    var query by rememberSaveable { mutableStateOf("") }
    var filter by rememberSaveable { mutableStateOf(initial) }
    androidx.compose.runtime.LaunchedEffect(initial) {
        filter = initial
        query = ""
    }
    if (firstVisit) {
        WaysIn(actions)
        GroupLabel(S.settings.vendorWithKey, Modifier.padding(top = 6.dp))
    }
    SearchField(query, { query = it }, S.settings.vendorSearchHint,
        onClear = { query = "" }, space = PaddingValues(top = 4.dp, bottom = 12.dp))
    if (!firstVisit) FlowRow(
        Modifier.fillMaxWidth().padding(bottom = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        VendorFilter.entries.forEach { f ->
            SelectChip(filterName(f), filter == f, { filter = f }, Modifier.testTag("vendor-filter-${f.name}"))
        }
    }
    val q = query.trim()
    val ways = OtherWay.entries.filter { w -> w.abilities.any { it in filter.abilities } }
    if (!firstVisit && q.isEmpty() && ways.isNotEmpty()) GroupCard(Modifier.padding(bottom = EzerTheme.dims.sectionGap / 2)) {
        ways.forEachIndexed { i, w ->
            ListRow(w.icon, w.title, w.hint, first = i == 0, onClick = { w.open(actions) }, modifier = Modifier.testTag(w.tag)) { RowChevron() }
        }
    }
    val shown = Vendors.all.filter { v ->
        v.abilities.any { it in filter.abilities } && (q.isEmpty() || v.name.contains(q, ignoreCase = true) ||
            v.presets.any { it.contains(q, ignoreCase = true) })
    }.sortedBy { v -> FAMILIAR.indexOf(v.id).let { if (it < 0) FAMILIAR.size else it } }
    if (shown.isEmpty()) {
        com.shlok.ezer.ui.components.FooterNote(S.settings.vendorNone)
        if (OtherWay.Custom in ways) GroupCard(Modifier.padding(top = 12.dp)) {
            ListRow(EzerIcons.Link, S.settings.vendorCustom, S.settings.vendorCustomSub, first = true,
                onClick = actions.custom, modifier = Modifier.testTag("vendor-custom")) { RowChevron() }
        }
    } else if (firstVisit) {
        VendorTiles(shown, actions.pick)
    } else {
        GroupCard {
            shown.forEachIndexed { i, v ->
                val separate = v.abilities.filter { it in v.separate }
                val sub = abilityLine(v.abilities) + if (separate.isNotEmpty()) {
                    "\n" + S.settings.vendorSeparate(abilities = separate.map { abilityName(it) }.joinToString(" · "))
                } else ""
                VendorRow(v, sub, first = i == 0, onClick = { actions.pick(v) }, modifier = Modifier.testTag("vendor-${v.id}")) {
                    if (added.has(v)) StatusPill(S.settings.vendorAdded, PillTone.Neutral)
                }
            }
        }
    }
}

@Composable
private fun VendorRow(v: Vendor, line: String, first: Boolean, onClick: () -> Unit, modifier: Modifier, trailing: @Composable () -> Unit = {}) {
    val c = EzerTheme.colors
    Column(modifier.clickable(onClick = onClick)) {
        if (!first) Hairline(start = EzerTheme.rowInset + EzerSize.Tile + 14.dp)
        Row(
            Modifier.fillMaxWidth().heightIn(min = EzerSize.RowMin).padding(horizontal = EzerTheme.rowInset, vertical = 11.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            BrandTile(v.id, v.name)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(v.name, style = EzerType.Body, color = c.ink)
                Text(line, style = EzerType.Caption, color = c.ink3)
            }
            trailing()
            RowChevron()
        }
    }
}

/** Names most people have heard of come first. The rest keep their order. */
private val FAMILIAR = listOf("openai", "gemini", "anthropic", "xai", "groq", "openrouter", "deepseek", "mistral")

private enum class OtherWay(val abilities: Set<Ability>, val icon: ImageVector, val tag: String) {
    SignIn(setOf(Ability.Chat), EzerIcons.Person, "vendor-signin"),
    Local(setOf(Ability.Chat), EzerIcons.Desktop, "vendor-local"),
    Custom(setOf(Ability.Chat, Ability.Image), EzerIcons.Link, "vendor-custom");

    val title: String get() = when (this) {
        SignIn -> S.settings.vendorSignin
        Local -> S.settings.vendorLocal
        Custom -> S.settings.vendorCustom
    }
    val hint: String get() = when (this) {
        SignIn -> S.settings.vendorSigninSub
        Local -> S.settings.vendorLocalSub
        Custom -> S.settings.vendorCustomSub
    }

    fun open(actions: VendorDirectoryActions) = when (this) {
        SignIn -> actions.signIn()
        Local -> actions.local()
        Custom -> actions.custom()
    }
}

/** How a new user can get going without a key. Signing in is the shortest way, so it stands out. */
@Composable
private fun WaysIn(actions: VendorDirectoryActions) {
    val c = EzerTheme.colors
    Column(Modifier.fillMaxWidth().padding(bottom = EzerTheme.dims.sectionGap / 2), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        OtherWay.entries.forEach { way ->
            val lead = way == OtherWay.SignIn
            val ink = if (lead) c.surface else c.ink
            Row(
                Modifier.fillMaxWidth().pressScale().clip(EzerShapes.Card).background(if (lead) c.ink else c.fill)
                    .clickable { way.open(actions) }.testTag(way.tag)
                    .padding(horizontal = EzerTheme.rowInset, vertical = if (lead) 20.dp else 14.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                Icon(way.icon, null, Modifier.size(24.dp), tint = ink)
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(way.title, style = EzerType.BodyStrong, color = ink)
                    Text(way.hint, style = EzerType.Caption, color = if (lead) ink.copy(alpha = 0.78f) else c.ink2)
                }
                Icon(EzerIcons.Chevron, null, Modifier.size(16.dp), tint = ink.copy(alpha = 0.6f))
            }
        }
    }
}

/** Two providers beside each other, or one where the text is large. */
@Composable
private fun VendorTiles(vendors: List<Vendor>, onPick: (Vendor) -> Unit) {
    val c = EzerTheme.colors
    val across = if (LocalDensity.current.fontScale >= ONE_COLUMN_FROM) 1 else 2
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        vendors.chunked(across).forEach { line ->
            Row(Modifier.fillMaxWidth().height(IntrinsicSize.Max), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                line.forEach { v ->
                    Row(
                        Modifier.weight(1f).fillMaxHeight().heightIn(min = EzerTheme.dims.rowMin).pressScale().clip(EzerShapes.Card)
                            .border(1.dp, c.hair, EzerShapes.Card).clickable { onPick(v) }.testTag("vendor-${v.id}").padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        BrandTile(v.id, v.name)
                        Text(v.name, Modifier.weight(1f), style = EzerType.Label, color = c.ink)
                    }
                }
                repeat(across - line.size) { Spacer(Modifier.weight(1f)) }
            }
        }
    }
}

private const val ONE_COLUMN_FROM = 1.3f
