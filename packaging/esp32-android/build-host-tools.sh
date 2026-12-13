#!/usr/bin/env bash
# Build Android/Bionic host programs only. Reuse locked Espressif target libraries.
set -euo pipefail
stage="${1:-all}"
case "$stage" in dependencies|binutils|gcc|all) ;; *) echo "Usage: $0 [dependencies|binutils|gcc|all]" >&2; exit 2 ;; esac
repo_root="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
cache="$repo_root/.toolchain/esp32-android-port/sources"
build_root="${ESP32_BUILD_ROOT:-/build/esp32s3}"
ndk_root="${ANDROID_NDK_ROOT:-/home/builder/lib/android-ndk-r30}"
ndk_bin="$ndk_root/toolchains/llvm/prebuilt/linux-x86_64/bin"
jobs="${ESP32_BUILD_JOBS:-4}"
prefix="$build_root/android"
deps="$build_root/host-deps"
mkdir -p "$build_root/src" "$build_root/logs" "$prefix" "$deps"
export PATH="$ndk_bin:$PATH"
export CC="$ndk_bin/aarch64-linux-android26-clang"
export CXX="$ndk_bin/aarch64-linux-android26-clang++"
export AR="$ndk_bin/llvm-ar" RANLIB="$ndk_bin/llvm-ranlib" STRIP="$ndk_bin/llvm-strip"
export CFLAGS="-O2 -g0 -std=gnu11"
export CXXFLAGS="-O2 -g0 -std=gnu++11"
export CPPFLAGS="-I$deps/include"
export LDFLAGS="-L$deps/lib -static -static-libstdc++ -Wl,-z,max-page-size=16384"
export MAKEINFO=true
# NDK's static libc contains newer functions even when their declarations are
# hidden at API 26. Raw Autoconf symbol checks otherwise produce false positives.
export ac_cv_func_qsort_r=no
export ac_cv_libctf_qsort_r_signature=unknown
export ac_cv_func_glob=no ac_cv_func_globfree=no ac_cv_func_glob64=no
export ac_cv_func_posix_spawn=no ac_cv_func_posix_spawnp=no
export ac_cv_func_getentropy=no ac_cv_func_getrandom=no
export ac_cv_func_fputc_unlocked=no ac_cv_func_fputs_unlocked=no ac_cv_func_fgetc_unlocked=no
export ac_cv_func_fread_unlocked=no ac_cv_func_fwrite_unlocked=no ac_cv_func_fflush_unlocked=no
host=aarch64-linux-android
build="$(gcc -dumpmachine)"
test -x "$CC"

refresh_api_checks() {
    local dir="$1"
    if [[ -f "$dir/.android-api26-cache-v3" ]]; then return; fi
    for component in libctf libiberty libcpp fixincludes ld gcc; do
        if [[ -f "$dir/$component/config.status" ]]; then
            (cd "$dir/$component"; bash ./config.status --recheck; bash ./config.status)
        fi
    done
    touch "$dir/.android-api26-cache-v3"
}

extract() {
    local name="$1" archive="$2" expected="$3"
    echo "$expected  $cache/$archive" | sha256sum -c -
    if [[ ! -f "$build_root/src/$name/.extracted" ]]; then
        mkdir -p "$build_root/src/$name"
        tar -xf "$cache/$archive" --strip-components=1 -C "$build_root/src/$name"
        touch "$build_root/src/$name/.extracted"
    fi
}

dependency() {
    local name="$1" archive="$2" expected="$3"
    shift 3
    extract "$name" "$archive" "$expected"
    if [[ -f "$build_root/$name-build/.installed" ]]; then return; fi
    mkdir -p "$build_root/$name-build"
    (
        cd "$build_root/$name-build"
        if [[ ! -f Makefile ]]; then
            "$build_root/src/$name/configure" --host="$host" --build="$build" --prefix="$deps" \
                --enable-static --disable-shared "$@"
        fi
        make -j"$jobs"
        make install
        touch .installed
    ) 2>&1 | tee -a "$build_root/logs/$name.log"
}

if [[ "$stage" == dependencies || "$stage" == all ]]; then
    dependency gmp gmp.tar.xz fd4829912cddd12f84181c3451cc752be224643e87fac497b69edddadc49b4f2 --disable-assembly
    dependency mpfr mpfr.tar.xz 0c98a3f1732ff6ca4ea690552079da9c597872d30e96ec28414ee23c95558a7f --with-gmp="$deps"
    dependency mpc mpc.tar.gz 17503d2c395dfcf106b622dc142683c1199431d095367c6aacba6eec30340459 --with-gmp="$deps" --with-mpfr="$deps"
