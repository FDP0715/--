#!/usr/bin/env python3
"""Synthesize every selected alternative on a host using Sherpa-ONNX 1.13.8."""

import argparse
import math
import wave
from array import array
from pathlib import Path
import sys

import sherpa_onnx as sherpa


KOKORO_ROUTES = {
    "kokoro": {
        "en": (2, "en"),
        "zh": (3, "en-us"),
        "zh-Hant": (3, "en-us"),
    },
    "kokoro-v1.0": {
        "en": (3, "en-us"),
        "zh": (45, "en-us"),
        "zh-Hant": (45, "en-us"),
        "es": (28, "es"),
        "fr": (30, "fr"),
        "hi": (31, "hi"),
        "it": (35, "it"),
        "pt": (42, "pt-br"),
    },
}
SAMPLES = {
    "en": "Hello world. Today is December 10, and I have 23 apples.",
    "zh": "你好，今天是12月10日，下午两点见。",
    "zh-Hant": "請問車站在哪裡？離線語音可以讀出這段繁體中文。",
    "es": "¿Dónde está la estación de tren más cercana?",
    "fr": "Bonjour ! Où est la gare la plus proche ?",
    "hi": "नमस्ते, सबसे नज़दीकी रेलवे स्टेशन कहाँ है?",
    "it": "Buongiorno, dov’è la stazione più vicina?",
    "pt": "Bom dia! Onde fica a estação mais próxima?",
}


def synthesize(speech, backend, wav_dir):
    directory = speech / "tts-alternatives" / backend
    data = str(speech / "tts/espeak-ng-data")
    if backend == "piper-lessac":
        vits = sherpa.OfflineTtsVitsModelConfig(
            model=str(directory / "en_US-lessac-low.onnx"),
            tokens=str(directory / "tokens.txt"),
            data_dir=data,
        )
        config = sherpa.OfflineTtsConfig(model=sherpa.OfflineTtsModelConfig(vits=vits, num_threads=2))
        if not config.validate():
            raise ValueError(f"{backend}: invalid configuration")
        verify_audio(sherpa.OfflineTts(config).generate(SAMPLES["en"], sid=0, speed=1.0),
                     16000, f"{backend}-en", wav_dir)
        return

    for language, (sid, espeak_voice) in KOKORO_ROUTES[backend].items():
        mandarin = language in {"zh", "zh-Hant"}
        lexicons = ("lexicon-us-en.txt", "lexicon-zh.txt") if mandarin else ()
        rules = ("date-zh.fst", "phone-zh.fst", "number-zh.fst") if mandarin else ()
        kokoro = sherpa.OfflineTtsKokoroModelConfig(
            model=str(directory / "model.int8.onnx"),
            voices=str(directory / "voices.bin"),
            tokens=str(directory / "tokens.txt"),
            data_dir=data,
            lexicon=",".join(str(directory / name) for name in lexicons),
            lang=espeak_voice,
        )
        config = sherpa.OfflineTtsConfig(
            model=sherpa.OfflineTtsModelConfig(kokoro=kokoro, num_threads=2),
            rule_fsts=",".join(str(directory / name) for name in rules),
            max_num_sentences=1,
        )
        if not config.validate():
            raise ValueError(f"{backend}/{language}: invalid configuration")
        tts = sherpa.OfflineTts(config)
        expected_speakers = 103 if backend == "kokoro" else 54
        if tts.num_speakers != expected_speakers:
            raise ValueError(f"{backend}/{language}: wrong model speaker count {tts.num_speakers}")
        generation = sherpa.GenerationConfig()
        generation.sid = sid
        # Older Android releases take the raw traditional script; newer ones simplify it.
        text = SAMPLES[language]
        verify_audio(tts.generate(text, generation), 24000, f"{backend}-{language}", wav_dir)
        if language == "zh-Hant":
            simplified = "请问车站在哪里？离线语音可以读出这段繁体中文。"
            verify_audio(tts.generate(simplified, generation), 24000,
                         f"{backend}-{language}-normalized", wav_dir)


def verify_audio(audio, rate, name, wav_dir):
    samples = audio.samples
    if (audio.sample_rate != rate or len(samples) < rate // 5
            or not all(map(math.isfinite, samples)) or max(map(abs, samples)) < 0.003):
        raise ValueError(f"{name}: silence or invalid audio at {audio.sample_rate} Hz")
    if wav_dir:
        pcm = array("h", (round(max(-1, min(1, x)) * 32767) for x in samples))
        if sys.byteorder == "big":
            pcm.byteswap()
        with wave.open(str(wav_dir / f"{name}.wav"), "wb") as out:
            out.setparams((1, 2, rate, 0, "NONE", "not compressed"))
            out.writeframes(pcm.tobytes())
    print(f"{name}: {len(samples) / rate:.2f} s at {rate} Hz", flush=True)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("speech_root", type=Path)
    parser.add_argument("--backend", action="append", choices=[*KOKORO_ROUTES, "piper-lessac"])
    parser.add_argument("--wav-dir", type=Path)
    opts = parser.parse_args()
    if sherpa.__version__ != "1.13.8":
        parser.error(f"Install sherpa-onnx==1.13.8 to match the Android AAR (found {sherpa.__version__})")
    if opts.wav_dir:
        opts.wav_dir.mkdir(parents=True, exist_ok=True)
    for backend in opts.backend or [*KOKORO_ROUTES, "piper-lessac"]:
        synthesize(opts.speech_root.resolve(), backend, opts.wav_dir)


if __name__ == "__main__":
    main()
