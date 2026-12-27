# MAYA JARVIS — Native Android project

इस project में आपका original `index.html` बिना layout/CSS redesign के assets में रखा गया है। Android APK इसे WebView में खोलता है। Floating Maya के लिए उसी HTML के original inline SVG character को overlay asset में reuse किया गया है।

## Features
- Original MAYA HTML interface bundled at `app/src/main/assets/index.html`.
- Native Android `SpeechRecognizer` (Hindi `hi-IN`) instead of depending on WebView browser speech recognition.
- Foreground microphone service with persistent notification and Stop action.
- Wake phrase: Hey Maya / Hi Maya / Hello Maya / हे माया / माया सुनो.
- App launch by voice for installed launcher apps; YouTube and WhatsApp aliases included.
- Draggable floating Maya character overlay; user must grant Display over other apps.
- Minimum Android 8 (API 26), target API 35.

## Build on GitHub Actions (phone-only workflow)
1. Create a GitHub repository and upload/push this project.
2. Open Actions → Build MAYA JARVIS APK → Run workflow.
3. Download artifact `MAYA-JARVIS-APK` and install `app-debug.apk`.

## Build in Termux (if Android SDK/Gradle are installed)
```bash
cd ~/MAYA-JARVIS-Android
./gradlew assembleDebug
```
This archive does not include Android SDK or a Gradle wrapper JAR; GitHub Actions installs Gradle and Android SDK.

## First-run setup
1. Install and open MAYA JARVIS.
2. Allow Microphone permission.
3. Allow Notifications (Android 13+).
4. Allow Display over other apps for the floating Maya character.
5. Tap the original microphone button once to start background listening. A persistent notification appears; use its Stop action to stop listening. Floating character has its own notification; use Hide character to remove it.
6. Say “Hey Maya, YouTube kholo” or “Hey Maya, WhatsApp kholo”. For other installed apps, say their launcher name plus “open/khol”.

## Android restrictions / important notes
- Android 12+ restricts starting microphone foreground services from the background. Start listening while the app is visible by tapping its mic button. The persistent notification is required.
- Screen lock and OEM battery-management policies can stop microphone recognition; uninterrupted listening while locked is not guaranteed on every phone. Disable battery optimization for MAYA if your device offers that option.
- Android speech recognition language/service availability depends on the installed Google speech services and internet/offline language packs.
- The app does not secretly record audio. Recognition is enabled only after the user taps the mic and grants permission.
- Floating overlay is optional and requires explicit special permission. Some lock screens hide overlays.
- Generic installed-app discovery is limited to apps exposed by Android launcher package visibility. Work profiles/private spaces may be hidden.
- This source project is not a signed release APK. A debug APK can be built by GitHub Actions; signing is required for Play Store release.
