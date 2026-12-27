package com.example.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.fadeIn
import androidx.compose.animation.slideInVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.AddCircleOutline
import androidx.compose.material.icons.rounded.Flag
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.SportsSoccer
import androidx.compose.material.icons.rounded.Style
import androidx.compose.material.icons.rounded.WorkspacePremium
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.R
import com.example.data.CareerPathState
import com.example.data.ClubStep
import com.example.ui.components.BouncyPrimaryButton
import com.example.ui.components.ErrorRetryCard
import com.example.ui.components.GlassStadiumCard
import com.example.ui.components.GoalConfettiOverlay
import com.example.ui.components.PulsingMicButton
import com.example.ui.components.RoundResultCard
import com.example.ui.components.ScoreboardPill
import com.example.ui.components.StadiumBackground
import com.example.ui.components.rememberVoiceInputController
import com.example.ui.theme.CrispWhite
import com.example.ui.theme.DimSlate
import com.example.ui.theme.FloodlightCyan
import com.example.ui.theme.MatchRed
import com.example.ui.theme.MatchRedContainer
import com.example.ui.theme.MistGray
import com.example.ui.theme.PitchLime
import com.example.ui.theme.StadiumBorder
import com.example.ui.theme.StadiumSurface
import com.example.ui.theme.StadiumSurfaceHigh
import com.example.ui.theme.StadiumVoid
import com.example.ui.theme.TrophyGold
import com.example.ui.theme.TurfYes

