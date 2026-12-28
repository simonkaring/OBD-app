#!/usr/bin/env bash
# Builds voltlink-core for Android: device libraries, Kotlin bindings, and a host
# library for JVM unit tests. Called by the `buildRustCore` Gradle task.
# Usage: build-android.sh <jniLibs-out> <kotlin-out> <host-lib-out>
set -euo pipefail

jni_out=$1 kotlin_out=$2 host_out=$3
export PATH="$HOME/.cargo/bin:$PATH"
cd "$(dirname "$0")/.."

case "$(uname -s)" in
  Darwin) host_lib=libvoltlink_core.dylib ;;
  *) host_lib=libvoltlink_core.so ;;
esac

rm -rf "$jni_out" "$kotlin_out" "$host_out"
mkdir -p "$jni_out" "$kotlin_out" "$host_out"

cargo ndk -t arm64-v8a -t armeabi-v7a -t x86_64 -t x86 -o "$jni_out" build --release -p voltlink-core
cargo build --release -p voltlink-core
cp "target/release/$host_lib" "$host_out/"
cargo run --quiet -p uniffi-bindgen -- generate "target/release/$host_lib" \
  --language kotlin --out-dir "$kotlin_out" --no-format
