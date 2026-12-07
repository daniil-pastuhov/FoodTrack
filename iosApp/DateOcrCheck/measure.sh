#!/bin/sh
# Measures reading dot-matrix dates: renders synthetic dot-matrix dates (with a time, batch codes
# and small text beside them, as on milk cartons) at several sizes, dot sizes and blurs, on dark
# and light packs, a few frames each, and counts the right and wrong days read before this change
# (old parser, language correction on, first frame decides) and after it (DateOcrParser, the
# DateImageCleanup pass, the DateReadVote over the frames). Runs Vision on the Mac, so it is close
# to, not the same as, the phone; takes a few minutes. -v prints every picture.
#   iosApp/DateOcrCheck/measure.sh [-v]
set -eu
here=$(cd "$(dirname "$0")" && pwd)
root=$(cd "$here/../.." && pwd)
work=$(mktemp -d)
trap 'rm -rf "$work"' EXIT
swiftc -O -swift-version 5 -o "$work/measure" \
  "$root/iosApp/FoodTracker/Scanner/DateOcrParser.swift" \
  "$root/iosApp/FoodTracker/Scanner/DateImageCleanup.swift" \
  "$root/iosApp/FoodTracker/Scanner/DateReadVote.swift" \
  "$here/measure/OldDateParser.swift" "$here/measure/main.swift"
"$work/measure" "$@"
