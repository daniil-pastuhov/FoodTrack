#!/bin/sh
# Checks the iOS ports of the multi-choice recipe config (toggling, normalising, reading old
# stored configs), its legacy wire mapping, the exact past-date warnings, the shopping-list rows
# the phone-model language rule, menu sets (prices from costs.menuSets, what is offered and the
# days/courses request shape), the unread saved-recipe set, Saved recipes' multi-select, the Buy sheet's pack savings and the
# taste profile (the server's quiz definition decoded leniently; toggling, caps, conflicts, the
# answers filtered through a changed definition, new questions, summary, gate, request shape,
# acceptsTaste, never in a free route's request), free recipes for signing in (what is shown where,
# the offer's age and refresh, the claim's outcomes, the menu line) and staples (presets, order,
# keys, out, adding, what each route gets, the wire names and caps, acceptsStaples, stapleIndex,
# the shopping list's exclusion, the backup field, onboarding's Staples step), recipe pictures (the
# Pictures row's levels, what is sent with a short pack, the picture prices in costs, the request's
# image, the flag, the reply's pictures read leniently, the lines) and "Report this recipe" (the
# reasons, the note's cut, when the action shows, what is remembered and sent), a recipe's meal
# (read from a reply, the phone's label checked against the config) and Saved recipes' tabs and
# order (`SavedList`):
# and the Recipes screen's rules (RecipeLibrary.swift: name folding and matching, suggestions,
# search, the ingredient finder, own recipes' edits, the wish), which also run the shared table
# shared/src/androidHostTest/fixtures/recipes_home.json (RECIPES_HOME_FIXTURE=<path> to use another),
# and "Import from photos" (RecipeImport.swift: which reader leads, the entry row, the reply's
# fields, failures, the batch, photo sizes, the language guess and the phone's read), which runs
# shared/src/androidHostTest/fixtures/recipe_import.json (RECIPE_IMPORT_FIXTURE=<path>), and "Show on
# the big screen" (RecipeCast.swift: the pages, the own text as pages, the ingredient lists, moving
# between pages), which runs shared/src/androidHostTest/fixtures/recipe_cast.json (RECIPE_CAST_FIXTURE=<path>),
# and its Google Cast route (RecipeCastWire.swift: the wire's messages, sizes and JSON writer, run on
# shared/src/androidHostTest/fixtures/recipe_cast_wire.json (RECIPE_CAST_WIRE_FIXTURE=<path>);
# RecipeCastDevices.swift: the chooser and the session with a fake link; RecipeCastPictureSizer.swift):
# shared/src/androidHostTest/fixtures/recipe_import.json (RECIPE_IMPORT_FIXTURE=<path>), the
# person's own photos on a saved recipe (RecipePhotos.swift: which rows take them, the room, adding,
# removing and Undo, the row's thumbnail, the viewer after a remove), and "Other measures"
# (KitchenUnits.swift and the generated KitchenDensities.swift: reading amounts, the density table
# and its names, what a tap offers), which runs shared/src/androidHostTest/fixtures/kitchen_units.json
# (KITCHEN_UNITS_FIXTURE=<path>), and the paid route's App Check gate (AttestationGate.swift: refusals in a
# row, hiding on the third, the quiet re-check's ten minutes, what an error says), which runs
# shared/src/androidHostTest/fixtures/attestation_gate.json (ATTESTATION_GATE_FIXTURE=<path>), and recipe
# notes (RecipeNotes.swift: the note's input rule, where Adjust is offered, the prompt, the reply
# guard, the changes shown, apply and undo), which runs
# shared/src/androidHostTest/fixtures/recipe_notes.json (RECIPE_NOTES_FIXTURE=<path>), and an item's
# amount (Models/ItemAmount.swift: the number field, the canonical text, what is remembered;
# RecipeWire.itemName / promptItemName: the name with its amount as the server and the prompts get
# it, and a request built with amounts), which runs
# shared/src/androidHostTest/fixtures/item_amount.json (ITEM_AMOUNT_FIXTURE=<path>):
#   iosApp/RecipeConfigCheck/check.sh
# Compiles RecipeModels.swift, ItemAmount.swift, RecipeWire.swift, TasteProfile.swift, WelcomeRecipes.swift and Staple.swift (with a stub of the pantry item)
# outside the Xcode project and runs main.swift, the same cases as Android's
# RecipeConfigChoicesTest. Needs only the Xcode toolchain; not run by CI, so run it after
# touching those files.
set -eu
here=$(cd "$(dirname "$0")" && pwd)
root=$(cd "$here/../.." && pwd)
work=$(mktemp -d)
trap 'rm -rf "$work"' EXIT
swiftc -swift-version 5 -o "$work/check" \
  "$root/iosApp/FoodTracker/Models/RecipeModels.swift" \
  "$root/iosApp/FoodTracker/Models/ItemAmount.swift" \
  "$root/iosApp/FoodTracker/Recipe/RecipeWire.swift" \
  "$root/iosApp/FoodTracker/Recipe/AttestationGate.swift" \
  "$root/iosApp/FoodTracker/Recipe/RecipeLibrary.swift" \
  "$root/iosApp/FoodTracker/Recipe/RecipeImport.swift" \
  "$root/iosApp/FoodTracker/Recipe/RecipeCast.swift" \
  "$root/iosApp/FoodTracker/Recipe/RecipeCastWire.swift" \
  "$root/iosApp/FoodTracker/Recipe/RecipeCastDevices.swift" \
  "$root/iosApp/FoodTracker/Recipe/RecipeCastPictureSizer.swift" \
  "$root/iosApp/FoodTracker/Recipe/RecipePhotos.swift" \
  "$root/iosApp/FoodTracker/Recipe/RecipeNotes.swift" \
  "$root/iosApp/FoodTracker/Recipe/KitchenUnits.swift" \
  "$root/iosApp/FoodTracker/Recipe/KitchenDensities.swift" \
  "$root/iosApp/FoodTracker/Recipe/TasteProfile.swift" \
  "$root/iosApp/FoodTracker/Recipe/WelcomeRecipes.swift" \
  "$root/iosApp/FoodTracker/Models/Staple.swift" \
  "$root/iosApp/FoodTracker/Views/OnboardingFlow.swift" \
  "$here/main.swift"
