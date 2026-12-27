package com.example.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.slideInVertically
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
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CutCornerShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.VolumeOff
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.EmojiEvents
import androidx.compose.material.icons.rounded.HelpOutline
import androidx.compose.material.icons.rounded.LocalFireDepartment
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.MonetizationOn
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.R
import com.example.data.Difficulty
import com.example.data.GameMode
import com.example.data.PlayerStats
import com.example.ui.components.ArcadeStadiumMenuBackground
import com.example.ui.components.BouncyPrimaryButton
import com.example.ui.components.DifficultySelectorRow
import com.example.ui.theme.ArcadeAmber
import com.example.ui.theme.ArcadeBlueBright
import com.example.ui.theme.ArcadeBlueDeep
import com.example.ui.theme.ArcadeBlueRoyal
import com.example.ui.theme.ArcadeGoldTop
import com.example.ui.theme.ArcadeNavy
import com.example.ui.theme.ArcadePink
import com.example.ui.theme.ArcadePinkDeep
import com.example.ui.theme.CrispWhite
import com.example.ui.theme.FloodlightCyan
import com.example.ui.theme.MistGray
import com.example.ui.theme.PitchLime
import com.example.ui.theme.StadiumBorder
import com.example.ui.theme.StadiumDeep
import com.example.ui.theme.StadiumSurface
import com.example.ui.theme.StadiumVoid
import com.example.ui.theme.TrophyGold
import com.example.ui.theme.TurfYes

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(
    selectedDifficulty: Difficulty,
    stats: PlayerStats,
    recentPlayersCount: Int = 0,
    isMuted: Boolean,
    onToggleMute: () -> Unit,
    onRefreshPlayerPool: () -> Unit = {},
    onSelectDifficulty: (Difficulty) -> Unit,
    onStartMode: (GameMode) -> Unit,
    onPlayTap: () -> Unit
) {
    var showRules by remember { mutableStateOf(false) }
    var showSettings by remember { mutableStateOf(false) }
    var poolRefreshedBanner by remember { mutableStateOf(false) }
    var contentVisible by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        contentVisible = true
    }

    ArcadeStadiumMenuBackground {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .windowInsetsPadding(WindowInsets.safeDrawing)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 12.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .widthIn(max = 600.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                // Clean Top Row: Mute Toggle (no profile gauge!) + Glossy Gold Score Pill
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Surface(
                            shape = CutCornerShape(topStart = 8.dp, bottomEnd = 8.dp, topEnd = 2.dp, bottomStart = 2.dp),
                            color = ArcadeNavy.copy(alpha = 0.88f),
                            border = BorderStroke(1.5.dp, Color.White.copy(alpha = 0.65f)),
                            shadowElevation = 6.dp
                        ) {
                            IconButton(
                                onClick = onToggleMute,
                                modifier = Modifier.testTag("sound_toggle_button")
                            ) {
                                Icon(
                                    imageVector = if (isMuted) {
                                        Icons.AutoMirrored.Rounded.VolumeOff
                                    } else {
                                        Icons.AutoMirrored.Rounded.VolumeUp
                                    },
                                    contentDescription = if (isMuted) "Unmute sounds" else "Mute sounds",
                                    tint = if (isMuted) MistGray else PitchLime
                                )
                            }
                        }

                        Surface(
                            shape = CutCornerShape(topStart = 8.dp, bottomEnd = 8.dp, topEnd = 2.dp, bottomStart = 2.dp),
                            color = ArcadeNavy.copy(alpha = 0.88f),
                            border = BorderStroke(1.5.dp, Color.White.copy(alpha = 0.65f)),
                            shadowElevation = 6.dp
                        ) {
                            IconButton(
                                onClick = {
                                    onPlayTap()
                                    poolRefreshedBanner = false
                                    showSettings = true
                                },
                                modifier = Modifier.testTag("settings_button")
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Settings,
                                    contentDescription = "Settings",
                                    tint = FloodlightCyan
                                )
                            }
                        }
                    }

                    Surface(
                        shape = CutCornerShape(topStart = 10.dp, bottomEnd = 10.dp, topEnd = 2.dp, bottomStart = 2.dp),
                        color = ArcadeNavy.copy(alpha = 0.94f),
                        border = BorderStroke(2.dp, TrophyGold),
                        shadowElevation = 8.dp
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.MonetizationOn,
                                contentDescription = null,
                                tint = TrophyGold,
                                modifier = Modifier.size(24.dp)
                            )
                            Text(
                                text = stats.totalPoints.toString(),
                                style = MaterialTheme.typography.titleLarge.copy(
                                    fontSize = 22.sp,
                                    fontStyle = FontStyle.Italic
                                ),
                                color = CrispWhite
                            )
                        }
                    }
                }

                Spacer(modifier = Modifier.height(10.dp))

                // Bold Slanted PITCHGUESS Logo (no "LIVE WIKIPEDIA EDITION" pill above!)
                AnimatedVisibility(
                    visible = contentVisible,
                    enter = fadeIn(tween(340)) + slideInVertically { -20 }
                ) {
                    Text(
                        text = "PITCHGUESS",
                        style = MaterialTheme.typography.displayLarge.copy(
                            fontSize = 56.sp,
                            fontStyle = FontStyle.Italic,
                            letterSpacing = 1.5.sp,
                            shadow = Shadow(
                                color = ArcadeNavy,
                                offset = Offset(4f, 6f),
                                blurRadius = 10f
                            )
                        ),
                        color = CrispWhite
                    )
                }

                Spacer(modifier = Modifier.height(14.dp))

                // Sharp-edged Slanted Difficulty Selector (no caption text below!)
                DifficultySelectorRow(
                    selected = selectedDifficulty,
                    onSelect = onSelectDifficulty
                )

                Spacer(modifier = Modifier.height(18.dp))

                // HERO MODE CARD 1: GUESS THE HERO (anime striker image, NO text below title!)
                ArcadeAnimeModeCard(
                    title = "GUESS\nTHE HERO",
                    imageRes = R.drawable.img_anime_guess_hero,
                    borderColor = PitchLime,
                    accentColor = PitchLime,
                    actionLabel = "KICK OFF",
                    testTag = "mode_fifteen_questions",
                    onClick = { onStartMode(GameMode.FIFTEEN_QUESTIONS) }
                )

                Spacer(modifier = Modifier.height(14.dp))

                // HERO MODE CARD 2: CAREER PATH (anime captain + trophy image, NO text below title!)
                ArcadeAnimeModeCard(
                    title = "CAREER\nPATH",
                    imageRes = R.drawable.img_anime_career_path,
                    borderColor = TrophyGold,
                    accentColor = TrophyGold,
                    actionLabel = "PLAY PATH",
                    testTag = "mode_career_path",
                    onClick = { onStartMode(GameMode.CAREER_PATH) }
                )

                Spacer(modifier = Modifier.height(14.dp))

                // Full-width Rules & Tips button matching the mode cards above
                ArcadeAnimeRulesCard(
                    title = "RULES & TIPS",
                    topColor = ArcadePink,
                    bottomColor = ArcadePinkDeep,
                    imageRes = R.drawable.img_anime_coach_tile,
                    testTag = "how_to_play_button",
                    onClick = {
                        onPlayTap()
                        showRules = true
                    },
                    modifier = Modifier.fillMaxWidth()
                )

                Spacer(modifier = Modifier.height(18.dp))

                // Bold Theme-Matching Slanted Arcade Score Counter Bar
                val scoreboardShape = CutCornerShape(topStart = 12.dp, bottomEnd = 12.dp, topEnd = 2.dp, bottomStart = 2.dp)
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = scoreboardShape,
                    color = Color.Transparent,
                    border = BorderStroke(2.dp, Color.White.copy(alpha = 0.88f)),
                    shadowElevation = 10.dp
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(
                                Brush.horizontalGradient(
                                    0f to ArcadeBlueDeep,
                                    0.5f to ArcadeBlueRoyal,
                                    1f to ArcadeBlueBright
                                )
                            )
                            .padding(vertical = 12.dp, horizontal = 8.dp),
                        horizontalArrangement = Arrangement.SpaceEvenly,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        ThemeScoreItem(
                            icon = Icons.Rounded.LocalFireDepartment,
                            value = "${stats.streak}",
                            label = "STREAK",
                            color = TrophyGold
                        )
                        Box(
                            modifier = Modifier
                                .width(2.dp)
                                .height(30.dp)
                                .background(
                                    Brush.verticalGradient(listOf(ArcadeGoldTop, ArcadeAmber))
                                )
                        )
                        ThemeScoreItem(
                            icon = Icons.Rounded.EmojiEvents,
                            value = "${stats.totalWins}",
                            label = "WINS",
                            color = PitchLime
                        )
                        Box(
                            modifier = Modifier
                                .width(2.dp)
                                .height(30.dp)
                                .background(
                                    Brush.verticalGradient(listOf(FloodlightCyan, PitchLime))
                                )
                        )
                        ThemeScoreItem(
                            icon = Icons.Rounded.Star,
                            value = "${stats.bestStreak}",
                            label = "BEST",
                            color = FloodlightCyan
                        )
                    }
                }

                Spacer(modifier = Modifier.height(12.dp))
            }
        }
    }

    if (showSettings) {
        ModalBottomSheet(
            onDismissRequest = { showSettings = false },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            containerColor = StadiumDeep,
            contentColor = CrispWhite,
            dragHandle = null
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(24.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                Text(
                    text = "SETTINGS",
                    style = MaterialTheme.typography.headlineLarge.copy(fontStyle = FontStyle.Italic),
                    color = FloodlightCyan
                )

                // Player Pool Refresh Card
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(18.dp))
                        .background(StadiumSurface.copy(alpha = 0.88f))
                        .border(1.5.dp, FloodlightCyan.copy(alpha = 0.45f), RoundedCornerShape(18.dp))
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Refresh,
                            contentDescription = null,
                            tint = PitchLime,
                            modifier = Modifier.size(24.dp)
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Refresh Player Pool",
                                style = MaterialTheme.typography.titleMedium,
                                color = CrispWhite
                            )
                            Text(
                                text = if (recentPlayersCount > 0) {
                                    "$recentPlayersCount recently played ${if (recentPlayersCount == 1) "player is" else "players are"} currently skipped."
                                } else {
                                    "Pool is fresh — any player can appear randomly."
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = MistGray
                            )
                        }
                    }

                    Text(
                        text = "Clears seen-player history and cached player profiles so previously played stars can appear again. Your points, wins, and streak stay safe.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MistGray.copy(alpha = 0.9f)
                    )

                    AnimatedVisibility(visible = poolRefreshedBanner) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .background(PitchLime.copy(alpha = 0.16f))
                                .border(1.dp, PitchLime.copy(alpha = 0.55f), RoundedCornerShape(12.dp))
                                .padding(horizontal = 12.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.CheckCircle,
                                contentDescription = null,
                                tint = PitchLime,
                                modifier = Modifier.size(18.dp)
                            )
                            Text(
                                text = "Player pool refreshed! All players can appear again.",
                                style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.SemiBold),
                                color = PitchLime
                            )
                        }
                    }

                    BouncyPrimaryButton(
                        text = "REFRESH PLAYER DATA",
                        onClick = {
                            onRefreshPlayerPool()
                            poolRefreshedBanner = true
                        },
                        icon = Icons.Rounded.Refresh,
                        containerColor = PitchLime,
                        contentColor = StadiumVoid,
                        modifier = Modifier.fillMaxWidth(),
                        testTag = "refresh_player_pool_button"
                    )
                }

                // Sound toggle row inside Settings
                Surface(
                    onClick = onToggleMute,
                    shape = RoundedCornerShape(16.dp),
                    color = StadiumSurface.copy(alpha = 0.85f),
                    border = BorderStroke(1.dp, StadiumBorder.copy(alpha = 0.6f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 52.dp)
                            .padding(horizontal = 16.dp, vertical = 12.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Icon(
                                imageVector = if (isMuted) {
                                    Icons.AutoMirrored.Rounded.VolumeOff
                                } else {
                                    Icons.AutoMirrored.Rounded.VolumeUp
                                },
                                contentDescription = null,
                                tint = if (isMuted) MistGray else TrophyGold
                            )
                            Text(
                                text = "Sound Effects",
                                style = MaterialTheme.typography.titleSmall,
                                color = CrispWhite
                            )
                        }
                        Text(
                            text = if (isMuted) "OFF" else "ON",
                            style = MaterialTheme.typography.labelLarge,
                            color = if (isMuted) MistGray else PitchLime
                        )
                    }
                }

                BouncyPrimaryButton(
                    text = "DONE",
                    onClick = {
                        onPlayTap()
                        showSettings = false
                    },
                    containerColor = FloodlightCyan,
                    contentColor = StadiumVoid,
                    modifier = Modifier.fillMaxWidth(),
                    testTag = "close_settings_button"
                )
            }
        }
    }

    if (showRules) {
        ModalBottomSheet(
            onDismissRequest = { showRules = false },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            containerColor = StadiumDeep,
            contentColor = CrispWhite,
            dragHandle = null
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(24.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text(
                    text = stringResource(id = R.string.how_to_play_title),
                    style = MaterialTheme.typography.headlineLarge.copy(fontStyle = FontStyle.Italic),
                    color = PitchLime
                )
                RuleItem(
                    icon = Icons.Rounded.HelpOutline,
                    accent = PitchLime,
                    title = "Guess The Hero (15 Yes/No)",
                    body = "Ask up to 15 questions. Our referee replies ONLY YES or NO using live Wikipedia data. After Q15, you must name the player."
                )
                RuleItem(
                    icon = Icons.Rounded.Mic,
                    accent = TrophyGold,
                    title = "Voice or Text + Typo Tolerance",
                    body = "Speak the name out loud or type it in. Minor typos, accents, surnames, and nicknames pass seamlessly — with instant preloaded photos!"
                )
                RuleItem(
                    icon = Icons.Rounded.Bolt,
                    accent = FloodlightCyan,
                    title = "Career Path",
                    body = "Follow the club transfer timeline oldest to newest. Fewer reveals & hints earn bigger points. You have 3 guesses!"
                )
                Spacer(modifier = Modifier.height(4.dp))
                BouncyPrimaryButton(
                    text = stringResource(id = R.string.got_it),
                    onClick = {
                        onPlayTap()
                        showRules = false
                    },
                    modifier = Modifier.fillMaxWidth(),
                    testTag = "close_rules_button"
                )
            }
        }
    }
}

