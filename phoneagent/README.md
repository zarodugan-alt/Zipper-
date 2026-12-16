# Zipper Phone Agent (Android 9 prototype)

A separate, non-root Android app module for a personal-use, screen-based phone agent. The existing ZipSlide app is unchanged. The agent uses the Android screen-share consent flow for pixels, an AccessibilityService for exposed UI structure and actions, and a user-supplied OpenAI-compatible vision Chat Completions endpoint.

## Build and install

Build on a machine with Android SDK 36 and a compatible JDK/Gradle environment:

```bash
gradle :phoneagent:assembleDebug
```

APK output:

```text
phoneagent/build/outputs/apk/debug/phoneagent-debug.apk
```

Install on the Android 9 device (API 28) from Android Studio, or with a local Android SDK/ADB:

```bash
adb install -r phoneagent/build/outputs/apk/debug/phoneagent-debug.apk
```

The sandbox checkout currently has no Java runtime or connected Android device, so build/install must be run on a development machine or after a JDK and device are available.

## First run

1. Enter an HTTPS OpenAI-compatible `chat/completions` endpoint, a vision-capable model ID, and your own API key; save settings.
2. Enable **Phone Agent Screen Control** in Android's Accessibility settings.
3. Tap **Share screen** and approve Android's system capture prompt.
4. Enter a task (or use **Speak task**) and tap **Run task**.
5. Stop from the app or the ongoing session notification.

The key is encrypted with an AES-GCM key held by Android Keystore. It is not logged or included in saved UI state. The app disables Android backup. Screen frames and UI snapshots are sent to the configured model endpoint for each decision; frames are kept in memory and are not recorded to disk. Speech input uses the device's configured Android speech-recognition activity, which may have its own provider and privacy terms.

## Current scope / known limitations

- `minSdk 28`; designed for Android 9. No root, Shizuku, or ADB is used by the runtime app.
- Screen capture requires explicit system consent. Secure-window content remains unavailable.
- The first milestone is **screenshot + accessibility snapshot per model step**, not a continuous live audio/video streaming model. It uses a vision-capable OpenAI-compatible Chat Completions API and sends one action request at a time (15-step cap).
- Voice is push-to-talk task transcription through Android's installed recognition service; live microphone streaming and barge-in to the BYOK model are not implemented yet.
- The model must return the documented JSON action format. Unsupported response formats stop the run. The executor limits actions to tap, type, scroll, back, wait, and done.
- Consequential actions are paused for confirmation when the model's target/reason/text includes risk words. Do not treat this heuristic as a complete safety system; watch runs and use test accounts.
- Some apps do not expose useful accessibility information; coordinate fallback is less reliable. App-specific secure screens, system prompts, and password/OTP entry are intentionally not bypassed.
- API keys and screen contents are sensitive. Only use a model endpoint you trust; configure an HTTPS URL and never paste keys into chat or source control.
