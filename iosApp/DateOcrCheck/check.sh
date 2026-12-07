#!/bin/sh
# Checks the printed-date rule (iosApp/FoodTracker/Scanner/DateOcrParser.swift, DateReadVote.swift)
# against the table Android runs too, and the maths of where dates are read and the close-up zoom:
#   iosApp/DateOcrCheck/check.sh [path/to/date_ocr.json]
# The table is shared/src/androidHostTest/fixtures/date_ocr.json, or DATE_OCR_FIXTURE, or the
# argument. Compiles outside the Xcode project with swiftc; needs only the Xcode toolchain; not run
# by CI, so run it after touching the parser or the vote. measure.sh, beside it, measures the
# dot-matrix clean-up pass through Vision on synthetic pictures.
set -eu
here=$(cd "$(dirname "$0")" && pwd)
root=$(cd "$here/../.." && pwd)
fixture=${1:-${DATE_OCR_FIXTURE:-$root/shared/src/androidHostTest/fixtures/date_ocr.json}}
work=$(mktemp -d)
trap 'rm -rf "$work"' EXIT
swiftc -swift-version 5 -o "$work/check" \
  "$root/iosApp/FoodTracker/Scanner/DateOcrParser.swift" \
  "$root/iosApp/FoodTracker/Scanner/DateReadVote.swift" \
  "$here/main.swift"
"$work/check" "$fixture"
