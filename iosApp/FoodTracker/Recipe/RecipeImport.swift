import Foundation

// "Import from photos" (owner's decisions 2026-12-06; design docs/design/src/pages/import.html;
// functions/CONTRACT.md "Capability `acceptsRecipeImport`" and "`importRecipe`"): one batch of
// photos (a cookbook page, a card, screenshots) becomes one saved recipe. Our server reads it for
// sparks (`RecipeViewModel.importOnServer`); where the phone's own model writes the recipe
// language, the phone can try first, for free and with nothing sent: the text is read off the
// photos on the device and the model only sorts it (`ImportRules.checkedRead`), always through
// "Check the result". Each reader is its own tap: the device never falls back to our server or
// spends a spark by itself.
//
// A hand port of shared's `RecipeImport.kt`, name for name where it can be. Both run the shared
// table shared/src/androidHostTest/fixtures/recipe_import.json (Android `RecipeImportFixtureTest`,
// iOS `iosApp/RecipeConfigCheck/check.sh`). A rule change changes both and the table.

/// The server reads imports and the costs price them: only then is our server's reader offered.
/// `maxImages` is the photo cap, `cost` what one import takes. Android: `ImportTerms`.
struct ImportTerms: Equatable, Sendable {
    var maxImages: Int
    var cost: Int
}

/// `getWelcomeOffer`'s import terms as kept, with when they arrived: for an install with no
/// account (so no balance reply) to show the feature and its price. Trusted for a day, as the
/// offer's number. Android: `ImportOfferAnswer`.
struct ImportOfferAnswer: Codable, Equatable, Sendable {
    var accepts: Bool
    var maxImages: Int?
    var cost: Int?
    var receivedAt: Date

    func terms(now: Date) -> ImportTerms? {
        let age = now.timeIntervalSince(receivedAt)
        guard age >= 0, age <= ImportRules.offerFreshFor else { return nil }
        return ImportRules.terms(accepts: accepts, maxImages: maxImages, cost: cost)
    }
}

/// The "Import from photos" row in the New recipe sheet. Android: `ImportEntry`.
enum ImportEntry: String, Equatable, Sendable {
    /// Neither reader: no row.
    case hidden
    /// Our server can read it on this install (the paid route, the flag and the price), whether or
    /// not the pack covers it now: the row with its ordinary line.
    case server
    /// No server reader here, and the phone's model is ready for the recipe language: offered as a
    /// free feature read on this device, with no mention of sparks.
    case deviceOnly
}

/// A way to read the photos, each its own tap. Android: `ImportAction`.
enum ImportAction: String, Equatable, Sendable {
    /// Our server, for `ImportTerms.cost` sparks.
    case server
    /// The phone itself, free ("Read on this device", or "Try on this device first" as a row).
    case device
    /// The pack sheet.
    case buy
    /// "Type it in yourself": Write down my own.
    case writeOwn
}

/// The review screen's actions: `primary` filled (nil: none), then `secondary` as "Other ways",
/// in this order. `tooFew`: the pack doesn't cover our server's price (the "Reading these photos
/// takes N sparks. You have M." callout above the primary). Android: `ImportActions`.
struct ImportActions: Equatable, Sendable {
    var primary: ImportAction?
    var secondary: [ImportAction]
    var tooFew = false
}

/// "Language of the recipe": as in the photos (the default, remembered), or translated into the
/// recipe language. Sent as `translate`.
enum ImportLanguage: Equatable, Sendable, CaseIterable {
    case asInPhotos, translate

    static func of(translate: Bool) -> ImportLanguage { translate ? .translate : .asInPhotos }
}

/// A photo in the tray: `id` names its prepared JPEG on this device (`ImportPhotoStore`).
struct ImportPhoto: Codable, Equatable, Hashable, Identifiable, Sendable {
    var id: String
    var width = 0
    var height = 0
    var bytes = 0
}

/// One photo as `importRecipe` takes it: standard base64, no prefix or line breaks.
struct ImportImageWire: Encodable, Equatable, Sendable {
    var mimeType = "image/jpeg"
    var data: String
}

/// `importRecipe`'s request (functions/CONTRACT.md "Recipe import (request)"). Built when sent,
/// never kept: the photos stay on the device as files (`ImportPhotoStore.stage`) and a retry or a
/// recovery builds it again from the same bytes, so the request id stays bound to the same photos.
struct ImportRequest: Encodable, Equatable, Sendable {
    var requestId: String
    var images: [ImportImageWire]
    var language: String
    var translate = false
}

