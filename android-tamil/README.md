# Tamil Voice (தமிழ் குரல்): offline Tamil speech for Android

A simple Android app that **speaks** and **listens** in Tamil, fully offline, using [sherpa-onnx](https://github.com/k2-fsa/sherpa-onnx).

- **🔊 பேசு (Speak)**: type or paste Tamil text and the app reads it aloud.
- **🎤 கேள் (Listen)**: tap, speak Tamil, then tap **Stop**. The app writes down what you said.
- **🔁 திரும்பச் சொல் (Say it back)**: reads the recognised words aloud.

No internet, account or API key is needed once it is installed.

## Models

| Job | Model | Size | Licence |
|---|---|---|---|
| Listen (speech to text) | [AI4Bharat IndicConformer Tamil](https://huggingface.co/ai4bharat/indicconformer_stt_ta_hybrid_ctc_rnnt_large), NeMo CTC, int8 ([sherpa-onnx export](https://huggingface.co/csndhanasekar/sherpa-onnx-indicconformer-ta-int8)) | 137 MB | MIT |
| Speak (text to speech) | [Piper ta_IN HemaLatha (medium)](https://huggingface.co/Jeyaram-K/piper-tamil-voices), converted for sherpa-onnx by `tools/convert_piper.py` | 64 MB | see the model page |
| Engine | sherpa-onnx 1.12.21 Android AAR | ~25 MB per ABI | Apache-2.0 |

The recogniser makes about 1 mistake in 6 letters on everyday Tamil speech (FLEURS test: 16.7% character error rate, 33.5% word error rate). A clear voice in a quiet room works best.

## Install

The APK is about 220 MB because the models are inside it. It runs on ARM phones and tablets (arm64-v8a and armeabi-v7a) with Android 7.0 or newer. Copy `app-release.apk` to the phone, open it, and allow "install unknown apps" when asked. The first time you tap Listen, allow the microphone. It is signed with the Android debug key, so it is for sideloading, not for the Play Store.

## Build

Needs JDK 17+, the Android SDK (platform 35, build-tools 35), curl and python3.

```bash
cd android-tamil
tools/fetch-models.sh             # sherpa-onnx AAR + Tamil models -> app/libs, app/src/main/assets
echo "sdk.dir=$ANDROID_HOME" > local.properties
./gradlew assembleRelease         # -> app/build/outputs/apk/release/app-release.apk
```

The models and the AAR are not in git, because the speech model is larger than GitHub's 100 MB file limit. `fetch-models.sh` downloads them from Hugging Face. Add `-PwithX86` to the build to include x86_64, for a PC emulator.

## How it works

`MainActivity.kt` is the whole app:

- **Speak**: `OfflineTts` (VITS/Piper) turns text into 22 kHz audio at 0.9× speed, played with `AudioTrack`. Piper needs espeak-ng to turn Tamil letters into sounds; `espeak-ng-data` (Tamil dictionary only) is copied from the APK to app storage on first launch.
- **Listen**: `AudioRecord` captures 16 kHz mono (up to 30 s). On Stop, `OfflineRecognizer` (NeMo CTC) decodes the whole clip.
