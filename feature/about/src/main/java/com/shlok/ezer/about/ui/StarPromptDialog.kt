package com.shlok.ezer.about.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.shlok.ezer.feature.about.R
import com.shlok.ezer.design.R as DesignR
import com.shlok.ezer.ui.components.ButtonKind
import com.shlok.ezer.ui.components.EzerButton
import com.shlok.ezer.ui.components.pressScale
import com.shlok.ezer.ui.theme.EzerIcons
import com.shlok.ezer.ui.theme.EzerShapes
import com.shlok.ezer.ui.theme.EzerSize
import com.shlok.ezer.ui.theme.EzerTheme
import com.shlok.ezer.ui.theme.EzerType

@Composable
internal fun StarPromptDialog(
    onGoGitHub: () -> Unit,
    onStarred: () -> Unit,
    onDismiss: () -> Unit,
) {
    val c = EzerTheme.colors
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(
            shape = EzerShapes.Sheet,
            color = c.surface,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp),
        ) {
            Column(
                Modifier.padding(start = 24.dp, end = 24.dp, top = 24.dp, bottom = 20.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Image(
                    painterResource(DesignR.drawable.ezer_launcher_art), contentDescription = null,
                    Modifier.size(60.dp).clip(RoundedCornerShape(17.dp)),
                )
                Text(stringResource(R.string.star_title), Modifier.padding(top = 16.dp), style = EzerType.Title, color = c.ink)
                Text(
                    stringResource(R.string.star_subtitle), Modifier.padding(top = 6.dp),
                    style = EzerType.Caption, color = c.ink2, textAlign = TextAlign.Center,
                )
                FeatureCard()
                Text(
                    stringResource(R.string.star_ask), Modifier.padding(top = 16.dp),
                    style = EzerType.Caption, color = c.ink2, textAlign = TextAlign.Center,
                )
                GithubStarButton(stringResource(R.string.star_go_github), onGoGitHub, Modifier.padding(top = 18.dp))
                EzerButton(
                    stringResource(R.string.star_done), onStarred,
                    Modifier.fillMaxWidth().padding(top = 10.dp), kind = ButtonKind.Tonal,
                )
                Text(
                    stringResource(R.string.star_later),
                    Modifier.fillMaxWidth().padding(top = 12.dp).clip(EzerShapes.Tile).clickable(onClick = onDismiss).padding(vertical = 10.dp),
                    style = EzerType.Caption, color = c.ink3, textAlign = TextAlign.Center,
                )
            }
        }
    }
}

@Composable
private fun GithubStarButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val c = EzerTheme.colors
    val interactionSource = remember { MutableInteractionSource() }
    Box(
        modifier.fillMaxWidth().height(EzerSize.Button)
            .pressScale(interactionSource = interactionSource)
            .background(c.ink, EzerShapes.Button)
            .clip(EzerShapes.Button)
            .clickable(interactionSource = interactionSource, indication = LocalIndication.current, role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Icon(EzerIcons.GitHub, contentDescription = null, Modifier.size(18.dp), tint = c.surface)
            Text(text, style = EzerType.BodyStrong, color = c.surface)
        }
    }
}

@Composable
private fun FeatureCard() {
    val c = EzerTheme.colors
    val features = listOf(
        EzerIcons.TouchControl to R.string.star_feat_app,
        EzerIcons.Globe to R.string.star_feat_web,
        EzerIcons.Terminal to R.string.star_feat_code,
        EzerIcons.Photo to R.string.star_feat_media,
        EzerIcons.Handset to R.string.star_feat_call,
        EzerIcons.Data to R.string.star_feat_data,
    )
    Column(
        Modifier.padding(top = 18.dp).fillMaxWidth().background(c.fill, EzerShapes.Card)
            .padding(start = 14.dp, end = 14.dp, top = 16.dp, bottom = 18.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(stringResource(R.string.star_head), style = EzerType.Caption.copy(fontWeight = FontWeight.SemiBold), color = c.ink)
        features.chunked(3).forEachIndexed { i, rowItems ->
            Row(Modifier.fillMaxWidth().padding(top = if (i == 0) 14.dp else 16.dp)) {
                rowItems.forEach { (icon, labelRes) ->
                    Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                        Icon(icon, contentDescription = null, Modifier.size(EzerSize.Icon), tint = c.ink)
                        Text(stringResource(labelRes), Modifier.padding(top = 8.dp), style = EzerType.Hint, color = c.ink2)
                    }
                }
            }
        }
    }
}
