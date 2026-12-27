package com.example.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.togetherWith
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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.QuestionAnswer
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.SportsSoccer
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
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
import com.example.data.FifteenQuestionsState
import com.example.data.QuestionEntry
import com.example.data.YesNoAnswer
import com.example.ui.components.BouncyPrimaryButton
import com.example.ui.components.ErrorRetryCard
import com.example.ui.components.GlassStadiumCard
import com.example.ui.components.GoalConfettiOverlay
import com.example.ui.components.PulsingMicButton
import com.example.ui.components.QuestionPitchBar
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
import com.example.ui.theme.PitchLimeDark
import com.example.ui.theme.StadiumBorder
import com.example.ui.theme.StadiumSurface
import com.example.ui.theme.StadiumSurfaceHigh
import com.example.ui.theme.StadiumVoid
import com.example.ui.theme.TrophyGold
import com.example.ui.theme.TurfYes
import com.example.ui.theme.TurfYesContainer
import com.example.ui.theme.WarningAmber

private val QUICK_QUESTIONS = listOf(
    "Is he still active?",
    "Is he from Europe?",
    "Is he a forward?",
    "Has he won the World Cup?",
    "Played in the Premier League?",
    "Played in La Liga?",
    "Won the Champions League?",
    "Is he over 30 years old?",
    "Is he left-footed?"
)

