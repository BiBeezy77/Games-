package com.example.ui.components

import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.util.Log
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.CutCornerShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.EmojiEvents
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.OpenInNew
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.SportsSoccer
import androidx.compose.material.icons.rounded.SwapHoriz
import androidx.compose.material.icons.rounded.Verified
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.SubcomposeAsyncImage
import coil.request.ImageRequest
import com.example.R
import com.example.data.Difficulty
import com.example.data.PlayerImagePreloader
import com.example.data.QuestionEntry
import com.example.data.RoundResult
import com.example.data.YesNoAnswer
import com.example.ui.theme.ArcadeNavy
import com.example.ui.theme.ArcadeNavyCard
import com.example.ui.theme.CrispWhite
import com.example.ui.theme.DimSlate
import com.example.ui.theme.FloodlightCyan
import com.example.ui.theme.MatchRed
import com.example.ui.theme.MatchRedContainer
import com.example.ui.theme.MistGray
import com.example.ui.theme.PitchLime
import com.example.ui.theme.PitchLimeDark
import com.example.ui.theme.StadiumBorder
import com.example.ui.theme.StadiumSurfaceHigh
import com.example.ui.theme.StadiumVoid
import com.example.ui.theme.TrophyGold
import com.example.ui.theme.TurfYes
import com.example.ui.theme.TurfYesContainer
import com.example.ui.theme.WarningAmber

@Composable
fun GlassStadiumCard(
    modifier: Modifier = Modifier,
    borderColor: Color = Color.White.copy(alpha = 0.55f),
    backgroundAlpha: Float = 0.88f,
    content: @Composable ColumnScope.() -> Unit
) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(24.dp),
        color = ArcadeNavyCard.copy(alpha = backgroundAlpha),
        border = BorderStroke(1.5.dp, borderColor),
        tonalElevation = 6.dp
    ) {
        Column(content = content)
    }
}

@Composable
fun BouncyPrimaryButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    enabled: Boolean = true,
    containerColor: Color = PitchLime,
    contentColor: Color = PitchLimeDark,
    testTag: String? = null
) {
    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed && enabled) 0.94f else 1f,
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioMediumBouncy,
            stiffness = Spring.StiffnessMedium
        ),
        label = "btn_bounce"
    )

    Button(
        onClick = onClick,
        enabled = enabled,
        interactionSource = interactionSource,
        shape = RoundedCornerShape(18.dp),
        colors = ButtonDefaults.buttonColors(
            containerColor = containerColor,
            contentColor = contentColor,
            disabledContainerColor = StadiumSurfaceHigh.copy(alpha = 0.7f),
            disabledContentColor = DimSlate
        ),
        elevation = ButtonDefaults.buttonElevation(
            defaultElevation = 6.dp,
            pressedElevation = 1.dp
        ),
        contentPadding = PaddingValues(horizontal = 20.dp, vertical = 12.dp),
        modifier = modifier
            .heightIn(min = 52.dp)
            .scale(scale)
            .then(if (testTag != null) Modifier.testTag(testTag) else Modifier)
    ) {
        if (icon != null) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                modifier = Modifier.size(20.dp)
            )
            Spacer(modifier = Modifier.width(8.dp))
        }
        Text(
            text = text,
            style = MaterialTheme.typography.labelLarge
        )
    }
}

@Composable
fun DifficultySelectorRow(
    selected: Difficulty,
    onSelect: (Difficulty) -> Unit,
    modifier: Modifier = Modifier
) {
    val containerShape = CutCornerShape(topStart = 10.dp, bottomEnd = 10.dp, topEnd = 2.dp, bottomStart = 2.dp)
    val itemShape = CutCornerShape(topStart = 8.dp, bottomEnd = 8.dp, topEnd = 1.dp, bottomStart = 1.dp)

    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(containerShape)
            .background(ArcadeNavy.copy(alpha = 0.90f))
            .border(2.dp, Color.White.copy(alpha = 0.80f), containerShape)
            .padding(4.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Difficulty.entries.forEach { diff ->
            val isSelected = diff == selected
            val interactionSource = remember { MutableInteractionSource() }
            val pressed by interactionSource.collectIsPressedAsState()
            val scale by animateFloatAsState(
                targetValue = if (pressed) 0.94f else if (isSelected) 1f else 0.98f,
                animationSpec = spring(
                    dampingRatio = Spring.DampingRatioMediumBouncy,
                    stiffness = Spring.StiffnessMediumLow
                ),
                label = "diff_pill_scale"
            )
            val accentColor = when (diff) {
                Difficulty.ROOKIE -> PitchLime
                Difficulty.PRO -> FloodlightCyan
                Difficulty.LEGEND -> TrophyGold
            }
            val bgColor by animateColorAsState(
                targetValue = if (isSelected) accentColor else Color.Transparent,
                animationSpec = tween(220),
                label = "diff_bg"
            )
            val textColor by animateColorAsState(
                targetValue = if (isSelected) StadiumVoid else CrispWhite,
                animationSpec = tween(220),
                label = "diff_text"
            )

            Box(
                modifier = Modifier
                    .weight(1f)
                    .heightIn(min = 48.dp)
                    .scale(scale)
                    .clip(itemShape)
                    .background(bgColor)
                    .clickable(
                        interactionSource = interactionSource,
                        indication = ripple(bounded = true),
                        onClick = { onSelect(diff) }
                    )
                    .testTag("difficulty_${diff.name.lowercase()}"),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = diff.label,
                    style = MaterialTheme.typography.displayMedium.copy(
                        fontSize = 24.sp,
                        fontStyle = FontStyle.Italic,
                        letterSpacing = 0.8.sp,
                        lineHeight = 26.sp
                    ),
                    color = textColor,
                    maxLines = 1
                )
            }
        }
    }
}

