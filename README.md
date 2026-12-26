# PitchGuess

An Android football player guessing game built with Kotlin, Jetpack Compose, Material 3, Firebase AI Logic, and live Wikipedia / TheSportsDB data.

## Download APK

- **[Download PitchGuess-debug.apk](./releases/PitchGuess-debug.apk)** (~30 MB, Android 7.0+ / API 24+)

## Game Modes

- **Guess the Hero:** Ask up to 15 Yes/No questions powered by live player profiles, then guess by voice or text (with typo and nickname tolerance).
- **Career Path:** Guess the footballer from their chronological senior club transfer timeline with optional hints and 3 lives.
- **Difficulty Levels:** Rookie, Pro, and Legend, with randomized draws across regions, positions, eras, and surname initials.

## Build From Source

1. Open the project in Android Studio.
2. Configure Firebase AI Logic (`app/google-services.json` and `firebase_applet_config.xml`) for your own Firebase project if rebuilding outside AI Studio.
3. Run `./gradlew :app:assembleDebug`.
