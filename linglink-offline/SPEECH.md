# Offline speech on Android

The app's speech engine uses the public CPU Sherpa-ONNX Android AAR and public ONNX models. It does not use a system speech service, a network endpoint, or binaries or models extracted from another app.

## Download and verify

From the project directory, with Python 3 and curl:

```sh
python3 scripts/fetch-speech.py
python3 scripts/fetch-speech.py --verify
```

Add `--extras` to either command for the two optional English models. Add `--cache-dir <path>` on a download to retain or reuse SHA-256-checked original archives. The fetcher pins the release URLs and archive hashes, extracts only selected files, and writes a per-file checksum receipt into each installed pack. Each pack is only published after it verifies. Existing packs are rechecked rather than overwritten; if a pack is corrupt, move it aside and rerun the download.

Add `--vad` for the [public Silero VAD checkpoint](https://github.com/k2-fsa/sherpa-onnx/releases/tag/asr-models)
([Silero source and MIT license](https://github.com/snakers4/silero-vad)). The app uses it for pause-based
segmenting, not speech recognition itself. Microphone samples are transcribed on a separate worker while
capture continues; optional Android audio effects are device-dependent and do not run the original LocalVQE model.

- Runtime: [Sherpa-ONNX Android AAR v1.13.8](https://github.com/k2-fsa/sherpa-onnx/releases/download/v1.13.8/sherpa-onnx-1.13.8.aar), 50,129,134 bytes. This release has both Supertonic 3 and the embedded eSpeak frontend for Piper and Mimic3; Sherpa 2.x removed that frontend. [Runtime license](https://github.com/k2-fsa/sherpa-onnx/blob/v1.13.8/LICENSE).
- Default ASR: [SenseVoice int8, 2024-07-17](https://github.com/k2-fsa/sherpa-onnx/releases/download/asr-models/sherpa-onnx-sense-voice-zh-en-ja-ko-yue-int8-2024-07-17.tar.bz2), 163,002,883 download bytes. Automatic language selection covers Mandarin, English, Cantonese, Japanese and Korean, with inverse text normalization. See the [Sherpa model docs](https://k2-fsa.github.io/sherpa/onnx/sense-voice/pretrained.html) and the [original model project](https://github.com/FunAudioLLM/SenseVoice).
- Default TTS: [MeloTTS Chinese + English](https://github.com/k2-fsa/sherpa-onnx/releases/download/tts-models/vits-melo-tts-zh_en.tar.bz2), 167,006,755 download bytes. It is one bilingual VITS voice, including mixed Chinese–English text. The archive's `model.int8.onnx` entry is a 133-byte Git LFS pointer, so the fetcher selects the real `model.onnx` rather than passing the pointer to ONNX Runtime. The model's README and license are retained. See [Sherpa's model docs](https://k2-fsa.github.io/sherpa/onnx/tts/pretrained_models/vits.html#vits-melo-tts-zh-en-chinese-english-1-speaker) and the [original model project](https://github.com/myshell-ai/MeloTTS).
- Optional ASR: [Whisper tiny.en](https://github.com/k2-fsa/sherpa-onnx/releases/download/asr-models/sherpa-onnx-whisper-tiny.en.tar.bz2), 118,071,777 download bytes. Only the int8 encoder/decoder are installed. This pack is English-only.
- Optional TTS: [Piper Lessac low int8](https://github.com/k2-fsa/sherpa-onnx/releases/download/tts-models/vits-piper-en_US-lessac-low-int8.tar.bz2), 21,070,568 download bytes. Includes phonemizer data and the upstream model card. This pack is English-only.

The installed base speech tree is about 399 MiB. The optional English packs add
about 135 MiB under `models/speech/extras`. The expanded ZIP maps them into the
selectable ASR and TTS paths alongside Paraformer, Zipformer-CTC, Qwen3-ASR,
and Kokoro. Extended TTS archives include one shared copy of the eSpeak data;
model pack v2 accepts its `voices/!v` directory while preserving the general
path restrictions.

## Android integration

Speech uses `app/libs/sherpa-onnx-1.13.8.aar` and Kotlin stdlib. The AAR includes
ONNX Runtime with Sherpa JNI for `arm64-v8a`, `armeabi-v7a`, `x86`, and `x86_64`.
The separate Java/JNI bindings for PaddleOCR link against the same ONNX Runtime,
not a second copy. The current app builds only for `arm64-v8a`.

The engine requires this tree under `context.getFilesDir()`:

```text
models/speech/
  sherpa-onnx-sense-voice-zh-en-ja-ko-yue-int8-2024-07-17/
    model.int8.onnx
    tokens.txt
  vits-melo-tts-zh_en/
    model.onnx
    tokens.txt
    lexicon.txt
    phone.fst
    date.fst
    number.fst
    new_heteronym.fst
```

For the app's model ZIP, preserve `speech/<pack>/<file>` relative to the ZIP root. If packaging models as APK assets instead, place the same tree under `assets/models/speech` and have the app copy it to `filesDir/models/speech` before calling inference. Keep the copy on a worker; publish the extracted pack only after the files are complete. Close and recreate the engine after replacing models because it caches native sessions. README, license, checksum receipts, and test samples are not required for inference.

`new SpeechEngine(context)` only resolves the path. On a worker thread, pass normalized 16 kHz mono float PCM to `transcribe(samples)`; it decodes a complete utterance, not a stream. `speak(text, language)` selects the voice for the actual language and blocks through Android `AudioTrack` playback. `stop()` is safe to call from the UI; it cancels active playback or discards synthesis output that is already underway. If the UI has only queued the job and it has not entered `speak` yet, cancel the job at the caller. Call `close()` on a worker when finished. Model selection and verification for the complete TTS archive are documented in [TTS-LANGUAGE-PACKS.md](TTS-LANGUAGE-PACKS.md).

## Verification

The Android Java source compiled against SDK 36, the downloaded AAR, and Kotlin stdlib with `javac -Xlint:all -Werror`. `fetch-speech.py --extras --verify` passed with the installed runtime and all four packs.

The [matching Sherpa v1.12.20 macOS CLI](https://github.com/k2-fsa/sherpa-onnx/releases/download/v1.12.20/sherpa-onnx-v1.12.20-osx-universal2-shared.tar.bz2) transcribed the five bundled SenseVoice samples with appropriate language IDs, and produced non-silent 44.1 kHz mono files from Chinese, English, and mixed-language MeloTTS text. Whisper transcribed its bundled English clip, and Piper produced non-silent 16 kHz mono speech. These smoke tests validate model files and inference settings; they do not exercise Android JNI loading, audio routing, or playback cancellation on a device.
