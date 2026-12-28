# WTM Android — prototype 0.1

Native Android application (Kotlin, standard Android UI). Minimum Android 8.0, target SDK 35.

## What it does
- Fetches public news headlines from the GDELT DOC API.
- Shows a simple experimental news-keyword indicator and a region filter.
- Opens the original publication when a card is tapped.

## Important limitations
- The indicator is a rough count of keyword-matched headlines in one news sample. It is not a geopolitical forecast, a probability of conflict, or a measure of real-world military capability.
- Region assignment is heuristic and may be wrong.
- The first build does not include an on-device language model. AI summaries are a later stage, after evaluating model size, speed, battery use, and privacy.
- The app uses public reporting only; it does not track units, precise military positions, or tactical movements.

## Build without a computer
1. Create a GitHub repository from the Android project files.
2. Open the repository's Actions tab and run `Build WTM APK` (or push to `main`).
3. Download the `WTM-debug-apk` artifact from the completed workflow, extract it, and install the APK. Android will ask for permission to install from that source.

## Build locally
Requires JDK 17, Android SDK 35, and Gradle 8.9:

```bash
gradle assembleDebug
```

APK output: `app/build/outputs/apk/debug/app-debug.apk`.
