# Public offline model references

This inventory records downloaded public releases and the remaining gaps. It
does not establish that the models match the original app's catalogue or
checkpoints. Public reference files under `models/reference/` are not bundled
in the APK. The expanded model ZIP includes only the selected runtime files
for supported alternatives; training checkpoints and unused candidates stay in the archive.

For the Android demo's 38 default voice options (including the 15 TTS language IDs
observed in the original app), see [TTS language packs](TTS-LANGUAGE-PACKS.md).

## Downloaded and verified

- **Tencent HY-MT1.5-1.8B Q4_K_M:** [official ModelScope release](https://modelscope.cn/models/Tencent-Hunyuan/HY-MT1.5-1.8B-GGUF), at `models/translation/hy-mt1.5-1.8b.gguf`. This is the translation model in the refreshed Android model ZIP, tested in both directions between Chinese and English. See [TRANSLATION.md](TRANSLATION.md).
- **Tencent Hy-MT1.5-1.8B 1.25-bit:** [official pinned GGUF release](https://huggingface.co/tencent/Hy-MT1.5-1.8B-1.25bit-GGUF/tree/3d09c4ce7dc00aa7182cb348a760c7d8f6983224), at `models/reference/hy-mt1.5-1.25bit/`. The public file has the same name mentioned by the APK. The GGUF, license, and model card were verified. The demo APK is not a model and was omitted.
- **Tencent Hy-MT2-1.8B Q4_K_M:** [official ModelScope release](https://modelscope.cn/models/Tencent-Hunyuan/Hy-MT2-1.8B-GGUF), at `models/reference/hy-mt2/` together with its license and checksums.
- **Tencent Hy-MT2-1.8B 1.25-bit:** [official ModelScope release](https://modelscope.cn/models/Tencent-Hunyuan/Hy-MT2-1.8B-1.25bit-GGUF), at `models/reference/hy-mt2-1.25bit/`. The public GGUF matches the model name referenced by the APK; identity with the app-delivered bytes is not established.
- **Zipformer-CTC Chinese int8 (2025-07-16):** [publisher's ModelScope model](https://modelscope.cn/models/csukuangfj/sherpa-onnx-zipformer-ctc-small-zh-int8-2025-07-16), at `models/reference/zipformer-ctc/` with ONNX, tokens, BPE and README. The GitHub archive itself was not needed.
- **Kokoro multilingual int8 v1.0:** [Sherpa-ONNX release archive](https://github.com/k2-fsa/sherpa-onnx/releases/download/tts-models/kokoro-int8-multi-lang-v1_0.tar.bz2), at `models/reference/kokoro-int8-multi-lang-v1_0.tar.bz2`. The complete 132,353,410-byte archive passes bzip2 validation; SHA-256 from the release download: `72c347230107ef8a31098ec4d468a605244beef5f1ed00db97efa13518800653`.
- **Kokoro multilingual int8 v1.1:** [pinned Sherpa-ONNX snapshot](https://huggingface.co/csukuangfj/kokoro-int8-multi-lang-v1_1/tree/1355334be009ccce397060ee639a874137a128fa), at `models/reference/kokoro-v1.1/`. All 378 files verified, including the ONNX, voices, lexicons, tokenizer, and phonemizer data.
- **Paraformer Chinese int8 (2025-10-07):** [pinned Sherpa-ONNX snapshot](https://huggingface.co/csukuangfj/sherpa-onnx-paraformer-zh-int8-2025-10-07/tree/52f0cdb5bdde9533c62f2a49c9ec073ab8139820), at `models/reference/paraformer-sherpa-int8/`. All 20 files verified. The [FunASR PyTorch checkpoint](https://modelscope.cn/models/iic/speech_paraformer-large_asr_nat-zh-cn-16k-common-vocab8404-pytorch) is separately archived at `models/reference/paraformer-publisher/`.
- **Qwen3-ASR-0.6B int8 (2026-03-25):** [pinned Sherpa-ONNX snapshot](https://huggingface.co/csukuangfj2/sherpa-onnx-qwen3-asr-0.6B-int8-2026-03-25/tree/68818b2313fe77bd06f6a7c5068ff3ef59d02b8a), at `models/reference/qwen3-asr-sherpa-int8/`. All 25 files verified, including the frontend, encoder, decoder, and tokenizer. The [official Qwen safetensors checkpoint](https://modelscope.cn/models/Qwen/Qwen3-ASR-0.6B) is separately archived at `models/reference/qwen3-asr-publisher/`.
- **PP-OCRv6 + document orientation:** PaddlePaddle's official ONNX exports of the [small detector](https://huggingface.co/PaddlePaddle/PP-OCRv6_small_det_onnx), [small recognizer](https://huggingface.co/PaddlePaddle/PP-OCRv6_small_rec_onnx), and [PP-LCNet document classifier](https://huggingface.co/PaddlePaddle/PP-LCNet_x1_0_doc_ori_onnx) are at `models/reference/paddleocr-onnx/`. Their inference configurations were verified as well. Publisher Paddle-format checkpoints are separately archived at `models/reference/paddleocr-publisher/`. The public exports were not compared with the APK's downloaded ONNX files.
- **Japanese Piper Plus / Tsukuyomi-chan:** the [exact public revision named in the APK notice](https://huggingface.co/ayousanz/piper-plus-tsukuyomi-chan/tree/36b59c825c36bd386b8960cf3f604382f52f2a87) is archived at `models/reference/piper-plus-tsukuyomi-chan/`. All repository files were verified, including the 39,652,717-byte ONNX, its config, model card and samples. Restore with `python3 scripts/fetch-tsukuyomi-reference.py`. The model card records separate voice corpus terms.
- **Marian / OPUS-MT Chinese↔English:** [English→Chinese](https://modelscope.cn/models/Helsinki-NLP/opus-mt-en-zh) and [Chinese→English](https://modelscope.cn/models/Helsinki-NLP/opus-mt-zh-en) at `models/reference/marian-en-zh/` and `models/reference/marian-zh-en/`. These are public PyTorch weights, tokenizer files and configs, not the original app's complete multilingual catalogue or an Android backend.
- **Marian ONNX reference:** pinned Xenova [en→zh](https://huggingface.co/Xenova/opus-mt-en-zh/tree/046f55aec303cdee3e0318604406d4df20f1e8ea) and [zh→en](https://huggingface.co/Xenova/opus-mt-zh-en/tree/39d480d52a9ea3065a1f117adfe4dbc55de10e6f) exports in `models/reference/marian-onnx/`. Both have verified INT8 encoder/merged decoder and SentencePiece files. `tests/marian_reference_smoke.py` runs actual translations on a host with `numpy`, `onnxruntime` and `sentencepiece`. Android still needs its own SentencePiece and encoder/decoder adapter; the ZIP does not advertise an unimplemented Marian backend.
  The two pairs of ONNX graphs alone would add 226,225,092 bytes to the
  8,383,607,668-byte expanded payload, exceeding the v2 importer's 8 GiB
  uncompressed limit even before adding tokenizer files. A separate Marian-only
  ZIP would replace the installed tree with the current importer, not extend it.
- **Wren-Translate-270M-6L (M6):** [ELEJOAI's pinned public checkpoint](https://huggingface.co/ELEJOAI/Wren-Translate-270M-6L/tree/2a14d55c4935aa93f7dbfd0d716fc580204e4771), at `models/reference/wren-publisher/`. All 20 files verified, including the 1,226,683,240-byte safetensors, tokenizer, config, LICENSE and NOTICE. The publisher permits research, evaluation and personal non-commercial experimentation; see its license for details. This is not the mobile ONNX bundle.
- **SenseVoice, Whisper tiny.en, MeloTTS/VITS and English Piper:** see [SPEECH.md](SPEECH.md). The earlier [APK-extracted models](../offline_models/) are separate from the public downloads.

The downloaded repository snapshots contain `publisher.json` with the source
URLs and SHA-256 values. Restore the ModelScope references and other pinned
public snapshots with:

```sh
python3 scripts/fetch-modelscope-reference.py
python3 scripts/fetch-sherpa-mirror.py
python3 scripts/fetch-sherpa-mirror.py --only marian-onnx-en-zh --only marian-onnx-zh-en
```

## Optional original Sherpa-ONNX archives

- Paraformer: [Chinese int8, 2025-10-07](https://github.com/k2-fsa/sherpa-onnx/releases/download/asr-models/sherpa-onnx-paraformer-zh-int8-2025-10-07.tar.bz2) — 218 MB.
- Zipformer-CTC: [small Chinese int8, 2025-07-16](https://github.com/k2-fsa/sherpa-onnx/releases/download/asr-models/sherpa-onnx-zipformer-ctc-small-zh-int8-2025-07-16.tar.bz2) — 48.2 MB.
- Kokoro: [multilingual v1.1 int8](https://github.com/k2-fsa/sherpa-onnx/releases/download/tts-models/kokoro-int8-multi-lang-v1_1.tar.bz2) — 140 MB.
- Qwen3-ASR: [0.6B int8, 2026-03-25](https://github.com/k2-fsa/sherpa-onnx/releases/download/asr-models/sherpa-onnx-qwen3-asr-0.6B-int8-2026-03-25.tar.bz2) — 838 MB. The expanded pack uses the verified repository snapshot listed above with Sherpa-ONNX 1.13.8.

The sizes above are the rounded values from the upstream [ASR](https://github.com/k2-fsa/sherpa-onnx/releases/expanded_assets/asr-models)
and [TTS](https://github.com/k2-fsa/sherpa-onnx/releases/expanded_assets/tts-models)
lists. The fetcher pins GitHub's published SHA-256 for each archive, computes
the local digest before storing any download, and prints its exact byte count.
It preserves the original archives and does not extract or execute them.

```sh
python3 scripts/fetch-reference.py
python3 scripts/fetch-reference.py --verify
python3 scripts/fetch-reference.py --family zipformer-ctc
python3 scripts/fetch-reference.py --family kokoro-v1.0
```

These commands fetch the original GitHub archive containers; they are optional
when the verified repository snapshots above are already present, except for
Kokoro v1.0, whose archive is the input to the expanded pack builder.

## Pending references

- **Wren mobile INT8 bundle:** the original APK references the decoupled ONNX
  encoder, decoder, and cross-attention graphs. ELEJOAI describes that mobile
  bundle as part of its commercial offering; it is not the public
  `Wren-Translate-270M-6L` safetensors checkpoint.
- **Private app catalog:** the complete model list, language-specific packs,
  and fingerprints of files served to the original app are not verified.
  Public releases with matching names are not proof of byte-for-byte identity.
- **`asr.rumble`:** the app log records this ID, but there is no verified identity
  for its weights. None of the added ASR backends impersonates it.
