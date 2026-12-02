# Tamil Voice (தமிழ் குரல்): Tamil speak and listen for Android

A simple Android app that **speaks** and **listens** in Tamil, entirely on the phone with [sherpa-onnx](https://github.com/k2-fsa/sherpa-onnx).

- **🔊 பேசு (Speak)**: type or paste Tamil text and the app reads it aloud in a natural voice ("Geetha").
- **🎤 கேள் (Listen)**: tap, speak Tamil, then tap **Stop**. The app writes down what you said.
- **🔁 திரும்பச் சொல் (Say it back)**: reads the recognised words aloud.

The first launch downloads the models (about 230 MB). After that no internet, account or API key is needed.

## Voices and models

| Job | Model | Where it comes from | Licence |
|---|---|---|---|
| Speak | [Pocket TTS Tamil, int4 ONNX](https://huggingface.co/prasadvittaldev/pocket-tts-tamil-onnx-int4) (Kyutai [Pocket TTS](https://huggingface.co/kyutai/pocket-tts), 89M parameters, adapted for Tamil by Prasad Vittaldev), voice cloned from its `sample_geetha.wav` | 4 graphs downloaded on first launch (90 MB); the voice encoder, tokenizer and voice clip ship in the APK (21 MB) | CC-BY-4.0 |
| Listen | [AI4Bharat IndicConformer Tamil](https://huggingface.co/ai4bharat/indicconformer_stt_ta_hybrid_ctc_rnnt_large), NeMo CTC int8 ([sherpa-onnx export](https://huggingface.co/csndhanasekar/sherpa-onnx-indicconformer-ta-int8)) | downloaded on first launch (137 MB) | MIT |
| Engine | sherpa-onnx (commit `97b519a`) with ONNX Runtime 1.28.0 | built from source by `tools/build-sherpa-android.sh` | Apache-2.0 / MIT |

**How the voice was chosen.** Samples of eight Tamil voices were compared by ear: Piper (HemaLatha; Rasa female), Indic Tiny TTS (female, male), Pocket TTS (Geetha), AI4Bharat Indic Parler-TTS (Kavitha, Jaya) and AI4Bharat IndicF5. IndicF5 sounded best but is 1.4 GB and takes 1–2 minutes per sentence on a 4-core computer, so it cannot run on a phone. Pocket TTS "Geetha" was the best voice that can.

**Two fixes were needed to run this Tamil model in sherpa-onnx:**

1. *Start vector before the voice.* The model's `bundle.json` sets `insert_bos_before_voice`, which sherpa-onnx's Pocket code does not do, and without it the speech was unintelligible. `tools/add_bos.py` adds the vector to the voice encoder's ONNX graph, in front of its output, which sherpa-onnx feeds straight into the language model. A speech recogniser then understood the output almost word for word.
2. *Text the model can spell.* The Tamil vocabulary has Tamil letters, "," and ".", and no byte fallback, so any other character becomes zero tokens and the model fails. The app turns `! ? ; :` into "." and drops other characters (digits and English words are not spoken; write them in Tamil).

The recogniser makes about 1 mistake in 6 letters on everyday Tamil speech (FLEURS test: 16.7% character error rate). A clear voice in a quiet room works best.

**Speed.** On a 4-core x86 computer the voice runs slightly faster than real time on 2 threads. On a phone, expect around real time: each sentence is made before it plays (sherpa-onnx's Pocket code returns a whole sentence), and the next sentence is made while the current one plays.

## Install

The APK is about 37 MB and runs on ARM phones and tablets (arm64-v8a, armeabi-v7a) with Android 7.0 or newer; it installs on a Moto G85. The first time it opens, it downloads the models (about 230 MB, once; Wi-Fi is best) and resumes if the connection drops.

If the installer closes right after "Install anyway", try opening the APK from a different app; on a Moto G85 it installed when opened from WhatsApp but not from Files by Google.

Release builds are signed with the key named by `TAMILVOICE_KEYSTORE` (see `app/build.gradle.kts`), or with the debug key when that is not set. An update must be signed with the same key as the installed app.

## Build

Needs JDK 17+, the Android SDK (platform 35, build-tools 35, cmdline-tools), git, curl, make and python3.

```bash
cd android-tamil
ANDROID_HOME=/path/to/sdk tools/build-sherpa-android.sh   # sherpa-onnx + ONNX Runtime -> app/src/main/jniLibs (about 15 min)
tools/prepare-pocket.sh                                    # voice encoder, tokenizer, voice clip -> app/src/main/assets/pocket
echo "sdk.dir=$ANDROID_HOME" > local.properties
./gradlew assembleRelease                                  # -> app/build/outputs/apk/release/app-release.apk
```

`build-sherpa-android.sh` installs the NDK and CMake with `sdkmanager`, clones sherpa-onnx and its dependencies with git at pinned versions, and uses Microsoft's ONNX Runtime AAR from Maven Central, so it needs no GitHub release downloads. Set `ABIS=x86_64` (and build with `-PwithX86`) for a PC emulator.

The Kotlin API in `app/src/main/java/com/k2fsa/sherpa/onnx` is copied unchanged from the same sherpa-onnx commit; it must match the native library.

## How it works

- `MainActivity.kt`: the screen. **Speak** cleans the text, splits it into sentences and calls sherpa-onnx `OfflineTts.generateWithConfigAndCallback` with the Geetha clip as the reference voice; audio streams into an `AudioTrack`. **Listen** records 16 kHz mono with `AudioRecord` (up to 30 s); on Stop, `OfflineRecognizer` (NeMo CTC) decodes the clip.
- `ModelDownloader.kt`: downloads the models from Hugging Face on first launch (resuming with HTTP Range requests) and copies the bundled Pocket files out of the APK.

## Version history

- 1.3: natural "Geetha" voice (Pocket TTS) on the phone; sherpa-onnx built from source.
- 1.2: the phone's Google Tamil voice (robotic).
- 1.1: 19 MB APK that downloads models on first launch.
- 1.0: Piper HemaLatha voice (robotic), 220 MB APK.
