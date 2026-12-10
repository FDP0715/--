#!/usr/bin/env python3
"""Install and verify the pinned public Sherpa runtime and speech models."""

import argparse
import hashlib
import json
import shutil
import subprocess
import tarfile
import tempfile
from dataclasses import dataclass
from pathlib import Path, PurePosixPath


ROOT = Path(__file__).resolve().parents[1]
SPEECH = ROOT / "models" / "speech"
RELEASES = "https://github.com/k2-fsa/sherpa-onnx/releases/download"
# This release supports Supertonic 3 and still ships the eSpeak frontend for Piper/Mimic3.
SHERPA_VERSION = "1.13.8"
AAR = ROOT / "app" / "libs" / f"sherpa-onnx-{SHERPA_VERSION}.aar"
AAR_SHA256 = "633c24321e06b1fe79feafa03ea16cbc0f8a286641e2da3559bac91bdb13bd96"
RECEIPT = "speech-pack.json"
VAD_NAME = "silero_vad.onnx"
VAD_SHA256 = "9e2449e1087496d8d4caba907f23e0bd3f78d91fa552479bb9c23ac09cbb1fd6"


@dataclass(frozen=True)
class Pack:
    name: str
    tag: str
    sha256: str
    files: tuple
    trees: tuple = ()
    extra: bool = False

    @property
    def archive(self):
        return f"{self.name}.tar.bz2"

    @property
    def url(self):
        return f"{RELEASES}/{self.tag}/{self.archive}"

    @property
    def destination(self):
        return (SPEECH / "extras" if self.extra else SPEECH) / self.name

    def includes(self, name):
        return name in self.files or any(name.startswith(f"{tree}/") for tree in self.trees)


PACKS = (
    Pack(
        "sherpa-onnx-sense-voice-zh-en-ja-ko-yue-int8-2024-07-17",
        "asr-models",
        "7d1efa2138a65b0b488df37f8b89e3d91a60676e416f515b952358d83dfd347e",
        ("model.int8.onnx", "tokens.txt", "README.md"),
        ("test_wavs",),
    ),
    Pack(
        "vits-melo-tts-zh_en",
        "tts-models",
        "e58351ed7149f290a54534538badd4077cdbe6fddc964b24d0bee870415d1514",
        (
            "model.onnx", "tokens.txt", "lexicon.txt", "phone.fst", "date.fst",
            "number.fst", "new_heteronym.fst", "LICENSE", "README.md",
        ),
    ),
    Pack(
        "sherpa-onnx-whisper-tiny.en",
        "asr-models",
        "2bd6cf965c8bb3e068ef9fa2191387ee63a9dfa2a4e37582a8109641c20005dd",
        ("tiny.en-encoder.int8.onnx", "tiny.en-decoder.int8.onnx", "tiny.en-tokens.txt"),
        ("test_wavs",),
        extra=True,
    ),
    Pack(
        "vits-piper-en_US-lessac-low-int8",
        "tts-models",
        "af63fbe60d8bdcfccdee61ba057304a11dfc077145da383d4d351ec3c594d5e2",
        ("en_US-lessac-low.onnx", "en_US-lessac-low.onnx.json", "tokens.txt", "MODEL_CARD"),
        ("espeak-ng-data",),
        extra=True,
    ),
)


def sha256(file):
    with file.open("rb") as stream:
        digest = hashlib.sha256()
        for data in iter(lambda: stream.read(1024 * 1024), b""):
            digest.update(data)
        return digest.hexdigest()


def verify_hash(file, expected):
    if not file.is_file():
        raise ValueError(f"Missing file: {file}")
    if sha256(file) != expected:
        raise ValueError(f"SHA-256 mismatch: {file}")


def download(url, filename, expected, cache):
    target = cache / filename
    if not target.exists():
        print(f"Downloading {url}", flush=True)
        with tempfile.TemporaryDirectory(prefix=".download-", dir=cache) as stage:
            partial = Path(stage) / filename
            subprocess.run(
                [
                    "curl", "--fail", "--location", "--show-error", "--silent",
                    "--retry", "3", "--connect-timeout", "30", "--max-time", "1800",
                    "--proto", "=https", "--proto-redir", "=https",
                    "--output", str(partial), url,
                ],
                check=True,
            )
            verify_hash(partial, expected)
            partial.replace(target)
    else:
        verify_hash(target, expected)
    return target


