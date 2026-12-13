#!/bin/sh
# Checks the iOS port of the assistant actions' rule (Intents/AssistantRules.swift: cleaning a said
# name, splitting a shopping-list request, which staple or pantry item a name is, where a new item
# goes, its quantity and date) against the shared table Android's AssistantActionsFixtureTest runs:
#   iosApp/AssistantRulesCheck/check.sh
# shared/src/androidHostTest/fixtures/assistant_actions.json (ASSISTANT_ACTIONS_FIXTURE=<path> to use
# another). Compiles AssistantRules.swift with what it reuses (RecipeLibrary.swift, Staple.swift and
# the recipe files those need) outside the Xcode project and runs main.swift. Needs only the Xcode
# toolchain; not run by CI, so run it after touching those files.
set -eu
here=$(cd "$(dirname "$0")" && pwd)
root=$(cd "$here/../.." && pwd)
work=$(mktemp -d)
trap 'rm -rf "$work"' EXIT
swiftc -swift-version 5 -o "$work/check" \
  "$root/iosApp/FoodTracker/Intents/AssistantRules.swift" \
  "$root/iosApp/FoodTracker/Recipe/RecipeLibrary.swift" \
  "$root/iosApp/FoodTracker/Models/Staple.swift" \
  "$root/iosApp/FoodTracker/Models/RecipeModels.swift" \
  "$root/iosApp/FoodTracker/Models/ItemAmount.swift" \
  "$root/iosApp/FoodTracker/Recipe/RecipeWire.swift" \
  "$root/iosApp/FoodTracker/Recipe/AttestationGate.swift" \
  "$root/iosApp/FoodTracker/Recipe/RecipeImport.swift" \
  "$root/iosApp/FoodTracker/Recipe/RecipeCast.swift" \
  "$root/iosApp/FoodTracker/Recipe/RecipePhotos.swift" \
  "$root/iosApp/FoodTracker/Recipe/KitchenUnits.swift" \
  "$root/iosApp/FoodTracker/Recipe/KitchenDensities.swift" \
  "$root/iosApp/FoodTracker/Recipe/TasteProfile.swift" \
  "$root/iosApp/FoodTracker/Recipe/WelcomeRecipes.swift" \
  "$root/iosApp/FoodTracker/Views/OnboardingFlow.swift" \
  "$here/main.swift"
ASSISTANT_ACTIONS_FIXTURE="${ASSISTANT_ACTIONS_FIXTURE:-$root/shared/src/androidHostTest/fixtures/assistant_actions.json}" "$work/check"