/// An import sent and not settled yet, kept across launches (`RecipeCreditsStorage.pendingImport`):
/// asked about with `getGeneration`, never sent again as new; sent again with the same id only when
/// the server says it never got it, from the photos staged under `requestId`. Android: `PendingImport`.
struct PendingImport: Codable, Equatable, Sendable {
    var requestId: String
    var photos: Int
    var language: String
    var translate: Bool
    var since: Date
    /// The uid it was sent for (`RecipeWire.heldFor`); nil when an older version stored it.
    var uid: String? = nil
}

/// An import our server is reading now: `photos` of them, `sending` while they are still being
/// prepared and sent ("Sending your photos"), then read ("Reading your recipe").
struct ImportProgress: Equatable, Sendable {
    var photos: Int
    var sending = false
}

/// Why an import ended without a recipe, as the apps word it. Android: `ImportFailure`.
enum ImportFailure: String, Equatable, Sendable {
    /// IMPORT_NO_RECIPE: "No recipe in these photos".
    case noRecipe = "NO_RECIPE"
    /// IMPORT_UNREADABLE: "Couldn't read photo N", those tiles marked.
    case unreadable = "UNREADABLE"
    /// IMPORT_SEVERAL_RECIPES: "More than one recipe".
    case several = "SEVERAL"
    /// IMPORT_REFUSED: refused for safety. Given back only within the content allowance, so its
    /// wording never says nothing was taken unless the reply says so (`ImportProblem.taken`).
    case refused = "REFUSED"
    /// IMPORT_TOO_LARGE: refused before anything was reserved.
    case tooLarge = "TOO_LARGE"
    /// IMPORT_UNAVAILABLE: switched off since the app last looked; the server's reader hides.
    case unavailable = "UNAVAILABLE"
    /// The photos never reached our server (it says it never got the request).
    case uploadFailed = "UPLOAD_FAILED"
    /// FAILED without a reason (a provider failure, an unusable answer), or a call that failed.
    case failed = "FAILED"
    case limitToday = "LIMIT_TODAY"
    case troubleToday = "TROUBLE_TODAY"
    case busy = "BUSY"
    case rateLimited = "RATE_LIMITED"
    /// The recipe language is one this server doesn't write yet (Danish without `acceptsDanish`).
    case languageNeedsUpdate = "LANGUAGE_NEEDS_UPDATE"
}

/// An import that ended without a recipe: `failure`, the photos the server couldn't read
/// (0-based), and `taken` sparks when the reply said it was charged (0 otherwise).
struct ImportProblem: Equatable, Sendable {
    var failure: ImportFailure
    var unreadPhotos: [Int] = []
    var taken = 0

    /// Shown as a callout above the photos (the review screen); the rest as a snackbar.
    var isCallout: Bool {
        [.noRecipe, .unreadable, .several, .refused, .tooLarge, .unavailable].contains(failure)
    }

    /// Try again sends the same photos again: only where asking again can help now.
    var canRetry: Bool { failure == .uploadFailed || (failure == .failed && taken == 0) }
}

/// The phone's read: being read, failed (with the text it found, for "Write it down from the text
/// found"), the language isn't one it reads, or `recipe` to check. Android: `ImportDeviceRead`.
enum ImportDeviceRead: Equatable, Sendable {
    case reading
    case failed(text: String)
    /// The photos are in `language` (ISO 639-1, `ImportRules.guessLanguage`), which the phone's
    /// model doesn't write; or they are to be translated, which it never does.
    case language(String, text: String)
    case ready(Recipe, text: String)

    /// The text the phone read off the photos, for the own-recipe editor (empty while reading).
    var text: String {
        switch self {
        case .reading: return ""
        case .failed(let text), .language(_, let text), .ready(_, let text): return text
        }
    }
}

/// The import being put together: `photos` in page order, `translate` (remembered), the phone's
/// read when one was asked (`device`), and the last problem our server's reader had (`problem`,
/// shown as a callout above the photos). Android: `ImportTray`.
struct ImportTray: Equatable, Sendable {
    var photos: [ImportPhoto] = []
    var translate = false
    var device: ImportDeviceRead?
    var problem: ImportProblem?
}

