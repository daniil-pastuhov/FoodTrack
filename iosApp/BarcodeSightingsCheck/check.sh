#!/bin/sh
# Checks when the camera reports a barcode (one report per code coming into view, never again
# while it stays there, whatever else is in view):
#   iosApp/BarcodeSightingsCheck/check.sh
# Copies `BarcodeSightings` out of Scanner/CameraScannerView.swift (which needs UIKit and
# AVFoundation as a whole), compiles it with main.swift outside the Xcode project and runs it.
# Needs only the Xcode toolchain; not run by CI, so run it after touching BarcodeSightings.
set -eu
here=$(cd "$(dirname "$0")" && pwd)
root=$(cd "$here/../.." && pwd)
source="$root/iosApp/FoodTracker/Scanner/CameraScannerView.swift"
work=$(mktemp -d)
trap 'rm -rf "$work"' EXIT
{
    echo "import Foundation"
    awk '/^\/\/ MARK: - BarcodeSightings$/ { on = 1 } /^\/\/ MARK: - End BarcodeSightings$/ { on = 0 } on' "$source"
} > "$work/BarcodeSightings.swift"
if ! grep -q "struct BarcodeSightings" "$work/BarcodeSightings.swift"; then
    echo "BarcodeSightings not found in $source" >&2
    exit 2
fi
swiftc -swift-version 5 -o "$work/check" "$work/BarcodeSightings.swift" "$here/main.swift"
"$work/check"