@Composable
fun FifteenQuestionsScreen(
    state: FifteenQuestionsState,
    onBack: () -> Unit,
    onRestart: () -> Unit,
    onSwitchMode: () -> Unit,
    onQuestionInputChange: (String) -> Unit,
    onAskQuestion: (String?) -> Unit,
    onGuessInputChange: (String) -> Unit,
    onSubmitGuess: (String?) -> Unit,
    onToggleManualGuess: (Boolean) -> Unit,
    onVoiceListeningChanged: (Boolean) -> Unit,
    onVoiceStatusChanged: (String?) -> Unit,
    onRetryPortrait: () -> Unit = {}
) {
    BackHandler(onBack = onBack)
    val haptics = LocalHapticFeedback.current
    val listState = rememberLazyListState()

    val isInGuess = state.inGuessMode
    val voiceController = rememberVoiceInputController(
        isListening = state.isVoiceListening,
        onListeningChanged = onVoiceListeningChanged,
        onResult = { transcript ->
            if (isInGuess) {
                onGuessInputChange(transcript)
            } else {
                val formatted = if (transcript.endsWith("?")) transcript else "$transcript?"
                onQuestionInputChange(formatted)
            }
        },
        onPartialResult = { partial ->
            if (isInGuess) {
                onGuessInputChange(partial)
            } else {
                onQuestionInputChange(partial)
            }
        },
        listeningPrompt = if (isInGuess) {
            "Listening… say the player's name out loud"
        } else {
            "Listening… ask a Yes / No question"
        },
        emptyPrompt = if (isInGuess) {
            "Didn't catch a name. Tap the mic and try again."
        } else {
            "Didn't catch a question. Tap the mic and try again."
        },
        onStatusMessage = onVoiceStatusChanged
    )

    LaunchedEffect(state.questions.size) {
        if (state.questions.isNotEmpty()) {
            listState.animateScrollToItem(state.questions.lastIndex)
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
                            modifier = Modifier.testTag("back_button")
                        ) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                                contentDescription = stringResource(id = R.string.cd_back),
                                tint = CrispWhite
                            )
                        }

                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Text(
                                text = stringResource(id = R.string.mode_fifteen_title),
                                style = MaterialTheme.typography.headlineMedium,
                                color = CrispWhite
                            )
                            Text(
                                text = state.difficulty.label,
                                style = MaterialTheme.typography.labelSmall,
                                color = PitchLime
                            )
                        }

                        IconButton(
                            onClick = {
                                voiceController.stop()
                                onRestart()
                            },
                            modifier = Modifier.testTag("new_round_button")
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Refresh,
                                contentDescription = stringResource(id = R.string.cd_new_round),
                                tint = PitchLime
                            )
                        }
                    }

                    // Scoreboard Progress Header
                    val counterColor = when {
                        state.isGuessPhaseLocked -> MatchRed
                        state.questionsUsed >= 11 -> WarningAmber
                        else -> PitchLime
                    }
                    GlassStadiumCard(
                        modifier = Modifier.fillMaxWidth(),
                        borderColor = counterColor.copy(alpha = 0.45f),
                        backgroundAlpha = 0.80f
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 14.dp, vertical = 10.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                ScoreboardPill(
                                    label = "ASKED",
                                    value = "${state.questionsUsed} / ${state.maxQuestions}",
                                    accentColor = counterColor
                                )
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    if (state.player?.isWikiVerified == true) {
                                        Text(
                                            text = "WIKI LIVE",
                                            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                                            color = FloodlightCyan
                                        )
                                    }
                                    Text(
                                        text = if (state.isGuessPhaseLocked) {
                                            "FINAL GUESS LOCKED"
                                        } else {
                                            "${state.questionsRemaining} LEFT"
                                        },
                                        style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
                                        color = counterColor
                                    )
                                }
                            }
                            QuestionPitchBar(
                                questions = state.questions,
                                maxQuestions = state.maxQuestions
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(10.dp))

                    // Main Content Body
                    when {
                        state.isInitializing -> {
                            LoadingStadiumPanel(
                                message = stringResource(id = R.string.scouting_player),
                                modifier = Modifier.weight(1f)
                            )
                        }

                        state.player == null && state.errorMessage != null -> {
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

                        else -> {
                            // Error banner inline if mid-round AI request fails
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

                            // Scrollable Q&A Log
                            if (state.questions.isEmpty()) {
                                EmptyQuestionsHint(modifier = Modifier.weight(1f))
                            } else {
                                LazyColumn(
                                    state = listState,
                                    modifier = Modifier
                                        .weight(1f)
                                        .fillMaxWidth(),
                                    contentPadding = PaddingValues(vertical = 6.dp),
                                    verticalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    items(state.questions, key = { it.number }) { entry ->
                                        QuestionAnswerRow(entry = entry)
                                    }
                                }
                            }

                            Spacer(modifier = Modifier.height(8.dp))

                            // Bottom Dock: switches strictly to Final Guess after Q15!
                            AnimatedContent(
                                targetState = state.inGuessMode,
                                transitionSpec = {
                                    (fadeIn(tween(220)) + slideInVertically { it / 3 }) togetherWith fadeOut(tween(150))
                                },
                                label = "bottom_dock_switch"
                            ) { inGuess ->
                                if (inGuess) {
                                    FinalGuessDock(
                                        isLockedAfter15 = state.isGuessPhaseLocked,
                                        guessInput = state.guessInput,
                                        isChecking = state.isCheckingGuess,
                                        isListening = state.isVoiceListening,
                                        voiceStatus = state.voiceStatusMessage,
                                        onGuessChange = onGuessInputChange,
                                        onToggleMic = voiceController.startOrStop,
                                        onSubmit = {
                                            voiceController.stop()
                                            onSubmitGuess(null)
                                        },
                                        onBackToQuestions = {
                                            voiceController.stop()
                                            onToggleManualGuess(false)
                                        }
                                    )
                                } else {
                                    AskQuestionDock(
                                        questionInput = state.questionInput,
                                        isAsking = state.isAsking,
                                        isListening = state.isVoiceListening,
                                        voiceStatus = state.voiceStatusMessage,
                                        onInputChange = onQuestionInputChange,
                                        onToggleMic = voiceController.startOrStop,
                                        onAsk = { text ->
                                            voiceController.stop()
                                            haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                            onAskQuestion(text)
                                        },
                                        onOpenGuess = {
                                            voiceController.stop()
                                            onVoiceStatusChanged(null)
                                            onToggleManualGuess(true)
                                        }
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
private fun EmptyQuestionsHint(modifier: Modifier = Modifier) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Box(
            modifier = Modifier
                .size(66.dp)
                .clip(CircleShape)
                .background(PitchLime.copy(alpha = 0.14f))
                .border(1.5.dp, PitchLime.copy(alpha = 0.5f), CircleShape),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = Icons.Rounded.QuestionAnswer,
                contentDescription = null,
                tint = PitchLime,
                modifier = Modifier.size(32.dp)
            )
        }
        Spacer(modifier = Modifier.height(14.dp))
        Text(
            text = stringResource(id = R.string.empty_questions_title),
            style = MaterialTheme.typography.headlineMedium,
            color = CrispWhite,
            textAlign = TextAlign.Center
        )
        Spacer(modifier = Modifier.height(6.dp))
        Text(
            text = stringResource(id = R.string.empty_questions_sub),
            style = MaterialTheme.typography.bodyMedium,
            color = MistGray,
            textAlign = TextAlign.Center
        )
    }
}

@Composable
private fun QuestionAnswerRow(entry: QuestionEntry) {
    val isPending = entry.isPending || entry.answer == null
    val isYes = entry.answer == YesNoAnswer.YES
    val badgeColor = when {
        isPending -> TrophyGold
        isYes -> TurfYes
        else -> MatchRed
    }
    val badgeBg = when {
        isPending -> StadiumSurfaceHigh
        isYes -> TurfYesContainer
        else -> MatchRedContainer
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .background(StadiumSurface.copy(alpha = 0.88f))
            .border(1.dp, badgeColor.copy(alpha = 0.45f), RoundedCornerShape(18.dp))
            .padding(horizontal = 12.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Box(
            modifier = Modifier
                .size(28.dp)
                .clip(CircleShape)
                .background(StadiumVoid.copy(alpha = 0.78f))
                .border(1.dp, StadiumBorder, CircleShape),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = entry.number.toString(),
                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                color = MistGray
            )
        }

        Text(
            text = entry.question,
            style = MaterialTheme.typography.bodyMedium,
            color = CrispWhite,
            modifier = Modifier.weight(1f)
        )

        if (isPending) {
            Row(
                modifier = Modifier
                    .clip(RoundedCornerShape(12.dp))
                    .background(badgeBg)
                    .border(1.dp, TrophyGold.copy(alpha = 0.6f), RoundedCornerShape(12.dp))
                    .padding(horizontal = 10.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                CircularProgressIndicator(
                    modifier = Modifier.size(13.dp),
                    strokeWidth = 2.dp,
                    color = TrophyGold
                )
                Text(
                    text = "VAR",
                    style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                    color = TrophyGold
                )
            }
        } else {
            Row(
                modifier = Modifier
                    .clip(RoundedCornerShape(12.dp))
                    .background(badgeBg)
                    .border(1.5.dp, badgeColor, RoundedCornerShape(12.dp))
                    .padding(horizontal = 10.dp, vertical = 5.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Icon(
                    imageVector = if (isYes) Icons.Rounded.Check else Icons.Rounded.Close,
                    contentDescription = null,
                    tint = badgeColor,
                    modifier = Modifier.size(14.dp)
                )
                Text(
                    text = stringResource(id = if (isYes) R.string.answer_yes else R.string.answer_no),
                    style = MaterialTheme.typography.labelLarge.copy(fontSize = 15.sp),
                    color = badgeColor
                )
            }
        }
    }
}

@Composable
private fun ThinkingPill(text: String) {
    Row(
        modifier = Modifier
            .clip(RoundedCornerShape(14.dp))
            .background(StadiumSurfaceHigh.copy(alpha = 0.85f))
            .border(1.dp, FloodlightCyan.copy(alpha = 0.45f), RoundedCornerShape(14.dp))
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        CircularProgressIndicator(
            modifier = Modifier.size(16.dp),
            strokeWidth = 2.dp,
            color = FloodlightCyan
        )
        Text(
            text = text,
            style = MaterialTheme.typography.bodySmall,
            color = FloodlightCyan
        )
    }
}

@Composable
private fun AskQuestionDock(
    questionInput: String,
    isAsking: Boolean,
    isListening: Boolean,
    voiceStatus: String?,
    onInputChange: (String) -> Unit,
    onToggleMic: () -> Unit,
    onAsk: (String?) -> Unit,
    onOpenGuess: () -> Unit
) {
    val pulseTransition = rememberInfiniteTransition(label = "ask_mic_pulse")
    val pulseScale = pulseTransition.animateFloat(
        initialValue = 1f,
        targetValue = 1.24f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 700),
            repeatMode = RepeatMode.Reverse
        ),
        label = "ask_mic_scale"
    )
    val pulseAlpha = pulseTransition.animateFloat(
        initialValue = 0.55f,
        targetValue = 0.1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 700),
            repeatMode = RepeatMode.Reverse
        ),
        label = "ask_mic_alpha"
    )

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        // Quick-ask starter chips
        LazyRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            contentPadding = PaddingValues(horizontal = 2.dp)
        ) {
            items(QUICK_QUESTIONS) { q ->
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = StadiumSurfaceHigh.copy(alpha = 0.85f),
                    border = BorderStroke(1.dp, StadiumBorder),
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .clickable(enabled = !isAsking) { onAsk(q) }
                ) {
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
                    ) {
                        Text(
                            text = q,
                            style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.Medium),
                            color = MistGray,
                            maxLines = 1
                        )
                    }
                }
            }
        }

        GlassStadiumCard(
            modifier = Modifier.fillMaxWidth(),
            borderColor = if (isListening) MatchRed.copy(alpha = 0.8f) else StadiumBorder.copy(alpha = 0.85f),
            backgroundAlpha = 0.90f
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                AnimatedVisibility(visible = isListening || !voiceStatus.isNullOrBlank()) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .background(
                                if (isListening) MatchRed.copy(alpha = 0.18f)
                                else FloodlightCyan.copy(alpha = 0.12f)
                            )
                            .border(
                                1.dp,
                                if (isListening) MatchRed.copy(alpha = 0.55f)
                                else FloodlightCyan.copy(alpha = 0.35f),
                                RoundedCornerShape(10.dp)
                            )
                            .padding(horizontal = 10.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Icon(
                            imageVector = if (isListening) Icons.Rounded.GraphicEq else Icons.Rounded.Mic,
                            contentDescription = null,
                            tint = if (isListening) MatchRed else FloodlightCyan,
                            modifier = Modifier.size(16.dp)
                        )
                        Text(
                            text = voiceStatus ?: "Listening… ask a Yes / No question",
                            style = MaterialTheme.typography.bodySmall,
                            color = if (isListening) CrispWhite else FloodlightCyan
                        )
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedTextField(
                        value = questionInput,
                        onValueChange = onInputChange,
                        placeholder = {
                            Text(
                                text = stringResource(id = R.string.ask_placeholder),
                                color = DimSlate,
                                style = MaterialTheme.typography.bodyMedium,
                                maxLines = 1
                            )
                        },
                        singleLine = true,
                        enabled = !isAsking,
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                        keyboardActions = KeyboardActions(onSend = { onAsk(null) }),
                        shape = RoundedCornerShape(16.dp),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = if (isListening) MatchRed else PitchLime,
                            unfocusedBorderColor = if (isListening) MatchRed.copy(alpha = 0.8f) else StadiumBorder,
                            focusedTextColor = CrispWhite,
                            unfocusedTextColor = CrispWhite,
                            cursorColor = PitchLime,
                            focusedContainerColor = StadiumVoid.copy(alpha = 0.7f),
                            unfocusedContainerColor = StadiumVoid.copy(alpha = 0.55f)
                        ),
                        modifier = Modifier
                            .weight(1f)
                            .testTag("question_input")
                    )

                    // Compact Pulsing Voice Mic Button for speaking questions
                    Box(
                        modifier = Modifier.size(52.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        if (isListening) {
                            Box(
                                modifier = Modifier
                                    .size(52.dp)
                                    .graphicsLayer {
                                        scaleX = pulseScale.value
                                        scaleY = pulseScale.value
                                        alpha = pulseAlpha.value
                                    }
                                    .clip(CircleShape)
                                    .background(MatchRed)
                            )
                        }
                        Surface(
                            onClick = onToggleMic,
                            enabled = !isAsking,
                            shape = CircleShape,
                            color = if (isListening) MatchRed else StadiumSurfaceHigh,
                            border = BorderStroke(
                                width = 1.5.dp,
                                color = if (isListening) CrispWhite else FloodlightCyan.copy(alpha = 0.85f)
                            ),
                            modifier = Modifier
                                .size(52.dp)
                                .testTag("ask_voice_mic_button")
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    imageVector = if (isListening) Icons.Rounded.GraphicEq else Icons.Rounded.Mic,
                                    contentDescription = if (isListening) "Stop listening" else "Speak question",
                                    tint = if (isListening) CrispWhite else FloodlightCyan,
                                    modifier = Modifier.size(22.dp)
                                )
                            }
                        }
                    }

                    Surface(
                        onClick = { onAsk(null) },
                        enabled = !isAsking && questionInput.isNotBlank(),
                        shape = CircleShape,
                        color = if (!isAsking && questionInput.isNotBlank()) PitchLime else StadiumSurfaceHigh,
                        modifier = Modifier
                            .size(52.dp)
                            .testTag("send_question_button")
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Rounded.Send,
                                contentDescription = stringResource(id = R.string.cd_send_question),
                                tint = if (!isAsking && questionInput.isNotBlank()) PitchLimeDark else DimSlate,
                                modifier = Modifier.size(22.dp)
                            )
                        }
                    }
                }

                BouncyPrimaryButton(
                    text = stringResource(id = R.string.make_guess),
                    onClick = onOpenGuess,
                    icon = Icons.Rounded.SportsSoccer,
                    containerColor = FloodlightCyan,
                    contentColor = StadiumVoid,
                    modifier = Modifier.fillMaxWidth(),
                    testTag = "open_guess_button"
                )
            }
        }
    }
}

