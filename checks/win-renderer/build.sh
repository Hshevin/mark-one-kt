#!/bin/sh
set -eu
cd "$(dirname "$0")/../.."
mkdir -p build/win-renderer

# Use the same MinGW headers / import libraries as Kotlin/Native, even on an ARM Mac.
deps="${KONAN_DATA_DIR:-$HOME/.konan}/dependencies"
if [ -n "${CXX:-}" ]; then
    set -- "$CXX"
else
    set -- "$deps"/llvm-19-*-essentials-*/bin/clang++
    clang=$1
    set -- "$deps"/msys2-mingw-w64-x86_64-*
    sdk=$1
    set -- "$sdk"/lib/gcc/x86_64-w64-mingw32/*
    if ! [ -x "$clang" ] || ! [ -d "$1" ]; then
        echo 'Run cinteropKitWindowMingwX64 first or set CXX to an x86_64 MinGW compiler.' >&2
        exit 2
    fi
    set -- "$clang" -target x86_64-w64-windows-gnu "--sysroot=$sdk" -fuse-ld=lld "-L$1"
fi
# The paint damage scope uses thread_local. Link MinGW's TLS support statically
# so the native probe only needs the Windows system DLLs.
# shellcheck disable=SC2046
"$@" -std=c++17 -fno-exceptions -fno-rtti -O2 -Wall -Wextra -static -s \
    -ffunction-sections -fdata-sections -Wl,--gc-sections,--no-insert-timestamp \
    checks/win-renderer/probe.cpp $(sed -n 's/^linkerOpts = //p' src/nativeInterop/cinterop/win32.def) \
    -lgcc_eh -lwinpthread -o build/win-renderer/MarkIWinTarget.exe
