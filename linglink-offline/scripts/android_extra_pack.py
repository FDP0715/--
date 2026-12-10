"""Map locally verified optional Android backends into an import snapshot."""
import hashlib
import json
import tarfile


def files(source, receipt, prefix, selected):
    entries = json.loads((source / receipt).read_text(encoding="utf-8"))["files"]
    hashes = (entries if isinstance(entries, dict)
              else {entry["path"]: entry["sha256"] for entry in entries})
    for output, name in selected.items():
        yield prefix + output, source / name, hashes[name]


def same(*names):
    return {name: name for name in names}


def reference(models, directory, prefix, selected):
    return files(models / "reference" / directory, "publisher.json", prefix, selected)


TRANSLATION = {
    "hy-mt1.5-1.25bit": ("Hy-MT1.5-1.8B-1.25bit.gguf", "hy-mt1.5-1.25bit.gguf", "License.txt"),
    "hy-mt2": ("Hy-MT2-1.8B-Q4_K_M.gguf", "hy-mt2-q4_k_m.gguf", "LICENSE.txt"),
    "hy-mt2-1.25bit": ("Hy-MT2-1.8B-1.25Bit.gguf", "hy-mt2-1.25bit.gguf", "LICENSE.txt"),
}
ASR = {
    "paraformer": ("paraformer-sherpa-int8", same("model.int8.onnx", "tokens.txt", "README.md")),
    "zipformer": ("zipformer-ctc", same("model.int8.onnx", "tokens.txt", "bbpe.model", "README.md")),
    "qwen3": ("qwen3-asr-sherpa-int8", same(
        "conv_frontend.onnx", "encoder.int8.onnx", "decoder.int8.onnx", "tokenizer/merges.txt",
        "tokenizer/tokenizer_config.json", "tokenizer/vocab.json", "README.md")),
}
PIPER = "speech/extras/vits-piper-en_US-lessac-low-int8"
WHISPER = "speech/extras/sherpa-onnx-whisper-tiny.en"
EXTRA_CODES = {
    *TRANSLATION, *ASR, "whisper", "piper-lessac", "kokoro", "kokoro-v1.0", "paddleocr", "silero-vad",
}
SILERO_SHA256 = "9e2449e1087496d8d4caba907f23e0bd3f78d91fa552479bb9c23ac09cbb1fd6"
KOKORO_V10 = "kokoro-int8-multi-lang-v1_0"
KOKORO_V10_SHA256 = "72c347230107ef8a31098ec4d468a605244beef5f1ed00db97efa13518800653"
KOKORO_FILES = {
    "model.int8.onnx", "voices.bin", "tokens.txt", "lexicon-us-en.txt", "lexicon-zh.txt",
    "date-zh.fst", "number-zh.fst", "phone-zh.fst", "LICENSE",
}


def kokoro_v10_files(models):
    source = models / "reference" / f"{KOKORO_V10}.tar.bz2"
    with source.open("rb") as stream:
        if hashlib.file_digest(stream, "sha256").hexdigest() != KOKORO_V10_SHA256:
            raise ValueError(f"Invalid Kokoro v1.0 archive checksum: {source}")
        stream.seek(0)
        remaining = set(KOKORO_FILES)
        with tarfile.open(fileobj=stream, mode="r|bz2") as contents:
            for member in contents:
                root, _, name = member.name.partition("/")
                if root != KOKORO_V10 or name not in KOKORO_FILES:
                    continue
                if not member.isfile() or name not in remaining or not 0 < member.size <= 150 * 1024**2:
                    raise ValueError(f"Invalid Kokoro v1.0 member: {member.name}")
                remaining.remove(name)
                with contents.extractfile(member) as data:
                    yield f"speech/tts-alternatives/kokoro-v1.0/{name}", data.read(), None
        if remaining:
            raise ValueError(f"Missing Kokoro v1.0 files: {sorted(remaining)}")


def extra_files(models, selections):
    codes = EXTRA_CODES if "all" in selections else set(selections)
    if codes - EXTRA_CODES:
        raise ValueError(f"Unknown optional model: {codes - EXTRA_CODES}")
    for code in sorted(codes):
        if code in TRANSLATION:
            weight, output, license_file = TRANSLATION[code]
            yield from reference(models, code, "translation/", {
                output: weight, f"{code}-LICENSE.txt": license_file, f"{code}-README.md": "README.md",
            })
        elif code in ASR:
            directory, selected = ASR[code]
            yield from reference(models, directory, f"speech/asr/{code}/", selected)
        elif code == "whisper":
            yield from files(models / WHISPER, "speech-pack.json", "speech/asr/whisper/",
                             same("tiny.en-encoder.int8.onnx", "tiny.en-decoder.int8.onnx", "tiny.en-tokens.txt"))
        elif code == "piper-lessac":
            yield from files(models / PIPER, "speech-pack.json", "speech/tts-alternatives/piper-lessac/",
                             same("en_US-lessac-low.onnx", "tokens.txt", "MODEL_CARD"))
        elif code == "kokoro":
            yield from reference(models, "kokoro-v1.1", "speech/tts-alternatives/kokoro/",
                                 same(*sorted(KOKORO_FILES), "README.md"))
        elif code == "kokoro-v1.0":
            yield from kokoro_v10_files(models)
        elif code == "paddleocr":
            for stage in ("det", "rec", "doc-ori"):
                yield from reference(models, f"paddleocr-onnx/{stage}", f"ocr/paddle/{stage}/",
                                     same("inference.onnx", "inference.yml", "README.md"))
        elif code == "silero-vad":
            yield ("speech/vad/silero_vad.onnx", models / "speech/extras/silero-vad/silero_vad.onnx",
                   SILERO_SHA256)
