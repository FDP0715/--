#!/usr/bin/env python3
"""Verify and archive pinned public speech, translation and OCR checkpoints."""
import argparse
from concurrent.futures import ThreadPoolExecutor
import hashlib
import json
from pathlib import Path, PurePosixPath
import re
import shutil
import tarfile
import tempfile
from urllib.parse import quote
from urllib.request import Request, urlopen

from tts_language_catalog import TTS_PACKS

ROOT = Path(__file__).resolve().parents[1] / "models/reference"
PACKS = {
    "paraformer": {
        "repo": "csukuangfj/sherpa-onnx-paraformer-zh-int8-2025-10-07",
        "rev": "52f0cdb5bdde9533c62f2a49c9ec073ab8139820",
        "directory": "paraformer-sherpa-int8",
        "required": ("model.int8.onnx", "tokens.txt"),
    },
    "kokoro": {
        "repo": "csukuangfj/kokoro-int8-multi-lang-v1_1",
        "rev": "1355334be009ccce397060ee639a874137a128fa",
        "directory": "kokoro-v1.1",
        "seed": "kokoro-int8-multi-lang-v1_0.tar.bz2",
        "required": ("model.int8.onnx", "voices.bin", "tokens.txt", "lexicon-zh.txt"),
    },
    "qwen3-asr": {
        "repo": "csukuangfj2/sherpa-onnx-qwen3-asr-0.6B-int8-2026-03-25",
        "rev": "68818b2313fe77bd06f6a7c5068ff3ef59d02b8a",
        "directory": "qwen3-asr-sherpa-int8",
        "required": ("decoder.int8.onnx", "encoder.int8.onnx", "conv_frontend.onnx",
                     "tokenizer/vocab.json", "tokenizer/merges.txt", "tokenizer/tokenizer_config.json"),
        "weights_sha": "4f6885be5959ae26af3089d38ee7972c5fafbeeb1cf8d5e76eab6d8b61ca5771",
    },
    "hy-mt1.5-1.25bit": {
        "repo": "tencent/Hy-MT1.5-1.8B-1.25bit-GGUF",
        "rev": "3d09c4ce7dc00aa7182cb348a760c7d8f6983224",
        "directory": "hy-mt1.5-1.25bit",
        "required": ("Hy-MT1.5-1.8B-1.25bit.gguf", "License.txt", "README.md"),
        "weights_sha": "93e025c93cc082e73a3f142b757623a8b9cf541c020a8013ca4ee669556860ab",
        "exclude": ("Hy-MT-demo.apk",),
    },
    "wren": {
        "repo": "ELEJOAI/Wren-Translate-270M-6L",
        "rev": "2a14d55c4935aa93f7dbfd0d716fc580204e4771",
        "directory": "wren-publisher",
        "source": "huggingface",
        "required": ("model.safetensors", "tokenizer.json", "config.json", "LICENSE"),
        "weights_sha": "511356c8e92be37ddf47f66b8419a49d264093b54b5bc12c690faeb90544cc57",
    },
    "ppocr-det": {
        "repo": "PaddlePaddle/PP-OCRv6_small_det_onnx",
        "rev": "28fe5895c24fd108c19eb3e8479f4ab385fbfc62",
        "directory": "paddleocr-onnx/det",
        "required": ("inference.onnx", "inference.yml", "README.md"),
        "weights_sha": "d73e0058b7a8086bbd57f3d10b8bcd4ff95363f67e06e2762b5e814fe9c9410e",
    },
    "ppocr-rec": {
        "repo": "PaddlePaddle/PP-OCRv6_small_rec_onnx",
        "rev": "b8f84f0b80c529de40b4fbb3544b84fa7233a513",
        "directory": "paddleocr-onnx/rec",
        "required": ("inference.onnx", "inference.yml", "README.md"),
        "weights_sha": "5435fd747c9e0efe15a96d0b378d5bd157e9492ed8fd80edf08f30d02fa24634",
    },
    "ppocr-doc-ori": {
        "repo": "PaddlePaddle/PP-LCNet_x1_0_doc_ori_onnx",
        "rev": "7330ab7039123e46af2dc03154b9969aa412c61d",
        "directory": "paddleocr-onnx/doc-ori",
        "required": ("inference.onnx", "inference.yml", "README.md"),
        "weights_sha": "af9a0a4f317ff0709ce752067807f819cb15d883f8ecad89f28df1c6ee2d9c92",
    },
}

