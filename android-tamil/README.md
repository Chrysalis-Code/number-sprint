# Tamil Voice (தமிழ் குரல்): Tamil speak and listen for Android

A simple Android app that **speaks** and **listens** in Tamil.

- **🔊 பேசு (Speak)**: type or paste Tamil text and the phone reads it aloud with Google's Tamil voice.
- **🗣 குரல் (Voice)**: switch between the Tamil voices on the phone (male and female; offline and online).
- **🎤 கேள் (Listen)**: tap, speak Tamil, then tap **Stop**. The app writes down what you said, fully offline, with [sherpa-onnx](https://github.com/k2-fsa/sherpa-onnx).
- **🔁 திரும்பச் சொல் (Say it back)**: reads the recognised words aloud.

## Voices and models

| Job | What | Where it runs |
|---|---|---|
| Speak | Google's Tamil voices (Android text-to-speech, "Speech Recognition & Synthesis by Google") | On the phone, offline once the Tamil voice is downloaded. Voices marked "online" need internet. |
| Listen | [AI4Bharat IndicConformer Tamil](https://huggingface.co/ai4bharat/indicconformer_stt_ta_hybrid_ctc_rnnt_large), NeMo CTC int8 ([sherpa-onnx export](https://huggingface.co/csndhanasekar/sherpa-onnx-indicconformer-ta-int8)), MIT, 137 MB | On the phone, offline |
| Engine | sherpa-onnx 1.12.21 Android AAR, Apache-2.0 | |

The recogniser makes about 1 mistake in 6 letters on everyday Tamil speech (FLEURS test: 16.7% character error rate, 33.5% word error rate). A clear voice in a quiet room works best.

Version 1.0–1.1 used an offline Piper voice (ta_IN HemaLatha) through sherpa-onnx. It sounded robotic, so 1.2 uses the phone's Google Tamil voice instead and deletes the old voice files.

## Install

The APK is about 18 MB and runs on ARM phones and tablets with Android 7.0 or newer (tested on a Moto G85 for install). The first time it opens, it downloads the listening model (137 MB, once; Wi-Fi is best) and resumes if the connection drops.

If the phone has no Google Tamil voice, the app shows **Install Tamil voice**: choose Tamil (India) and download it, then come back to the app.

If the installer closes right after "Install anyway", try opening the APK from a different app; on a Moto G85 it installed when opened from WhatsApp but not from Files by Google.

Release builds are signed with the key named by `TAMILVOICE_KEYSTORE` (see `app/build.gradle.kts`), or with the debug key when that is not set. An update must be signed with the same key as the installed app.

## Build

Needs JDK 17+, the Android SDK (platform 35, build-tools 35) and curl.

```bash
cd android-tamil
tools/fetch-models.sh             # sherpa-onnx AAR -> app/libs
echo "sdk.dir=$ANDROID_HOME" > local.properties
./gradlew assembleRelease         # -> app/build/outputs/apk/release/app-release.apk
```

Add `-PwithX86` to include x86_64, for a PC emulator.

## How it works

- `MainActivity.kt`: the screen. **Speak** uses Android `TextToSpeech` with the Google engine and the `ta-IN` locale, best-quality voice first, at 0.9× speed. **Listen** records 16 kHz mono with `AudioRecord` (up to 30 s); on Stop, sherpa-onnx `OfflineRecognizer` (NeMo CTC) decodes the clip.
- `ModelDownloader.kt`: downloads the listening model from Hugging Face on first launch, resuming with HTTP Range requests.