def verify_pack(pack, directory):
    receipt = json.loads((directory / RECEIPT).read_text(encoding="utf-8"))
    if receipt["url"] != pack.url or receipt["archive_sha256"] != pack.sha256:
        raise ValueError(f"Unexpected download receipt: {directory}")
    files = receipt["files"]
    if not set(pack.files).issubset(files) or any(
        not any(name.startswith(f"{tree}/") for name in files) for tree in pack.trees
    ):
        raise ValueError(f"Incomplete speech pack: {directory}")
    for name, digest in files.items():
        path = PurePosixPath(name)
        if path.is_absolute() or ".." in path.parts or not pack.includes(name):
            raise ValueError(f"Unexpected installed path: {name}")
        verify_hash(directory / name, digest)


def install_pack(pack, cache):
    destination = pack.destination
    if destination.exists():
        verify_pack(pack, destination)
    else:
        archive = download(pack.url, pack.archive, pack.sha256, cache)
        destination.parent.mkdir(parents=True, exist_ok=True)
        with tempfile.TemporaryDirectory(prefix=".speech-", dir=destination.parent) as stage:
            staged_pack = Path(stage) / pack.name
            staged_pack.mkdir()
            files = {}
            with tarfile.open(archive, "r:bz2") as contents:
                for member in contents:
                    path = PurePosixPath(member.name)
                    if not path.parts or path.parts[0] != pack.name or ".." in path.parts:
                        raise ValueError(f"Unexpected archive path: {member.name}")
                    if member.isdir() or len(path.parts) < 2:
                        continue
                    name = "/".join(path.parts[1:])
                    if not pack.includes(name):
                        continue
                    if not member.isfile() or name in files:
                        raise ValueError(f"Expected a unique regular file: {member.name}")
                    target = staged_pack / name
                    target.parent.mkdir(parents=True, exist_ok=True)
                    with contents.extractfile(member) as source, target.open("wb") as output:
                        shutil.copyfileobj(source, output)
                    files[name] = sha256(target)
            (staged_pack / RECEIPT).write_text(
                json.dumps(
                    {"url": pack.url, "archive_sha256": pack.sha256, "files": files},
                    indent=2, sort_keys=True,
                ) + "\n",
                encoding="utf-8",
            )
            verify_pack(pack, staged_pack)
            staged_pack.rename(destination)
    print(f"Verified {destination.relative_to(ROOT)}", flush=True)


def run(args, cache):
    if not args.verify and not AAR.exists():
        source = download(f"{RELEASES}/v{SHERPA_VERSION}/{AAR.name}", AAR.name, AAR_SHA256, cache)
        AAR.parent.mkdir(parents=True, exist_ok=True)
        with tempfile.TemporaryDirectory(prefix=".sherpa-", dir=AAR.parent) as stage:
            staged = Path(stage) / AAR.name
            shutil.copyfile(source, staged)
            verify_hash(staged, AAR_SHA256)
            staged.replace(AAR)
    verify_hash(AAR, AAR_SHA256)
    print(f"Verified {AAR.relative_to(ROOT)}", flush=True)
    if args.vad:
        vad = SPEECH / "extras" / "silero-vad" / VAD_NAME
        if not args.verify and not vad.exists():
            source = download(f"{RELEASES}/asr-models/{VAD_NAME}", VAD_NAME, VAD_SHA256, cache)
            vad.parent.mkdir(parents=True, exist_ok=True)
            with tempfile.TemporaryDirectory(prefix=".silero-", dir=vad.parent) as stage:
                staging = Path(stage) / VAD_NAME
                shutil.copyfile(source, staging)
                verify_hash(staging, VAD_SHA256)
                staging.replace(vad)
        verify_hash(vad, VAD_SHA256)
        print(f"Verified {vad.relative_to(ROOT)}", flush=True)
    for pack in PACKS:
        if pack.extra and not args.extras:
            continue
        if args.verify:
            verify_pack(pack, pack.destination)
            print(f"Verified {pack.destination.relative_to(ROOT)}", flush=True)
        else:
            install_pack(pack, cache)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--extras", action="store_true", help="also install/verify Whisper and Piper")
    parser.add_argument("--vad", action="store_true", help="also install/verify the optional Silero VAD model")
    parser.add_argument("--verify", action="store_true", help="verify installed files without downloading")
    parser.add_argument("--cache-dir", type=Path, help="reuse or retain the original checked archives")
    args = parser.parse_args()
    try:
        if args.verify:
            run(args, None)
        elif args.cache_dir:
            args.cache_dir.mkdir(parents=True, exist_ok=True)
            run(args, args.cache_dir)
        else:
            with tempfile.TemporaryDirectory(prefix="sherpa-speech-") as cache:
                run(args, Path(cache))
    except (OSError, ValueError, KeyError, tarfile.TarError, subprocess.CalledProcessError) as error:
        parser.exit(1, f"Speech setup failed: {error}\n")


if __name__ == "__main__":
    main()
