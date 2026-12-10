#!/usr/bin/env python3
"""Archive the exact public Piper Plus voice revision cited by the original app."""
import argparse
import hashlib
import json
from pathlib import Path, PurePosixPath
import re
import tempfile
from urllib.parse import quote
from urllib.request import Request, urlopen

REPO = "ayousanz/piper-plus-tsukuyomi-chan"
REVISION = "36b59c825c36bd386b8960cf3f604382f52f2a87"
WEIGHTS = "tsukuyomi-chan-6lang-fp16.onnx"
WEIGHTS_SHA256 = "5289e9b6eaf21080803b7fe1c4dc85b5491d4c216121207a41df18dd5f68e5d7"
DIRECTORY = Path(__file__).resolve().parents[1] / "models/reference/piper-plus-tsukuyomi-chan"


def fetch(url):
    return urlopen(Request(url, headers={"User-Agent": "LingLink-Offline-model-fetch/1.0"}), timeout=35)


def checksums(file, size):
    sha256 = hashlib.sha256()
    git_blob = hashlib.sha1(f"blob {size}\0".encode())
    with file.open("rb") as stream:
        for data in iter(lambda: stream.read(1024 * 1024), b""):
            sha256.update(data)
            git_blob.update(data)
    return sha256.hexdigest(), git_blob.hexdigest()


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--source", choices=("mirror", "huggingface"), default="mirror")
    args = parser.parse_args()
    origin = "https://hf-mirror.com" if args.source == "mirror" else "https://huggingface.co"
    with fetch(f"{origin}/api/models/{REPO}/revision/{REVISION}?blobs=true") as stream:
        snapshot = json.load(stream)
    if snapshot["sha"] != REVISION:
        raise ValueError("Model registry returned a different revision")
    entries = snapshot["siblings"]
    expected = {entry["rfilename"] for entry in entries}
    if not {WEIGHTS, "config.json", "README.md"}.issubset(expected):
        raise ValueError("Required voice files are missing from the repository listing")
    DIRECTORY.mkdir(parents=True, exist_ok=True)
    receipt = []
    for entry in entries:
        name, size = entry["rfilename"], entry["size"]
        relative = PurePosixPath(name)
        if relative.is_absolute() or ".." in relative.parts or relative.as_posix() != name:
            raise ValueError(f"Unexpected publisher path: {name}")
        if not isinstance(size, int) or not 0 < size < 100 * 1024**2:
            raise ValueError(f"Unexpected file size: {name}")
        lfs = entry.get("lfs") or {}
        sha, git_blob = lfs.get("sha256"), entry.get("blobId")
        if name == WEIGHTS and sha != WEIGHTS_SHA256:
            raise ValueError("Publisher model SHA-256 differs from the pinned checksum")
        if sha is not None:
            if not re.fullmatch(r"[a-f0-9]{64}", sha):
                raise ValueError(f"Invalid SHA-256: {name}")
        elif not re.fullmatch(r"[a-f0-9]{40}", git_blob or ""):
            raise ValueError(f"Missing Git object identity: {name}")
        url = f"{origin}/{REPO}/resolve/{REVISION}/{quote(name)}"
        out = DIRECTORY / name
        out.parent.mkdir(parents=True, exist_ok=True)

        def verify(path):
            if not path.is_file() or path.stat().st_size != size:
                return None
            actual_sha, actual_blob = checksums(path, size)
            return actual_sha if (actual_sha == sha if sha else actual_blob == git_blob) else None

        actual = verify(out)
        if not actual:
            with tempfile.TemporaryDirectory(prefix=".download-", dir=out.parent) as stage:
                partial = Path(stage) / out.name
                print(f"Downloading {name} ({size:,} bytes)", flush=True)
                with fetch(url) as stream, partial.open("wb") as file:
                    count = 0
                    for data in iter(lambda: stream.read(1024 * 1024), b""):
                        count += len(data)
                        if count > size:
                            raise ValueError(f"Downloaded more than the expected size: {name}")
                        file.write(data)
                actual = verify(partial)
                if not actual:
                    raise ValueError(f"File checksum or size did not match publisher metadata: {name}")
                partial.replace(out)
        print(f"Verified {name} SHA-256 {actual}", flush=True)
        receipt.append({"path": name, "size": size, "sha256": actual, "url": url})
    temp = DIRECTORY / ".publisher.json.part"
    temp.write_text(json.dumps({"repository": REPO, "revision": REVISION, "files": receipt},
                               ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
    temp.replace(DIRECTORY / "publisher.json")


if __name__ == "__main__":
    try:
        main()
    except (OSError, KeyError, ValueError) as error:
        raise SystemExit(f"Could not archive Tsukuyomi-chan: {error}") from error