/// What "Check the result" (the device's read only) offers: Save, Edit, and our server's reader
/// when it can read now.
struct ImportCheckOffers: Equatable, Sendable {
    var save = true
    var server: Bool
    var edit = true
}

/// The tray's rules: one batch is one recipe, in page order, at most `cap` photos. Android:
/// `ImportBatch`.
enum ImportBatch {
    /// How many more photos fit.
    static func room(count: Int, cap: Int) -> Int { max(0, cap - count) }

    /// `added` after `photos`, as many as fit; the rest are left out.
    static func add<T>(_ photos: [T], _ added: [T], cap: Int) -> [T] {
        photos + added.prefix(room(count: photos.count, cap: cap))
    }

    /// Without the photo at `index`; the same list for an index outside it.
    static func remove<T>(_ photos: [T], at index: Int) -> [T] {
        guard photos.indices.contains(index) else { return photos }
        var list = photos
        list.remove(at: index)
        return list
    }

    /// The photo at `index` one place earlier ("Photo 2 is now photo 1"); the same list for the first.
    static func moveUp<T>(_ photos: [T], at index: Int) -> [T] { swap(photos, index, index - 1) }

    /// The photo at `index` one place later; the same list for the last.
    static func moveDown<T>(_ photos: [T], at index: Int) -> [T] { swap(photos, index, index + 1) }

    private static func swap<T>(_ photos: [T], _ a: Int, _ b: Int) -> [T] {
        guard photos.indices.contains(a), photos.indices.contains(b) else { return photos }
        var list = photos
        list.swapAt(a, b)
        return list
    }

    /// Whether what is in the tray can be sent: at least one photo and no more than `cap`.
    static func canRead(count: Int, cap: Int) -> Bool { (1...max(1, cap)).contains(count) && count <= cap }
}

/// The rules themselves. Android: the top-level functions of `RecipeImport.kt`.
enum ImportRules {
    /// `DEFAULT_MAX_IMPORT_IMAGES`: the photos one import may carry when the server hasn't said.
    static let defaultMaxImages = 6
    /// `MAX_IMPORT_IMAGES_LIMIT`: the most the server may ever allow (1 to 8).
    static let maxImagesLimit = 8

    // MARK: A held import and the photos on the screen

    /// Whether `pending`, whose `staged` photos are what was sent (nil: gone), asks for the same as
    /// `photos` now: the same bytes in the same order, language and translation. Android:
    /// `RecipePaid.sameImport`.
    static func sameImport(_ pending: PendingImport, staged: [Data]?, photos: [Data?], language: String, translate: Bool) -> Bool {
        guard pending.language == language, pending.translate == translate, let staged, staged.count == photos.count else { return false }
        return zip(staged, photos).allSatisfy { $0 == $1 }
    }

    /// Whether removing `removed` (nil: its file can't be read) takes the staged copies of a held
    /// import with it. Not a photo that wasn't sent; unsure counts as sent. Android: `RecipePaid.importPhotoRemoved`.
    static func removalWithholds(staged: [Data]?, removed: Data?) -> Bool {
        guard let staged, let removed else { return true }
        return staged.contains(removed)
    }

    /// `IMPORT_MAX_EDGE`: the longer side of a photo as it is sent, in pixels.
    static let maxEdge = 2048
    /// `IMPORT_MAX_PHOTO_BYTES`, `IMPORT_MAX_TOTAL_BYTES`: one photo, and all of them, at most.
    static let maxPhotoBytes = 4 * 1024 * 1024
    static let maxTotalBytes = 12 * 1024 * 1024
    /// `IMPORT_JPEG_QUALITIES`: tried best first until a photo fits its budget (85 down to 55).
    static let jpegQualities = [85, 75, 65, 55]
    /// `IMPORT_THUMBNAIL_EDGE`: the first photo kept beside the saved row, a square this many pixels a side.
    static let thumbnailEdge = 256
    /// `IMPORT_DEVICE_TEXT_MAX`: the text read off the photos that the phone's model is given, at most.
    static let deviceTextMax = 4_000
    /// `IMPORT_OFFER_FRESH_MILLIS`: how long `getWelcomeOffer`'s import terms are trusted.
    static let offerFreshFor: TimeInterval = 24 * 60 * 60

