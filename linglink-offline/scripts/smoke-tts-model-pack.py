#!/usr/bin/env python3
"""Verify an all-TTS ZIP and synthesize a native-script sample for each language."""
import argparse
import hashlib
import json
import math
import tempfile
import unicodedata
import zipfile
from contextlib import nullcontext
from pathlib import Path, PurePosixPath

from android_tts_pack import ALL_TTS_CODES, BASE_TTS_CODES

SAMPLES = {
    "zh": "你好，今天天气很好。", "en": "Hello, how are you today?",
    "fr": "Bonjour, comment allez-vous aujourd’hui ?", "pt": "Bom dia, como você está hoje?",
    "es": "Hola, ¿cómo estás hoy?", "ja": "こんにちは。今日はいい天気ですね。",
    "tr": "Merhaba, bugün nasılsınız?", "ru": "Доброе утро, как поживаете?",
    "ar": "مرحبًا، كيف حالك اليوم؟", "ko": "안녕하세요, 오늘은 날씨가 좋습니다.",
    "th": "สวัสดีค่ะ วันนี้อากาศดี", "it": "Buongiorno, come stai oggi?",
    "de": "Guten Morgen, wie geht es dir?", "vi": "Chào bạn, hôm nay trời rất đẹp.",
    "ms": "Selamat pagi, apa khabar hari ini?", "id": "Selamat pagi, apa kabar hari ini?",
    "tl": "Magandang umaga, kumusta ka ngayon?", "hi": "नमस्ते, आज मौसम अच्छा है।",
    "zh-Hant": "你好，今天天氣很好。", "pl": "Dzień dobry, jak się dzisiaj masz?",
    "cs": "Dobrý den, jak se dnes máte?", "nl": "Goedemorgen, hoe gaat het vandaag?",
    "km": "សួស្តី ថ្ងៃនេះអាកាសធាតុល្អ។", "my": "မင်္ဂလာပါ၊ ဒီနေ့ ရာသီဥတု ကောင်းပါတယ်။",
    "fa": "سلام، امروز هوا خوب است.", "gu": "નમસ્તે, આજે હવામાન સારું છે.",
    "ur": "السلام علیکم، آج موسم اچھا ہے۔", "te": "నమస్కారం, ఈ రోజు వాతావరణం బాగుంది.",
    "mr": "नमस्कार, आज हवामान छान आहे.", "he": "שלום, מזג האוויר היום טוב.",
    "bn": "নমস্কার, আজ আবহাওয়া ভালো।", "ta": "வணக்கம், இன்று வானிலை நன்றாக உள்ளது.",
    "uk": "Добрий день, як у вас справи?", "bo": "བཀྲ་ཤིས་བདེ་ལེགས།",
    "kk": "Сәлеметсіз бе, бүгін ауа райы жақсы.", "mn": "Сайн байна уу, өнөөдөр цаг агаар сайхан байна.",
    "ug": "ياخشىمۇسىز، بۈگۈن ھاۋا ياخشى.", "yue": "你好呀，今日天氣好好。",
}
MELO = "vits-melo-tts-zh_en"
MELO_RULES = ("phone.fst", "date.fst", "number.fst", "new_heteronym.fst")
SUPER_FILES = ("duration_predictor.int8.onnx", "text_encoder.int8.onnx", "vector_estimator.int8.onnx",
               "vocoder.int8.onnx", "tts.json", "unicode_indexer.bin", "voice.bin")


