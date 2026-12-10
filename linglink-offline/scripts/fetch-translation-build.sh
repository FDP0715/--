#!/usr/bin/env bash
set -euo pipefail

root="$(cd "$(dirname "$0")/.." && pwd)"
src="$root/app/src/main/cpp"
work="$src/build"
tag=b8157
sha=8c2f4a63a8f229027d972cea28196e79b7023edfc810aaec55292386bd7005dc
archive="$work/llama-$tag.tar.gz"
upstream="$work/llama.cpp-$tag"

mkdir -p "$work"
if [[ ! -f "$archive" ]]; then
    curl --fail --location --retry 2 --connect-timeout 20 --output "$archive.part" \
        "https://codeload.github.com/ggml-org/llama.cpp/tar.gz/refs/tags/$tag"
    mv "$archive.part" "$archive"
fi
actual="$(shasum -a 256 "$archive")"
if [[ "${actual%% *}" != "$sha" ]]; then
    printf 'llama.cpp source checksum mismatch; remove %s and rerun\n' "$archive" >&2
    exit 1
fi
if [[ ! -f "$upstream/CMakeLists.txt" ]]; then
    tar -xzf "$archive" -C "$work"
fi

if [[ "${1:-android}" == host ]]; then
    cmake -S "$src" -B "$work/host" -G Ninja -DCMAKE_BUILD_TYPE=Release
    cmake --build "$work/host" --target translation_smoke --parallel "${JOBS:-6}"
elif [[ "${1:-android}" == android ]]; then
    sdk="${ANDROID_SDK_ROOT:-${ANDROID_HOME:-$HOME/Library/Android/sdk}}"
    ndk="${ANDROID_NDK_ROOT:-$sdk/ndk/29.0.13846066}"
    build="$work/android-arm64"
    cmake -S "$src" -B "$build" -G Ninja -DCMAKE_BUILD_TYPE=Release \
        -DCMAKE_TOOLCHAIN_FILE="$ndk/build/cmake/android.toolchain.cmake" \
        -DANDROID_ABI=arm64-v8a -DANDROID_PLATFORM=android-24 -DANDROID_STL=c++_static
    cmake --build "$build" --target offlinebean_translation --parallel "${JOBS:-6}"
    dest="$root/app/src/main/jniLibs/arm64-v8a"
    mkdir -p "$dest"
    # Keep CMake's unstripped copy for symbolization. Package only the JNI library.
    strip_tool=("$ndk"/toolchains/llvm/prebuilt/*/bin/llvm-strip)
    "${strip_tool[0]}" --strip-unneeded -o "$dest/libofflinebean_translation.so.tmp" \
        "$build/libofflinebean_translation.so"
    mv "$dest/libofflinebean_translation.so.tmp" "$dest/libofflinebean_translation.so"
else
    printf 'Usage: %s [android|host]\n' "$0" >&2
    exit 2
fi
