# Android offline text translation

`new TranslationEngine(context)` selects the Tencent Hy-MT backend. Construct it
once, call `translate(text, sourceCode, targetCode)` on a worker thread, and call
`close()` when finished. The first translation loads the model. The same
instance reuses the weights, but starts each translation with empty conversation
state. It does not use a network, require an Internet permission, or perform
source-language detection.

## Provision the official GGUF

[Tencent's HY-MT documentation](https://github.com/Tencent-Hunyuan/Hy-MT#prompts)
describes the model. The fetcher defaults to Tencent's
[ModelScope GGUF repository](https://modelscope.cn/models/Tencent-Hunyuan/HY-MT1.5-1.8B-GGUF);
`--source huggingface` selects its [Hugging Face repository](https://huggingface.co/tencent/HY-MT1.5-1.8B-GGUF).
From the Android project directory:

```sh
python3 scripts/fetch-translation-model.py --metadata-only
python3 scripts/fetch-translation-model.py --source modelscope \
  --revision acac2122e32c8d7e6221fb135f918f6e6c87ce49 \
  --filename HY-MT1.5-1.8B-Q4_K_M.gguf
python3 scripts/fetch-modelscope-reference.py --only hy-mt1-license
```

By default the fetcher selects the smallest single-file official 2-bit or
higher GGUF (or the sole official GGUF if its filename omits the quantization).
Use `--filename` to override the quantization or `--revision` to reproduce a
specific commit. The fetcher prints the exact upstream file, size, commit URL,
and SHA-256, verifies the download, and publishes it under a stable filename.
The APK's reported 1.25-bit build is not assumed to be available in this repo.

- Host: `models/translation/hy-mt1.5-1.8b.gguf`
- Model-pack member: `translation/hy-mt1.5-1.8b.gguf`
- Android: `new File(context.getFilesDir(), "models/translation/hy-mt1.5-1.8b.gguf")`

The Android APK packages the engine only. The refreshed `dist/linglink-offline-models.zip`
includes Tencent's **HY-MT1.5-1.8B-Q4_K_M.gguf** (1,133,080,512 bytes), verified
against publisher SHA-256 `4383ac0c3c8e476de98ff979c2a3f069f8c4fb385e7860cf2d28da896cc477c7`.
The expanded ZIP additionally includes Hy-MT1.5 1.25-bit, Hy-MT2 Q4_K_M and
Hy-MT2 1.25-bit. Choose among installed backends in the app's offline models section.
The default remains Hy-MT1.5 Q4_K_M. Hy-MT2 uses its own prompt and starts generation
from the assistant turn, as does Hy-MT1.5 1.25-bit. Marian and Wren checkpoints
remain in the reference archive.

## Build and package the native engine

```sh
bash scripts/fetch-translation-build.sh android
```

The script fetches and verifies llama.cpp commit
`1e411d8f5a1e23525fa3265dfb4bd76265465397` and applies an in-memory GGUF reader
compatibility patch for the two published Tencent Stride16 variants. Their
weight files are unchanged. The script uses CMake/Ninja and Android NDK
`29.0.13846066` (or `ANDROID_NDK_ROOT`) and builds for API 24,
`arm64-v8a`, baseline ARMv8-A, CPU-only, and 16 KiB ELF load segments. It outputs
`app/src/main/jniLibs/arm64-v8a/liblinglink_offline_translation.so`. Usual Gradle
`jniLibs` packaging picks it up with no Gradle change or separate `libc++_shared.so`
required. The `.so` is ignored by Git; build it before assembling an APK on a
clean checkout. Keep `com.linglink.offline.TranslationEngine` and its native
method names if enabling R8 minification. llama.cpp is [MIT-licensed](https://github.com/ggml-org/llama.cpp/blob/1e411d8f5a1e23525fa3265dfb4bd76265465397/LICENSE).

Host smoke test:

```sh
bash scripts/fetch-translation-build.sh host
app/src/main/cpp/build/host-stq/translation_smoke \
  models/translation/hy-mt1.5-1.8b.gguf \
  $'将以下文本翻译为英语，注意只需要输出翻译后的结果，不要额外解释：\n\n你好，欢迎来到北京。' \
  $'Translate the following segment into Japanese, without additional explanation.\n\nThe train leaves at eight.'
```

For the alternatives, pass `--assistant` before the GGUF path and use the selected
model's prompt format.

The host build passed missing-model handling and consecutive inference on
the official Q4_K_M GGUF. The Android binary was checked for JNI exports,
AArch64 ELF format, and 16 KiB load segments. The same official weights passed
Chinese-to-English and English-to-Chinese smoke tests on an ARM64 Android
API 31 phone after importing the full ZIP. This is a functional check, not a
translation quality or latency benchmark.

## Languages and limits

Tencent lists 38 language varieties: `zh en fr pt es ja tr ru ar ko th it de vi
ms id tl hi zh-Hant pl cs nl km my fa gu ur te mr he bn ta uk bo kk mn ug yue`.
`TranslationEngine.supportedLanguages()` exposes the canonical codes. The
engine accepts common regional forms and maps Traditional Chinese aliases to
`zh-Hant`. Use `zh` for Simplified Chinese and `yue` for Cantonese.

The engine uses Tencent's model-specific translation instructions and the
embedded GGUF chat template. It uses a 4,096-token
context, with up to 2,048 input tokens including the template and up to 2,048
generated tokens. Split long text into segments; over-limit calls fail instead
of silently truncating. Model RAM, quality, and latency depend on the selected
quantization and hardware.

## Optional ML Kit fallback

The fallback is opt-in. A build that uses it must add
`implementation 'com.google.mlkit:translate:17.0.3'` from Google's Maven
repository and allow `android.permission.INTERNET` during first provisioning
(the offline app's manifest currently removes that permission). No dependency
or permission is needed in the Hy-MT-only build.

Construct `TranslationEngine.mlKitFallback(context)` and expose
`provisionMlKit(sourceCode, targetCode)` as a separate user action on a worker
thread. That action waits for ML Kit to download the required models over Wi-Fi.
`translate(...)` itself does not request downloads. The fallback uses Google's
own translation models in ML Kit's private storage, not files that can be copied
into a Hy-MT pack. Fresh installs or cleared app data require another provision;
language coverage and quality differ from Hy-MT. The fallback rejects language
codes that ML Kit would collapse to a different variety. If enabling R8, keep
the reflectively called ML Kit Translate, `DownloadConditions`, and Google
Play Services Tasks entry points.