@Composable
fun CareerPathScreen(
    state: CareerPathState,
    onBack: () -> Unit,
    onRestart: () -> Unit,
    onSwitchMode: () -> Unit,
    onRevealNextClub: () -> Unit,
    onRevealHint: (Int) -> Unit,
    onGuessInputChange: (String) -> Unit,
    onSubmitGuess: (String?) -> Unit,
    onVoiceListeningChanged: (Boolean) -> Unit,
    onVoiceStatusChanged: (String?) -> Unit,
    onRetryPortrait: () -> Unit = {}
) {
    BackHandler(onBack = onBack)
    val haptics = LocalHapticFeedback.current
    val listState = rememberLazyListState()

    val voiceController = rememberVoiceInputController(
        isListening = state.isVoiceListening,
        onListeningChanged = onVoiceListeningChanged,
        onResult = { transcript ->
            onGuessInputChange(transcript)
        },
        onPartialResult = { partial ->
            onGuessInputChange(partial)
        },
        onStatusMessage = onVoiceStatusChanged
    )

    LaunchedEffect(state.revealedClubsCount) {
        if (state.revealedClubsCount > 1) {
            listState.animateScrollToItem((state.revealedClubsCount - 1).coerceAtLeast(0))
        }
    }

    LaunchedEffect(state.result?.isWin) {
        when (state.result?.isWin) {
            true -> haptics.performHapticFeedback(HapticFeedbackType.LongPress)
            false -> haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
            null -> Unit
        }
    }

    StadiumBackground(dimAlpha = 0.56f) {
        Box(modifier = Modifier.fillMaxSize()) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .windowInsetsPadding(WindowInsets.safeDrawing)
                    .imePadding(),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .widthIn(max = 640.dp)
                        .padding(horizontal = 16.dp)
                ) {
                    // Top Bar
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        IconButton(
                            onClick = {
                                voiceController.stop()
                                onBack()
                            },
                            modifier = Modifier.testTag("career_back_button")
                        ) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                                contentDescription = stringResource(id = R.string.cd_back),
                                tint = CrispWhite
                            )
                        }

                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Text(
                                text = stringResource(id = R.string.mode_career_title),
                                style = MaterialTheme.typography.headlineMedium,
                                color = CrispWhite
                            )
                            Text(
                                text = state.difficulty.label,
                                style = MaterialTheme.typography.labelSmall,
                                color = FloodlightCyan
                            )
                        }

                        IconButton(
                            onClick = {
                                voiceController.stop()
                                onRestart()
                            },
                            modifier = Modifier.testTag("career_new_round_button")
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Refresh,
                                contentDescription = stringResource(id = R.string.cd_new_round),
                                tint = FloodlightCyan
                            )
                        }
                    }

                    // Lives & Clubs Header
                    if (state.challenge != null && state.result == null) {
                        GlassStadiumCard(
                            modifier = Modifier.fillMaxWidth(),
                            borderColor = FloodlightCyan.copy(alpha = 0.45f),
                            backgroundAlpha = 0.80f
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 14.dp, vertical = 10.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    ScoreboardPill(
                                        label = "CLUBS",
                                        value = "${state.revealedClubsCount} / ${state.totalClubs}",
                                        accentColor = FloodlightCyan
                                    )
                                    if (state.challenge.player.isWikiVerified) {
                                        Text(
                                            text = "WIKI",
                                            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                                            color = PitchLime
                                        )
                                    }
                                }

                                // 3-card guess lives display
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    Text(
                                        text = "LIVES",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MistGray
                                    )
                                    repeat(state.maxLives) { idx ->
                                        val isLost = idx >= state.livesRemaining
                                        Box(
                                            modifier = Modifier
                                                .size(width = 16.dp, height = 22.dp)
                                                .clip(RoundedCornerShape(4.dp))
                                                .background(if (isLost) MatchRed else TurfYes)
                                                .border(
                                                    1.dp,
                                                    CrispWhite.copy(alpha = 0.35f),
                                                    RoundedCornerShape(4.dp)
                                                )
                                        )
                                    }
                                }
                            }
                        }
                        Spacer(modifier = Modifier.height(10.dp))
                    }

                    when {
                        state.isInitializing -> {
                            LoadingStadiumPanel(
                                message = stringResource(id = R.string.loading_career),
                                modifier = Modifier.weight(1f)
                            )
                        }

                        state.challenge == null && state.errorMessage != null -> {
                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .fillMaxWidth(),
                                contentAlignment = Alignment.Center
                            ) {
                                ErrorRetryCard(
                                    message = state.errorMessage,
                                    onRetry = onRestart
                                )
                            }
                        }

                        state.result != null -> {
                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .fillMaxWidth()
                                    .verticalScroll(rememberScrollState()),
                                contentAlignment = Alignment.Center
                            ) {
                                RoundResultCard(
                                    result = state.result,
                                    preloadedBitmap = state.portraitBitmap,
                                    isPortraitLoading = state.isPortraitLoading,
                                    onRetryPortrait = onRetryPortrait,
                                    onPlayAgain = onRestart,
                                    onSwitchMode = onSwitchMode,
                                    onHome = onBack,
                                    modifier = Modifier.padding(vertical = 12.dp)
                                )
                            }
                        }

                        state.challenge != null -> {
                            val challenge = state.challenge

                            // Hint Chips Row
                            LazyRow(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                modifier = Modifier.padding(bottom = 8.dp)
                            ) {
                                item {
                                    HintChip(
                                        icon = Icons.Rounded.SportsSoccer,
                                        label = "POSITION",
                                        revealedValue = if (0 in state.revealedHints) challenge.positionHint else null,
                                        onClick = { onRevealHint(0) }
                                    )
                                }
                                item {
                                    HintChip(
                                        icon = Icons.Rounded.Flag,
                                        label = "NATION",
                                        revealedValue = if (1 in state.revealedHints) challenge.nationalityHint else null,
                                        onClick = { onRevealHint(1) }
                                    )
                                }
                                item {
                                    HintChip(
                                        icon = Icons.Rounded.WorkspacePremium,
                                        label = "TROPHY",
                                        revealedValue = if (2 in state.revealedHints) challenge.trophyHint else null,
                                        onClick = { onRevealHint(2) }
                                    )
                                }
                            }

                            AnimatedVisibility(visible = state.errorMessage != null) {
                                Surface(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(bottom = 8.dp),
                                    shape = RoundedCornerShape(14.dp),
                                    color = MatchRedContainer.copy(alpha = 0.9f),
                                    border = BorderStroke(1.dp, MatchRed.copy(alpha = 0.6f))
                                ) {
                                    Text(
                                        text = state.errorMessage.orEmpty(),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = CrispWhite,
                                        modifier = Modifier.padding(12.dp)
                                    )
                                }
                            }

                            // Club Transfer Timeline
                            LazyColumn(
                                state = listState,
                                modifier = Modifier
                                    .weight(1f)
                                    .fillMaxWidth(),
                                contentPadding = PaddingValues(vertical = 4.dp),
                                verticalArrangement = Arrangement.spacedBy(0.dp)
                            ) {
                                itemsIndexed(challenge.clubs, key = { idx, step -> "${idx}_${step.clubName}" }) { idx, step ->
                                    val isRevealed = idx < state.revealedClubsCount
                                    val isLast = idx == challenge.clubs.lastIndex
                                    TransferNodeRow(
                                        step = step,
                                        isRevealed = isRevealed,
                                        isLast = isLast,
                                        onTapLocked = {
                                            if (idx == state.revealedClubsCount) {
                                                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                                onRevealNextClub()
                                            }
                                        }
                                    )
                                }

                                if (state.canRevealMoreClubs) {
                                    item(key = "reveal_btn") {
                                        Spacer(modifier = Modifier.height(10.dp))
                                        BouncyPrimaryButton(
                                            text = "${stringResource(id = R.string.reveal_next_club)} (${state.revealedClubsCount + 1}/${state.totalClubs})",
                                            onClick = {
                                                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                                onRevealNextClub()
                                            },
                                            icon = Icons.Rounded.AddCircleOutline,
                                            containerColor = FloodlightCyan,
                                            contentColor = StadiumVoid,
                                            modifier = Modifier.fillMaxWidth(),
                                            testTag = "reveal_next_club_button"
                                        )
                                    }
                                }
                            }

                            Spacer(modifier = Modifier.height(8.dp))

                            // Career Guess Dock (Voice + Typo-Tolerant Text)
                            GlassStadiumCard(
                                modifier = Modifier.fillMaxWidth(),
                                borderColor = PitchLime.copy(alpha = 0.5f),
                                backgroundAlpha = 0.92f
                            ) {
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(12.dp),
                                    verticalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    if (state.wrongGuesses.isNotEmpty()) {
                                        Text(
                                            text = "Missed: ${state.wrongGuesses.joinToString(", ")}",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MatchRed
                                        )
                                    }

                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                                    ) {
                                        PulsingMicButton(
                                            isListening = state.isVoiceListening,
                                            onClick = voiceController.startOrStop
                                        )

                                        Column(
                                            modifier = Modifier.weight(1f),
                                            verticalArrangement = Arrangement.spacedBy(6.dp)
                                        ) {
                                            Text(
                                                text = state.voiceStatusMessage
                                                    ?: stringResource(id = R.string.career_empty_guess),
                                                style = MaterialTheme.typography.bodySmall,
                                                color = if (state.isVoiceListening) MatchRed else FloodlightCyan
                                            )
                                            OutlinedTextField(
                                                value = state.guessInput,
                                                onValueChange = onGuessInputChange,
                                                placeholder = {
                                                    Text(
                                                        text = stringResource(id = R.string.guess_placeholder),
                                                        color = DimSlate,
                                                        style = MaterialTheme.typography.bodySmall
                                                    )
                                                },
                                                singleLine = true,
                                                enabled = !state.isCheckingGuess,
                                                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                                                keyboardActions = KeyboardActions(onDone = {
                                                    voiceController.stop()
                                                    onSubmitGuess(null)
                                                }),
                                                shape = RoundedCornerShape(14.dp),
                                                colors = OutlinedTextFieldDefaults.colors(
                                                    focusedBorderColor = PitchLime,
                                                    unfocusedBorderColor = StadiumBorder,
                                                    focusedTextColor = CrispWhite,
                                                    unfocusedTextColor = CrispWhite,
                                                    cursorColor = PitchLime,
                                                    focusedContainerColor = StadiumVoid.copy(alpha = 0.78f),
                                                    unfocusedContainerColor = StadiumVoid.copy(alpha = 0.6f)
                                                ),
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .testTag("career_guess_input")
                                            )
                                        }
                                    }

                                    BouncyPrimaryButton(
                                        text = if (state.isCheckingGuess) {
                                            stringResource(id = R.string.verifying_guess)
                                        } else {
                                            stringResource(id = R.string.submit_guess)
                                        },
                                        onClick = {
                                            voiceController.stop()
                                            onSubmitGuess(null)
                                        },
                                        enabled = !state.isCheckingGuess && state.guessInput.isNotBlank(),
                                        modifier = Modifier.fillMaxWidth(),
                                        testTag = "career_submit_guess_button"
                                    )
                                }
                            }
                            Spacer(modifier = Modifier.height(10.dp))
                        }
                    }
                }
            }

            if (state.result?.isWin == true) {
                GoalConfettiOverlay(modifier = Modifier.fillMaxSize())
            }
        }
    }
}