    /// `importTermsOf`: the terms from what a reply said: the flag, the cap (default 6) and the
    /// price; nil unless the flag is there and the price too.
    static func terms(accepts: Bool, maxImages: Int?, cost: Int?) -> ImportTerms? {
        guard accepts, let cost else { return nil }
        return ImportTerms(maxImages: maxImages ?? defaultMaxImages, cost: cost)
    }

    /// `importEntry`.
    static func entry(paidAvailable: Bool, terms: ImportTerms?, deviceReady: Bool) -> ImportEntry {
        if paidAvailable && terms != nil { return .server }
        return deviceReady ? .deviceOnly : .hidden
    }

    /// `importActions`: which reader leads (the design's table, "Which reader is the primary";
    /// owner's decision 2026-12-06): our server while it can read (`terms` known, the pack covers
    /// it, nothing in the way: `blocked` is offline, busy or paused); otherwise the phone
    /// (`deviceReady`); each its own tap. With both, "Try on this device first" is the first row
    /// of Other ways. Buy where buying helps (our server reads here) and is offered (`canBuy`);
    /// with neither reader able, the too-few callout with Buy as the primary and "Type it in
    /// yourself" under it.
    static func actions(paidAvailable: Bool, terms: ImportTerms?, balance: Int, blocked: Bool, deviceReady: Bool, canBuy: Bool) -> ImportActions {
        let serverHere = paidAvailable && terms != nil
        let covers = serverHere && balance >= (terms?.cost ?? .max)
        let serverCan = covers && !blocked
        let buy = serverHere && canBuy
        if serverCan {
            return ImportActions(primary: .server, secondary: (deviceReady ? [.device] : []) + (buy ? [.buy] : []))
        }
        if deviceReady {
            return ImportActions(primary: .device, secondary: buy ? [.buy] : [])
        }
        if serverHere && !covers && !blocked {
            return ImportActions(primary: buy ? .buy : nil, secondary: [.writeOwn], tooFew: true)
        }
        return ImportActions(primary: nil, secondary: [.writeOwn])
    }

    /// `importPrivacyIsServer`: the review screen's privacy sentence is our server's wherever it
    /// reads on this install; otherwise the phone's ("Your photos stay here").
    static func privacyIsServer(paidAvailable: Bool, terms: ImportTerms?) -> Bool { paidAvailable && terms != nil }

    /// `importCheckOffers`.
    static func checkOffers(_ actions: ImportActions) -> ImportCheckOffers {
        ImportCheckOffers(server: actions.primary == .server || actions.secondary.contains(.server))
    }

    // MARK: Preparing a photo

    /// `importScaledSize`: the size a photo of `width` x `height` is scaled to before it is
    /// sent: its longer side at most `maxEdge`, never enlarged, the aspect kept (rounded half to
    /// even, as Kotlin's `round`).
    static func scaledSize(width: Int, height: Int, maxEdge: Int = maxEdge) -> (width: Int, height: Int) {
        guard width > 0, height > 0 else { return (0, 0) }
        let longer = max(width, height)
        guard longer > maxEdge else { return (width, height) }
        let scale = Double(maxEdge) / Double(longer)
        return (max(1, Int((Double(width) * scale).rounded(.toNearestOrEven))), max(1, Int((Double(height) * scale).rounded(.toNearestOrEven))))
    }

    /// `importPhotoBudget`: what one photo of a batch of `cap` may take: its share of the 12 MiB,
    /// never more than 4 MiB, so a full tray always fits.
    static func photoBudget(cap: Int) -> Int { min(maxPhotoBytes, maxTotalBytes / min(max(cap, 1), maxImagesLimit)) }

    /// `importFitsLimits`: each within 4 MiB, all within 12 MiB.
    static func fitsLimits(_ sizes: [Int]) -> Bool {
        sizes.allSatisfy { (1...maxPhotoBytes).contains($0) } && sizes.reduce(0, +) <= maxTotalBytes
    }

    // MARK: Replies and failures

    /// `maxImportImagesOf`: a whole number from 1 to 8, else nil (see `WireMaxImportImages`).
    static func maxImages(_ value: Int?) -> Int? {
        guard let value, (1...maxImagesLimit).contains(value) else { return nil }
        return value
    }

    /// `unreadImagesOf`: the photos named by a reply's `unreadImages`: 0-based indices below
    /// `photos`, each once, in order.
    static func unreadImages(_ raw: [Int], photos: Int) -> [Int] {
        Array(Set(raw.filter { (0..<max(photos, 0)).contains($0) })).sorted()
    }

