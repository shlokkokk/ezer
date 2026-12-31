package com.shlok.ezer.ui.components

import androidx.annotation.DrawableRes
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.font.FontWeight
import com.shlok.ezer.design.R
import com.shlok.ezer.ui.theme.EzerShapes
import com.shlok.ezer.ui.theme.EzerSize
import com.shlok.ezer.ui.theme.EzerTheme
import com.shlok.ezer.ui.theme.EzerType

/** A brand of one [color] is drawn in it, one without a colour in the colour of text, and one with [many] as it is. */
internal class Logo(@DrawableRes val art: Int, val color: Color? = null, val many: Boolean = false)

internal val LOGOS = mapOf(
    "openai" to Logo(R.drawable.logo_openai),
    "gemini" to Logo(R.drawable.logo_gemini, many = true),
    "anthropic" to Logo(R.drawable.logo_anthropic),
    "xai" to Logo(R.drawable.logo_xai),
    "groq" to Logo(R.drawable.logo_groq),
    "openrouter" to Logo(R.drawable.logo_openrouter),
    "deepseek" to Logo(R.drawable.logo_deepseek, Color(0xFF4D6BFE)),
    "mistral" to Logo(R.drawable.logo_mistral, many = true),
    "bailian" to Logo(R.drawable.logo_bailian, Color(0xFF082DFF)),
    "zhipu" to Logo(R.drawable.logo_zhipu),
    "kimi" to Logo(R.drawable.logo_kimi),
    "siliconflow" to Logo(R.drawable.logo_siliconflow, Color(0xFF6E29F6)),
    "minimax" to Logo(R.drawable.logo_minimax, many = true),
    "opencode" to Logo(R.drawable.logo_opencode),
    "cloudflare" to Logo(R.drawable.logo_cloudflare, many = true),
    "mimo" to Logo(R.drawable.logo_mimo),
    "azure" to Logo(R.drawable.logo_azure, many = true),
    "elevenlabs" to Logo(R.drawable.logo_elevenlabs),
    "kling" to Logo(R.drawable.logo_kling),
    "exa" to Logo(R.drawable.logo_exa, Color(0xFF1F40ED)),
    "jina" to Logo(R.drawable.logo_jina),
    "ollama" to Logo(R.drawable.logo_ollama),
    "ollama-cloud" to Logo(R.drawable.logo_ollama),
    "google" to Logo(R.drawable.logo_google, many = true),
    "bing" to Logo(R.drawable.logo_bing, Color(0xFF0C8484)),
    "duckduckgo" to Logo(R.drawable.logo_duckduckgo, Color(0xFFDE5833)),
)

/** The logo of a service, or its first letter where there is none. The name stands beside it, so it says nothing itself. */
@Composable
fun BrandTile(id: String?, name: String, modifier: Modifier = Modifier) {
    val c = EzerTheme.colors
    val tile = c.neutralSoft.compositeOver(c.bg)
    Box(modifier.size(EzerSize.Tile).background(tile, EzerShapes.Tile).clearAndSetSemantics {}, contentAlignment = Alignment.Center) {
        val logo = LOGOS[id]
        val art = Modifier.size(EzerSize.Tile * 0.62f)
        when {
            logo == null -> Text(name.take(1).uppercase(), style = EzerType.Caption.copy(fontWeight = FontWeight.Bold), color = c.ink)
            logo.many -> Image(painterResource(logo.art), null, art)
            else -> Icon(painterResource(logo.art), null, art, tint = remember(logo, tile, c.ink) { readable(logo.color ?: c.ink, tile, c.ink) })
        }
    }
}

/** [color] moved towards [ink] until it can be told from [ground], so a dark blue does not vanish at night. */
fun readable(color: Color, ground: Color, ink: Color): Color {
    fun contrast(a: Color): Float {
        val (low, high) = listOf(a.luminance(), ground.luminance()).sorted()
        return (high + 0.05f) / (low + 0.05f)
    }
    return (0..10).map { lerp(color, ink, it / 10f) }.firstOrNull { contrast(it) >= LEAST_CONTRAST } ?: ink
}

private const val LEAST_CONTRAST = 3f
