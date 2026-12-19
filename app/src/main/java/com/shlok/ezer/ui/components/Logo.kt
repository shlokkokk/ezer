package com.shlok.ezer.ui.components

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sign
import kotlin.math.sin
import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.Dp
import com.shlok.ezer.R
import com.shlok.ezer.settings.FeatureFlags
import com.shlok.ezer.ui.theme.LogoImage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
fun EzerLogo(
    size: Dp,
    modifier: Modifier = Modifier,
    corner: Dp = size * 0.28f,
    shape: Shape = RoundedCornerShape(corner),
    defaultRes: Int = R.drawable.ezer_launcher_art,
) {
    Image(
        rememberEzerLogoPainter(defaultRes), contentDescription = null,
        modifier.size(size).clip(shape),
        contentScale = ContentScale.Crop,
    )
}

@Composable
fun rememberEzerLogoPainter(defaultRes: Int = R.drawable.ezer_launcher_art): Painter {
    val context = LocalContext.current
    val flags = remember(context) { FeatureFlags.get(context) }
    val version by remember(flags) { flags.logoVersionChanges() }.collectAsState(flags.logoVersion())
    val image by produceState(LogoImage.cachedFor(version), version) {
        value = withContext(Dispatchers.IO) { LogoImage.load(context, version) }
    }
    val fallback = painterResource(defaultRes)
    val custom = image ?: return fallback
    return remember(custom) { BitmapPainter(custom) }
}

object SquircleShape : Shape {
    override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density): Outline {
        val path = Path()
        val rx = size.width / 2
        val ry = size.height / 2
        val steps = 96
        for (i in 0 until steps) {
            val t = 2 * Math.PI * i / steps
            val c = cos(t)
            val s = sin(t)
            val x = rx + rx * sign(c) * abs(c).pow(2.0 / 5)
            val y = ry + ry * sign(s) * abs(s).pow(2.0 / 5)
            if (i == 0) path.moveTo(x.toFloat(), y.toFloat()) else path.lineTo(x.toFloat(), y.toFloat())
        }
        path.close()
        return Outline.Generic(path)
    }
}
