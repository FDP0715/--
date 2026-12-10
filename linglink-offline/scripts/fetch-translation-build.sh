#!/usr/bin/env bash
set -euo pipefail

root="$(cd "$(dirname "$0")/.." && pwd)"
src="$root/app/src/main/cpp"
work="$src/build"
revision=1e411d8f5a1e23525fa3265dfb4bd76265465397
sha=e7b9788ae7d41bf388ce4f89d38d372ed17aab2c2da1169f7620acb8419c8e51
archive="$work/llama-$revision.tar.gz"
upstream="$work/llama.cpp-$revision"
compat="$src/translation_stq_compat.patch"

mkdir -p "$work"
if [[ ! -f "$archive" ]]; then
    curl --http1.1 --fail --location --retry 2 --connect-timeout 20 --output "$archive.part" \
        "https://codeload.github.com/ggml-org/llama.cpp/tar.gz/$revision"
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
if ! patch --reverse --force --dry-run -d "$upstream" -p1 -i "$compat" >/dev/null 2>&1; then
    patch --forward --batch -d "$upstream" -p1 -i "$compat"
fi

if [[ "${1:-android}" == host ]]; then
    build="$work/host-stq"
    cmake -S "$src" -B "$build" -G Ninja -DCMAKE_BUILD_TYPE=Release -DLLAMA_SOURCE_DIR="$upstream"
    cmake --build "$build" --target translation_smoke --parallel "${JOBS:-6}"
elif [[ "${1:-android}" == android ]]; then
    sdk="${ANDROID_SDK_ROOT:-${ANDROID_HOME:-$HOME/Library/Android/sdk}}"
    ndk="${ANDROID_NDK_ROOT:-$sdk/ndk/29.0.13846066}"
    build="$work/android-stq"
    cmake -S "$src" -B "$build" -G Ninja -DCMAKE_BUILD_TYPE=Release \
        -DLLAMA_SOURCE_DIR="$upstream" \
        -DCMAKE_TOOLCHAIN_FILE="$ndk/build/cmake/android.toolchain.cmake" \
        -DANDROID_ABI=arm64-v8a -DANDROID_PLATFORM=android-24 -DANDROID_STL=c++_static
    cmake --build "$build" --target linglink_offline_translation --parallel "${JOBS:-6}"
    dest="$root/app/src/main/jniLibs/arm64-v8a"
    mkdir -p "$dest"
    # Keep CMake's unstripped copy for symbolization. Package only the JNI library.
    strip_tool=("$ndk"/toolchains/llvm/prebuilt/*/bin/llvm-strip)
    "${strip_tool[0]}" --strip-unneeded -o "$dest/liblinglink_offline_translation.so.tmp" \
        "$build/liblinglink_offline_translation.so"
    mv "$dest/liblinglink_offline_translation.so.tmp" "$dest/liblinglink_offline_translation.so"
else
    printf 'Usage: %s [android|host]\n' "$0" >&2
    exit 2
fi
