#!/usr/bin/env bash
# Builds voltlink-core for iOS on a Mac: a static XCFramework (device, simulator and the
# macOS host slice that `swift test` links) plus the Swift bindings compiled into the app
# module. Run it before `swift test`, `make_xcodeproj.py` or Xcode builds, and again after
# every change under core/. Both outputs are gitignored.
set -euo pipefail

export PATH="$HOME/.cargo/bin:$PATH"
cd "$(dirname "$0")/.."
ios_dir=../ios
lib=libvoltlink_core.a

mac_target="$(rustc -vV | sed -n 's/^host: //p')"
targets=(aarch64-apple-ios aarch64-apple-ios-sim x86_64-apple-ios "$mac_target")
rustup target add "${targets[@]}"
for target in "${targets[@]}"; do
  cargo build --release -p voltlink-core --target "$target"
done

gen=target/uniffi-swift
rm -rf "$gen"
cargo run --quiet -p uniffi-bindgen -- generate "target/$mac_target/release/$lib" \
  --language swift --out-dir "$gen" --no-format

headers="$gen/headers"
mkdir -p "$headers"
cp "$gen/voltlink_coreFFI.h" "$headers/"
cp "$gen/voltlink_coreFFI.modulemap" "$headers/module.modulemap"

xcframework="$ios_dir/Frameworks/VoltLinkCoreFFI.xcframework"
rm -rf "$xcframework"
# Xcode's generic simulator destination links both architectures.
xcrun lipo -create "target/aarch64-apple-ios-sim/release/$lib" \
  "target/x86_64-apple-ios/release/$lib" -output "$gen/$lib"
xcodebuild -create-xcframework \
  -library "target/aarch64-apple-ios/release/$lib" -headers "$headers" \
  -library "$gen/$lib" -headers "$headers" \
  -library "target/$mac_target/release/$lib" -headers "$headers" \
  -output "$xcframework"

mkdir -p "$ios_dir/Core/RustCore"
{
  echo "// swift-format-ignore-file"
  cat "$gen/voltlink_core.swift"
} > "$ios_dir/Core/RustCore/voltlink_core.swift"

echo "voltlink-core: $xcframework and Core/RustCore/voltlink_core.swift updated"