ITEM_AMOUNT_FIXTURE="${ITEM_AMOUNT_FIXTURE:-$root/shared/src/androidHostTest/fixtures/item_amount.json}" \
ATTESTATION_GATE_FIXTURE="${ATTESTATION_GATE_FIXTURE:-$root/shared/src/androidHostTest/fixtures/attestation_gate.json}" \
RECIPES_HOME_FIXTURE="${RECIPES_HOME_FIXTURE:-$root/shared/src/androidHostTest/fixtures/recipes_home.json}" \
RECIPE_IMPORT_FIXTURE="${RECIPE_IMPORT_FIXTURE:-$root/shared/src/androidHostTest/fixtures/recipe_import.json}" \
RECIPE_NOTES_FIXTURE="${RECIPE_NOTES_FIXTURE:-$root/shared/src/androidHostTest/fixtures/recipe_notes.json}" \
RECIPE_CAST_FIXTURE="${RECIPE_CAST_FIXTURE:-$root/shared/src/androidHostTest/fixtures/recipe_cast.json}" \
RECIPE_CAST_WIRE_FIXTURE="${RECIPE_CAST_WIRE_FIXTURE:-$root/shared/src/androidHostTest/fixtures/recipe_cast_wire.json}" "$work/check"
ITEM_AMOUNT_FIXTURE="${ITEM_AMOUNT_FIXTURE:-$root/shared/src/androidHostTest/fixtures/item_amount.json}" \
ATTESTATION_GATE_FIXTURE="${ATTESTATION_GATE_FIXTURE:-$root/shared/src/androidHostTest/fixtures/attestation_gate.json}" \
RECIPE_NOTES_FIXTURE="${RECIPE_NOTES_FIXTURE:-$root/shared/src/androidHostTest/fixtures/recipe_notes.json}" \
KITCHEN_UNITS_FIXTURE="${KITCHEN_UNITS_FIXTURE:-$root/shared/src/androidHostTest/fixtures/kitchen_units.json}" "$work/check"
