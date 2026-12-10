# linglink-offline Android

这是根据离线使用场景独立实现的 Android 应用。它使用新的包名
`com.linglink.offline`，不会覆盖原 App。没有使用原 APK 中的代码、账号接口、
私有推理库、品牌素材或受保护的模型分发接口。

## 安装和使用

1. 在 Android 7.0 或更新的 **ARM64** 设备上安装 `dist/linglink-offline-arm64.apk`。
2. 将 `dist/linglink-offline-models-expanded.zip`（约 7.71 GB，含可选模型）或 `dist/linglink-offline-models-all-tts.zip`
   （约 4.55 GB，仅默认模型和全量朗读）复制到手机。在应用里点
   「导入模型包 ZIP」，选中该文件，不用手动解压。导入时逐个校验 SHA-256，
   新包完整导入后再替换旧包。手机需预留 ZIP 和解包文件的空间（另有旧包时还需同时保留它）。
   旧的 `dist/linglink-offline-models.zip` 仍可导入，只包含普通话、繁体中文和英语朗读。
3. 「录音转写」使用麦克风，每次最多录 60 秒；再次点击开始本机识别。支持普通话、
   粤语、英语、日语、韩语。「图片识字」按选定源语言匹配内置 OCR，
   支持汉字、日文、韩文、天城文和拉丁字母，不需要导入额外 OCR 包。
4. 「朗读」按源语言读输入，或按译文实际的目标语言读译文。完整 ZIP 覆盖翻译菜单的
   38 个语言选项；缺少对应语音时会提示，不会用其他语言朗读。
5. 选好源语言和目标语言，点「开始翻译」。这两种 ZIP 都包含翻译权重；使用 38 种朗读
   需更新 APK 并导入完整 ZIP。
6. 导入扩展包后，在「离线模型」里可以选择转写、文字翻译、朗读、OCR 的后端。
   默认后端不变。勾选「按停顿分段转写」后，Silero VAD 会按停顿切句，在录音时逐段显示
   识别结果；也可勾选同时翻译。它不是逐字流式，也不会在录音时自动播放译文。

安装包没有 `INTERNET` 权限。录音、图片及输入文本由本机处理。
安装包是本地签名的调试构建，不是原应用或应用商店版本。

## 已下载的模型和覆盖范围

- 转写使用 SenseVoice int8；朗读使用 MeloTTS、Supertonic 3 INT8 以及 Piper、
  Mimic3 和 MMS 的公开权重。版本、授权及增补方式见 [TTS-LANGUAGE-PACKS.md](TTS-LANGUAGE-PACKS.md)。
- 内置 OCR：Google Maven `com.google.mlkit:text-recognition*` 的 bundled 16.0.1
  版本（Latin、中文、日文、韩文、天城文）。它不是原 App 引用的 PP-OCRv6。
- 另行保存的 Whisper tiny.en 和 Piper 英文权重位于 `models/speech/extras/`，
  不作为默认模型；扩展语音会共用其中的 eSpeak 数据。见 [SPEECH.md](SPEECH.md)。
- 其他原 App 涉及的公开模型候选和下载状态见 [REFERENCE.md](REFERENCE.md)。
- 离线文字翻译：新版 ZIP 含腾讯官方 **Hy-MT1.5-1.8B Q4_K_M**。这不是原 APK
  引用的 Hy-MT1.5 1.25-bit 文件，来源与校验见 [TRANSLATION.md](TRANSLATION.md)。
- 扩展包可选后端：Paraformer（中文）、Zipformer CTC（中文）、Whisper tiny.en（英语）、
  Qwen3-ASR；Hy-MT1.5 1.25-bit 与 Hy-MT2 的两种量化；Kokoro v1.0 / v1.1、
  Piper Lessac；PaddleOCR PP-OCRv6 + LCNet 文档方向检测。备选音色不支持所有 38 种语言，
  不兼容时应用会提示切回默认语音。Silero VAD 采用公开权重；系统降噪和回声抑制
  取决于设备自身支持，不是原 App 的 LocalVQE 推理。

这不是原 App 的完整复刻：不包括账号、云端服务、实时同传、会议摘要或原 App 的
全部可下载模型。公开模型与原版本的行为、精度或授权范围不一定相同。

## 重新构建

使用 Python 3.11+、JDK 17+、Android SDK Platform 36、Build Tools 36.1.0，
以及 Android NDK 29、CMake、Ninja。设置 `JAVA_HOME` 和 `ANDROID_HOME` 后执行：

```sh
python3 scripts/fetch-speech.py --extras --vad
python3 scripts/fetch-sherpa-mirror.py --tts
python3 scripts/fetch-translation-model.py --source modelscope
python3 scripts/fetch-modelscope-reference.py --only hy-mt1-license
bash scripts/fetch-translation-build.sh android
python3 scripts/build-paddle-runtime.py
python3 scripts/build-sdk.py
python3 scripts/make-model-pack.py --tts all --output dist/linglink-offline-models-all-tts.zip
```

也可以用 `python3 scripts/fetch-translation-model.py --source huggingface` 从腾讯
的 Hugging Face 仓库下载。如果已有兼容的 Hy-MT1.5 GGUF，
放到 `models/translation/hy-mt1.5-1.8b.gguf` 后重新生成并导入 ZIP。
把语音与翻译放在同一个包里，避免替换安装时遗漏其中一组。
不需要所有语音时，可重复传 `--tts <语言代码>` 生成选配包；完全不传 `--tts` 则生成旧格式基础包。
制作扩展包请先按 [REFERENCE.md](REFERENCE.md) 下载补充模型，再执行
`python3 scripts/make-model-pack.py --tts all --extra all --output dist/linglink-offline-models-expanded.zip`。
也可以重复传 `--extra <后端名>` 只打包所需的备选模型。

也可以用 Gradle 8.13 运行 `gradle :app:assembleDebug`。`build-sdk.py` 是
不依赖 Gradle 运行进程的可重现构建路径，产物位于 `dist/`。
SDK 构建和测试用的临时目录、模型、权重与构建产物不纳入 Git。

## 验证

在 ARM64、Android API 31 设备上用旧格式模型包验证了安装启动、模型包实际解包校验、中文和
拉丁字母 OCR、使用公开英文 WAV 的 SenseVoice 转写，以及真实模型输出的
MeloTTS 语音样本。同一真机以官方 Q4_K_M 权重验证了中译英和英译中。
同一设备已通过完整 ZIP 导入和 38 个默认朗读样本。测试用离线 WAV 和生成的图片，
没有打开麦克风或播放音频。可按 [模型包验证说明](TTS-LANGUAGE-PACKS.md#验证)复跑。

扩展包的 576 个文件均通过 SHA-256 校验。同一台真机完整导入新版扩展 ZIP 后，
再次通过 38 个默认朗读样本及 21 项新增验证：4 个识别后端、12 种备选
音色与语言组合、3 个翻译配置的中英双向测试、PaddleOCR 中英文识字和 Silero 语音分段。
这验证了实际模型推理，不是全部语言的准确率、实时延迟或扬声器试听测试。
