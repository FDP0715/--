#!/usr/bin/env python3
"""Package a checked local model tree into the archive consumed by LingLink Offline."""
import argparse
import hashlib
import json
import re
import shutil
import zipfile
from pathlib import Path

from android_extra_pack import EXTRA_CODES, extra_files
from android_tts_pack import ALL_TTS_CODES, ESPEAK_PREFIX, voice_files

PART = re.compile(r"[A-Za-z0-9_][A-Za-z0-9_.-]*\Z")
ROOT = Path(__file__).resolve().parents[1]


def build(models, output, tts=(), extras=()):
    files = []
    names = set()
    total = 0
    version = 2 if tts or extras else 1
    limit = (8 if version == 2 else 4) * 1024**3

    def add(path, source, expected=None):
        nonlocal total
        parts = path.split("/")
        if len(path) > 220 or path in names or not all(
            PART.fullmatch(part) or (version == 2 and index == 4 and part == "!v"
                                     and path.startswith(ESPEAK_PREFIX + "voices/!v/"))
            or (version == 2 and index == 5 and path == ESPEAK_PREFIX + "voices/!v/Mr serious")
            for index, part in enumerate(parts)
        ):
            raise ValueError(f"Unsupported or duplicate member: {path}")
        if isinstance(source, bytes):
            digest = hashlib.sha256(source).hexdigest()
            size = len(source)
        else:
            if not source.is_file() or source.is_symlink():
                raise ValueError(f"Unsupported source file: {source}")
            with source.open("rb") as stream:
                digest = hashlib.file_digest(stream, "sha256").hexdigest()
                size = stream.tell()
        if expected is not None and digest != expected:
            raise ValueError(f"Source SHA-256 mismatch: {path}")
        names.add(path)
        total += size
        files.append((source, {"path": path, "size": size, "sha256": digest}))

    for group in ("speech", "translation"):
        for item in sorted((models / group).rglob("*")):
            relative = item.relative_to(models)
            if item.is_dir() or any(
                part.startswith(".") or part in ("extras", "test_wavs") for part in relative.parts
            ):
                continue
            add(relative.as_posix(), item)
    if tts or extras:
        phonemizer = bool({"all", "piper-lessac", "kokoro", "kokoro-v1.0"}.intersection(extras))
        for path, source, digest in voice_files(models, tts, phonemizer):
            add(path, source, digest)
    if extras:
        for path, source, digest in extra_files(models, extras):
            add(path, source, digest)
    if not 0 < total <= limit or len(files) > 1024:
        raise ValueError("Invalid pack size or file count")
    index = json.dumps({"version": version, "files": [info for _, info in files]}, indent=2)
    if len(index.encode()) > 256 * 1024:
        raise ValueError("Manifest is too large")
    output.parent.mkdir(parents=True, exist_ok=True)
    if shutil.disk_usage(output.parent).free < total + 1024**2:
        raise ValueError("Not enough disk space for the output archive")
    print(f"Verified sources for {len(files)} members ({total:,} bytes); writing {output}", flush=True)
    temp = output.with_name(output.name + ".part")
    try:
        compression = zipfile.ZIP_DEFLATED if extras else zipfile.ZIP_STORED
        with zipfile.ZipFile(temp, "w", compression=compression, compresslevel=1 if extras else None) as archive:
            archive.writestr("manifest.json", index)
            for item, info in files:
                if isinstance(item, bytes):
                    archive.writestr(info["path"], item)
                else:
                    archive.write(item, info["path"])
        temp.replace(output)
    finally:
        temp.unlink(missing_ok=True)
    print(f"{output}: {len(files)} files, {total:,} bytes")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--models", type=Path, default=ROOT / "models")
    parser.add_argument("--output", type=Path, default=ROOT / "dist/linglink-offline-models.zip")
    parser.add_argument("--tts", action="append", choices=["core", "all", *sorted(ALL_TTS_CODES)],
                        help="include additional voices; repeat language codes, or select a preset")
    parser.add_argument("--extra", action="append", choices=["all", *sorted(EXTRA_CODES)],
                        help="include a verified alternative backend; repeat to select multiple")
    args = parser.parse_args()
    build(args.models, args.output, args.tts or (), args.extra or ())
