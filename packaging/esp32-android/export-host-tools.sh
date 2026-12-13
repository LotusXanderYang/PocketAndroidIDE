#!/usr/bin/env bash
set -euo pipefail
repo_root="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
build_root="${ESP32_BUILD_ROOT:-/build/esp32s3}"
ndk_root="${ANDROID_NDK_ROOT:-/home/builder/lib/android-ndk-r30}"
ndk_bin="$ndk_root/toolchains/llvm/prebuilt/linux-x86_64/bin"
destination="$repo_root/packs/arduino-esp32/src/main/jniLibs/arm64-v8a"
out="$build_root/apk-native"
mkdir -p "$out" "$repo_root/.toolchain/esp32-android-port/logs"
for pair in 'gcc:gcc' 'g++:gpp' 'as:as' 'ld:ld' 'ar:ar' 'objcopy:objcopy' 'readelf:readelf'; do
    original="${pair%%:*}"; installed="${pair##*:}"
    cp "$build_root/android/bin/xtensa-esp32s3-elf-$original" "$out/libesp_$installed.so"
    "$ndk_bin/llvm-strip" --strip-unneeded "$out/libesp_$installed.so"
done
for front in cc1 cc1plus collect2; do
    cp "$build_root/android/libexec/gcc/xtensa-esp32s3-elf/12.2.0/$front" "$out/libesp_$front.so"
    "$ndk_bin/llvm-strip" --strip-unneeded "$out/libesp_$front.so"
done
"$ndk_bin/aarch64-linux-android26-clang" "$repo_root/packaging/esp32-android/dispatch.c" \
    -O2 -static -Wl,-z,max-page-size=16384 -o "$out/libesp_dispatch.so"
"$ndk_bin/llvm-strip" --strip-unneeded "$out/libesp_dispatch.so"
mkdir -p "$destination"
cp "$out/"*.so "$destination/"
cp "$build_root/logs/"*.log "$repo_root/.toolchain/esp32-android-port/logs/"
notices="$repo_root/packs/arduino-esp32/src/main/assets/licenses/esp32-host-tools"
mkdir -p "$notices"
for pair in 'gcc:COPYING3' 'gcc:COPYING.RUNTIME' 'binutils:COPYING3' 'gmp:COPYING' 'gmp:COPYING.LESSERv3' 'mpfr:COPYING.LESSER' 'mpc:COPYING.LESSER'; do
    component="${pair%%:*}"; license="${pair##*:}"
    if [[ -f "$build_root/src/$component/$license" ]]; then
        cp "$build_root/src/$component/$license" "$notices/$component-$license"
    fi
done
cp "$repo_root/packaging/esp32-android/source-lock.json" "$notices/source-lock.json"
cp "$repo_root/packaging/esp32-android/gcc-libcxx-header-order.patch" "$notices/"
echo 'Exported Android ARM64 tools to probe APK inputs'
