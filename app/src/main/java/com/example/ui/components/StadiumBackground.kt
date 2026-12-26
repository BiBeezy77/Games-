package com.example.ui.components

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import com.example.R
import com.example.ui.theme.ArcadeAmber
import com.example.ui.theme.ArcadeBlueBright
import com.example.ui.theme.ArcadeBlueDeep
import com.example.ui.theme.ArcadeBlueRoyal
import com.example.ui.theme.ArcadeCrimson
import com.example.ui.theme.ArcadeGoldTop
import com.example.ui.theme.ArcadePink
import com.example.ui.theme.ArcadeTurfBright
import com.example.ui.theme.ArcadeTurfDeep
import com.example.ui.theme.FloodlightCyan
import com.example.ui.theme.MatchRed
import com.example.ui.theme.PitchLime
import com.example.ui.theme.StadiumDeep
import com.example.ui.theme.StadiumVoid
import com.example.ui.theme.TrophyGold
import com.example.ui.theme.TurfYes
import kotlin.math.PI
import kotlin.math.sin
import kotlin.random.Random

private data class ConfettiPiece(
    val startX: Float,
    val startY: Float,
    val drift: Float,
    val speed: Float,
    val size: Float,
    val rotationSpeed: Float,
    val colorIndex: Int
)

/**
 * Vibrant diagonal gold-and-electric-blue stadium menu canvas inspired by arcade
 * football broadcast UIs, complete with sunbeams, turf horizon, and fluttering confetti.
 */
@Composable
fun ArcadeStadiumMenuBackground(
    modifier: Modifier = Modifier,
    content: @Composable BoxScope.() -> Unit
) {
    val confetti = remember {
        val rng = Random(77)
        List(28) {
            ConfettiPiece(
                startX = rng.nextFloat(),
                startY = rng.nextFloat(),
                drift = (rng.nextFloat() - 0.5f) * 0.08f,
                speed = 0.08f + rng.nextFloat() * 0.14f,
                size = 8f + rng.nextFloat() * 14f,
                rotationSpeed = 120f + rng.nextFloat() * 240f,
                colorIndex = rng.nextInt(5)
            )
        }
    }

    val transition = rememberInfiniteTransition(label = "arcade_menu_bg")
    val drift by transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 14000, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "menu_confetti_drift"
    )
    val shimmer by transition.animateFloat(
        initialValue = -1f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 7000, easing = LinearEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "menu_ray_shimmer"
    )

    val palette = remember {
        listOf(ArcadeCrimson, TrophyGold, FloodlightCyan, ArcadePink, PitchLime)
    }

    Box(modifier = modifier.fillMaxSize()) {
        // Vibrant base royal-blue vertical gradient
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(
                    Brush.verticalGradient(
                        0f to ArcadeBlueBright,
                        0.55f to ArcadeBlueRoyal,
                        1f to ArcadeBlueDeep
                    )
                )
        )

        // Cartoonish anime footballer holding a ball — fully opaque (100% solid & vibrant)
        Image(
            painter = painterResource(id = R.drawable.img_anime_bg_hero),
            contentDescription = stringResource(id = R.string.cd_stadium_background),
            contentScale = ContentScale.Crop,
            alignment = androidx.compose.ui.Alignment.TopCenter,
            alpha = 1.0f,
            modifier = Modifier.fillMaxSize()
        )

        // Subtle animated turf horizon and confetti ONLY (keeps the anime character completely crisp & opaque)
        Canvas(modifier = Modifier.fillMaxSize()) {
            val w = size.width
            val h = size.height

            // Delicate sunlit shimmer beam near top-right corner
            val ray = Path().apply {
                moveTo(w * 0.62f + shimmer * w * 0.05f, 0f)
                lineTo(w * 0.78f + shimmer * w * 0.05f, 0f)
                lineTo(w * 0.56f + shimmer * w * 0.05f, h * 0.45f)
                lineTo(w * 0.44f + shimmer * w * 0.05f, h * 0.45f)
                close()
            }
            drawPath(
                path = ray,
                color = Color.White.copy(alpha = 0.08f)
            )

            // Bright daylight green stadium turf horizon strip at bottom
            val turfPath = Path().apply {
                moveTo(0f, h * 0.77f)
                quadraticTo(w * 0.5f, h * 0.72f, w, h * 0.76f)
                lineTo(w, h)
                lineTo(0f, h)
                close()
            }
            drawPath(
                path = turfPath,
                brush = Brush.verticalGradient(
                    0f to ArcadeTurfBright,
                    0.55f to ArcadeTurfDeep,
                    1f to Color(0xFF0E4A16)
                )
            )

            // Subtle pitch white stripe on grass horizon
            val stripe = Path().apply {
                moveTo(0f, h * 0.80f)
                quadraticTo(w * 0.5f, h * 0.75f, w, h * 0.79f)
            }
            drawPath(
                path = stripe,
                color = Color.White.copy(alpha = 0.30f),
                style = Stroke(width = 4f)
            )

            // Playful floating confetti diamonds & ribbons
            for (p in confetti) {
                val yNorm = ((p.startY + drift * p.speed * 3f) % 1f)
                val x = (p.startX + sin(drift * 2f * PI.toFloat() + p.startY * 6f) * p.drift) * w
                val y = yNorm * h * 0.82f
                rotate(degrees = drift * p.rotationSpeed, pivot = Offset(x, y)) {
                    drawRect(
                        color = palette[p.colorIndex].copy(alpha = 0.86f),
                        topLeft = Offset(x - p.size * 0.5f, y - p.size * 0.3f),
                        size = Size(p.size, p.size * 0.6f)
                    )
                }
            }
        }

        content()
    }
}

