import Foundation

// "Import from photos"' wording (Android: the recipe_import_* strings in values/strings.xml, the
// same keys). Sparks only, never a price; {device} names this iPhone or iPad.
extension L10n {
    private static func importText(_ key: String) -> String { withDevice(NSLocalizedString(key, comment: "")) }
    private static func importPlural(_ key: String, _ count: Int, _ inserts: [String: String] = [:]) -> String {
        var text = withDevice(String.localizedStringWithFormat(NSLocalizedString(key, comment: ""), count))
        for (name, value) in inserts { text = text.replacingOccurrences(of: "{\(name)}", with: value) }
        return text
    }

    // New recipe
    static var importNewTitle: String { importText("recipe_new_import_title") }
    static var importNewBody: String { importText("recipe_new_import_body") }
    static var importNewBodyDevice: String { importText("recipe_new_import_body_device") }

    // Camera
    static var importTitle: String { importText("recipe_import_title") }
    static var importCameraHint: String { importText("recipe_import_camera_hint") }
    static func importCameraEmpty(_ cap: Int) -> String { String(format: importText("recipe_import_camera_empty"), cap) }
    static func importFull(_ cap: Int) -> String { String(format: importText("recipe_import_full"), cap) }
    static func importNext(_ count: Int) -> String { String(format: importText("recipe_import_next"), count) }
    static var importGallery: String { importText("recipe_import_gallery") }
    static func importTake(_ number: Int) -> String { String(format: importText("recipe_import_take"), number) }
    static func importTaken(_ number: Int, of cap: Int) -> String { String(format: importText("recipe_import_taken"), number, cap) }
    static var importCameraOffBody: String { importText("recipe_import_camera_off_body") }
    static var importChooseGallery: String { importText("recipe_import_choose_gallery") }

    // Review
    static var importPhotos: String { importText("recipe_import_photos") }
    static func importCount(_ count: Int, of cap: Int) -> String { String(format: importText("recipe_import_count"), count, cap) }
    static func importPhoto(_ number: Int, of count: Int) -> String { String(format: importText("recipe_import_photo"), number, count) }
    static func importRemove(_ number: Int) -> String { String(format: importText("recipe_import_remove"), number) }
    static var importAdd: String { importText("recipe_import_add") }
    static var importReorder: String { importText("recipe_import_reorder") }
    static var importReorderTitle: String { importText("recipe_import_reorder_title") }
    static var importReorderNote: String { importText("recipe_import_reorder_note") }
    static func importMoveUp(_ number: Int) -> String { String(format: importText("recipe_import_move_up"), number) }
    static func importMoveDown(_ number: Int) -> String { String(format: importText("recipe_import_move_down"), number) }
    static func importMoved(_ from: Int, to: Int) -> String { String(format: importText("recipe_import_moved"), from, to) }
    static var importLanguage: String { importText("recipe_import_language") }
    static var importKeepLanguage: String { importText("recipe_import_keep_language") }
    static func importTranslate(_ language: String) -> String { String(format: importText("recipe_import_translate"), language) }
    static var importPrivacy: String { importText("recipe_import_privacy") }
    static var importPrivacyDevice: String { importText("recipe_import_privacy_device") }
    static var importGo: String { importText("recipe_import_go") }
    static var importDevice: String { importText("recipe_import_device") }
    static var importDeviceFirst: String { importText("recipe_import_device_first") }
    static var importDeviceCaption: String { importText("recipe_import_device_caption") }
    static func importTooFew(cost: Int, balance: Int) -> String {
        String(format: importText("recipe_import_too_few"), recipeCost(cost), recipeCost(balance))
    }
    static var importWriteOwn: String { importText("recipe_import_write_own") }
    static var importOfflineBody: String { importText("recipe_import_offline_body") }

    // Reading
    static var importSending: String { importText("recipe_import_sending") }
    static var importReading: String { importText("recipe_import_reading") }
    static func importReadingBody(photos: Int) -> String { importFactPhotos(photos) + ". " + importText("recipe_import_reading_body") }
    static var importReadingDevice: String { importText("recipe_import_reading_device") }
    static var importReadingDeviceBody: String { importText("recipe_import_reading_device_body") }

