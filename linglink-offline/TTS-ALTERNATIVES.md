# Optional offline voices

The default 38-language menu and its voice assignments do not change.
These are opt-in voices for particular languages, not substitutes for the
full language pack. The app does not download the weights during synthesis.

- `KOKORO` (`Kokoro v1.1`) accepts `en` (British English, `bf_vale`, sid 2)
  and `zh` / `zh-Hant` (Mandarin, `zf_001`, sid 3). The
  [pinned v1.1 archive](https://huggingface.co/csukuangfj/kokoro-int8-multi-lang-v1_1/tree/1355334be009ccce397060ee639a874137a128fa)
  is in `models/reference/kokoro-v1.1/`.
- `PIPER_LESSAC` (`Piper Lessac`) accepts `en` only (US English, sid 0).
  Use the [Sherpa Lessac low INT8 export](https://github.com/k2-fsa/sherpa-onnx/releases/download/tts-models/vits-piper-en_US-lessac-low-int8.tar.bz2)
  in `models/speech/extras/vits-piper-en_US-lessac-low-int8/`.
- `KOKORO_V1_0` (`Kokoro v1.0`) uses a
  [separate Sherpa export](https://github.com/k2-fsa/sherpa-onnx/releases/download/tts-models/kokoro-int8-multi-lang-v1_0.tar.bz2),
  archived at `models/reference/kokoro-int8-multi-lang-v1_0.tar.bz2`.
  The speaker indices are not interchangeable with v1.1: `en` → `af_heart` (3),
  `zh` / `zh-Hant` → `zf_xiaobei` (45), `es` → `ef_dora` (28),
  `fr` → `ff_siwis` (30), `hi` → `hf_alpha` (31), `it` → `if_sara` (35),
  and `pt` → `pf_dora` (42; Brazilian Portuguese). The preset uses the
  corresponding Sherpa/eSpeak frontend for each language. The presence of
  Japanese embeddings in the archive does not enable Japanese text input.

## Installed pack layout

Relative to the model ZIP root (preserve upstream filenames):

- `speech/tts-alternatives/kokoro/` and `speech/tts-alternatives/kokoro-v1.0/`:
  `model.int8.onnx`, `voices.bin`, `tokens.txt`, `lexicon-us-en.txt`,
  `lexicon-zh.txt`, `date-zh.fst`, `phone-zh.fst`, `number-zh.fst`.
  The two lexicons and three FSTs are needed for Mandarin. The pinned
  frontend uses the lexicon directly; `dict/` is not required.
- `speech/tts-alternatives/piper-lessac/`: `en_US-lessac-low.onnx`, `tokens.txt`.
  Keep `MODEL_CARD` for attribution; the upstream ONNX JSON is not used by Sherpa.
- `speech/tts/espeak-ng-data/`: the complete tree from the Lessac pack.
  The two Kokoro archives contain byte-identical copies. Keep one copy at
  this shared path; Sherpa initializes eSpeak once per process.

Preserve the model licenses and attribution with each distributed model.
The host smoke test accepts an installed or extracted `speech/` directory:

```sh
python -m pip install sherpa-onnx==1.13.8
python tests/tts_alternatives_smoke.py /path/to/speech --wav-dir /path/to/wav
```

Add `--backend kokoro`, `--backend piper-lessac`, or `--backend kokoro-v1.0`
for a partial pack. The test checks finite, non-silent audio at the expected
sample rate for each exposed route, not pronunciation quality. It does not
exercise Android JNI or playback.

## Assessed but not exposed

- **Tsukuyomi-chan**: the
  [public Piper Plus revision](https://huggingface.co/ayousanz/piper-plus-tsukuyomi-chan/tree/36b59c825c36bd386b8960cf3f604382f52f2a87)
  uses a multilingual frontend and an MB-iSTFT-VITS2 graph. The exported graph
  requires `lid`, `prosody_features`, `speaker_embedding`, and
  `speaker_embedding_mask` in addition to the three inputs Lessac uses.
  Sherpa 1.13.8 does not implement that Piper Plus adapter or its Japanese
  frontend. The default Japanese voice remains Supertonic. The reference
  corpus also has its own terms.
- **Malay Yati v0.5**: the
  [public INT8 model](https://huggingface.co/Suarify/kecil-tts-yati-v0.5.0)
  generated 24 kHz Malay PCM on the host using the publisher’s Malay G2P
  and ONNX Runtime. Its graph takes `input_ids` and `speed`, with no Kokoro
  voice/style input or VITS `scales`. Android support needs a separate adapter
  for the publisher’s normalization, G2P, tokenizer, and ONNX invocation.
  The default Malay MMS voice remains in place. Yati’s model and G2P
  lexicon have separate attribution terms.