    /// `importProblemOfReply`: a FAILED reply's `reason` and `charged`; `cost` is what the
    /// import took when charged.
    static func problem(reason: String?, unread: [Int], charged: Bool, cost: Int) -> ImportProblem {
        let taken = charged ? cost : 0
        switch reason {
        case "IMPORT_NO_RECIPE": return ImportProblem(failure: .noRecipe, taken: taken)
        case "IMPORT_UNREADABLE": return ImportProblem(failure: .unreadable, unreadPhotos: unread, taken: taken)
        case "IMPORT_SEVERAL_RECIPES": return ImportProblem(failure: .several, taken: taken)
        case "IMPORT_REFUSED": return ImportProblem(failure: .refused, taken: taken)
        default: return ImportProblem(failure: .failed, taken: taken)
        }
    }

    /// `importProblemOfError`: an error refused before anything was reserved; nil for the errors
    /// the paid route deals with itself (offline, busy servers, paused, out of sparks, a build that
    /// can't attest).
    static func problem(of error: RecipeServerError) -> ImportProblem? {
        switch error {
        case .importTooLarge: return ImportProblem(failure: .tooLarge)
        case .importUnavailable: return ImportProblem(failure: .unavailable)
        case .userDailyLimit, .dailyCap: return ImportProblem(failure: .limitToday)
        case .infraFailureLimit: return ImportProblem(failure: .troubleToday)
        case .rateLimited: return ImportProblem(failure: .rateLimited)
        case .busy: return ImportProblem(failure: .busy)
        case .unknownRequest: return ImportProblem(failure: .uploadFailed)
        case .invalidRequest, .refusedName, .requestIdReused, .server, .appCheckReplayed, .unrecognised, .callableMissing, .accountClosed:
            return ImportProblem(failure: .failed)
        default: return nil
        }
    }

    /// `importSourceLanguageOf`: a two-letter lower-case code, else nil.
    static func sourceLanguage(_ raw: String?) -> String? {
        guard let code = raw?.trimmingCharacters(in: .whitespacesAndNewlines).lowercased(),
              code.count == 2, code.unicodeScalars.allSatisfy({ ("a"..."z").contains($0) }) else { return nil }
        return code
    }

    /// `importHasBlankAmounts`: the "Amounts left blank weren't in the photos." line.
    static func hasBlankAmounts(_ recipe: Recipe) -> Bool {
        recipe.imported != nil && recipe.ingredients.contains { $0.amount.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty }
    }

    /// `importAllergenMatches`: the person's allergens that an imported recipe's ingredients seem
    /// to contain: an allergen whose words are all in one ingredient's name, each allergen once, in
    /// the order set. Loose on purpose and said so: nothing is refused or changed, only shown. An
    /// import edited into the person's own text (`isOwnText`) has no ingredient rows: there it is
    /// "Ingredients found" and the ingredient lines as written (`IngredientFinder.lines`, as a found
    /// name leaves out parentheses and long lines), never the method.
    static func allergenMatches(_ recipe: Recipe, allergens: [String]) -> [String] {
        let written: [String]
        if let own = recipe.own, recipe.isOwnText {
            written = own.ingredients + IngredientFinder.lines(own.text)
        } else {
            written = recipe.ingredients.map(\.name)
        }
        let names = written.map { RecipeLibrary.words($0) }.filter { !$0.isEmpty }
        var seen = Set<String>()
        return allergens.map { $0.trimmingCharacters(in: .whitespacesAndNewlines) }.filter { !$0.isEmpty }
            .filter { seen.insert(RecipeLibrary.folded($0)).inserted }
            .filter { allergen in
                let words = RecipeLibrary.words(allergen)
                return !words.isEmpty && names.contains { ingredient in
                    words.allSatisfy { word in ingredient.contains { RecipeLibrary.sameWord(word, $0) } }
                }
            }
    }

    /// `importKeptOnEdit`: what an import keeps of where it came from once the person edits it
    /// into their own, however often: that it was one, so the allergen callout stays, and its
    /// thumbnail, if it has one. Nil for a recipe that never was an import.
    static func keptOnEdit(_ recipe: Recipe) -> ImportedFrom? {
        guard recipe.imported != nil || recipe.isImported else { return nil }
        return ImportedFrom(thumbnail: recipe.imported?.thumbnail)
    }

