# 38 种离线朗读语言选项

`dist/linglink-offline-models-all-tts.zip` 覆盖 Demo 翻译菜单的全部 38 个语言选项。
普通话、繁体中文和英语共用一个中英双语权重；其他选项各选定一个与文字前端匹配的公开语音。
这些是独立 Demo 的默认选择，不是从原 App 抽出的私有权重。

## 第一批语言

- **普通话 `zh`、繁体中文 `zh-Hant`、英语 `en`**：[MeloTTS 中英双语](https://github.com/k2-fsa/sherpa-onnx/releases/download/tts-models/vits-melo-tts-zh_en.tar.bz2)，位于 `models/speech/vits-melo-tts-zh_en/`。繁体中文使用普通话发音；粤语请选 `yue`。
- **粤语 `yue`**：[Sherpa Cantonese VITS](https://huggingface.co/csukuangfj/vits-cantonese-hf-xiaomaiiwn)，在 `models/reference/tts-language-packs/yue/`，含词表、发音字典和 `rule.fst`。
- **日语 `ja`**：[Supertonic 3 INT8 的 Sherpa 转换版](https://huggingface.co/threebobss/supertonic-3-tts-int8-sherpa/tree/a37d311c1c7c0b222b587636324847f19ade05c2)，`ja-supertonic/`，固定 F1 音色、使用日语文字前端，遵循包内 OpenRAIL-M。参考档案中的 [Piper Plus つくよみちゃん](https://huggingface.co/ayousanz/piper-plus-tsukuyomi-chan/tree/36b59c825c36bd386b8960cf3f604382f52f2a87) 未启用，也没有拿其他语言的 eSpeak 前端套用它。
- **阿拉伯语 `ar`**：[Piper Kareem（约旦）](https://huggingface.co/csukuangfj/vits-piper-ar_JO-kareem-medium)，`ar/`。
- **德语 `de`**：[Piper Thorsten](https://huggingface.co/csukuangfj/vits-piper-de_DE-thorsten-medium)，`de/`。
- **法语 `fr`**：[Piper Siwis](https://huggingface.co/csukuangfj/vits-piper-fr_FR-siwis-medium)，`fr/`。
- **西班牙语 `es`**：[Piper Davefx（西班牙）](https://huggingface.co/csukuangfj/vits-piper-es_ES-davefx-medium)，`es/`。
- **葡萄牙语 `pt`**：[Piper Faber（巴西）](https://huggingface.co/csukuangfj/vits-piper-pt_BR-faber-medium)，`pt/`。
- **印尼语 `id`**：[Piper News TTS](https://huggingface.co/csukuangfj/vits-piper-id_ID-news_tts-medium)，`id/`。
- **马来语 `ms`**：[Meta MMS `zlm` 的 Sherpa ONNX 转换版](https://huggingface.co/willwade/mms-tts-multilingual-models-onnx/tree/4f49fc254f11ddb0e35fbf25b6e48b04463a6779/zlm)，`ms/zlm/`。另存了 [Suarify Yati INT8](https://huggingface.co/Suarify/kecil-tts-yati-v0.5.0)，`ms-yati/`，使用自身的马来语文本前端。
- **意大利语 `it`**：[Piper Riccardo](https://huggingface.co/csukuangfj/vits-piper-it_IT-riccardo-x_low)，`it/`。
- **韩语 `ko`**：[Mimic3 KSS](https://huggingface.co/csukuangfj/vits-mimic3-ko_KO-kss_low)，`ko/`。
- **俄语 `ru`**：[Piper Irina](https://huggingface.co/csukuangfj/vits-piper-ru_RU-irina-medium)，`ru/`。
- **泰语 `th`**：[Sherpa MMS Thai](https://huggingface.co/csukuangfj/vits-mms-tha)，`th/`。

## 其余 22 门

土耳其语 `tr`、越南语 `vi`、他加禄语 `tl`、印地语 `hi`、波兰语 `pl`、
捷克语 `cs`、荷兰语 `nl`、高棉语 `km`、缅甸语 `my`、波斯语 `fa`、古吉拉特语 `gu`、
乌尔都语 `ur`、泰卢固语 `te`、马拉地语 `mr`、希伯来语 `he`、孟加拉语 `bn`、泰米尔语 `ta`、
乌克兰语 `uk`、藏语 `bo`、哈萨克语 `kk`、蒙古语 `mn`、维吾尔语 `ug`。
模型名、固定发布修订和权重 SHA-256 见 [tts_extra_a.py](scripts/tts_extra_a.py)
和 [tts_extra_b.py](scripts/tts_extra_b.py)。蒙古语使用西里尔字母，维吾尔语使用阿拉伯字母，
不表示支持这些语言的所有书写体系。

语言代码目录位于 `models/reference/tts-language-packs/`。每个新目录里的
`publisher.json` 记录精确的发布修订、下载链接、文件大小和 SHA-256。Piper 和 Mimic3
共享已归档的 `models/speech/extras/vits-piper-en_US-lessac-low-int8/espeak-ng-data/`，
不需要每种语言重复存一份。MMS 转换版使用原模型的 CC BY-NC 4.0 条款；
不能把完整模型包按可商用版本发放。Piper、Mimic3 等语音请查各自模型卡中的条款。

## 下载安装包或增补

```sh
python3 scripts/fetch-speech.py --extras
python3 scripts/fetch-sherpa-mirror.py --tts
python3 scripts/make-model-pack.py --tts all --output dist/linglink-offline-models-all-tts.zip
```

只补一门语音可用 `python3 scripts/fetch-sherpa-mirror.py --only tts-yue`，
然后用 `--tts yue` 和独立 `--output` 生成选配包。导入是整包替换，所以想保留其他扩展
语音时须同时传入对应的 `--tts <代码>`，或直接使用 `--tts all`。

## 验证

```sh
python3 -m venv .sdk-build/tts-host
.sdk-build/tts-host/bin/python -m pip install sherpa-onnx==1.13.8
.sdk-build/tts-host/bin/python scripts/smoke-tts-model-pack.py dist/linglink-offline-models-all-tts.zip
```

完整包的 518 个条目已在 macOS 逐个核对大小和 SHA-256；38 种语言均用原生文字生成了
非静音 PCM。应用的 Java 导入器也在 Mac 上跑通了旧版 ZIP、新版 ZIP64 及拒绝异常路径的用例。
这不等同于发音质量评测或安卓扬声器试听。Android instrumentation 同样覆盖
模型导入与各语言合成，可以给 `DeviceSmoke` 传 `-e expectedVoices 38` 测试已导入完整包的设备。
在 ARM64、Android API 31 真机上，完整 ZIP 导入和 38 个默认朗读样本也全部通过。