@Composable
private fun ArcadeAnimeModeCard(
    title: String,
    imageRes: Int,
    borderColor: Color,
    accentColor: Color,
    actionLabel: String,
    testTag: String,
    onClick: () -> Unit
) {
    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed) 0.96f else 1f,
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioMediumBouncy,
            stiffness = Spring.StiffnessMedium
        ),
        label = "arcade_card_bounce"
    )
    val cardShape = CutCornerShape(topStart = 16.dp, bottomEnd = 16.dp, topEnd = 4.dp, bottomStart = 4.dp)

    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .height(142.dp)
            .scale(scale)
            .clip(cardShape)
            .clickable(
                interactionSource = interactionSource,
                indication = ripple(bounded = true),
                onClick = onClick
            )
            .testTag(testTag),
        shape = cardShape,
        border = BorderStroke(2.5.dp, borderColor),
        shadowElevation = 10.dp,
        color = ArcadeBlueDeep
    ) {
        Box(modifier = Modifier.fillMaxSize()) {
            // Anime action artwork framed vividly across the entire card (subject on right)
            Image(
                painter = painterResource(id = imageRes),
                contentDescription = title,
                contentScale = ContentScale.Crop,
                alignment = Alignment.CenterEnd,
                modifier = Modifier.fillMaxSize()
            )

            // Crisp directional gradient scrim on left for bold punchy typography contrast
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(
                        Brush.horizontalGradient(
                            0.0f to ArcadeNavy.copy(alpha = 0.92f),
                            0.45f to ArcadeBlueRoyal.copy(alpha = 0.72f),
                            0.72f to Color.Transparent
                        )
                    )
            )

            Column(
                modifier = Modifier
                    .fillMaxHeight()
                    .padding(horizontal = 18.dp, vertical = 14.dp),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.Start
            ) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.displayMedium.copy(
                        fontSize = 36.sp,
                        fontStyle = FontStyle.Italic,
                        lineHeight = 33.sp,
                        letterSpacing = 0.8.sp
                    ),
                    color = CrispWhite
                )
                Spacer(modifier = Modifier.height(10.dp))
                Row(
                    modifier = Modifier
                        .clip(CutCornerShape(topStart = 8.dp, bottomEnd = 8.dp, topEnd = 2.dp, bottomStart = 2.dp))
                        .background(accentColor)
                        .padding(horizontal = 12.dp, vertical = 5.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Icon(Icons.Rounded.PlayArrow, null, tint = StadiumVoid, modifier = Modifier.size(16.dp))
                    Text(
                        text = actionLabel,
                        style = MaterialTheme.typography.labelLarge.copy(
                            fontSize = 15.sp,
                            fontStyle = FontStyle.Italic
                        ),
                        color = StadiumVoid
                    )
                }
            }
        }
    }
}