    // MARK: The phone's read

    /// The phone's model's instructions for reading a recipe off the text found on the photos:
    /// copying only, in the text's own language, never adding anything (`checkedRead` refuses a
    /// reply that does). English, as the model follows English instructions best; nothing in it is
    /// shown. Android: `buildImportReadPrompt`, whose JSON shape is the `@Generable` type here.
    static let readInstructions = """
        Below, between <<< and >>>, is the text read off photos of a recipe (a cookbook page, a card or a screenshot). \
        Lines may be broken or out of order, and the page may hold other text. Find the one recipe in it and copy it.
        This is copying only:
        - title: the recipe's name exactly as written.
        - Copy every ingredient with its amount exactly as written; an ingredient without an amount gets "". Never add, drop or change an ingredient or an amount.
        - Copy every step in the order written. Never add a step or anything that is not in the text.
        - Keep the language of the text: every value in the same language as the text, word for word.
        - Set minutes and servings only when the text says them, else 0. Leave tip empty unless the text has one.
        """

    /// `buildImportReadPrompt` as one text (the JSON shape included), for a model that answers in
    /// text; the `@Generable` route uses `readInstructions` and `readText`.
    static func readPrompt(_ text: String) -> String {
        readInstructions.replacingOccurrences(of: "and copy it.", with: "and copy it into JSON.")
            + "\nReply with JSON only, no other text, in exactly this shape:\n"
            + #"{"title":"","minutes":0,"servings":0,"ingredients":[{"amount":"","name":""}],"steps":[""],"tip":""}"#
            + "\n" + readText(text)
    }

    /// The text found, between the markers, cut to `deviceTextMax` code points.
    static func readText(_ text: String) -> String {
        "<<<\n" + RecipeLibrary.cut(text.trimmingCharacters(in: .whitespacesAndNewlines), max: deviceTextMax) + "\n>>>"
    }

    /// What the phone's model answered, field by field (the `@Generable` type's fields, or the
    /// JSON reply's).
    struct ReadReply: Decodable, Equatable, Sendable {
        var title = ""
        var minutes = 0
        var servings = 0
        var ingredients: [Ingredient] = []
        var steps: [String] = []
        var tip = ""

        struct Ingredient: Decodable, Equatable, Sendable {
            var amount = ""
            var name = ""

            init(amount: String, name: String) {
                self.amount = amount
                self.name = name
            }

            private enum CodingKeys: String, CodingKey { case amount, name }

            init(from decoder: Decoder) throws {
                let c = try decoder.container(keyedBy: CodingKeys.self)
                amount = (try? c.decodeIfPresent(String.self, forKey: .amount)) ?? nil ?? ""
                name = try c.decode(String.self, forKey: .name)
            }
        }

        init(title: String, minutes: Int, servings: Int, ingredients: [Ingredient], steps: [String], tip: String) {
            self.title = title
            self.minutes = minutes
            self.servings = servings
            self.ingredients = ingredients
            self.steps = steps
            self.tip = tip
        }

        private enum CodingKeys: String, CodingKey { case title, minutes, servings, ingredients, steps, tip }

        init(from decoder: Decoder) throws {
            let c = try decoder.container(keyedBy: CodingKeys.self)
            title = (try? c.decodeIfPresent(String.self, forKey: .title)) ?? nil ?? ""
            minutes = (try? c.decodeIfPresent(Int.self, forKey: .minutes)) ?? nil ?? 0
            servings = (try? c.decodeIfPresent(Int.self, forKey: .servings)) ?? nil ?? 0
            ingredients = try c.decodeIfPresent([Ingredient].self, forKey: .ingredients) ?? []
            steps = try c.decodeIfPresent([String].self, forKey: .steps) ?? []
            tip = (try? c.decodeIfPresent(String.self, forKey: .tip)) ?? nil ?? ""
        }
    }

    /// `parseImportReadReply`: the model's JSON reply read and checked (`checkedRead`); nil when
    /// it isn't JSON or isn't a faithful recipe.
    static func parseRead(_ reply: String, text: String, photos: Int) -> Recipe? {
        guard let start = reply.firstIndex(of: "{"), let end = reply.lastIndex(of: "}"), start < end,
              let parsed = try? JSONDecoder().decode(ReadReply.self, from: Data(reply[start...end].utf8)) else { return nil }
        return checkedRead(parsed, text: text, photos: photos)
    }