@Composable
fun QuestionPitchBar(
    questions: List<QuestionEntry>,
    maxQuestions: Int = 15,
    modifier: Modifier = Modifier
) {
    Row(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        for (i in 1..maxQuestions) {
            val entry = questions.getOrNull(i - 1)
            val dotColor by animateColorAsState(
                targetValue = when {
                    entry?.isPending == true -> TrophyGold
                    entry?.answer == YesNoAnswer.YES -> TurfYes
                    entry?.answer == YesNoAnswer.NO -> MatchRed
                    i == questions.size + 1 -> PitchLime.copy(alpha = 0.65f)
                    else -> StadiumSurfaceHigh.copy(alpha = 0.8f)
                },
                animationSpec = spring(stiffness = Spring.StiffnessMedium),
                label = "pitch_dot_$i"
            )
            val dotHeight = if (entry != null) 10.dp else 7.dp
            Box(
                modifier = Modifier
                    .weight(1f)
                    .height(dotHeight)
                    .clip(RoundedCornerShape(5.dp))
                    .background(dotColor)
            )
        }
    }
}

@Composable
fun PulsingMicButton(
    isListening: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val infiniteTransition = rememberInfiniteTransition(label = "mic_pulse")
    val pulseScale by infiniteTransition.animateFloat(
        initialValue = 1f,
        targetValue = 1.28f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 750),
            repeatMode = RepeatMode.Reverse
        ),
        label = "pulse_scale"
    )
    val pulseAlpha by infiniteTransition.animateFloat(
        initialValue = 0.55f,
        targetValue = 0.1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 750),
            repeatMode = RepeatMode.Reverse
        ),
        label = "pulse_alpha"
    )

    Box(
        modifier = modifier.size(78.dp),
        contentAlignment = Alignment.Center
    ) {
        if (isListening) {
            Box(
                modifier = Modifier
                    .size(72.dp)
                    .graphicsLayer {
                        scaleX = pulseScale
                        scaleY = pulseScale
                        alpha = pulseAlpha
                    }
                    .clip(CircleShape)
                    .background(MatchRed)
            )
        }
        Surface(
            onClick = onClick,
            shape = CircleShape,
            color = if (isListening) MatchRed else PitchLime,
            border = BorderStroke(
                width = 2.dp,
                color = CrispWhite.copy(alpha = 0.85f)
            ),
            shadowElevation = 10.dp,
            modifier = Modifier
                .size(64.dp)
                .testTag("voice_mic_button")
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(
                    imageVector = if (isListening) Icons.Rounded.GraphicEq else Icons.Rounded.Mic,
                    contentDescription = stringResource(
                        id = if (isListening) R.string.cd_stop_listening else R.string.cd_voice_guess
                    ),
                    tint = if (isListening) CrispWhite else PitchLimeDark,
                    modifier = Modifier.size(30.dp)
                )
            }
        }
    }
}

@Composable
fun ScoreboardPill(
    label: String,
    value: String,
    accentColor: Color,
    modifier: Modifier = Modifier
) {
    Row(
        modifier = modifier
            .clip(RoundedCornerShape(14.dp))
            .background(ArcadeNavy.copy(alpha = 0.85f))
            .border(1.dp, accentColor.copy(alpha = 0.65f), RoundedCornerShape(14.dp))
            .padding(horizontal = 10.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = MistGray
        )
        Text(
            text = value,
            style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
            color = accentColor
        )
    }
}

