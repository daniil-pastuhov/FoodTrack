#!/bin/sh
# Checks the iOS port of grocery ordering (Grocery/GroceryProvider.swift: the chains, country and
# chain resolution, store search links; Grocery/GroceryOrderSession.swift: ranking candidates with
# NameSimilarity, NOK amounts, the order session's transitions) against the shared table Android's
# GroceryProvidersFixtureTest runs:
#   iosApp/GroceryCheck/check.sh
# shared/src/androidHostTest/fixtures/grocery_providers.json (GROCERY_FIXTURE=<path> to use another).
# Compiles those files with NameSimilarity.swift and ShoppingListEntry.swift outside the Xcode
# project and runs main.swift. Needs only the Xcode toolchain; not run by CI, so run it after
# touching those files.
set -eu
here=$(cd "$(dirname "$0")" && pwd)
root=$(cd "$here/../.." && pwd)
work=$(mktemp -d)
trap 'rm -rf "$work"' EXIT
swiftc -swift-version 5 -o "$work/check" \
  "$root/iosApp/FoodTracker/Grocery/GroceryProvider.swift" \
  "$root/iosApp/FoodTracker/Grocery/GroceryOrderSession.swift" \
  "$root/iosApp/FoodTracker/Matching/NameSimilarity.swift" \
  "$root/iosApp/FoodTracker/Models/ShoppingListEntry.swift" \
  "$here/main.swift"
GROCERY_FIXTURE="${GROCERY_FIXTURE:-$root/shared/src/androidHostTest/fixtures/grocery_providers.json}" "$work/check"