fi

if [[ "$stage" == binutils || "$stage" == gcc || "$stage" == all ]]; then
    extract overlays overlays.tar.gz 2ff44e3932c4209d4be2ea8f4863c4c19d96636fd308ea7c557206be86f92c56
fi

if [[ "$stage" == binutils || "$stage" == all ]]; then
    extract binutils binutils.tar.gz 8b40a6d6e72ec397b6f2e77024e1bd00b3df65b8cd74199acf59fc5fdc882c44
    cp -a "$build_root/src/overlays/xtensa_esp32s3/binutils/." "$build_root/src/binutils/"
    mkdir -p "$build_root/binutils-build"
    (
        cd "$build_root/binutils-build"
        if [[ ! -f Makefile ]]; then
            "$build_root/src/binutils/configure" --host="$host" --build="$build" \
                --target=xtensa-esp32s3-elf --prefix="$prefix" --disable-nls --disable-werror \
                --disable-gdb --disable-gdbserver --disable-sim --disable-gprofng \
                --disable-shared --enable-static --disable-plugins --enable-deterministic-archives \
                --without-debuginfod --without-zstd --without-isl
        fi
        refresh_api_checks "$build_root/binutils-build"
        # Libtool interprets -static as static libtool libraries only. Use
        # -all-static at link time so Bionic itself is included as well.
        if [[ ! -f .all-static-v1 ]]; then
            for object in binutils/*.o gas/*.o ld/*.o; do
                if [[ -f "$object" ]]; then touch "$object"; fi
            done
        fi
        static_ldflags="-L$deps/lib -all-static -static-libstdc++ -Wl,-z,max-page-size=16384"
        make -j"$jobs" LDFLAGS="$static_ldflags" all-binutils all-gas all-ld
        make LDFLAGS="$static_ldflags" install-binutils install-gas install-ld
        touch .all-static-v1
    ) 2>&1 | tee -a "$build_root/logs/binutils.log"
fi

if [[ "$stage" == gcc || "$stage" == all ]]; then
    gcc_digest="$(python3 -c 'import json,sys; print(next(x["sha256"] for x in json.load(open(sys.argv[1])) if x["name"] == "gcc"))' \
        "$repo_root/packaging/esp32-android/source-archives.json")"
    extract gcc gcc.tar.gz "$gcc_digest"
    cp -a "$build_root/src/overlays/xtensa_esp32s3/gcc/." "$build_root/src/gcc/"
    patch_file="$repo_root/packaging/esp32-android/gcc-libcxx-header-order.patch"
    if ! patch -d "$build_root/src/gcc" -p1 -R --dry-run < "$patch_file" >/dev/null 2>&1; then
        patch -d "$build_root/src/gcc" -p1 --forward < "$patch_file"
    fi
    mkdir -p "$build_root/gcc-build"
    (
        cd "$build_root/gcc-build"
        if [[ ! -f Makefile ]]; then
            "$build_root/src/gcc/configure" --host="$host" --build="$build" \
                --target=xtensa-esp32s3-elf --prefix="$prefix" --with-gmp="$deps" --with-mpfr="$deps" --with-mpc="$deps" \
                --enable-languages=c,c++ --disable-bootstrap --disable-multilib --disable-nls \
                --disable-shared --disable-threads --disable-libssp --disable-libgomp --disable-libquadmath \
                --disable-libatomic --disable-libsanitizer --disable-libcc1 --disable-libvtv \
                --disable-lto --disable-plugin --disable-plugins --disable-werror --without-headers \
                --with-newlib --without-isl --disable-__cxa_atexit --with-pkgversion='Pocket ESP32-S3 Android M0 / Espressif 20230208'
        fi
        refresh_api_checks "$build_root/gcc-build"
        # Canadian cross builds still run the compiler to emit its specs. Use
        # QEMU for this introspection instead of requiring another target GCC.
        gcc_for_target="qemu-aarch64 $build_root/gcc-build/gcc/xgcc -B$build_root/gcc-build/gcc/ -wrapper /usr/bin/qemu-aarch64"
        make -j"$jobs" GCC_FOR_TARGET="$gcc_for_target" all-gcc
        make GCC_FOR_TARGET="$gcc_for_target" install-gcc
    ) 2>&1 | tee -a "$build_root/logs/gcc.log"
fi
echo "Completed host-tools stage: $stage"
