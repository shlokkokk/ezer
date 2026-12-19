package com.shlok.ezer.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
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
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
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
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.shlok.ezer.R
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.hypot

private val SplashBg = Color(0xFF181C22)
private val SplashPillBg = Color(0xFF0E1116)
private val SplashGlow = Color(0xFF3B82F6)
private val SplashDot = Color(0xFF34D399)

@Composable
fun SplashOverlay(
    onFinished: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var skipped by remember { mutableStateOf(false) }

    val dropY = remember { Animatable(-44f) }
    val scaleX = remember { Animatable(0.68f) }
    val scaleY = remember { Animatable(0.68f) }
    val orbitProgress = remember { Animatable(0f) }
    val glowAlpha = remember { Animatable(0f) }

    // 0f = e-robot, 1f = metallic e logo
    val morph = remember { Animatable(0f) }
    // 0f = circle (72dp), 1f = Dynamic Island pill (216dp)
    val pillExpand = remember { Animatable(0f) }
    val titleAlpha = remember { Animatable(0f) }
    val taglineAlpha = remember { Animatable(0f) }
    val taglineOffset = remember { Animatable(14f) }

    // 0f = covered, 1f = circular reveal cut open to reveal app beneath
    val exitReveal = remember { Animatable(0f) }
    val contentExitAlpha = remember { Animatable(1f) }

    LaunchedEffect(skipped) {
        if (skipped) {
            contentExitAlpha.animateTo(0f, tween(140))
            exitReveal.animateTo(1f, tween(220, easing = FastOutSlowInEasing))
            onFinished()
            return@LaunchedEffect
        }

        // Phase 1: Drop + squash-and-stretch bounce + orbital sweep (0..360ms)
        launch { dropY.animateTo(0f, spring(dampingRatio = 0.56f, stiffness = 460f)) }
        launch {
            scaleX.animateTo(1.18f, tween(130, easing = FastOutSlowInEasing))
            scaleX.animateTo(1f, spring(dampingRatio = 0.52f, stiffness = 440f))
        }
        launch {
            scaleY.animateTo(0.84f, tween(130, easing = FastOutSlowInEasing))
            scaleY.animateTo(1f, spring(dampingRatio = 0.52f, stiffness = 440f))
        }
        launch { glowAlpha.animateTo(1f, tween(280)) }
        launch { orbitProgress.animateTo(1f, tween(340, easing = FastOutSlowInEasing)) }

        delay(360)

        // Phase 2: Morph e-robot -> metallic 'e' + expand into Dynamic Island pill (360..840ms)
        launch { morph.animateTo(1f, tween(280, easing = FastOutSlowInEasing)) }
        launch { pillExpand.animateTo(1f, spring(dampingRatio = 0.74f, stiffness = 360f)) }
        delay(120)
        launch { titleAlpha.animateTo(1f, tween(220)) }
        launch { taglineAlpha.animateTo(1f, tween(240)) }
        launch { taglineOffset.animateTo(0f, spring(dampingRatio = 0.78f, stiffness = 380f)) }

        delay(420)

        // Phase 3: Radial curtain reveal into Chat/Onboarding (840..1150ms)
        launch { contentExitAlpha.animateTo(0f, tween(180)) }
        exitReveal.animateTo(1f, tween(300, easing = FastOutSlowInEasing))
        onFinished()
    }

    val pulseTransition = rememberInfiniteTransition(label = "splashDot")
    val dotPulse by pulseTransition.animateFloat(
        initialValue = 0.55f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(550, easing = LinearEasing),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "dotAlpha",
    )

    val pillWidth: Dp = (72f + (216f - 72f) * pillExpand.value).dp
    val pillRadius: Dp = 36.dp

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
        // Ambient radial glow behind the pill
        Canvas(
            modifier = Modifier
                .size(260.dp)
                .alpha(glowAlpha.value * contentExitAlpha.value),
        ) {
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(
                        SplashGlow.copy(alpha = 0.24f),
                        SplashGlow.copy(alpha = 0.06f),
                        Color.Transparent,
                    ),
                ),
            )
            // Orbital sweep arc during Phase 1 (fades out as pill expands)
            val arcAlpha = (1f - pillExpand.value).coerceIn(0f, 1f)
            if (arcAlpha > 0.01f && orbitProgress.value > 0f) {
                val ringDiameter = 92.dp.toPx()
                val topLeft = Offset((size.width - ringDiameter) / 2f, (size.height - ringDiameter) / 2f)
                drawArc(
                    color = SplashGlow.copy(alpha = 0.85f * arcAlpha),
                    startAngle = -90f + 120f * orbitProgress.value,
                    sweepAngle = 290f * orbitProgress.value,
                    useCenter = false,
                    topLeft = topLeft,
                    size = Size(ringDiameter, ringDiameter),
                    style = Stroke(width = 2.5.dp.toPx(), cap = StrokeCap.Round),
                )
            }
        }

        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier.alpha(contentExitAlpha.value),
        ) {
            // Living Pill container
            Row(
                modifier = Modifier
                    .graphicsLayer {
                        translationY = dropY.value * density
                        this.scaleX = scaleX.value
                        this.scaleY = scaleY.value
                    }
                    .width(pillWidth)
                    .height(72.dp)
                    .clip(RoundedCornerShape(pillRadius))
                    .background(SplashPillBg)
                    .border(1.dp, Color.White.copy(alpha = 0.12f), RoundedCornerShape(pillRadius))
                    .padding(horizontal = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.Center,
            ) {
                // Morphing icon slot: e-robot -> metallic 'e'
                Box(
                    modifier = Modifier.size(44.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    val m = morph.value
                    Image(
                        painter = painterResource(R.drawable.ezer_capsule_bot),
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier
                            .size(44.dp)
                            .clip(CircleShape)
                            .graphicsLayer {
                                alpha = (1f - m).coerceIn(0f, 1f)
                                rotationY = m * 90f
                                val s = 1f - 0.15f * m
                                this.scaleX = s
                                this.scaleY = s
                            },
                    )
                    Image(
                        painter = painterResource(R.drawable.ezer_launcher_art),
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier
                            .size(44.dp)
                            .clip(CircleShape)
                            .graphicsLayer {
                                alpha = m.coerceIn(0f, 1f)
                                rotationY = (m - 1f) * 90f
                                val s = 0.85f + 0.15f * m
                                this.scaleX = s
                                this.scaleY = s
                            },
                    )
                }

                // Always composed (no mid-animation composition spike); revealed purely on render thread via graphicsLayer
                Spacer(Modifier.width(12.dp))
                Row(
                    modifier = Modifier
                        .weight(1f)
                        .graphicsLayer {
                            alpha = titleAlpha.value
                            translationX = (1f - titleAlpha.value) * 10.dp.toPx()
                        },
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = stringResource(R.string.app_name),
                        color = Color.White,
                        fontSize = 24.sp,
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

            Spacer(Modifier.height(14.dp))

            Text(
                text = stringResource(R.string.splash_tagline),
                color = Color.White.copy(alpha = 0.62f * taglineAlpha.value),
                fontSize = 13.sp,
                fontWeight = FontWeight.Medium,
                letterSpacing = 0.4.sp,
                modifier = Modifier.graphicsLayer {
                    translationY = taglineOffset.value * density
                },
            )
        }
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
        path.fillType = androidx.compose.ui.graphics.PathFillType.EvenOdd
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
