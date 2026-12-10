#!/usr/bin/env python3
"""Provision a single official HY-MT1.5-1.8B GGUF and verify its LFS hash."""

import argparse
import hashlib
import json
import os
from pathlib import Path
import re
import sys
import tempfile
from urllib.parse import quote, urlencode
from urllib.request import Request, urlopen

BASE = "https://huggingface.co"
REPO = "tencent/HY-MT1.5-1.8B-GGUF"
MODELSCOPE_BASE = "https://modelscope.cn"
MODELSCOPE_REPO = "Tencent-Hunyuan/HY-MT1.5-1.8B-GGUF"
MODEL = "hy-mt1.5-1.8b.gguf"
DEFAULT_DIRECTORY = Path(__file__).resolve().parents[1] / "models" / "translation"
CHUNK = 4 * 1024 * 1024


def fetch(url):
    return urlopen(Request(url, headers={"User-Agent": "LingLink-Offline-model-fetch/1.0"}), timeout=45)


def sha256_file(path):
    with path.open("rb") as file:
        digest = hashlib.sha256()
        for data in iter(lambda: file.read(CHUNK), b""):
            digest.update(data)
    return digest.hexdigest()


def sha256(entry):
    digest = entry.get("lfs", {}).get("sha256", "")
    if not re.fullmatch(r"[a-f0-9]{64}", digest):
        raise ValueError(f"No valid published LFS SHA-256 for {entry['rfilename']}")
    return digest


def select(entries, filename):
    models = [
        entry for entry in entries
        if entry["rfilename"].lower().endswith(".gguf")
        # A split model needs all shards, and this engine deliberately provisions one file.
        and not re.search(r"-\d{5}-of-\d{5}\.gguf$", entry["rfilename"], re.I)
        and isinstance(entry.get("size"), int)
        and entry["size"] > CHUNK
    ]
    if filename:
        eligible = [entry for entry in models if entry["rfilename"] == filename]
    else:
        # Prefer the smallest 2-bit or higher quantization for baseline quality and
        # CPU support; not an assumption that Tencent publishes an exact 1.25-bit GGUF.
        eligible = [
            entry for entry in models
            if re.search(r"(?<![A-Z0-9])(?:I?Q[2-8]|F16|BF16|F32)(?![A-Z0-9])",
                         entry["rfilename"], re.I)
        ]
        # Tencent may publish a single GGUF under a name that omits its quantization.
        if not eligible and len(models) == 1:
            eligible = models
    if not eligible:
        names = ", ".join(sorted(entry["rfilename"] for entry in models)) or "(none)"
        raise ValueError(f"No matching official single-file GGUF. Candidates: {names}")
    return min(eligible, key=lambda entry: (entry["size"], entry["rfilename"]))


def download(url, output, digest, size):
    if output.is_file() and output.stat().st_size == size and sha256_file(output) == digest:
        print(f"Already verified: {output}")
        return
    tmp_path = None
    try:
        with fetch(url) as remote, tempfile.NamedTemporaryFile(
                dir=output.parent, suffix=".part", prefix=MODEL + ".", delete=False) as local:
            tmp_path = Path(local.name)
            actual_digest = hashlib.sha256()
            magic = remote.read(4)
            if magic != b"GGUF":
                raise ValueError("The published artifact did not start with the GGUF header")
            local.write(magic)
            actual_digest.update(magic)
            actual_size = len(magic)
            next_progress = 128 * 1024 * 1024
            for data in iter(lambda: remote.read(CHUNK), b""):
                actual_size += len(data)
                if actual_size > size:
                    raise ValueError("Download exceeded published size")
                local.write(data)
                actual_digest.update(data)
                if actual_size >= next_progress:
                    print(f"Downloaded {actual_size:,} / {size:,} bytes", flush=True)
                    next_progress += 128 * 1024 * 1024
            if actual_size != size or actual_digest.hexdigest() != digest:
                raise ValueError("GGUF size or SHA-256 differs from publisher metadata")
        os.chmod(tmp_path, 0o644)
        os.replace(tmp_path, output)
    finally:
        if tmp_path is not None:
            tmp_path.unlink(missing_ok=True)


def resolve_huggingface(revision, filename):
    rev = quote(revision or "main", safe="")
    with fetch(f"{BASE}/api/models/{REPO}/revision/{rev}?blobs=true") as response:
        metadata = json.load(response)
    revision = metadata["sha"]
    if not re.fullmatch(r"[a-f0-9]{40}", revision):
        raise ValueError("No valid commit resolved for the Tencent GGUF repository")
    artifact = select(metadata["siblings"], filename)
    return artifact, f"{BASE}/{REPO}/resolve/{revision}/{quote(artifact['rfilename'])}"


def resolve_modelscope(revision, filename):
    query = urlencode({"Revision": revision or "master"})
    with fetch(f"{MODELSCOPE_BASE}/api/v1/models/{MODELSCOPE_REPO}/repo/files?{query}") as response:
        metadata = json.load(response)
    if metadata.get("Success") is not True:
        raise ValueError("Tencent's ModelScope repository did not return a file list")
    models = [
        {"rfilename": file["Path"], "size": file["Size"], "revision": file["Revision"],
         "lfs": {"sha256": file["Sha256"]}}
        for file in metadata["Data"]["Files"] if file.get("Type") == "blob" and file.get("IsLFS")
    ]
    artifact = select(models, filename)
    rev = artifact["revision"]
    if not re.fullmatch(r"[a-f0-9]{40}", rev):
        raise ValueError("ModelScope did not return a valid artifact revision")
    path = quote(artifact["rfilename"], safe="/")
    return artifact, f"{MODELSCOPE_BASE}/models/{MODELSCOPE_REPO}/resolve/{rev}/{path}"


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--filename", help="select an exact GGUF filename in the Tencent repository")
    parser.add_argument("--revision", help="publisher branch or commit (defaults to main/master)")
    parser.add_argument("--source", choices=("modelscope", "huggingface"), default="modelscope",
                        help="Tencent's official model registry (default: modelscope)")
    parser.add_argument("--directory", type=Path, default=DEFAULT_DIRECTORY,
                        help="output directory; the app expects the stable filename " + MODEL)
    parser.add_argument("--metadata-only", action="store_true", help="display selection without downloading")
    args = parser.parse_args()

    resolve = resolve_modelscope if args.source == "modelscope" else resolve_huggingface
    artifact, url = resolve(args.revision, args.filename)
    filename = artifact["rfilename"]
    digest = sha256(artifact)
    size = artifact["size"]
    print(f"{filename}\n{size:,} bytes\nSHA-256: {digest}\n{url}", flush=True)
    if not args.metadata_only:
        args.directory.mkdir(parents=True, exist_ok=True)
        output = args.directory / MODEL
        download(url, output, digest, size)
        print(f"Verified translation model: {output}")


if __name__ == "__main__":
    try:
        main()
    except (OSError, ValueError, KeyError) as error:
        sys.exit(f"Could not provision {REPO}: {error}")