/**
 * High-contrast electric royal blue stadium backdrop for active quiz gameplay screens
 * (keeps Q&A and club timeline ultra-readable while echoing the menu's vibrant energy).
 */
@Composable
fun StadiumBackground(
    modifier: Modifier = Modifier,
    dimAlpha: Float = 0.52f,
    content: @Composable BoxScope.() -> Unit
) {
    val sparks = remember {
        val rng = Random(42)
        List(20) {
            ConfettiPiece(
                startX = rng.nextFloat(),
                startY = rng.nextFloat(),
                drift = (rng.nextFloat() - 0.5f) * 0.04f,
                speed = 0.06f + rng.nextFloat() * 0.1f,
                size = 5f + rng.nextFloat() * 8f,
                rotationSpeed = 120f,
                colorIndex = rng.nextInt(4)
            )
        }
    }

    val infiniteTransition = rememberInfiniteTransition(label = "stadium_bg_anim")
    val driftProgress by infiniteTransition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 16000, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "spark_drift"
    )
    val beamSwing by infiniteTransition.animateFloat(
        initialValue = -1f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 9000, easing = LinearEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "beam_swing"
    )

    val colors = remember { listOf(TrophyGold, FloodlightCyan, PitchLime, ArcadePink) }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(StadiumVoid)
    ) {
        Image(
            painter = painterResource(id = R.drawable.img_stadium_bg),
            contentDescription = stringResource(id = R.string.cd_stadium_background),
            contentScale = ContentScale.Crop,
            alpha = 0.35f,
            modifier = Modifier.fillMaxSize()
        )

        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(
                    Brush.verticalGradient(
                        0.0f to ArcadeBlueRoyal.copy(alpha = (dimAlpha + 0.16f).coerceAtMost(0.92f)),
                        0.45f to StadiumDeep.copy(alpha = (dimAlpha + 0.25f).coerceAtMost(0.94f)),
                        1.0f to StadiumVoid.copy(alpha = 0.96f)
                    )
                )
        )

        Canvas(modifier = Modifier.fillMaxSize()) {
            val w = size.width
            val h = size.height

            // Subtle sweeping gold & cyan stadium beams
            val leftBeam = Path().apply {
                moveTo(w * 0.08f, 0f)
                lineTo(w * (0.30f + beamSwing * 0.10f), h * 0.72f)
                lineTo(w * (0.04f + beamSwing * 0.06f), h * 0.72f)
                close()
            }
            drawPath(
                path = leftBeam,
                brush = Brush.verticalGradient(
                    0f to TrophyGold.copy(alpha = 0.11f),
                    1f to Color.Transparent
                )
            )
            val rightBeam = Path().apply {
                moveTo(w * 0.92f, 0f)
                lineTo(w * (0.96f - beamSwing * 0.06f), h * 0.72f)
                lineTo(w * (0.70f - beamSwing * 0.10f), h * 0.72f)
                close()
            }
            drawPath(
                path = rightBeam,
                brush = Brush.verticalGradient(
                    0f to FloodlightCyan.copy(alpha = 0.11f),
                    1f to Color.Transparent
                )
            )

            // Soft drifting bokeh sparks
            for (s in sparks) {
                val yNorm = ((s.startY - driftProgress * s.speed * 4f) % 1f + 1f) % 1f
                val x = (s.startX + sin(driftProgress * 2f * PI.toFloat() + s.startY * 5f) * s.drift) * w
                val y = yNorm * h
                val col = colors[s.colorIndex]
                drawCircle(
                    color = col.copy(alpha = 0.24f),
                    radius = s.size * 1.4f,
                    center = Offset(x, y)
                )
                drawCircle(
                    color = col.copy(alpha = 0.55f),
                    radius = s.size * 0.55f,
                    center = Offset(x, y)
                )
            }
        }

        content()
    }
}

@Composable
fun GoalConfettiOverlay(
    modifier: Modifier = Modifier
) {
    val pieces = remember {
        val rng = Random(99)
        List(48) {
            ConfettiPiece(
                startX = rng.nextFloat(),
                startY = rng.nextFloat() * 0.4f,
                drift = (rng.nextFloat() - 0.5f) * 0.16f,
                speed = 0.45f + rng.nextFloat() * 0.55f,
                size = 10f + rng.nextFloat() * 14f,
                rotationSpeed = 180f + rng.nextFloat() * 360f,
                colorIndex = rng.nextInt(5)
            )
        }
    }

    val transition = rememberInfiniteTransition(label = "confetti")
    val progress by transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 3200, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "confetti_fall"
    )

    val palette = remember { listOf(PitchLime, TrophyGold, FloodlightCyan, TurfYes, ArcadePink) }

    Canvas(modifier = modifier.fillMaxSize()) {
        val w = size.width
        val h = size.height
        for (p in pieces) {
            val local = ((progress + p.startY) % 1f)
            val y = -30f + local * (h + 60f)
            val x = (p.startX + sin(local * 2f * PI.toFloat()) * p.drift) * w
            val alpha = (1f - (local - 0.72f).coerceAtLeast(0f) / 0.28f).coerceIn(0f, 1f)
            rotate(degrees = local * p.rotationSpeed, pivot = Offset(x, y)) {
                drawRect(
                    color = palette[p.colorIndex].copy(alpha = alpha * 0.92f),
                    topLeft = Offset(x - p.size * 0.5f, y - p.size * 0.25f),
                    size = Size(p.size, p.size * 0.5f)
                )
            }
        }
    }
}
