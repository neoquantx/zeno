# Zeno (PrivateAssistance)

A privacy-first, on-device Android voice assistant written in Kotlin with Jetpack Compose, Android `VoiceInteractionService`, Accessibility-based UI automation, and local ONNX wake-word detection.

## Highlights

- **On-device & private by default**: Requests no `INTERNET` permission in [`AndroidManifest.xml`](app/src/main/AndroidManifest.xml) and disables cloud/device backups (`allowBackup="false"` via [`backup_rules.xml`](app/src/main/res/xml/backup_rules.xml) and [`data_extraction_rules.xml`](app/src/main/res/xml/data_extraction_rules.xml)).
- **Always-on local wake word (`"Hey Zeno"`)**: [`WakeWordService`](app/src/main/java/com/example/privateassistance/wakeword/WakeWordService.kt) streams 80 ms audio chunks through local openWakeWord ONNX models (`melspectrogram.onnx`, `embedding_model.onnx`, `zeno.onnx`) via ONNX Runtime without storing or sending audio.
- **Voice assistant & intent brain**: [`ZenoBrain`](app/src/main/java/com/example/privateassistance/assistant/ZenoBrain.kt), `CommandParser`, `DeviceActions`, `ContactResolver`, and `AppCatalog` handle commands, follow-ups, and locally learned aliases/actions.
- **Accessibility phone control with confirmation gates**: [`ZenoControlService`](app/src/main/java/com/example/privateassistance/control/ZenoControlService.kt) reads screen hierarchies only on command, skips password fields, and requires user confirmation before risky actions.
- **Jetpack Compose HUD**: [`ZenoApp`](app/src/main/java/com/example/privateassistance/ui/ZenoApp.kt) provides onboarding, Core HUD, history, wake-word, privacy, and settings screens.

## Repository Structure

```text
app/src/main/java/com/example/privateassistance/
├── assistant/   # Command parsing, brain state machine, contacts, app routes
├── control/     # Accessibility screen reader, element matching, step planner
├── data/        # Local SharedPreferences / repository stores
├── system/      # System status checks & notification listener integration
├── ui/          # Jetpack Compose HUD, overlay, onboarding, settings screens
└── wakeword/    # Foreground microphone service & ONNX wake-word pipeline
app/src/main/assets/wakeword/   # melspectrogram.onnx, embedding_model.onnx, zeno.onnx
app/src/test/                   # JVM unit tests & synthetic wake-word fixtures
tools/                          # Local macOS wake-word training & reference scripts
```

## Build & Test

Requirements: Android SDK (`compileSdk 37`, `minSdk 24`, `arm64-v8a` target ABI), JDK 17+ (Gradle daemon configured for JDK 22 in `gradle/gradle-daemon-jvm.properties`).

```bash
# Run JVM unit tests (uses desktop onnxruntime-jvm on host)
./gradlew :app:testDebugUnitTest

# Build debug / release APKs
./gradlew :app:assembleDebug
./gradlew :app:assembleRelease
```

### Wake-Word Reference & Local Training Tools

The [`tools/`](tools) scripts support regenerating openWakeWord test fixtures and training the `"Hey Zeno"` classifier head locally:

- [`tools/wakeword_reference.py`](tools/wakeword_reference.py): Exports reference streaming scores and embeddings for unit test WAV fixtures.
- [`tools/train_wakeword_local.py`](tools/train_wakeword_local.py): Generates multi-voice positive/negative audio clips locally using macOS `say` and retrains the classifier head.