    /// The reply as a recipe, or nil when it isn't one or isn't faithful to `text` (the own-recipe
    /// Tidy's checks, `OwnTidy.checked`: no invented ingredient, amount or step). The title is the
    /// reply's when its words are in the text, else the text's first line; a tip whose words aren't
    /// in the text is dropped. Saved as `.imported`, read on the device.
    static func checkedRead(_ reply: ReadReply, text: String, photos: Int) -> Recipe? {
        var laid = Recipe(
            title: "", summary: "", minutes: reply.minutes, servings: reply.servings, difficulty: .easy,
            ingredients: reply.ingredients.map { RecipeIngredient(amount: $0.amount, name: $0.name, fromPantry: false) },
            steps: reply.steps, tip: reply.tip, source: .own
        )
        laid.meal = nil
        guard var structure = OwnTidy.checked(laid, text: text) else { return nil }
        let textWords = Set(RecipeLibrary.words(text))
        func faithful(_ value: String) -> Bool {
            let words = RecipeLibrary.words(value).filter { $0.utf16.count >= 3 }
            return !words.isEmpty && words.filter { word in textWords.contains { RecipeLibrary.sameWord(word, $0) } }.count * 2 >= words.count
        }
        let replyTitle = reply.title.trimmingCharacters(in: .whitespacesAndNewlines)
        guard let title = (!replyTitle.isEmpty && faithful(replyTitle)) ? replyTitle : fallbackTitle(text) else { return nil }
        let spaced = title.components(separatedBy: .whitespacesAndNewlines).filter { !$0.isEmpty }.joined(separator: " ")
        structure.title = RecipeLibrary.cut(spaced, max: OwnRecipeText.maxName).trimmingCharacters(in: .whitespacesAndNewlines)
        structure.tip = structure.tip.flatMap { faithful($0) ? $0 : nil }
        structure.source = .imported
        structure.imported = ImportedFrom(photos: photos, onDevice: true)
        return structure
    }

    /// `importFallbackTitle`: the first line of `text` with a letter in it, as a title.
    static func fallbackTitle(_ text: String) -> String? {
        text.split(omittingEmptySubsequences: false, whereSeparator: \.isNewline)
            .map { $0.trimmingCharacters(in: .whitespaces) }
            .first { $0.contains(where: \.isLetter) }
            .map { RecipeLibrary.cut($0, max: OwnRecipeText.maxName).trimmingCharacters(in: .whitespaces) }
    }

    /// Words that mostly appear in recipes in one app language, folded: enough to tell a page's
    /// language for the phone's read (`guessLanguage`). Android: `LANGUAGE_WORDS`.
    static let languageWords: [(code: String, words: Set<String>)] = [
        ("en", ["the", "and", "with", "until", "minutes", "add", "into", "cup", "cups", "tablespoon", "teaspoon", "stir", "bake", "serve", "for", "of", "or", "each"]),
        ("de", ["und", "mit", "der", "die", "das", "den", "dem", "ein", "eine", "minuten", "bis", "zugeben", "esslöffel", "teeloffel", "backen", "ruhren", "oder"]),
        ("fr", ["et", "avec", "le", "la", "les", "des", "du", "une", "minutes", "ajouter", "jusqu", "cuillere", "cuire", "four", "pour", "dans"]),
        ("es", ["y", "con", "el", "los", "las", "del", "una", "minutos", "anadir", "hasta", "cucharada", "horno", "para", "en", "al"]),
        ("sv", ["och", "med", "minuter", "tills", "msk", "tsk", "ugnen", "ror", "ner", "smor", "vispa", "eller", "pa", "att"]),
        ("da", ["og", "med", "minutter", "indtil", "spsk", "tsk", "ovnen", "rør", "ror", "smør", "smor", "piskes", "eller", "pa", "af", "efter"]),
        ("nb", ["og", "med", "minutter", "til", "ss", "ts", "ovnen", "rør", "ror", "smør", "smor", "visp", "eller", "pa", "av", "etter"]),
    ]