@Composable
fun PlayerPortraitBadge(
    imageUrl: String?,
    fallbackImageUrl: String?,
    imageUrls: List<String> = emptyList(),
    preloadedBitmap: Bitmap?,
    isPortraitLoading: Boolean = false,
    onRetryPortrait: (() -> Unit)? = null,
    playerName: String,
    accent: Color,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val imageLoader = remember(context) { PlayerImagePreloader.getLoader(context) }

    val allUrls = remember(imageUrls, imageUrl, fallbackImageUrl) {
        (imageUrls + listOfNotNull(imageUrl, fallbackImageUrl))
            .map { it.trim() }
            .filter { it.isNotBlank() }
            .distinct()
    }
    var urlIndex by remember(allUrls) { mutableStateOf(0) }
    val activeUrl = allUrls.getOrNull(urlIndex)

    // Detect transparent PNG jersey cutouts (e.g. from TheSportsDB) so they frame cleanly
    val isCutoutBitmap = remember(preloadedBitmap) {
        preloadedBitmap?.let { bmp ->
            runCatching {
                bmp.hasAlpha() &&
                    android.graphics.Color.alpha(bmp.getPixel(0, 0)) < 20 &&
                    android.graphics.Color.alpha(bmp.getPixel((bmp.width - 1).coerceAtLeast(0), 0)) < 20
            }.getOrDefault(false)
        } ?: false
    }

    Box(
        modifier = modifier
            .size(132.dp)
            .clip(RoundedCornerShape(26.dp))
            .background(
                Brush.verticalGradient(
                    0f to ArcadeNavyHighFallback,
                    1f to ArcadeNavy
                )
            )
            .border(3.dp, accent, RoundedCornerShape(26.dp))
            .then(
                if (preloadedBitmap == null && !isPortraitLoading && onRetryPortrait != null) {
                    Modifier.clickable { onRetryPortrait() }
                } else Modifier
            ),
        contentAlignment = Alignment.Center
    ) {
        if (preloadedBitmap != null) {
            Image(
                bitmap = preloadedBitmap.asImageBitmap(),
                contentDescription = playerName,
                contentScale = if (isCutoutBitmap) ContentScale.Fit else ContentScale.Crop,
                alignment = if (isCutoutBitmap) Alignment.BottomCenter else Alignment.TopCenter,
                modifier = if (isCutoutBitmap) {
                    Modifier.fillMaxSize().padding(top = 6.dp, start = 4.dp, end = 4.dp)
                } else {
                    Modifier.fillMaxSize()
                }
            )
        } else if (!activeUrl.isNullOrBlank()) {
            val isCutoutUrl = activeUrl.contains("/cutout/", ignoreCase = true)
            SubcomposeAsyncImage(
                model = remember(activeUrl) {
                    ImageRequest.Builder(context)
                        .data(activeUrl)
                        .allowHardware(false)
                        .crossfade(false)
                        .listener(
                            onError = { _, res ->
                                Log.e("PlayerPortrait", "Failed to render $activeUrl", res.throwable)
                                if (urlIndex + 1 < allUrls.size) {
                                    urlIndex += 1
                                }
                            }
                        )
                        .build()
                },
                imageLoader = imageLoader,
                contentDescription = playerName,
                contentScale = if (isCutoutUrl) ContentScale.Fit else ContentScale.Crop,
                alignment = if (isCutoutUrl) Alignment.BottomCenter else Alignment.TopCenter,
                modifier = if (isCutoutUrl) {
                    Modifier.fillMaxSize().padding(top = 6.dp, start = 4.dp, end = 4.dp)
                } else {
                    Modifier.fillMaxSize()
                },
                loading = {
                    PortraitLoadingIndicator(accent = accent)
                },
                error = {
                    if (isPortraitLoading) {
                        PortraitLoadingIndicator(accent = accent)
                    } else {
                        PortraitFallbackIcon(accent = accent, showRetry = onRetryPortrait != null)
                    }
                }
            )
        } else if (isPortraitLoading) {
            PortraitLoadingIndicator(accent = accent)
        } else {
            PortraitFallbackIcon(accent = accent, showRetry = onRetryPortrait != null)
        }
    }
}

private val ArcadeNavyHighFallback = Color(0xFF1A46A8)

@Composable
private fun PortraitLoadingIndicator(accent: Color) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(accent.copy(alpha = 0.10f)),
        contentAlignment = Alignment.Center
    ) {
        CircularProgressIndicator(
            color = accent,
            strokeWidth = 3.dp,
            modifier = Modifier.size(34.dp)
        )
    }
}

