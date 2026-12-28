#!/bin/sh
# Offline macOS host test. Put the project's Kotlin/Native bin directory on PATH first.
set -eu
tests=$(cd "$(dirname "$0")" && pwd)
root=$(cd "$tests/../../.." && pwd)
interop="$root/src/nativeInterop/cinterop"
out="$root/tmp/frame-clock-bridge"
mkdir -p "$out"
cd "$out"
clang++ -std=c++17 -O1 -Wall -Wextra -Werror -DMARKI_CLOCK_BRIDGE -I"$tests" -I"$interop" \
    -c "$tests/Driver.cpp" -o driver.o
cinterop -Xoverride-konan-properties airplaneMode=true -def "$tests/bridge.def" \
    -compiler-option "-I$interop" -o bridge
kotlinc-native -Xoverride-konan-properties=airplaneMode=true -library bridge.klib \
    -linker-option "$out/driver.o" -linker-option -lc++ \
    "$root/src/commonMain/kotlin/io/github/hshevin/marki/FrameClock.kt" \
    "$root/src/interopMain/kotlin/io/github/hshevin/marki/SystemFrameClock.kt" \
    "$tests/Binding.kt" -entry io.github.hshevin.marki.main -o binding
./binding.kexe
