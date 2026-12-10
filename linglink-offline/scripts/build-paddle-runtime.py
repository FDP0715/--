#!/usr/bin/env python3
"""Build Android Java/JNI bindings against the ONNX Runtime already in Sherpa."""
import argparse
import os
import shutil
import subprocess
import tarfile
import tempfile
import zipfile
from pathlib import Path, PurePosixPath

ROOT = Path(__file__).resolve().parents[1]
APP = ROOT / "app"
SHERPA = APP / "libs/sherpa-onnx-1.13.8.aar"
VERSION = "1.28.2"
REVISION = "33ca9628233dc8f002435e868d4c2e9f82766ca1"
ANDROID_JAVA = "java/src/main/android"
INCLUDES = (
    "include/",
    "java/src/main/java/",
    "java/src/main/native/",
    ANDROID_JAVA + "/",
    "orttraining/orttraining/training_api/include/",
)


def run(*command):
    subprocess.run([str(x) for x in command], check=True)


def source_tree(work):
    url = f"https://codeload.github.com/microsoft/onnxruntime/tar.gz/{REVISION}"
    command = ["curl", "--http1.1", "--fail", "--location", "--silent", "--show-error",
               "--connect-timeout", "15", "--speed-time", "30", "--speed-limit", "1024", url]
    with subprocess.Popen(command, stdout=subprocess.PIPE) as fetch:
        with tarfile.open(fileobj=fetch.stdout, mode="r|gz") as archive:
            for entry in archive:
                root, _, name = entry.name.partition("/")
                if not entry.isfile() or not (name in {"LICENSE", "ThirdPartyNotices.txt"}
                                               or name.startswith(INCLUDES)):
                    continue
                relative = PurePosixPath(name)
                if root != f"onnxruntime-{REVISION}" or relative.is_absolute() or ".." in relative.parts:
                    raise ValueError(f"Unexpected ONNX Runtime source path: {entry.name}")
                target = work / relative
                target.parent.mkdir(parents=True, exist_ok=True)
                with archive.extractfile(entry) as source, target.open("wb") as output:
                    shutil.copyfileobj(source, output)
        # Consume any remaining compressed trailing bytes before checking curl.
        while fetch.stdout.read(64 * 1024):
            pass
        if fetch.wait():
            raise RuntimeError(f"Could not download ONNX Runtime revision {REVISION}")
    return work


def build(source, work):
    java = Path(os.environ["JAVA_HOME"]) / "bin"
    sdk = Path(os.environ.get("ANDROID_HOME", Path.home() / "Library/Android/sdk"))
    ndk = Path(os.environ.get("ANDROID_NDK_ROOT", sdk / "ndk/29.0.13846066"))
    compiler = next(iter(ndk.glob("toolchains/llvm/prebuilt/*/bin/aarch64-linux-android24-clang")), None)
    if not compiler or not SHERPA.is_file():
        raise RuntimeError("Install the ARM64 Android NDK and run fetch-speech.py first")
    headers = work / "headers"
    classes = work / "classes"
    classes.mkdir()
    headers.mkdir()
    # The upstream CMake-generated header contains optional provider/training flags.
    # This shim targets inference using the existing CPU runtime.
    (headers / "onnxruntime_config.h").write_text(f'#define ORT_VERSION "{VERSION}"\n', encoding="ascii")
    java_files = sorted((source / "java/src/main/java").rglob("*.java"))
    java_files += sorted((source / ANDROID_JAVA).rglob("*.java"))
    if not java_files or not any(file.name == "Fp16Conversions.java" for file in java_files):
        raise ValueError("Missing ONNX Runtime Android Java sources")
    run(java / "javac", "--release", "17", "-h", headers, "-d", classes, *java_files)
    jar = work / f"onnxruntime-java-{VERSION}.jar"
    run(java / "jar", "cf", jar, "-C", classes, ".",
        "-C", source, "LICENSE", "-C", source, "ThirdPartyNotices.txt")
    runtime = work / "libonnxruntime.so"
    with zipfile.ZipFile(SHERPA) as aar:
        with aar.open("jni/arm64-v8a/libonnxruntime.so") as original, runtime.open("wb") as output:
            shutil.copyfileobj(original, output)
    native = source / "java/src/main/native"
    shim = work / "libonnxruntime4j_jni.so"
    run(compiler, "-O2", "-DNDEBUG", "-shared", "-fPIC", "-Wl,-z,max-page-size=16384",
        "-Wl,-soname,libonnxruntime4j_jni.so", "-Wl,--no-undefined",
        "-I", headers, "-I", source / "include", "-I", source / "include/onnxruntime/core/session",
        "-I", source / "orttraining/orttraining/training_api/include",
        *sorted(native.glob("*.c")), "-L", work, "-lonnxruntime", "-o", shim)
    destination = APP / "src/main/jniLibs/arm64-v8a"
    destination.mkdir(parents=True, exist_ok=True)
    jar.replace(APP / "libs" / jar.name)
    shim.replace(destination / shim.name)


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--source-tree", type=Path, help="already extracted source at the pinned revision")
    args = parser.parse_args()
    folder = ROOT / ".sdk-build"
    folder.mkdir(exist_ok=True)
    with tempfile.TemporaryDirectory(prefix="ort-binding-", dir=folder) as temp:
        work = Path(temp)
        build(args.source_tree.resolve() if args.source_tree else source_tree(work / "source"), work)
