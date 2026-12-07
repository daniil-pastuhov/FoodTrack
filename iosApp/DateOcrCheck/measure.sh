#!/bin/sh
# Measures reading dot-matrix dates: renders the owner's carton layouts as synthetic dot-matrix
# pictures (a time, batch codes and small dotted text beside the date; thin and bold dots; tilted;
# several sizes, dark and light packs, sharp and blurred), a few frames each, and counts the right
# and wrong days read before the date-scan work (old parser, language correction on, first frame
# decides), with the one clean-up blur it had first, and now (DateOcrParser, then
# DateImageCleanup.readAgain: two blurs, then the crop turned level; DateReadVote over the frames).
# Runs Vision on the Mac, so it is close to, not the same as, the phone; takes a few minutes.
#   iosApp/DateOcrCheck/measure.sh [-v] [layout]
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
