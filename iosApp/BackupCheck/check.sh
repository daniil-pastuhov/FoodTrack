#!/bin/sh
# Checks that backup files and stored settings written by an older version still read in full:
#   iosApp/BackupCheck/check.sh
# Today: a backup or stored settings from 2.2.4 or older carrying the retired "Remind me near a
# shop" feature's `stores` and `storeRemindersEnabled` restores its pantry, shopping list and
# other settings, and a new backup no longer writes those keys; items' `amount` and products'
# `lastAmount` are carried both ways, absent or null reading as none; the "Other" category's name
# stored in any app language reads as the built-in one; JSON that isn't a backup is
# refused; and a restore (BackupRestore.swift) on a real store in a temporary file is all or
# nothing. Compiles BackupDocument.swift and the models it reads (with a stub of the view
# model's stripLanguagePrefix) outside the Xcode project and runs main.swift. Needs only the
# Xcode toolchain; not run by CI, so run it after touching BackupDocument or AppSettings.
set -eu
here=$(cd "$(dirname "$0")" && pwd)
app=$(cd "$here/../FoodTracker" && pwd)
work=$(mktemp -d)
trap 'rm -rf "$work"' EXIT
swiftc -swift-version 5 -o "$work/check" \
  "$app/Backup/BackupDocument.swift" \
  "$app/Backup/BackupRestore.swift" \
  "$app/Models/PantryItemRecord.swift" \
  "$app/Models/ShoppingListEntryRecord.swift" \
  "$app/Models/ShoppingSectionRecord.swift" \
  "$app/Models/LocalProductRecord.swift" \
  "$app/Models/CategoryPreferenceRecord.swift" \
  "$app/Models/ProductNameRecord.swift" \
  "$app/Models/StapleRecord.swift" \
  "$app/Models/LocalModels.swift" \
  "$app/Models/ItemAmount.swift" \
  "$app/Models/CategoryPreference.swift" \
  "$app/Models/Staple.swift" \
  "$app/Models/ShoppingSection.swift" \
  "$app/Models/ShoppingListEntry.swift" \
  "$app/Models/ProductNutrition.swift" \
  "$app/Models/RecipeModels.swift" \
  "$app/Recipe/RecipeWire.swift" \
  "$app/Recipe/RecipeLibrary.swift" \
  "$app/Recipe/AttestationGate.swift" \
  "$app/Recipe/RecipeImport.swift" \
  "$app/Recipe/RecipeCast.swift" \
  "$app/Recipe/RecipePhotos.swift" \
  "$app/Recipe/KitchenUnits.swift" \
  "$app/Recipe/KitchenDensities.swift" \
  "$app/Recipe/TasteProfile.swift" \
  "$app/Recipe/WelcomeRecipes.swift" \
  "$app/Views/OnboardingFlow.swift" \
  "$app/Recognition/FoodLabels.swift" \
  "$app/Localization/L10n.swift" \
  "$here/main.swift"
# Core Data prints every refused save at length; the check says what matters.
"$work/check" -com.apple.CoreData.Logging.stderr 0