MARIAN_FILES = (
    "onnx/encoder_model_quantized.onnx", "onnx/decoder_model_merged_quantized.onnx",
    "config.json", "generation_config.json", "tokenizer.json", "tokenizer_config.json",
    "source.spm", "target.spm", "vocab.json", "special_tokens_map.json", "README.md",
)
MARIAN_PACKS = {
    f"marian-onnx-{pair}": {
        "repo": f"Xenova/opus-mt-{pair}",
        "rev": revision,
        "directory": f"marian-onnx/{pair}",
        "required": MARIAN_FILES,
        "include": MARIAN_FILES,
    }
    for pair, revision in {
        "en-zh": "046f55aec303cdee3e0318604406d4df20f1e8ea",
        "zh-en": "39d480d52a9ea3065a1f117adfe4dbc55de10e6f",
    }.items()
}


def fetch(url):
    return urlopen(Request(url, headers={"User-Agent": "LingLink-Offline-model-fetch/1.0"}), timeout=45)


def verify(path, entry):
    size = entry["size"]
    if not path.is_file() or path.stat().st_size != size:
        return None
    expected_sha = (entry.get("lfs") or {}).get("sha256")
    expected_blob = entry.get("blobId")
    sha, blob = hashlib.sha256(), hashlib.sha1(f"blob {size}\0".encode())
    with path.open("rb") as stream:
        for data in iter(lambda: stream.read(1024 * 1024), b""):
            sha.update(data)
            if not expected_sha:
                blob.update(data)
    if (expected_sha and sha.hexdigest() == expected_sha) or (
        not expected_sha and blob.hexdigest() == expected_blob
    ):
        return sha.hexdigest()
    return None


def seed_from_archive(archive, dest, files):
    """Reuse only entries whose published newer-revision checksum matches."""
    reused = 0
    with tarfile.open(archive, "r|bz2") as contents, tempfile.TemporaryDirectory(dir=dest) as stage:
        part = Path(stage) / "seed"
        for member in contents:
            path = PurePosixPath(member.name)
            relative = PurePosixPath(*path.parts[1:]).as_posix()
            entry = files.get(relative)
            if not member.isfile() or not entry or member.size != entry["size"]:
                continue
            out = dest / relative
            if verify(out, entry):
                continue
            with contents.extractfile(member) as stream, part.open("wb") as file:
                shutil.copyfileobj(stream, file)
            if verify(part, entry):
                out.parent.mkdir(parents=True, exist_ok=True)
                part.replace(out)
                reused += 1
    print(f"Reused {reused} byte-identical files for {dest.name}", flush=True)


