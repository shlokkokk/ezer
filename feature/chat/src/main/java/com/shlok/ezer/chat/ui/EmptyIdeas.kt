package com.shlok.ezer.chat.ui

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.MediaStore
import android.provider.Settings
import androidx.compose.ui.graphics.vector.ImageVector
import com.shlok.ezer.i18n.uiLocale
import com.shlok.ezer.settings.RecommendedTask
import com.shlok.ezer.ui.theme.EzerIcons
import kotlin.random.Random
import com.shlok.ezer.strings.S
import com.shlok.ezer.strings.chat

internal data class Idea(val task: RecommendedTask, val icon: ImageVector, val scene: String? = null, val promoId: String? = null)

internal const val EMPTY_IDEAS = 3

private class Seed(val id: String, val text: () -> String, val intent: () -> Intent, val icon: ImageVector)

private val seeds = listOf(
    Seed("maps", S.chat::ideaMaps, { Intent(Intent.ACTION_VIEW, Uri.parse("geo:0,0?q=coffee")) }, EzerIcons.Car),
    Seed("camera", S.chat::ideaCamera, { Intent(MediaStore.ACTION_IMAGE_CAPTURE) }, EzerIcons.Camera),
    Seed("sms", S.chat::ideaSms, { Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:")) }, EzerIcons.Message),
    Seed("news", S.chat::ideaNews, { Intent(Intent.ACTION_VIEW, Uri.parse("https://example.com")) }, EzerIcons.Search),
    Seed("dark", S.chat::ideaDark, { Intent(Settings.ACTION_SETTINGS) }, EzerIcons.Moon),
    Seed("music", S.chat::ideaMusic, { Intent.makeMainSelectorActivity(Intent.ACTION_MAIN, Intent.CATEGORY_APP_MUSIC) }, EzerIcons.Video),
    Seed("email", S.chat::ideaEmail, { Intent.makeMainSelectorActivity(Intent.ACTION_MAIN, Intent.CATEGORY_APP_EMAIL) }, EzerIcons.Message),
    Seed("screenshot", S.chat::ideaScreenshot, { Intent.makeMainSelectorActivity(Intent.ACTION_MAIN, Intent.CATEGORY_APP_GALLERY) }, EzerIcons.Photo),
    Seed("meeting", S.chat::ideaMeeting, { Intent.makeMainSelectorActivity(Intent.ACTION_MAIN, Intent.CATEGORY_APP_CALENDAR) }, EzerIcons.Calendar),
)

internal object PromoSeen {
    private const val PREFS = "chat_empty_state"
    private const val KEY = "promos_done"

    /** Marked once somebody tried an idea. Before that the app asks for nothing. */
    const val TRIED = "tried"
    fun all(context: Context): Set<String> = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getStringSet(KEY, emptySet()).orEmpty()
    fun mark(context: Context, id: String) {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        prefs.edit().putStringSet(KEY, prefs.getStringSet(KEY, emptySet()).orEmpty() + id).apply()
    }
}

/** Things to try first, of different kinds. A wish of the app itself ([promos], a star or sharing it) is one line at most, and the last. */
internal fun pickIdeas(promos: List<Idea>, library: List<Idea>, random: Random, filler: () -> List<Idea>): List<Idea> {
    val wish = promos.take(1)
    val room = EMPTY_IDEAS - wish.size
    val out = mutableListOf<Idea>()
    val pool = library.shuffled(random).toMutableList()
    while (out.size < room && pool.isNotEmpty()) {
        val used = out.mapNotNullTo(HashSet()) { it.scene }
        val next = pool.firstOrNull { it.scene !in used } ?: pool.first()
        out += next
        pool -= next
    }
    if (out.size < room) out += filler().shuffled(random).take(room - out.size)
    return out + wish
}

internal fun loadEmptyIdeas(context: Context, random: Random): List<Idea> {
    val pm = context.packageManager
    fun installed(pkg: String) = runCatching { pm.getApplicationInfo(pkg, 0); true }.getOrDefault(false)
    fun handler(intent: Intent): String? = runCatching {
        pm.queryIntentActivities(intent, PackageManager.MATCH_DEFAULT_ONLY)
            .map { it.activityInfo.packageName }.firstOrNull { it != "android" && !isOwn(context, it) }
    }.getOrNull()

    val seen = PromoSeen.all(context)
    val own = ChatCopy.promos.mapIndexedNotNull { i, p ->
        val needs = when (p.kind) {
            ChatCopy.ExampleKind.Follow -> "com.twitter.android"
            ChatCopy.ExampleKind.GroupChat -> "com.whatsapp"
            else -> null
        }
        if (p.kind.name in seen || (needs != null && !installed(needs))) return@mapIndexedNotNull null
        Idea(RecommendedTask("promo-$i", p.title, p.prompt), promoIcon(p.kind), promoId = p.kind.name)
    }
    val (wishes, once) = own.partition { it.promoId == ChatCopy.ExampleKind.Web.name || it.promoId == ChatCopy.ExampleKind.Share.name }
    val library = IdeaLibrary.load(context, uiLocale()).mapIndexedNotNull { i, e ->
        if (e.packages.none(::installed)) return@mapIndexedNotNull null
        Idea(RecommendedTask("idea-lib-$i", e.text, e.text), sceneIcon(e.scene), e.scene)
    }
    return pickIdeas(if (PromoSeen.TRIED in seen) wishes else emptyList(), once + library, random) {
        val anyPhone = ChatCopy.examples.map { Idea(RecommendedTask("idea-${it.kind}", it.title, it.prompt), promoIcon(it.kind)) }
        anyPhone + seeds.mapNotNull { seed ->
            handler(seed.intent()) ?: return@mapNotNull null
            val text = seed.text()
            Idea(RecommendedTask("idea-${seed.id}", text, text), seed.icon)
        }
    }
}

private fun isOwn(context: Context, pkg: String) = pkg == context.packageName || pkg.startsWith("com.shlok.ezer")

private fun promoIcon(kind: ChatCopy.ExampleKind): ImageVector = when (kind) {
    ChatCopy.ExampleKind.Web -> EzerIcons.Star
    ChatCopy.ExampleKind.Follow -> EzerIcons.Person
    ChatCopy.ExampleKind.GroupChat -> EzerIcons.Message
    ChatCopy.ExampleKind.Share -> EzerIcons.Share
    ChatCopy.ExampleKind.Alarm -> EzerIcons.Alarm
    ChatCopy.ExampleKind.Schedule -> EzerIcons.Calendar
}

internal fun sceneIcon(scene: String): ImageVector = when (scene) {
    "food" -> EzerIcons.Cup
    "shop" -> EzerIcons.Bag
    "go" -> EzerIcons.Car
    "fun" -> EzerIcons.Video
    "social" -> EzerIcons.Message
    "news" -> EzerIcons.Search
    else -> EzerIcons.Apps
}