@Composable
private fun ArcadeAnimeRulesCard(
    title: String,
    topColor: Color,
    bottomColor: Color,
    imageRes: Int,
    testTag: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed) 0.96f else 1f,
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioMediumBouncy,
            stiffness = Spring.StiffnessMedium
        ),
        label = "rules_card_bounce"
    )
    val tileShape = CutCornerShape(topStart = 16.dp, bottomEnd = 16.dp, topEnd = 4.dp, bottomStart = 4.dp)

    Surface(
        modifier = modifier
            .fillMaxWidth()
            .height(92.dp)
            .scale(scale)
            .clip(tileShape)
            .clickable(
                interactionSource = interactionSource,
                indication = ripple(bounded = true),
                onClick = onClick
            )
            .testTag(testTag),
        shape = tileShape,
        border = BorderStroke(2.5.dp, Color.White.copy(alpha = 0.92f)),
        shadowElevation = 10.dp
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Brush.horizontalGradient(listOf(bottomColor, topColor)))
        ) {
            Image(
                painter = painterResource(id = imageRes),
                contentDescription = title,
                contentScale = ContentScale.Crop,
                alignment = Alignment.TopCenter,
                alpha = 0.94f,
                modifier = Modifier
                    .fillMaxWidth(0.45f)
                    .fillMaxHeight()
                    .align(Alignment.CenterEnd)
            )
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(
                        Brush.horizontalGradient(
                            0.0f to bottomColor.copy(alpha = 0.98f),
                            0.52f to topColor.copy(alpha = 0.80f),
                            0.78f to Color.Transparent
                        )
                    )
            )
            Row(
                modifier = Modifier
                    .fillMaxHeight()
                    .padding(horizontal = 20.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Icon(
                    imageVector = Icons.Rounded.HelpOutline,
                    contentDescription = null,
                    tint = CrispWhite,
                    modifier = Modifier.size(30.dp)
                )
                Text(
                    text = title,
                    style = MaterialTheme.typography.displayMedium.copy(
                        fontSize = 32.sp,
                        fontStyle = FontStyle.Italic,
                        letterSpacing = 0.8.sp,
                        lineHeight = 32.sp
                    ),
                    color = CrispWhite
                )
            }
        }
    }
}

