#!/usr/bin/env python3
"""Download or verify publisher-pinned reference archives (not app model packs)."""

import argparse
from concurrent.futures import ThreadPoolExecutor
from dataclasses import dataclass
import hashlib
from pathlib import Path
import subprocess
import tempfile


ROOT = Path(__file__).resolve().parents[1]
DESTINATION = ROOT / "models" / "reference"
SHERPA = "https://github.com/k2-fsa/sherpa-onnx/releases/download"


@dataclass(frozen=True)
class Archive:
    family: str
    tag: str
    filename: str
    sha256: str
    max_mib: int

    @property
    def url(self):
        return f"{SHERPA}/{self.tag}/{self.filename}"


ARCHIVES = (
    Archive(
        "paraformer", "asr-models",
        "sherpa-onnx-paraformer-zh-int8-2025-10-07.tar.bz2",
        "a071ee5419e14adb34d7f970ab98105a45e6608018b168f023ca2e4810744abe", 250,
    ),
    Archive(
        "zipformer-ctc", "asr-models",
        "sherpa-onnx-zipformer-ctc-small-zh-int8-2025-07-16.tar.bz2",
        "6a71c0cc442ba85ac1455ca23e4561e2a1ef18e55269a184a649d54e9cd0524c", 60,
    ),
    Archive(
        "kokoro", "tts-models", "kokoro-int8-multi-lang-v1_1.tar.bz2",
        "259c9c8bc906d6078e4e0570421885dabb68b539c2f970fcbb890a58eeaf3e9c", 160,
    ),
    Archive(
        "kokoro-v1.0", "tts-models", "kokoro-int8-multi-lang-v1_0.tar.bz2",
        "72c347230107ef8a31098ec4d468a605244beef5f1ed00db97efa13518800653", 160,
    ),
    Archive(
        "qwen3-asr", "asr-models", "sherpa-onnx-qwen3-asr-0.6B-int8-2026-03-25.tar.bz2",
        "393f8a14e2f5fb96746aaab342997a40641001fbd5bf9592a080a8329178ee96", 900,
    ),
)


def verify(archive, path):
    digest = hashlib.sha256()
    size = 0
    with path.open("rb") as stream:
        for data in iter(lambda: stream.read(1024 * 1024), b""):
            digest.update(data)
            size += len(data)
    if digest.hexdigest() != archive.sha256:
        raise ValueError(f"SHA-256 mismatch: {path.name}")
    return size


def install(archive, verify_only):
    target = DESTINATION / archive.filename
    if target.exists() or verify_only:
        return verify(archive, target)
    print(f"Downloading {archive.url}", flush=True)
    with tempfile.TemporaryDirectory(prefix=".download-", dir=DESTINATION) as stage:
        partial = Path(stage) / archive.filename
        subprocess.run(
            [
                "curl", "--fail", "--location", "--show-error", "--silent",
                "--retry", "1", "--connect-timeout", "20", "--max-time", "180",
                "--speed-time", "25", "--speed-limit", "65536",
                "--max-filesize", str(archive.max_mib * 1024 * 1024),
                "--proto", "=https", "--proto-redir", "=https",
                "--output", str(partial), archive.url,
            ],
            check=True,
        )
        size = verify(archive, partial)
        partial.replace(target)
    return size


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--verify", action="store_true", help="verify archived downloads without networking")
    parser.add_argument(
        "--family", action="append", choices=[archive.family for archive in ARCHIVES],
        help="download or verify only this family (repeatable; default: all)",
    )
    args = parser.parse_args()
    if not args.verify:
        DESTINATION.mkdir(parents=True, exist_ok=True)
    selected = tuple(archive for archive in ARCHIVES if not args.family or archive.family in args.family)
    failures = []
    with ThreadPoolExecutor(max_workers=min(len(selected), 4)) as pool:
        futures = {archive: pool.submit(install, archive, args.verify) for archive in selected}
        for archive, future in futures.items():
            try:
                size = future.result()
            except (OSError, ValueError, subprocess.CalledProcessError) as error:
                failures.append(f"{archive.family}: {error}")
                continue
            print(f"{archive.filename}  {size:,} bytes  SHA-256 {archive.sha256}", flush=True)
    if failures:
        parser.exit(1, "\n".join(failures) + "\n")


if __name__ == "__main__":
    main()
