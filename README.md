# PVUL AI MONTAGE

Native Android video-editing application by PVUL, implemented with Kotlin, Jetpack Compose and AndroidX Media3.

> Current Android project: `android-project/`  
> Application ID: `com.pvul.montage`  
> Version: `0.24.0` (versionCode `25`)  
> SDK: compile/target 35, min 26  
> Java/Kotlin target: 17

## Implemented functionality

The detailed feature inventory is maintained in [android-project/README.md](android-project/README.md). It currently documents:

- Importing local video through Android Photo Picker and editing on a timeline.
- Local audio analysis, silence detection and editable cut ranges.
- Non-destructive edit decisions, undo/redo and MP4 export using Media3 Transformer.
- Subtitle editing, live subtitle preview, timing adjustment and SRT export.
- On-device speech-to-text through Vosk for Russian, German, English and Ukrainian.
- Audio mixing, aspect-ratio selection, crop positioning and project/session persistence.
- Scene detection, waveform analysis, Silero VAD and color adjustments.

The label **AI Director / Smart Cut** currently refers to a local heuristic preset; it must not be described as semantic video understanding. See the detailed limitations in the Android project README.

## Build

Open `android-project/` in Android Studio. The Android Gradle project root is that directory, not the repository root.

Before distributing a build, verify the current Gradle wrapper, dependencies, permissions, model-download behavior and release signing configuration. Do not publish a debug APK as a production release.

## Current release-readiness notes

- The Android module declares application ID `com.pvul.montage`, versionName `0.24.0`, versionCode `25`.
- The manifest declares INTERNET and legacy WRITE_EXTERNAL_STORAGE (max SDK 28).
- A release-signed AAB, signing ownership, screenshots, store assets, final privacy policy and Data safety declarations still require separate verification.
- No Google Play publication is performed by this repository documentation update.

## Project documentation

- [Detailed Android feature list and limitations](android-project/README.md)
- [Source code](android-project/)
