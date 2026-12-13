#!/usr/bin/env bash
set -euo pipefail
repo_root="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
build_root="${ESP32_BUILD_ROOT:-/build/esp32s3}"
ndk_root="${ANDROID_NDK_ROOT:-/home/builder/lib/android-ndk-r30}"
cc="$ndk_root/toolchains/llvm/prebuilt/linux-x86_64/bin/aarch64-linux-android26-clang"
"$cc" "$repo_root/packaging/esp32-android/host-smoke.c" -I"$build_root/host-deps/include" \
    -L"$build_root/host-deps/lib" -lmpc -lmpfr -lgmp -lm -static -Wl,-z,max-page-size=16384 \
    -o "$build_root/host-smoke"
readelf -h "$build_root/host-smoke" | grep -E 'Class:|Data:|Machine:'
qemu-aarch64 "$build_root/host-smoke"