@Composable
private fun TransferNodeRow(
    step: ClubStep,
    isRevealed: Boolean,
    isLast: Boolean,
    onTapLocked: () -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.Top
    ) {
        // Timeline rail
        Column(
            modifier = Modifier.width(34.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Box(
                modifier = Modifier
                    .padding(top = 14.dp)
                    .size(24.dp)
                    .clip(CircleShape)
                    .background(if (isRevealed) PitchLime else StadiumSurfaceHigh)
                    .border(
                        width = 1.5.dp,
                        color = if (isRevealed) StadiumVoid else StadiumBorder,
                        shape = CircleShape
                    ),
                contentAlignment = Alignment.Center
            ) {
                if (isRevealed) {
                    Text(
                        text = step.order.toString(),
                        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                        color = StadiumVoid
                    )
                } else {
                    Icon(
                        imageVector = Icons.Rounded.Lock,
                        contentDescription = null,
                        tint = DimSlate,
                        modifier = Modifier.size(12.dp)
                    )
                }
            }
            if (!isLast) {
                Box(
                    modifier = Modifier
                        .width(2.dp)
                        .height(48.dp)
                        .background(if (isRevealed) PitchLime.copy(alpha = 0.5f) else StadiumBorder.copy(alpha = 0.45f))
                )
            }
        }

        Spacer(modifier = Modifier.width(8.dp))

        // Club Card
        AnimatedVisibility(
            visible = true,
            enter = fadeIn() + slideInVertically(animationSpec = spring(stiffness = Spring.StiffnessMediumLow)),
            modifier = Modifier
                .weight(1f)
                .padding(bottom = if (isLast) 4.dp else 8.dp)
        ) {
            if (isRevealed) {
                Surface(
                    shape = RoundedCornerShape(18.dp),
                    color = StadiumSurface.copy(alpha = 0.88f),
                    border = BorderStroke(1.dp, PitchLime.copy(alpha = 0.42f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Text(
                                    text = step.clubName,
                                    style = MaterialTheme.typography.titleLarge.copy(fontSize = 20.sp),
                                    color = CrispWhite
                                )
                                if (step.isLoan) {
                                    Box(
                                        modifier = Modifier
                                            .clip(RoundedCornerShape(6.dp))
                                            .background(TrophyGold.copy(alpha = 0.2f))
                                            .border(1.dp, TrophyGold.copy(alpha = 0.55f), RoundedCornerShape(6.dp))
                                            .padding(horizontal = 6.dp, vertical = 2.dp)
                                    ) {
                                        Text(
                                            text = "LOAN",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = TrophyGold
                                        )
                                    }
                                }
                            }
                            Text(
                                text = step.country,
                                style = MaterialTheme.typography.bodySmall,
                                color = MistGray
                            )
                        }

                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(10.dp))
                                .background(StadiumVoid.copy(alpha = 0.72f))
                                .border(1.dp, FloodlightCyan.copy(alpha = 0.4f), RoundedCornerShape(10.dp))
                                .padding(horizontal = 10.dp, vertical = 6.dp)
                        ) {
                            Text(
                                text = step.years,
                                style = MaterialTheme.typography.labelMedium,
                                color = FloodlightCyan
                            )
                        }
                    }
                }
            } else {
                Surface(
                    shape = RoundedCornerShape(18.dp),
                    color = StadiumVoid.copy(alpha = 0.55f),
                    border = BorderStroke(1.dp, StadiumBorder.copy(alpha = 0.55f)),
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 54.dp)
                        .clickable(onClick = onTapLocked)
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = "MYSTERY CLUB #${step.order}",
                            style = MaterialTheme.typography.labelMedium,
                            color = DimSlate
                        )
                        Icon(
                            imageVector = Icons.Rounded.Lock,
                            contentDescription = null,
                            tint = DimSlate,
                            modifier = Modifier.size(16.dp)
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun HintChip(
    icon: ImageVector,
    label: String,
    revealedValue: String?,
    onClick: () -> Unit
) {
    val accent = if (revealedValue != null) TrophyGold else MistGray
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = if (revealedValue != null) TrophyGold.copy(alpha = 0.16f) else StadiumSurfaceHigh.copy(alpha = 0.85f),
        border = BorderStroke(1.dp, if (revealedValue != null) TrophyGold.copy(alpha = 0.55f) else StadiumBorder),
        modifier = Modifier
            .heightIn(min = 48.dp)
            .clickable(enabled = revealedValue == null, onClick = onClick)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Icon(icon, null, tint = accent, modifier = Modifier.size(16.dp))
            Text(
                text = revealedValue ?: "$label (-25)",
                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                color = if (revealedValue != null) CrispWhite else MistGray,
                textAlign = TextAlign.Center
            )
        }
    }
}