def verify(archive, output=None):
    with zipfile.ZipFile(archive) as pack:
        manifest = json.loads(pack.read("manifest.json"))
        index = {item["path"]: item for item in manifest["files"]}
        names = pack.namelist()
        if (manifest["version"] != 2 or len(index) != len(manifest["files"])
                or len(names) != len(set(names)) or set(names) != {"manifest.json", *index}):
            raise ValueError("Invalid manifest or ZIP file list")
        for path, item in index.items():
            relative = PurePosixPath(path)
            if relative.is_absolute() or ".." in relative.parts or "\\" in path:
                raise ValueError(f"Invalid ZIP entry: {path}")
            extract = output is not None and path.startswith(("speech/tts/", f"speech/{MELO}/"))
            if extract:
                target = output / relative
                target.parent.mkdir(parents=True, exist_ok=True)
            digest = hashlib.sha256()
            size = 0
            with pack.open(path) as source, (target.open("wb") if extract else nullcontext()) as out:
                for block in iter(lambda: source.read(1024 * 1024), b""):
                    digest.update(block)
                    size += len(block)
                    if out is not None:
                        out.write(block)
            if size != item["size"] or digest.hexdigest() != item["sha256"]:
                raise ValueError(f"ZIP member differs from the manifest: {path}")
        codes = {p.split("/")[2] for p in index if p.startswith("speech/tts/") and p.endswith("/frontend.txt")}
        if codes != ALL_TTS_CODES - BASE_TTS_CODES:
            raise ValueError(f"Voice list differs from full set: {codes ^ (ALL_TTS_CODES - BASE_TTS_CODES)}")
        print(f"Verified all {len(index)} ZIP members", flush=True)


def synthesize(sherpa, speech, code):
    directory = speech / "tts" / code
    mode = "melo" if code in BASE_TTS_CODES else (directory / "frontend.txt").read_text().strip()
    model = sherpa.OfflineTtsModelConfig(num_threads=2)
    rules = ""
    text = unicodedata.normalize("NFC", SAMPLES[code])
    if mode == "supertonic":
        model.supertonic = sherpa.OfflineTtsSupertonicModelConfig(*(str(directory / name) for name in SUPER_FILES))
    else:
        if mode == "melo":
            directory = speech / MELO
            rules = ",".join(str(directory / name) for name in MELO_RULES)
        elif mode == "lexicon":
            rules = str(directory / "rule.fst")
        elif mode == "characters" and code == "mn":
            text = text.lower().replace("ө", "ѳ").replace("ш", "щ")
        vits = sherpa.OfflineTtsVitsModelConfig(model=str(directory / "model.onnx"),
                                               tokens=str(directory / "tokens.txt"))
        if mode in {"melo", "lexicon"}:
            vits.lexicon = str(directory / "lexicon.txt")
        elif mode == "espeak":
            vits.data_dir = str(speech / "tts/espeak-ng-data")
        elif mode != "characters":
            raise ValueError(f"{code}: unknown frontend {mode}")
        model.vits = vits
    settings = sherpa.OfflineTtsConfig(model=model, rule_fsts=rules)
    if not settings.validate():
        raise ValueError(f"{code}: invalid model configuration")
    tts = sherpa.OfflineTts(settings)
    if mode == "supertonic":
        generation = sherpa.GenerationConfig()
        generation.extra = {"lang": code}
        generation.num_steps = 8
        audio = tts.generate(text, generation)
    else:
        audio = tts.generate(text, sid=0, speed=1.0)
    samples, rate = audio.samples, audio.sample_rate
    if (rate < 8000 or len(samples) < rate // 10
            or not all(map(math.isfinite, samples)) or max(map(abs, samples)) < 0.003):
        raise ValueError(f"{code}: silence or invalid audio")
    print(f"{code}: {len(samples) / rate:.2f} s, {rate} Hz ({mode})", flush=True)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("archive", type=Path)
    parser.add_argument("--verify-only", action="store_true", help="verify ZIP members without extracting or running inference")
    args = parser.parse_args()
    if args.verify_only:
        verify(args.archive)
        return
    import sherpa_onnx

    if set(SAMPLES) != ALL_TTS_CODES:
        raise ValueError("Smoke samples do not cover the full language menu")
    with tempfile.TemporaryDirectory(prefix="linglink-offline-tts-") as work:
        output = Path(work)
        verify(args.archive, output)
        for code in sorted(ALL_TTS_CODES):
            synthesize(sherpa_onnx, output / "speech", code)
    print(f"PASS: {len(ALL_TTS_CODES)} languages", flush=True)


if __name__ == "__main__":
    main()