    // Check the result
    static var importCheckNote: String { importText("recipe_import_check_note") }
    static var importOnServer: String { importText("recipe_import_on_server") }
    static var importDeviceFailedTitle: String { importText("recipe_import_device_failed_title") }
    static var importDeviceFailedBody: String { importText("recipe_import_device_failed_body") }
    static func importDeviceLanguage(_ language: String) -> String { String(format: importText("recipe_import_device_language"), language) }
    static func importDeviceLanguageBody(_ language: String) -> String { String(format: importText("recipe_import_device_language_body"), language) }
    static var importServerAction: String { importText("recipe_import_server_action") }
    static var importFromText: String { importText("recipe_import_from_text") }
    static var importFromTextBody: String { importText("recipe_import_from_text_body") }

    // The result
    static func importFactPhotos(_ count: Int) -> String { importPlural("recipe_import_fact_photos", count) }
    static func importFactTranslated(_ language: String) -> String { String(format: importText("recipe_import_fact_translated"), language) }
    static var importBlankAmounts: String { importText("recipe_import_blank_amounts") }
    static func importPartial(_ unread: [Int]) -> String {
        importPlural("recipe_import_partial", unread.count, ["photos": ImportRules.photoNumbers(unread)])
    }
    static var importPhotoCaption: String { importText("recipe_import_photo_caption") }
    static func importAllergensTitle(_ allergens: [String]) -> String {
        String(format: importText("recipe_import_allergens_title"), ListFormatter.localizedString(byJoining: allergens))
    }
    static var importAllergensBody: String { importText("recipe_import_allergens_body") }
    static var importSavedLabel: String { importText("recipe_saved_imported") }

    // Failures
    static var importUploadFailed: String { importText("recipe_import_upload_failed") }
    static var importFailed: String { importText("recipe_import_failed") }

    /// A failure's title and body as the review screen's callout or a snackbar says it, with what
    /// was taken. LIMIT_TODAY, TROUBLE_TODAY, BUSY, RATE_LIMITED and the language reuse the
    /// recipe's wording. Android: `importProblemText`.
    static func importProblem(_ problem: ImportProblem) -> (title: String?, body: String) {
        let taken = problem.taken > 0 ? importPlural("recipe_import_used", problem.taken) : importText("recipe_import_nothing_taken")
        func with(_ body: String) -> String { body + " " + taken }
        switch problem.failure {
        case .noRecipe: return (importText("recipe_import_no_recipe_title"), with(importText("recipe_import_no_recipe_body")))
        case .unreadable:
            return (importPlural("recipe_import_unreadable_title", max(problem.unreadPhotos.count, 1), ["photos": ImportRules.photoNumbers(problem.unreadPhotos)]),
                    with(importText("recipe_import_unreadable_body")))
        case .several: return (importText("recipe_import_several_title"), with(importText("recipe_import_several_body")))
        case .refused: return (importText("recipe_import_refused_title"), with(importText("recipe_import_refused_body")))
        case .tooLarge: return (importText("recipe_import_too_large_title"), with(importText("recipe_import_too_large_body")))
        case .unavailable: return (importText("recipe_import_unavailable_title"), with(importText("recipe_import_unavailable_body")))
        case .uploadFailed: return (nil, with(importUploadFailed))
        case .failed: return (nil, with(importFailed))
        case .limitToday: return (nil, recipeServerUserDailyLimit)
        case .troubleToday: return (nil, recipeServerInfraFailureLimit)
        case .busy: return (nil, recipeServerBusy)
        case .rateLimited: return (nil, recipeServerRateLimited)
        case .languageNeedsUpdate: return (nil, recipeLanguageNeedsUpdate)
        }
    }

    // How recipes work, the Buy sheet, Help
    static var importIntroTitle: String { importText("recipe_intro_import_title") }
    static func importIntroBody(cost: Int) -> String { String(format: importText("recipe_intro_import_body"), recipeCost(cost)) }
    static var importIntroDevice: String { importText("recipe_intro_import_device") }
    static func importBuyLine(cost: Int) -> String { String(format: importText("recipe_buy_import"), recipeCost(cost)) }
    static var helpRecipeImportTitle: String { NSLocalizedString("help_recipe_import_title", comment: "") }
    static var helpRecipeImportBody: String { NSLocalizedString("help_recipe_import_body", comment: "") }

    /// A language's name in the app's language: "German" for "de", for "Translate into" and
    /// "Translated from" (any ISO 639-1 code the server names).
    static func importLanguageName(_ code: String) -> String {
        let app = Locale(identifier: Bundle.main.preferredLocalizations.first ?? "en")
        let name = app.localizedString(forLanguageCode: code) ?? code
        return name.prefix(1).uppercased(with: app) + name.dropFirst()
    }
}
