# Tamil Voice (தமிழ் குரல்): offline Tamil speech for Android

A simple Android app that **speaks** and **listens** in Tamil, fully offline, using [sherpa-onnx](https://github.com/k2-fsa/sherpa-onnx).

- **🔊 பேசு (Speak)**: type or paste Tamil text and the app reads it aloud.
- **🎤 கேள் (Listen)**: tap, speak Tamil, then tap **Stop**. The app writes down what you said.
- **🔁 திரும்பச் சொல் (Say it back)**: reads the recognised words aloud.

The first launch downloads the Tamil models (about 200 MB). After that no internet, account or API key is needed.

## Models

| Job | Model | Size | Licence |
|---|---|---|---|
| Listen (speech to text) | [AI4Bharat IndicConformer Tamil](https://huggingface.co/ai4bharat/indicconformer_stt_ta_hybrid_ctc_rnnt_large), NeMo CTC, int8 ([sherpa-onnx export](https://huggingface.co/csndhanasekar/sherpa-onnx-indicconformer-ta-int8)) | 137 MB | MIT |
| Speak (text to speech) | [Piper ta_IN HemaLatha (medium)](https://huggingface.co/Jeyaram-K/piper-tamil-voices), prepared for sherpa-onnx on the phone (`ModelDownloader.kt`) | 64 MB | see the model page |
| Engine | sherpa-onnx 1.12.21 Android AAR | ~25 MB per ABI | Apache-2.0 |

The recogniser makes about 1 mistake in 6 letters on everyday Tamil speech (FLEURS test: 16.7% character error rate, 33.5% word error rate). A clear voice in a quiet room works best.

## Install

The APK is about 19 MB. The first time it opens, it downloads the two models (about 200 MB, once; Wi-Fi is best), and resumes if the connection drops. After that it works offline. It runs on ARM phones and tablets (arm64-v8a and armeabi-v7a) with Android 7.0 or newer. Copy `app-release.apk` to the phone, open it, and allow "install unknown apps" when asked. The first time you tap Listen, allow the microphone. Release builds are signed with the key named by `TAMILVOICE_KEYSTORE` (see `app/build.gradle.kts`), or with the debug key when that is not set.

## Build

Needs JDK 17+, the Android SDK (platform 35, build-tools 35), curl and python3.

```bash
cd android-tamil
tools/fetch-models.sh             # sherpa-onnx AAR -> app/libs, espeak-ng data -> app/src/main/assets
echo "sdk.dir=$ANDROID_HOME" > local.properties
./gradlew assembleRelease         # -> app/build/outputs/apk/release/app-release.apk
```

The AAR and espeak data are not in git; `fetch-models.sh` downloads them. The two models are downloaded by the app from Hugging Face on first launch, which keeps the APK small. Add `-PwithX86` to the build to include x86_64, for a PC emulator.

## How it works

`MainActivity.kt` is the app; `ModelDownloader.kt` fetches the models:

- **First launch**: downloads the speech model and the Piper voice, resuming if the connection drops. sherpa-onnx needs some settings inside a Piper model, and ONNX files are protobuf, so these are appended to the end of the file (protobuf merges appended fields). `tokens.txt` is written from the voice's `.onnx.json`.

- **Speak**: `OfflineTts` (VITS/Piper) turns text into 22 kHz audio at 0.9× speed, played with `AudioTrack`. Piper needs espeak-ng to turn Tamil letters into sounds; `espeak-ng-data` (Tamil dictionary only) is copied from the APK to app storage on first launch.
- **Listen**: `AudioRecord` captures 16 kHz mono (up to 30 s). On Stop, `OfflineRecognizer` (NeMo CTC) decodes the whole clip.
