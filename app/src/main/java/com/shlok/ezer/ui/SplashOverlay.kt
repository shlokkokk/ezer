package com.shlok.ezer.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.lerp
import androidx.compose.ui.unit.sp
import com.shlok.ezer.feature.capsule.R as CapsuleR
import com.shlok.ezer.design.R as DesignR
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.hypot
import com.shlok.ezer.strings.S
import com.shlok.ezer.strings.app

private val SplashBg = Color(0xFF181C22)
private val SplashPillBg = Color(0xFF0E1116)
private val SplashGlow = Color(0xFF3B82F6)
private val SplashDot = Color(0xFF34D399)

private val CircleDiameter = 68.dp
private val PillExpandedWidth = 224.dp
private val IconSize = 44.dp
private val IconStartPadding = (CircleDiameter - IconSize) / 2 // 12.dp: exact center when circular
private val OrbitRingDiameter = 90.dp

@Composable
fun SplashOverlay(
    onFinished: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var skipped by remember { mutableStateOf(false) }
    val density = LocalDensity.current
    val initialDropPx = with(density) { (-28).dp.toPx() }
    val taglineRisePx = with(density) { 12.dp.toPx() }

    val dropOffsetPx = remember { Animatable(initialDropPx) }
    val iconScale = remember { Animatable(0.76f) }
    val orbitProgress = remember { Animatable(0f) }
    val glowAlpha = remember { Animatable(0f) }

    // 0f = e-robot, 1f = metallic e logo
    val morph = remember { Animatable(0f) }
    // 0f = 68dp circle, 1f = 224dp Dynamic Island pill
    val pillExpand = remember { Animatable(0f) }
    val titleAlpha = remember { Animatable(0f) }
    val taglineAlpha = remember { Animatable(0f) }
    val taglineOffsetPx = remember { Animatable(taglineRisePx) }

    // 0f = covered, 1f = circular reveal cut open
    val exitReveal = remember { Animatable(0f) }
    val contentExitAlpha = remember { Animatable(1f) }

    LaunchedEffect(skipped) {
        if (skipped) {
            contentExitAlpha.animateTo(0f, tween(140))
            exitReveal.animateTo(1f, tween(220, easing = FastOutSlowInEasing))
            onFinished()
            return@LaunchedEffect
        }

        // Phase 1 (0..520ms): Centered drop + clean spring settle + orbital sweep
        launch { dropOffsetPx.animateTo(0f, spring(dampingRatio = 0.68f, stiffness = 360f)) }
        launch { iconScale.animateTo(1f, spring(dampingRatio = 0.62f, stiffness = 340f)) }
        launch { glowAlpha.animateTo(1f, tween(340)) }
        launch { orbitProgress.animateTo(1f, tween(460, easing = FastOutSlowInEasing)) }

        delay(520)

        // Phase 2 (520..1220ms): Morph e-robot -> metallic 'e' + expand into Dynamic Island pill
        launch { morph.animateTo(1f, tween(340, easing = FastOutSlowInEasing)) }
        launch { pillExpand.animateTo(1f, spring(dampingRatio = 0.78f, stiffness = 280f)) }
        delay(160)
        launch { titleAlpha.animateTo(1f, tween(260)) }
        launch { taglineAlpha.animateTo(1f, tween(280)) }
        launch { taglineOffsetPx.animateTo(0f, spring(dampingRatio = 0.80f, stiffness = 320f)) }

        delay(560)

        // Phase 3 (1220..1620ms): Radial curtain reveal into Chat/Onboarding
        launch { contentExitAlpha.animateTo(0f, tween(200)) }
        exitReveal.animateTo(1f, tween(340, easing = FastOutSlowInEasing))
        onFinished()
    }

    val pulseTransition = rememberInfiniteTransition(label = "splashDot")
    val dotPulse by pulseTransition.animateFloat(
        initialValue = 0.5f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(600, easing = LinearEasing),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "dotAlpha",
    )

    val pillWidth: Dp = lerp(CircleDiameter, PillExpandedWidth, pillExpand.value)
    val pillShape = RoundedCornerShape(CircleDiameter / 2)
    val revealPath = remember { Path() }

    Box(
        modifier = modifier
            .fillMaxSize()
            .graphicsLayer {
                if (exitReveal.value > 0f) {
                    clip = true
                    shape = InvertedCircleShape(exitReveal.value, revealPath)
                }
            }
            .background(SplashBg)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = { skipped = true },
            ),
        contentAlignment = Alignment.Center,
    ) {
        // Exact centered hero box: orbital ring + pill share the identical center point
        Box(
            modifier = Modifier
                .size(width = 260.dp, height = 110.dp)
                .alpha(contentExitAlpha.value),
            contentAlignment = Alignment.Center,
        ) {
            Canvas(
                modifier = Modifier
                    .matchParentSize()
                    .alpha(glowAlpha.value),
            ) {
                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(
                            SplashGlow.copy(alpha = 0.22f),
                            SplashGlow.copy(alpha = 0.05f),
                            Color.Transparent,
                        ),
                    ),
                    radius = 120.dp.toPx(),
                )
                val arcAlpha = (1f - pillExpand.value).coerceIn(0f, 1f)
                if (arcAlpha > 0.01f && orbitProgress.value > 0f) {
                    val ringPx = OrbitRingDiameter.toPx()
                    val topLeft = Offset((size.width - ringPx) / 2f, (size.height - ringPx) / 2f)
                    drawArc(
                        color = SplashGlow.copy(alpha = 0.85f * arcAlpha),
                        startAngle = -90f + 110f * orbitProgress.value,
                        sweepAngle = 290f * orbitProgress.value,
                        useCenter = false,
                        topLeft = topLeft,
                        size = Size(ringPx, ringPx),
                        style = Stroke(width = 2.5.dp.toPx(), cap = StrokeCap.Round),
                    )
                }
            }

            // Morphing pill: centered in the hero box; icon stays anchored at 12dp from left
            Box(
                modifier = Modifier
                    .graphicsLayer {
                        translationY = dropOffsetPx.value
                        scaleX = iconScale.value
                        scaleY = iconScale.value
                    }
                    .width(pillWidth)
                    .height(CircleDiameter)
                    .clip(pillShape)
                    .background(SplashPillBg)
                    .border(1.dp, Color.White.copy(alpha = 0.12f), pillShape),
            ) {
                // Icon slot: dead-center when pillWidth == CircleDiameter (12dp + 44dp + 12dp = 68dp)
                Box(
                    modifier = Modifier
                        .align(Alignment.CenterStart)
                        .padding(start = IconStartPadding)
                        .size(IconSize),
                    contentAlignment = Alignment.Center,
                ) {
                    val m = morph.value
                    Image(
                        painter = painterResource(CapsuleR.drawable.ezer_capsule_bot),
                        contentDescription = null,
                        contentScale = ContentScale.Fit,
                        modifier = Modifier
                            .size(IconSize)
                            .graphicsLayer {
                                alpha = (1f - m).coerceIn(0f, 1f)
                                rotationY = m * 90f
                                val s = 1f - 0.12f * m
                                scaleX = s
                                scaleY = s
                            },
                    )
                    Image(
                        painter = painterResource(DesignR.drawable.ezer_launcher_art),
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier
                            .size(IconSize)
                            .clip(CircleShape)
                            .graphicsLayer {
                                alpha = m.coerceIn(0f, 1f)
                                rotationY = (m - 1f) * 90f
                                val s = 0.88f + 0.12f * m
                                scaleX = s
                                scaleY = s
                            },
                    )
                }

                // Wordmark + live status dot (clipped cleanly inside the pill as it expands)
                Row(
                    modifier = Modifier
                        .align(Alignment.CenterStart)
                        .fillMaxWidth()
                        .padding(start = CircleDiameter, end = 20.dp)
                        .graphicsLayer {
                            alpha = titleAlpha.value
                            translationX = (1f - titleAlpha.value) * 8.dp.toPx()
                        },
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = stringResource(DesignR.string.app_name),
                        color = Color.White,
                        fontSize = 23.sp,
                        fontWeight = FontWeight.SemiBold,
                        letterSpacing = (-0.5).sp,
                        maxLines = 1,
                    )
                    Box(
                        modifier = Modifier
                            .size(8.dp)
                            .clip(CircleShape)
                            .background(SplashDot.copy(alpha = dotPulse)),
                    )
                }
            }
        }

        // Tagline positioned below center without shifting the hero box off-center
        Text(
            text = S.app.splashTagline,
            color = Color.White.copy(alpha = 0.62f * taglineAlpha.value * contentExitAlpha.value),
            fontSize = 13.sp,
            fontWeight = FontWeight.Medium,
            letterSpacing = 0.4.sp,
            modifier = Modifier
                .align(Alignment.Center)
                .offset(y = 58.dp)
                .graphicsLayer {
                    translationY = taglineOffsetPx.value
                },
        )
    }
}

private class InvertedCircleShape(
    private val progress: Float,
    private val path: Path,
) : Shape {
    override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density): Outline {
        val maxRadius = hypot(size.width / 2f, size.height / 2f) * 1.05f
        val radius = maxRadius * progress.coerceIn(0f, 1f)
        path.reset()
        path.fillType = PathFillType.EvenOdd
        path.addRect(Rect(0f, 0f, size.width, size.height))
        path.addOval(
            Rect(
                left = size.width / 2f - radius,
                top = size.height / 2f - radius,
                right = size.width / 2f + radius,
                bottom = size.height / 2f + radius,
            ),
        )
        return Outline.Generic(path)
    }
}