    /// `guessTextLanguage`: the language of `text` as one of the app languages (ISO 639-1), or nil
    /// when it can't be told: Cyrillic is Russian; otherwise the language with the most of its
    /// recipe words, at least three, ahead of every other (Danish and Norwegian share many words; a
    /// tie is no answer). A guess for the phone's read only, never sent.
    static func guessLanguage(_ text: String) -> String? {
        let letters = text.unicodeScalars.filter(isLetter)
        guard !letters.isEmpty else { return nil }
        let cyrillic = letters.filter { (0x0400...0x04FF).contains($0.value) }.count
        if cyrillic * 2 > letters.count { return "ru" }
        var words: [String] = []
        var current = String.UnicodeScalarView()
        for scalar in text.lowercased().unicodeScalars {
            if isLetter(scalar) {
                current.append(scalar)
            } else if !current.isEmpty {
                words.append(String(current))
                current = String.UnicodeScalarView()
            }
        }
        if !current.isEmpty { words.append(String(current)) }
        let folded = words.map { word -> String in
            let f = RecipeLibrary.folded(word)
            return f.isEmpty ? word : f
        }
        let scores = languageWords.map { (code: $0.code, score: folded.filter($0.words.contains).count) }
        guard let best = scores.max(by: { $0.score < $1.score }), best.score >= 3 else { return nil }
        if scores.contains(where: { $0.code != best.code && $0.score >= best.score }) { return nil }
        return best.code
    }

    private static func isLetter(_ scalar: Unicode.Scalar) -> Bool {
        switch scalar.properties.generalCategory {
        case .uppercaseLetter, .lowercaseLetter, .titlecaseLetter, .modifierLetter, .otherLetter: return true
        default: return false
        }
    }

    /// `importDeviceReadsLanguage`: whether the phone can read photos in `language` (nil: not
    /// told, so it tries) into `recipeLanguage`: never to translate, and only a language its model
    /// writes (`supports`).
    static func deviceReads(language: String?, recipeLanguage: String, translate: Bool, supports: (String) -> Bool) -> Bool {
        guard let language else { return !translate || supports(recipeLanguage) }
        if translate && language != recipeLanguage { return false }
        return supports(language)
    }

    /// `importRecipeAsText`: the recipe as one text, for "Write it down from the text found" and
    /// Edit: its ingredients and steps under `ingredientsHeading` and `methodHeading`.
    static func recipeAsText(_ recipe: Recipe, ingredientsHeading: String, methodHeading: String) -> String {
        var out = ingredientsHeading + "\n"
        for ingredient in recipe.ingredients {
            out += [ingredient.amount, ingredient.name].filter { !$0.trimmingCharacters(in: .whitespaces).isEmpty }.joined(separator: " ") + "\n"
        }
        out += "\n" + methodHeading + "\n"
        for (index, step) in recipe.steps.enumerated() { out += "\(index + 1). \(step)\n" }
        if let tip = recipe.tip, !tip.trimmingCharacters(in: .whitespaces).isEmpty { out += "\n" + tip + "\n" }
        return out.trimmingCharacters(in: .whitespacesAndNewlines)
    }

    /// `importTextForOwn`: the text the phone read, as the own-recipe editor takes it.
    static func textForOwn(_ text: String) -> String {
        RecipeLibrary.cut(text.trimmingCharacters(in: .whitespacesAndNewlines), max: OwnRecipeText.maxText)
    }

    /// "1", or "1, 3": photo numbers as people count them (0-based in, 1-based out).
    static func photoNumbers(_ indices: [Int]) -> String {
        (indices.isEmpty ? [0] : indices).map { String($0 + 1) }.joined(separator: ", ")
    }
}

/// A reply's `maxImportImages`: a whole number from 1 to 8; anything else (a string, a fraction,
/// a boolean, out of range) reads as nil rather than failing the call.
struct WireMaxImportImages: Decodable, Sendable {
    let value: Int?

    init(from decoder: Decoder) throws {
        let container = try? decoder.singleValueContainer()
        if let whole = try? container?.decode(Int.self) {
            value = ImportRules.maxImages(whole)
        } else if let number = try? container?.decode(Double.self), number.rounded() == number, number >= 1, number <= Double(ImportRules.maxImagesLimit) {
            value = Int(number)
        } else {
            value = nil
        }
    }
}

/// A reply's `unreadImages`: the whole numbers in a list, anything else left out; not a list reads
/// as none.
struct WireIndexList: Decodable, Sendable {
    let values: [Int]

    init(from decoder: Decoder) throws {
        let items = (try? decoder.singleValueContainer().decode([LenientInt].self)) ?? []
        values = items.compactMap(\.value)
    }
}
