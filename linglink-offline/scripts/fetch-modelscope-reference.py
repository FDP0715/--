#!/usr/bin/env python3
"""Download public publisher releases and preserve a per-file digest receipt."""
import argparse
from concurrent.futures import ThreadPoolExecutor
import hashlib
import json
from pathlib import Path
import re
import tempfile
from urllib.parse import quote, urlencode
from urllib.request import Request, urlopen

ROOT = Path(__file__).resolve().parents[1] / "models"
ORIGIN = "https://modelscope.cn"
MARIAN_FILES = ("pytorch_model.bin", "config.json", "generation_config.json", "source.spm",
                "target.spm", "tokenizer_config.json", "vocab.json", "README.md", "metadata.json")
PACKS = {
    "zipformer-ctc": (
        "csukuangfj/sherpa-onnx-zipformer-ctc-small-zh-int8-2025-07-16", "master",
        "reference/zipformer-ctc",
        ("model.int8.onnx", "tokens.txt", "bbpe.model", "README.md"),
    ),
    "hy-mt2": (
        "Tencent-Hunyuan/Hy-MT2-1.8B-GGUF", "master", "reference/hy-mt2",
        ("Hy-MT2-1.8B-Q4_K_M.gguf", "LICENSE.txt", "README.md"),
    ),
    "hy-mt2-1.25bit": (
        "Tencent-Hunyuan/Hy-MT2-1.8B-1.25bit-GGUF", "master", "reference/hy-mt2-1.25bit",
        ("Hy-MT2-1.8B-1.25Bit.gguf", "LICENSE.txt", "README.md"),
    ),
    "hy-mt1-license": (
        "Tencent-Hunyuan/HY-MT1.5-1.8B-GGUF", "acac2122e32c8d7e6221fb135f918f6e6c87ce49",
        "translation", ("License.txt",),
    ),
    "marian-en-zh": (
        "Helsinki-NLP/opus-mt-en-zh", "master", "reference/marian-en-zh", MARIAN_FILES,
    ),
    "marian-zh-en": (
        "Helsinki-NLP/opus-mt-zh-en", "master", "reference/marian-zh-en", MARIAN_FILES,
    ),
    "qwen3-asr-publisher": (
        "Qwen/Qwen3-ASR-0.6B", "master", "reference/qwen3-asr-publisher",
        ("model.safetensors", "README.md", "chat_template.json", "config.json",
         "generation_config.json", "merges.txt", "preprocessor_config.json",
         "tokenizer_config.json", "vocab.json"),
    ),
    "paraformer-publisher": (
        "iic/speech_paraformer-large_asr_nat-zh-cn-16k-common-vocab8404-pytorch", "master",
        "reference/paraformer-publisher",
        ("model.pt", "README.md", "am.mvn", "config.yaml", "configuration.json", "seg_dict", "tokens.json"),
    ),
    "ppocrv6-det": (
        "PaddlePaddle/PP-OCRv6_small_det", "master", "reference/paddleocr-publisher/det",
        ("inference.json", "inference.pdiparams", "inference.yml", "README.md"),
    ),
    "ppocrv6-rec": (
        "PaddlePaddle/PP-OCRv6_small_rec", "master", "reference/paddleocr-publisher/rec",
        ("inference.json", "inference.pdiparams", "inference.yml", "README.md"),
    ),
    "pplcnet-doc-ori": (
        "PaddlePaddle/PP-LCNet_x1_0_doc_ori", "master", "reference/paddleocr-publisher/doc-ori",
        ("inference.json", "inference.pdiparams", "inference.yml", "README.md"),
    ),
}


def fetch(url):
    return urlopen(Request(url, headers={"User-Agent": "LingLink-Offline-model-fetch/1.0"}), timeout=45)


def fetch_file(repo, dest, entry):
    path, revision, sha, size = (entry[key] for key in ("Path", "Revision", "Sha256", "Size"))
    if not re.fullmatch(r"[a-zA-Z0-9][a-zA-Z0-9_.-]*", path):
        raise ValueError(f"Unexpected publisher path: {path}")
    if not re.fullmatch(r"[a-f0-9]{40}", revision) or not re.fullmatch(r"[a-f0-9]{64}", sha):
        raise ValueError(f"No valid published revision or SHA-256 for {path}")
    if not isinstance(size, int) or not 0 < size < 4 * 1024**3:
        raise ValueError(f"Invalid published size for {path}")
    url = f"{ORIGIN}/models/{repo}/resolve/{revision}/{quote(path)}"
    out = dest / path
    with tempfile.TemporaryDirectory(prefix=".publisher-", dir=dest) as stage:
        verified = False
        if out.is_file() and out.stat().st_size == size:
            with out.open("rb") as file:
                verified = hashlib.file_digest(file, "sha256").hexdigest() == sha
        if not verified:
            tmp = Path(stage) / path
            print(f"Downloading {repo}/{path} ({size:,} bytes)", flush=True)
            digest = hashlib.sha256()
            count = 0
            with fetch(url) as remote, tmp.open("wb") as file:
                for block in iter(lambda: remote.read(4 * 1024**2), b""):
                    count += len(block)
                    if count > size:
                        raise ValueError(f"Download exceeded published size: {path}")
                    if count == len(block) and path.endswith(".gguf") and not block.startswith(b"GGUF"):
                        raise ValueError(f"Invalid GGUF header: {path}")
                    digest.update(block)
                    file.write(block)
            if count != size or digest.hexdigest() != sha:
                raise ValueError(f"Downloaded size or SHA-256 did not match publisher metadata: {path}")
            tmp.replace(out)
    print(f"Verified {out.relative_to(ROOT)} SHA-256 {sha}", flush=True)
    return {"path": path, "url": url, "size": size, "sha256": sha}


def install(name):
    repo, revision, directory, files = PACKS[name]
    query = urlencode({"Revision": revision})
    with fetch(f"{ORIGIN}/api/v1/models/{repo}/repo/files?{query}") as response:
        metadata = json.load(response)
    if metadata.get("Success") is not True:
        raise ValueError(f"File inventory unavailable for {repo}")
    inventory = {entry["Path"]: entry for entry in metadata["Data"]["Files"] if entry["Type"] == "blob"}
    dest = ROOT / directory
    dest.mkdir(parents=True, exist_ok=True)
    receipt = [fetch_file(repo, dest, inventory[path]) for path in files]
    if name != "hy-mt1-license":
        tmp = dest / ".publisher.json.part"
        tmp.write_text(json.dumps({"repository": repo, "files": receipt}, indent=2) + "\n", encoding="utf-8")
        tmp.replace(dest / "publisher.json")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--only", action="append", choices=PACKS)
    args = parser.parse_args()
    errors = []
    with ThreadPoolExecutor(max_workers=3) as pool:
        jobs = {name: pool.submit(install, name) for name in dict.fromkeys(args.only or PACKS)}
        for name, job in jobs.items():
            try:
                job.result()
            except (OSError, ValueError, KeyError) as error:
                errors.append(f"{name}: {error}")
    if errors:
        parser.exit(1, "\n".join(errors) + "\n")
