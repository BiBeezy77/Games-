package com.example

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.data.ScreenRoute
import com.example.data.configureAppCheck
import com.example.ui.PitchGuessViewModel
import com.example.ui.screens.CareerPathScreen
import com.example.ui.screens.HomeScreen
import com.example.ui.screens.FifteenQuestionsScreen
import com.example.ui.theme.PitchGuessTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // STEP 1: Configure Firebase App Check with launch intent before any UI or Firebase operations
        configureAppCheck(this, intent)

        // STEP 2: Enable full-bleed dark edge-to-edge stadium canvas
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
        )

        setContent {
            PitchGuessTheme {
                val viewModel: PitchGuessViewModel = viewModel()
                val currentScreen by viewModel.currentScreen.collectAsStateWithLifecycle()
                val selectedDifficulty by viewModel.selectedDifficulty.collectAsStateWithLifecycle()
                val stats by viewModel.stats.collectAsStateWithLifecycle()
                val recentPlayersCount by viewModel.recentPlayersCount.collectAsStateWithLifecycle()
                val isMuted by viewModel.isMuted.collectAsStateWithLifecycle()
                val fifteenState by viewModel.fifteenState.collectAsStateWithLifecycle()
                val careerState by viewModel.careerState.collectAsStateWithLifecycle()

                AnimatedContent(
                    targetState = currentScreen,
                    transitionSpec = {
                        (fadeIn(tween(240)) + slideInHorizontally { it / 12 }) togetherWith
                            (fadeOut(tween(180)) + slideOutHorizontally { -it / 12 })
                    },
                    label = "screen_nav"
                ) { screen ->
                    when (screen) {
                        ScreenRoute.HOME -> HomeScreen(
                            selectedDifficulty = selectedDifficulty,
                            stats = stats,
                            recentPlayersCount = recentPlayersCount,
                            isMuted = isMuted,
                            onToggleMute = viewModel::toggleMute,
                            onRefreshPlayerPool = viewModel::refreshPlayerPool,
                            onSelectDifficulty = viewModel::selectDifficulty,
                            onStartMode = viewModel::startMode,
                            onPlayTap = viewModel::playTapSound
                        )

                        ScreenRoute.FIFTEEN_QUESTIONS -> FifteenQuestionsScreen(
                            state = fifteenState,
                            onBack = viewModel::navigateHome,
                            onRestart = viewModel::startNewFifteenRound,
                            onSwitchMode = viewModel::switchMode,
                            onQuestionInputChange = viewModel::updateQuestionInput,
                            onAskQuestion = viewModel::askQuestion,
                            onGuessInputChange = viewModel::updateFifteenGuessInput,
                            onSubmitGuess = viewModel::submitFifteenGuess,
                            onToggleManualGuess = viewModel::setFifteenManualGuessOpen,
                            onVoiceListeningChanged = viewModel::setFifteenVoiceListening,
                            onVoiceStatusChanged = viewModel::setFifteenVoiceStatus,
                            onRetryPortrait = viewModel::retryFifteenPortrait
                        )

                        ScreenRoute.CAREER_PATH -> CareerPathScreen(
                            state = careerState,
                            onBack = viewModel::navigateHome,
                            onRestart = viewModel::startNewCareerRound,
                            onSwitchMode = viewModel::switchMode,
                            onRevealNextClub = viewModel::revealNextClub,
                            onRevealHint = viewModel::revealCareerHint,
                            onGuessInputChange = viewModel::updateCareerGuessInput,
                            onSubmitGuess = viewModel::submitCareerGuess,
                            onVoiceListeningChanged = viewModel::setCareerVoiceListening,
                            onVoiceStatusChanged = viewModel::setCareerVoiceStatus,
                            onRetryPortrait = viewModel::retryCareerPortrait
                        )
                    }
                }
            }
        }
    }
}
