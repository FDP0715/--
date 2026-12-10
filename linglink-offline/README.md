# 离线豆角 Android

这是根据离线使用场景独立实现的 Android 应用。它使用新的包名
`com.offlinebean.android`，不会覆盖原 App。没有使用原 APK 中的代码、账号接口、
私有推理库、品牌素材或受保护的模型分发接口。

## 安装和使用

1. 在 Android 7.0 或更新的 **ARM64** 设备上安装 `dist/offline-bean-arm64.apk`。
2. 将 `dist/offline-bean-models-all-tts.zip`（约 4.55 GB）复制到手机。在应用里点
   「导入模型包 ZIP」，选中该文件，不用手动解压。导入时逐个校验 SHA-256，
   新包完整导入后再替换旧包。手机需预留 ZIP 和解包文件的空间（另有旧包时还需同时保留它）。
   旧的 `dist/offline-bean-models.zip` 仍可导入，只包含普通话、繁体中文和英语朗读。
3. 「录音转写」使用麦克风，每次最多录 60 秒；再次点击开始本机识别。支持普通话、
   粤语、英语、日语、韩语。「图片识字」按选定源语言匹配内置 OCR，
   支持汉字、日文、韩文、天城文和拉丁字母，不需要导入额外 OCR 包。
4. 「朗读」按源语言读输入，或按译文实际的目标语言读译文。完整 ZIP 覆盖翻译菜单的
   38 个语言选项；缺少对应语音时会提示，不会用其他语言朗读。
5. 选好源语言和目标语言，点「开始翻译」。两个 ZIP 都包含翻译权重；使用 38 种朗读
   需更新 APK 并导入完整 ZIP。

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

这不是原 App 的完整复刻：不包括账号、云端服务、实时同传、会议摘要或原 App 的
全部可下载模型。公开模型与原版本的行为、精度或授权范围不一定相同。

## 重新构建

使用 Python 3.11+、JDK 17+、Android SDK Platform 36、Build Tools 36.1.0，
以及 Android NDK 29、CMake、Ninja。设置 `JAVA_HOME` 和 `ANDROID_HOME` 后执行：

```sh
python3 scripts/fetch-speech.py --extras
python3 scripts/fetch-sherpa-mirror.py --tts
python3 scripts/fetch-translation-model.py --source modelscope
python3 scripts/fetch-modelscope-reference.py --only hy-mt1-license
bash scripts/fetch-translation-build.sh android
python3 scripts/build-sdk.py
python3 scripts/make-model-pack.py --tts all --output dist/offline-bean-models-all-tts.zip
```

也可以用 `python3 scripts/fetch-translation-model.py --source huggingface` 从腾讯
的 Hugging Face 仓库下载。如果已有兼容的 Hy-MT1.5 GGUF，
放到 `models/translation/hy-mt1.5-1.8b.gguf` 后重新生成并导入 ZIP。
把语音与翻译放在同一个包里，避免替换安装时遗漏其中一组。
不需要所有语音时，可重复传 `--tts <语言代码>` 生成选配包；完全不传 `--tts` 则生成旧格式基础包。

也可以用 Gradle 8.13 运行 `gradle :app:assembleDebug`。`build-sdk.py` 是
不依赖 Gradle 运行进程的可重现构建路径，产物位于 `dist/`。
SDK 构建和测试用的临时目录、模型、权重与构建产物不纳入 Git。

## 验证

在 ARM64、Android API 31 设备上用旧格式模型包验证了安装启动、模型包实际解包校验、中文和
拉丁字母 OCR、使用公开英文 WAV 的 SenseVoice 转写，以及真实模型输出的
MeloTTS 语音样本。同一真机以官方 Q4_K_M 权重验证了中译英和英译中。
测试没有打开麦克风，也没有播放音频。38 种朗读的离线合成可按
[模型包验证说明](TTS-LANGUAGE-PACKS.md#验证)复跑。