def install(name, pack, origin):
    repo, rev = pack["repo"], pack["rev"]
    with fetch(f"{origin}/api/models/{repo}/revision/{rev}?blobs=true") as stream:
        snapshot = json.load(stream)
    if snapshot.get("sha") != rev:
        raise ValueError(f"{repo}: wrong publisher revision")
    files = {}
    for entry in snapshot["siblings"]:
        path, size = entry["rfilename"], entry["size"]
        if path in pack.get("exclude", ()) or ("include" in pack and path not in pack["include"]):
            continue
        relative = PurePosixPath(path)
        if relative.is_absolute() or ".." in relative.parts or relative.as_posix() != path or path in files:
            raise ValueError(f"Unexpected publisher path: {path}")
        if not isinstance(size, int) or not 0 <= size < 2 * 1024**3:
            raise ValueError(f"Unexpected published size: {path}")
        sha = (entry.get("lfs") or {}).get("sha256")
        git_blob = entry.get("blobId")
        if not (re.fullmatch(r"[a-f0-9]{64}", sha or "") if sha else re.fullmatch(r"[a-f0-9]{40}", git_blob or "")):
            raise ValueError(f"Missing publisher digest for {path}")
        files[path] = entry
    required = pack["required"]
    if not set(required).issubset(files):
        raise ValueError(f"{repo}: missing required model files")
    weights = required[0]
    if pack.get("weights_sha") and (files[weights].get("lfs") or {}).get("sha256") != pack["weights_sha"]:
        raise ValueError(f"{repo}: publisher weight digest differs from the pinned checksum")
    dest = ROOT / pack["directory"]
    dest.mkdir(parents=True, exist_ok=True)
    seed = pack.get("seed")
    if seed and (ROOT / seed).is_file() and not (dest / "publisher.json").is_file():
        seed_from_archive(ROOT / seed, dest, files)

    def install_file(item):
        path, entry = item
        out = dest / path
        url = f"{origin}/{repo}/resolve/{rev}/{quote(path)}"
        digest = verify(out, entry)
        if not digest:
            print(f"Downloading {name}/{path} ({entry['size']:,} bytes)", flush=True)
            out.parent.mkdir(parents=True, exist_ok=True)
            with tempfile.TemporaryDirectory(prefix=".download-", dir=out.parent) as stage:
                part = Path(stage) / out.name
                with fetch(url) as stream, part.open("wb") as file:
                    size = 0
                    for data in iter(lambda: stream.read(1024 * 1024), b""):
                        size += len(data)
                        if size > entry["size"]:
                            raise ValueError(f"{path}: exceeds publisher size")
                        file.write(data)
                digest = verify(part, entry)
                if not digest:
                    raise ValueError(f"{path}: failed publisher digest validation")
                part.replace(out)
        return {"path": path, "url": url, "sha256": digest, "size": entry["size"]}

    # Check the model first; if the host won't provide weights, don't fetch its sidecars.
    receipt = [install_file((weights, files.pop(weights)))]
    with ThreadPoolExecutor(max_workers=3) as pool:
        receipt.extend(pool.map(install_file, files.items()))
    temp = dest / ".publisher.json.part"
    temp.write_text(json.dumps({"repository": repo, "revision": rev, "files": receipt},
                               indent=2, ensure_ascii=False) + "\n", encoding="utf-8")
    temp.replace(dest / "publisher.json")
    print(f"Verified {len(receipt)} files ({sum(item['size'] for item in receipt):,} bytes): {dest}", flush=True)


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    all_packs = PACKS | TTS_PACKS | MARIAN_PACKS
    parser.add_argument("--only", action="append", choices=all_packs)
    parser.add_argument("--tts", action="store_true", help="select the supplemental offline TTS voices")
    parser.add_argument("--source", choices=("mirror", "huggingface"), help="override each snapshot's default host")
    options = parser.parse_args()
    sites = {"mirror": "https://hf-mirror.com", "huggingface": "https://huggingface.co"}
    selected = options.only or (TTS_PACKS if options.tts else PACKS)
    failures = []
    with ThreadPoolExecutor(max_workers=4 if all(name in TTS_PACKS for name in selected) else 2) as pool:
        jobs = {
            name: pool.submit(install, name, all_packs[name],
                              sites[options.source or all_packs[name].get("source", "mirror")])
            for name in dict.fromkeys(selected)
        }
        for name, result in jobs.items():
            try:
                result.result()
            except (OSError, KeyError, ValueError, tarfile.TarError) as error:
                failures.append(f"{name}: {error}")
    if failures:
        parser.exit(1, "\n".join(failures) + "\n")
