#!/usr/bin/env python3
"""Verify the 15-language public TTS set and optionally smoke-test Sherpa voices."""
import argparse
from array import array
import hashlib
import json
from pathlib import Path, PurePosixPath
import subprocess
import tempfile
import wave

from tts_language_catalog import TTS_PACKS

ROOT = Path(__file__).resolve().parents[1]
SPEECH = ROOT / "models/speech"
REFERENCE = ROOT / "models/reference"
PIPER = SPEECH / "extras/vits-piper-en_US-lessac-low-int8"
MELO = SPEECH / "vits-melo-tts-zh_en"
JA = REFERENCE / "piper-plus-tsukuyomi-chan"
SAMPLES = {
    "ar": "مرحبًا، كيف حالك اليوم؟",
    "de": "Guten Morgen, wie geht es dir?",
    "en": "Hello, how are you today?",
    "es": "Hola, ¿cómo estás hoy?",
    "fr": "Bonjour, comment allez-vous aujourd’hui ?",
    "id": "Selamat pagi, apa kabar hari ini?",
    "it": "Buongiorno, come stai oggi?",
    "ko": "안녕하세요, 오늘은 날씨가 좋습니다.",
    "ms": "Selamat pagi, apa khabar hari ini?",
    "pt": "Bom dia, como você está hoje?",
    "ru": "Доброе утро, как поживаете?",
    "th": "สวัสดีค่ะ วันนี้อากาศดี",
    "yue": "你好呀，今日天氣好好。",
    "zh": "你好，今天天气很好。",
}


def verify(receipt, expected=None, required=()):
    data = json.loads(receipt.read_text(encoding="utf-8"))
    if expected and (data["repository"], data["revision"]) != (expected["repo"], expected["rev"]):
        raise ValueError(f"{receipt}: wrong publisher revision")
    files = data["files"]
    entries = ({path: {"path": path, "sha256": sha} for path, sha in files.items()}
               if isinstance(files, dict) else {item["path"]: item for item in files})
    if not set(required).issubset(entries):
        raise ValueError(f"{receipt}: required files missing")
    if expected and entries[required[0]]["sha256"] != expected["weights_sha"]:
        raise ValueError(f"{receipt}: wrong pinned model digest")
    total = 0
    for item in entries.values():
        key = PurePosixPath(item["path"])
        if key.is_absolute() or ".." in key.parts:
            raise ValueError(f"{receipt}: invalid file path {key}")
        file = receipt.parent / key
        with file.open("rb") as stream:
            sha256 = hashlib.file_digest(stream, "sha256").hexdigest()
            size = stream.tell()
        if size != item.get("size", size) or sha256 != item["sha256"]:
            raise ValueError(f"{file}: checksum or size mismatch")
        total += size
    return total


def smoke(cli, code, directory, model, tokens, work):
    dest = work / f"{code}.wav"
    args = [
        str(cli), f"--vits-model={directory / model}", f"--vits-tokens={directory / tokens}",
        f"--output-filename={dest}", "--num-threads=2", "--print-args=false",
    ]
    if code in ("zh", "en", "yue"):
        args.append(f"--vits-lexicon={directory / 'lexicon.txt'}")
        names = ("rule.fst",) if code == "yue" else ("phone.fst", "date.fst", "number.fst", "new_heteronym.fst")
        args.append("--tts-rule-fsts=" + ",".join(str(directory / name) for name in names))
    elif code not in ("th", "ms"):
        args.append(f"--vits-data-dir={PIPER / 'espeak-ng-data'}")
    result = subprocess.run([*args, SAMPLES[code]], stdout=subprocess.PIPE,
                            stderr=subprocess.STDOUT, text=True, timeout=60, check=False)
    if result.returncode or not dest.is_file():
        raise ValueError(f"{code}: Sherpa synthesis failed:\n{result.stdout}")
    with wave.open(str(dest), "rb") as audio:
        rate, frames = audio.getframerate(), audio.getnframes()
        pcm = array("h", audio.readframes(frames))
        if rate < 8000 or frames < rate // 10 or max(map(abs, pcm), default=0) < 100:
            raise ValueError(f"{code}: generated audio is empty or silent")
    print(f"{code}: synthesized {frames / rate:.2f} s, {rate} Hz")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--sherpa-cli", type=Path, help="optionally synthesize a sample for every Sherpa voice")
    opts = parser.parse_args()
    total = verify(MELO / "speech-pack.json", required=("model.onnx", "tokens.txt", "lexicon.txt"))
    total += verify(PIPER / "speech-pack.json", required=("espeak-ng-data/phondata",))
    total += verify(JA / "publisher.json", required=("tsukuyomi-chan-6lang-fp16.onnx", "config.json",
                                                      "samples/sample_ja.wav"))
    test_voices = {code: (MELO, "model.onnx", "tokens.txt") for code in ("zh", "en")}
    for name, pack in TTS_PACKS.items():
        code = name.removeprefix("tts-")
        # This standalone reference check covers the original 15-language inventory.
        if code not in SAMPLES and code != "ms-yati":
            continue
        directory = REFERENCE / pack["directory"]
        required = pack["required"]
        total += verify(directory / "publisher.json", pack, required)
        if code != "ms-yati":
            test_voices[code] = (directory, required[0], required[1])
    if test_voices.keys() != SAMPLES.keys():
        raise ValueError("The Sherpa model set does not match the intended language list")
    print(f"Verified 15 language varieties and the Malay Yati alternative ({total:,} bytes with shared files)")
    if opts.sherpa_cli:
        with tempfile.TemporaryDirectory(prefix="bean-tts-") as directory:
            for code, (path, model, tokens) in sorted(test_voices.items()):
                smoke(opts.sherpa_cli.resolve(), code, path, model, tokens, Path(directory))
        print("Japanese requires Piper Plus; Malay Yati requires its own frontend. Both were checksum-verified only.")


if __name__ == "__main__":
    main()
