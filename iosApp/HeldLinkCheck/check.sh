#!/bin/sh
# Checks what a link into the app does while the add/edit form is open (waits for its "Discard
# changes?" when it holds unsaved changes, opens at once otherwise):
#   iosApp/HeldLinkCheck/check.sh
# Copies `HeldLink` out of AppRouter.swift (which needs UIKit as a whole), compiles it with
# main.swift outside the Xcode project and runs it. Needs only the Xcode toolchain; not run by CI,
# so run it after touching HeldLink.
set -eu
here=$(cd "$(dirname "$0")" && pwd)
root=$(cd "$here/../.." && pwd)
source="$root/iosApp/FoodTracker/AppRouter.swift"
work=$(mktemp -d)
trap 'rm -rf "$work"' EXIT
awk '/^\/\/ MARK: - HeldLink$/ { on = 1 } /^\/\/ MARK: - End HeldLink$/ { on = 0 } on' "$source" > "$work/HeldLink.swift"
if ! grep -q "struct HeldLink" "$work/HeldLink.swift"; then
    echo "HeldLink not found in $source" >&2
    exit 2
fi
swiftc -swift-version 5 -o "$work/check" "$work/HeldLink.swift" "$here/main.swift"
"$work/check"
