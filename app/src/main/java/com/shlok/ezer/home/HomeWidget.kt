package com.shlok.ezer.home

import android.content.Context
import android.content.Intent
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.glance.ColorFilter
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.Image
import androidx.glance.ImageProvider
import androidx.glance.LocalContext
import androidx.glance.LocalSize
import androidx.glance.action.clickable
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import androidx.glance.appwidget.SizeMode
import androidx.glance.appwidget.action.actionStartActivity
import androidx.glance.appwidget.cornerRadius
import androidx.glance.appwidget.provideContent
import androidx.glance.background
import androidx.glance.color.ColorProvider
import androidx.glance.layout.Alignment
import androidx.glance.layout.Box
import androidx.glance.layout.Column
import androidx.glance.layout.Row
import androidx.glance.layout.Spacer
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.fillMaxWidth
import androidx.glance.layout.height
import androidx.glance.layout.padding
import androidx.glance.layout.size
import androidx.glance.layout.width
import androidx.glance.semantics.contentDescription
import androidx.glance.semantics.semantics
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.glance.text.TextStyle
import androidx.glance.unit.ColorProvider
import com.shlok.ezer.EzerApp
import com.shlok.ezer.R
import com.shlok.ezer.contracts.ThemeMode
import com.shlok.ezer.settings.FeatureFlags
import com.shlok.ezer.strings.S
import com.shlok.ezer.strings.app
import com.shlok.ezer.ui.theme.EzerColors
import com.shlok.ezer.ui.theme.palette
import kotlinx.coroutines.flow.first
import com.shlok.ezer.design.R as DesignR

/** Ask field, the running task and one saved task. Small sizes leave out the lower rows. A tap opens Ezer and starts nothing. */
class HomeWidget : GlanceAppWidget() {
    override val sizeMode = SizeMode.Responsive(setOf(LOW, MIDDLE, HIGH))

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val home = (context.applicationContext as EzerApp).homeScreen
        val first = home.face.first()
        val flags = FeatureFlags.get(context)
        com.shlok.ezer.ui.theme.WallpaperAccent.read(context)
        provideContent {
            val face by home.face.collectAsState(first)
            Content(face, HomeColors(flags.themeMode(), palette(false, flags.themeAccent()), palette(true, flags.themeAccent())))
        }
    }

    internal companion object {
        val LOW = DpSize(180.dp, 48.dp)
        val MIDDLE = DpSize(180.dp, 120.dp)
        val HIGH = DpSize(180.dp, 176.dp)
    }
}

class HomeWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = HomeWidget()
}

/** The colours chosen in Ezer. The home screen decides between light and dark unless Ezer has a fixed one. */
internal class HomeColors(private val mode: ThemeMode, private val light: EzerColors, private val dark: EzerColors) {
    fun of(pick: EzerColors.() -> androidx.compose.ui.graphics.Color): ColorProvider = when (mode) {
        ThemeMode.Light -> ColorProvider(light.pick(), light.pick())
        ThemeMode.Dark -> ColorProvider(dark.pick(), dark.pick())
        else -> ColorProvider(day = light.pick(), night = dark.pick())
    }
}

@Composable
internal fun Content(face: HomeFace, colors: HomeColors) {
    val context = LocalContext.current
    val height = LocalSize.current.height
    Column(GlanceModifier.fillMaxSize().background(colors.of { bg }).cornerRadius(28.dp).padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
        AskRow(face.name, colors, context)
        if (height >= HomeWidget.MIDDLE.height) {
            val task = face.task
            val favourite = face.favourite
            if (task != null || favourite == null) TaskRow(task, colors, context)
            if (favourite != null && (task == null || height >= HomeWidget.HIGH.height)) FavouriteRow(favourite, colors, context)
        }
    }
}

@Composable
private fun AskRow(name: String, colors: HomeColors, context: Context) {
    Row(
        GlanceModifier.fillMaxWidth().height(48.dp).background(colors.of { fill }).cornerRadius(24.dp).clickable(actionStartActivity(HomeScreen.newChat(context))),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Spacer(GlanceModifier.width(14.dp))
        Image(ImageProvider(DesignR.drawable.ic_notification), null, GlanceModifier.size(20.dp), colorFilter = ColorFilter.tint(colors.of { accent }))
        Spacer(GlanceModifier.width(10.dp))
        Text(S.app.homeAsk(name = name), GlanceModifier.defaultWeight(), style = TextStyle(colors.of { ink2 }, 15.sp), maxLines = 1)
        Box(
            GlanceModifier.size(48.dp).clickable(actionStartActivity(HomeVoiceActivity.intent(context))).semantics { contentDescription = S.app.homeVoice },
            contentAlignment = Alignment.Center,
        ) {
            Box(GlanceModifier.size(36.dp).background(colors.of { accent }).cornerRadius(18.dp), contentAlignment = Alignment.Center) {
                Image(ImageProvider(R.drawable.home_mic), null, GlanceModifier.size(20.dp), colorFilter = ColorFilter.tint(colors.of { onAccent }))
            }
        }
    }
}

@Composable
private fun TaskRow(task: HomeFace.Task?, colors: HomeColors, context: Context) {
    val open: Intent = if (task == null) HomeScreen.newChat(context) else HomeScreen.openChat(context, task.id)
    val line = when {
        task == null -> S.app.homeIdle
        task.needsUser -> S.app.homeNeedsYou
        else -> S.app.homeWorking
    }
    val more = listOfNotNull(task?.title, task?.others?.takeIf { it > 0 }?.let { S.app.homeMore(count = it) }).joinToString(" · ")
    HomeRow(line, more, if (task?.needsUser == true) R.drawable.home_attention else R.drawable.home_working, colors, open,
        tint = colors.of { if (task?.needsUser == true) warn else if (task == null) ink3 else accent })
}

@Composable
private fun FavouriteRow(favourite: HomeFace.Favourite, colors: HomeColors, context: Context) =
    HomeRow(favourite.title, "", R.drawable.home_star, colors, HomeScreen.draft(context, favourite.prompt), tint = colors.of { ink2 })

@Composable
private fun HomeRow(title: String, sub: String, icon: Int, colors: HomeColors, open: Intent, tint: ColorProvider) {
    Row(
        GlanceModifier.fillMaxWidth().height(56.dp).cornerRadius(20.dp).clickable(actionStartActivity(open)).padding(horizontal = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Image(ImageProvider(icon), null, GlanceModifier.size(20.dp), colorFilter = ColorFilter.tint(tint))
        Spacer(GlanceModifier.width(10.dp))
        Column(GlanceModifier.defaultWeight()) {
            Text(title, style = TextStyle(colors.of { ink }, 15.sp, FontWeight.Medium), maxLines = 1)
            if (sub.isNotEmpty()) Text(sub, style = TextStyle(colors.of { ink3 }, 13.sp), maxLines = 1)
        }
    }
}