@Composable
private fun ThemeScoreItem(
    icon: ImageVector,
    value: String,
    label: String,
    color: Color
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Icon(icon, null, tint = color, modifier = Modifier.size(22.dp))
        Column {
            Text(
                text = value,
                style = MaterialTheme.typography.headlineMedium.copy(
                    fontSize = 22.sp,
                    fontStyle = FontStyle.Italic,
                    lineHeight = 21.sp
                ),
                color = CrispWhite
            )
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall.copy(
                    fontWeight = FontWeight.Bold,
                    fontSize = 10.sp,
                    lineHeight = 11.sp
                ),
                color = color
            )
        }
    }
}

@Composable
private fun RuleItem(
    icon: ImageVector,
    accent: Color,
    title: String,
    body: String
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(StadiumSurface.copy(alpha = 0.8f))
            .border(1.dp, StadiumBorder.copy(alpha = 0.5f), RoundedCornerShape(16.dp))
            .padding(14.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.Top
    ) {
        Icon(icon, null, tint = accent, modifier = Modifier.size(22.dp))
        Column {
            Text(title, style = MaterialTheme.typography.titleSmall, color = CrispWhite)
            Spacer(modifier = Modifier.height(2.dp))
            Text(body, style = MaterialTheme.typography.bodySmall, color = MistGray)
        }
    }
}