@Composable
private fun PortraitFallbackIcon(accent: Color, showRetry: Boolean = false) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(accent.copy(alpha = 0.16f)),
        contentAlignment = Alignment.Center
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Icon(
                imageVector = Icons.Rounded.Person,
                contentDescription = null,
                tint = accent,
                modifier = Modifier.size(48.dp)
            )
            if (showRetry) {
                Text(
                    text = "TAP TO RETRY",
                    style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
                    color = accent
                )
            }
        }
    }
}

@Composable
fun RoundResultCard(
    result: RoundResult,
    preloadedBitmap: Bitmap? = null,
    isPortraitLoading: Boolean = false,
    onRetryPortrait: (() -> Unit)? = null,
    onPlayAgain: () -> Unit,
    onSwitchMode: () -> Unit,
    onHome: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val accent = if (result.isWin) PitchLime else MatchRed
    val containerTint = if (result.isWin) TurfYesContainer else MatchRedContainer

    GlassStadiumCard(
        modifier = modifier.fillMaxWidth(),
        borderColor = accent,
        backgroundAlpha = 0.95f
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(
                    Brush.verticalGradient(
                        0f to containerTint.copy(alpha = 0.65f),
                        0.45f to Color.Transparent
                    )
                )
                .padding(20.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            // Instant Preloaded Player Portrait + Trophy Emblem Overlay
            Box(contentAlignment = Alignment.BottomEnd) {
                PlayerPortraitBadge(
                    imageUrl = result.player.imageUrl,
                    fallbackImageUrl = result.player.fallbackImageUrl,
                    imageUrls = result.player.imageUrls,
                    preloadedBitmap = preloadedBitmap,
                    isPortraitLoading = isPortraitLoading,
                    onRetryPortrait = onRetryPortrait,
                    playerName = result.player.fullName,
                    accent = if (result.isWin) TrophyGold else accent
                )
                Box(
                    modifier = Modifier
                        .size(34.dp)
                        .clip(CircleShape)
                        .background(if (result.isWin) TrophyGold else MatchRed)
                        .border(2.dp, CrispWhite, CircleShape),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = if (result.isWin) Icons.Rounded.EmojiEvents else Icons.Rounded.SportsSoccer,
                        contentDescription = stringResource(id = R.string.cd_trophy),
                        tint = StadiumVoid,
                        modifier = Modifier.size(18.dp)
                    )
                }
            }

            Spacer(modifier = Modifier.height(10.dp))
            Text(
                text = stringResource(id = if (result.isWin) R.string.win_title else R.string.loss_title),
                style = MaterialTheme.typography.displayMedium,
                color = accent,
                textAlign = TextAlign.Center
            )
            Text(
                text = result.player.fullName.uppercase(),
                style = MaterialTheme.typography.headlineLarge,
                color = CrispWhite,
                textAlign = TextAlign.Center
            )

            Spacer(modifier = Modifier.height(8.dp))

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ScoreboardPill("NAT", result.player.nationality, FloodlightCyan)
                ScoreboardPill("POS", result.player.position, PitchLime)
            }

            Spacer(modifier = Modifier.height(6.dp))
            ScoreboardPill("CLUB", result.player.currentOrNotableClub, TrophyGold)

            if (result.player.isWikiVerified) {
                Spacer(modifier = Modifier.height(8.dp))
                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(10.dp))
                        .background(FloodlightCyan.copy(alpha = 0.14f))
                        .border(1.dp, FloodlightCyan.copy(alpha = 0.5f), RoundedCornerShape(10.dp))
                        .clickable(enabled = !result.player.wikiUrl.isNullOrBlank()) {
                            result.player.wikiUrl?.let { url ->
                                runCatching {
                                    context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
                                }
                            }
                        }
                        .padding(horizontal = 10.dp, vertical = 5.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp)
                ) {
                    Icon(Icons.Rounded.Verified, null, tint = FloodlightCyan, modifier = Modifier.size(14.dp))
                    Text(
                        text = result.player.verifiedSourceLabel.ifBlank { "Live Verified • Transfermarkt + Wikipedia" },
                        style = MaterialTheme.typography.labelSmall,
                        color = FloodlightCyan
                    )
                    if (!result.player.wikiUrl.isNullOrBlank()) {
                        Icon(Icons.Rounded.OpenInNew, null, tint = FloodlightCyan, modifier = Modifier.size(12.dp))
                    }
                }
            }

            Spacer(modifier = Modifier.height(10.dp))

            if (result.acceptedTypo && result.isWin) {
                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(12.dp))
                        .background(PitchLime.copy(alpha = 0.14f))
                        .border(1.dp, PitchLime.copy(alpha = 0.5f), RoundedCornerShape(12.dp))
                        .padding(horizontal = 12.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Icon(Icons.Rounded.CheckCircle, null, tint = PitchLime, modifier = Modifier.size(16.dp))
                    Text(
                        text = "Accepted \"${result.userGuess}\" (typo forgiven)",
                        style = MaterialTheme.typography.bodySmall,
                        color = PitchLime
                    )
                }
                Spacer(modifier = Modifier.height(8.dp))
            } else if (!result.isWin && result.userGuess.isNotBlank()) {
                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(12.dp))
                        .background(MatchRed.copy(alpha = 0.18f))
                        .padding(horizontal = 12.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Icon(Icons.Rounded.Close, null, tint = MatchRed, modifier = Modifier.size(16.dp))
                    Text(
                        text = "Your guess: \"${result.userGuess}\"",
                        style = MaterialTheme.typography.bodySmall,
                        color = CrispWhite
                    )
                }
                Spacer(modifier = Modifier.height(8.dp))
            }

            Text(
                text = result.summaryText,
                style = MaterialTheme.typography.bodyMedium,
                color = MistGray,
                textAlign = TextAlign.Center
            )

            Spacer(modifier = Modifier.height(10.dp))

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(16.dp))
                    .background(ArcadeNavy.copy(alpha = 0.78f))
                    .border(1.dp, StadiumBorder.copy(alpha = 0.55f), RoundedCornerShape(16.dp))
                    .padding(12.dp),
                verticalAlignment = Alignment.Top,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(Icons.Rounded.AutoAwesome, null, tint = TrophyGold, modifier = Modifier.size(18.dp))
                Text(
                    text = result.player.funFact,
                    style = MaterialTheme.typography.bodySmall,
                    color = CrispWhite
                )
            }

            if (result.isWin && result.pointsEarned > 0) {
                Spacer(modifier = Modifier.height(10.dp))
                Text(
                    text = "+${result.pointsEarned} PTS",
                    style = MaterialTheme.typography.headlineMedium,
                    color = TrophyGold
                )
            }

            Spacer(modifier = Modifier.height(16.dp))

            BouncyPrimaryButton(
                text = stringResource(id = R.string.play_again),
                onClick = onPlayAgain,
                icon = Icons.Rounded.Refresh,
                modifier = Modifier.fillMaxWidth(),
                testTag = "play_again_button"
            )

            Spacer(modifier = Modifier.height(10.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                OutlinedButton(
                    onClick = onSwitchMode,
                    shape = RoundedCornerShape(16.dp),
                    border = BorderStroke(1.5.dp, FloodlightCyan.copy(alpha = 0.8f)),
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp)
                        .testTag("switch_mode_button")
                ) {
                    Icon(Icons.Rounded.SwapHoriz, null, tint = FloodlightCyan, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = stringResource(id = R.string.switch_mode),
                        style = MaterialTheme.typography.labelLarge.copy(fontSize = 15.sp),
                        color = FloodlightCyan,
                        maxLines = 1
                    )
                }

                OutlinedButton(
                    onClick = onHome,
                    shape = RoundedCornerShape(16.dp),
                    border = BorderStroke(1.5.dp, Color.White.copy(alpha = 0.5f)),
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp)
                        .testTag("result_home_button")
                ) {
                    Icon(Icons.Rounded.Home, null, tint = CrispWhite, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = stringResource(id = R.string.back_home),
                        style = MaterialTheme.typography.labelLarge.copy(fontSize = 15.sp),
                        color = CrispWhite,
                        maxLines = 1
                    )
                }
            }
        }
    }
}

@Composable
fun ErrorRetryCard(
    message: String,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier
) {
    GlassStadiumCard(
        modifier = modifier.fillMaxWidth(),
        borderColor = WarningAmber
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(18.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text(
                text = "WHISTLE BLOWN",
                style = MaterialTheme.typography.headlineMedium,
                color = WarningAmber
            )
            Text(
                text = message,
                style = MaterialTheme.typography.bodyMedium,
                color = MistGray,
                textAlign = TextAlign.Center
            )
            BouncyPrimaryButton(
                text = stringResource(id = R.string.retry),
                onClick = onRetry,
                icon = Icons.Rounded.Refresh,
                containerColor = WarningAmber,
                contentColor = StadiumVoid,
                testTag = "error_retry_button"
            )
        }
    }
}