@Composable
private fun FinalGuessDock(
    isLockedAfter15: Boolean,
    guessInput: String,
    isChecking: Boolean,
    isListening: Boolean,
    voiceStatus: String?,
    onGuessChange: (String) -> Unit,
    onToggleMic: () -> Unit,
    onSubmit: () -> Unit,
    onBackToQuestions: () -> Unit
) {
    GlassStadiumCard(
        modifier = Modifier.fillMaxWidth(),
        borderColor = if (isLockedAfter15) MatchRed.copy(alpha = 0.8f) else TrophyGold.copy(alpha = 0.7f),
        backgroundAlpha = 0.94f
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Icon(
                        imageVector = if (isLockedAfter15) Icons.Rounded.Lock else Icons.Rounded.SportsSoccer,
                        contentDescription = null,
                        tint = if (isLockedAfter15) MatchRed else TrophyGold,
                        modifier = Modifier.size(18.dp)
                    )
                    Text(
                        text = if (isLockedAfter15) {
                            stringResource(id = R.string.times_up_banner)
                        } else {
                            "NAME THE PLAYER"
                        },
                        style = MaterialTheme.typography.labelLarge.copy(fontSize = 16.sp),
                        color = if (isLockedAfter15) MatchRed else TrophyGold
                    )
                }

                if (!isLockedAfter15) {
                    TextButton(
                        onClick = onBackToQuestions,
                        modifier = Modifier.testTag("back_to_questions_button")
                    ) {
                        Text(
                            text = stringResource(id = R.string.back_to_questions),
                            style = MaterialTheme.typography.labelSmall,
                            color = FloodlightCyan
                        )
                    }
                }
            }

            if (isLockedAfter15) {
                Text(
                    text = stringResource(id = R.string.times_up_sub),
                    style = MaterialTheme.typography.bodySmall,
                    color = MistGray,
                    textAlign = TextAlign.Center
                )
            }

            // Pulsing Voice Mic
            PulsingMicButton(
                isListening = isListening,
                onClick = onToggleMic
            )

            Text(
                text = voiceStatus ?: stringResource(
                    id = if (isListening) R.string.listening else R.string.tap_to_speak
                ),
                style = MaterialTheme.typography.bodySmall,
                color = if (isListening) MatchRed else FloodlightCyan,
                textAlign = TextAlign.Center
            )

            OutlinedTextField(
                value = guessInput,
                onValueChange = onGuessChange,
                placeholder = {
                    Text(
                        text = stringResource(id = R.string.guess_placeholder),
                        color = DimSlate,
                        style = MaterialTheme.typography.bodyMedium
                    )
                },
                singleLine = true,
                enabled = !isChecking,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { onSubmit() }),
                shape = RoundedCornerShape(16.dp),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = TrophyGold,
                    unfocusedBorderColor = StadiumBorder,
                    focusedTextColor = CrispWhite,
                    unfocusedTextColor = CrispWhite,
                    cursorColor = TrophyGold,
                    focusedContainerColor = StadiumVoid.copy(alpha = 0.78f),
                    unfocusedContainerColor = StadiumVoid.copy(alpha = 0.62f)
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("guess_input")
            )

            BouncyPrimaryButton(
                text = if (isChecking) stringResource(id = R.string.verifying_guess) else stringResource(id = R.string.submit_guess),
                onClick = onSubmit,
                enabled = !isChecking && guessInput.isNotBlank(),
                containerColor = if (isLockedAfter15) TrophyGold else PitchLime,
                contentColor = StadiumVoid,
                modifier = Modifier.fillMaxWidth(),
                testTag = "submit_guess_button"
            )
        }
    }
}

@Composable
fun LoadingStadiumPanel(
    message: String,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        CircularProgressIndicator(
            color = PitchLime,
            trackColor = StadiumSurfaceHigh,
            strokeWidth = 4.dp,
            modifier = Modifier.size(48.dp)
        )
        Spacer(modifier = Modifier.height(16.dp))
        Text(
            text = message,
            style = MaterialTheme.typography.titleMedium,
            color = CrispWhite,
            textAlign = TextAlign.Center
        )
    }
}
