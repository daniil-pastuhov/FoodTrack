import Foundation
import SwiftUI

/// What the own-recipe editor opens with from an import: the read as text ("Write it down from
/// the text found", or Edit of a recipe read on this device), and the first photo kept as the
/// row's thumbnail. Android: the own draft built from `importTextForOwnRecipe`.
struct OwnImportDraft: Equatable {
    var name: String
    var text: String
    var thumbnail: Data?
}

// "Import from photos" (owner's decisions 2026-12-06; design docs/design/src/pages/import.html):
// a hand port of Android's `RecipeStateHolder` import functions and `RecipePaid.importRecipe`.
// Our server reads the photos for sparks (`importOnServer`), held across launches like a
// generation (`PendingImport`, photos staged under its request id) and recovered with
// `getGeneration`, resent with the same bytes only when the server never got it; the phone reads
// them itself where its model writes the language (`readImportOnDevice`), always through "Check
// the result". Each reader is its own tap; neither falls back to the other.
extension RecipeViewModel {
    /// How long an import is asked after before it is left for "Try again" (Android
    /// `IMPORT_POLL_MILLIS`, past the server's own 300 s for the owner's test accounts).
    static let importPollSeconds: Double = 330

    // MARK: What the screens show

    /// Our server's terms on this install: the paid route, the flag and the price; nil hides
    /// its reader.
    var importTerms: ImportTerms? { credits.isPaidRouteAvailable ? credits.importTerms : nil }

    /// The phone's model writes the recipe language: the phone can read photos too.
    var importDeviceReady: Bool { onDeviceAvailability == .available }

    /// The most photos one import may carry: the server's cap, or the default.
    var importCap: Int { importTerms?.maxImages ?? ImportRules.defaultMaxImages }

    /// The New recipe sheet's row.
    var importEntry: ImportEntry {
        ImportRules.entry(paidAvailable: credits.isPaidRouteAvailable, terms: credits.importTerms, deviceReady: importDeviceReady)
    }

    /// Something stands in the way of our server now: no connection, or paused.
    var importServerBlocked: Bool { credits.showsOffline || credits.serverPaused }

    var importActions: ImportActions {
        ImportRules.actions(
            paidAvailable: credits.isPaidRouteAvailable, terms: importTerms, balance: credits.balance ?? 0,
            blocked: importServerBlocked, deviceReady: importDeviceReady, canBuy: credits.canBuy
        )
    }

    var importPrivacyIsServer: Bool { ImportRules.privacyIsServer(paidAvailable: credits.isPaidRouteAvailable, terms: importTerms) }

    var importCheckOffers: ImportCheckOffers { ImportRules.checkOffers(importActions) }

    var isImporting: Bool { importProgress != nil }

    // MARK: The tray

    /// "Import from photos" from the New recipe sheet or the nothing-saved choices: a fresh tray
    /// with the camera over it, unless an import is on its way or photos wait from one that was
    /// left (until they are sent or discarded), which the screen then shows. Android: `openImport`.
    func openImport() {
        showsNewRecipe = false
        if !isImporting, importTray.photos.isEmpty {
            clearImportTray()
            importTray.translate = options.importTranslate
            showsImportCamera = true
        }
        if path.last != .importReview { path.append(.importReview) }
    }

    /// The tray emptied, its files gone (not while they are being sent).
    func clearImportTray() {
        importDeviceTask?.cancel()
        importDeviceTask = nil
        for photo in importTray.photos { importPhotos.discard(photo) }
        importTray = ImportTray(translate: options.importTranslate)
    }

    /// Photos from the camera or the gallery, prepared off the main actor, added in order as long
    /// as they fit; returns how many were added.
    @discardableResult
    func addImportPhotos(_ datas: [Data]) async -> Int {
        var added = 0
        for data in datas {
            guard ImportBatch.room(count: importTray.photos.count, cap: importCap) > 0 else { break }
            guard let photo = await importPhotos.add(data, cap: importCap) else { continue }
            guard ImportBatch.room(count: importTray.photos.count, cap: importCap) > 0 else {
                importPhotos.discard(photo)
                break
            }
            importTray.photos = ImportBatch.add(importTray.photos, [photo], cap: importCap)
            importTray.problem = nil
            importTray.device = nil
            added += 1
        }
        return added
    }

    func removeImportPhoto(at index: Int) {
        guard importTray.photos.indices.contains(index), !isImporting else { return }
        let photo = importTray.photos[index]
        // An import held with this photo loses its staged copy, so nothing can upload it later, in
        // this run or the next. It stays held: the server may have read it already.
        if let held = credits.storage.pendingImport,
           ImportRules.removalWithholds(staged: importPhotos.staged(requestId: held.requestId, count: held.photos), removed: importPhotos.read(photo)) {
            importPhotos.unstage(requestId: held.requestId)
        }
        importPhotos.discard(photo)
        importTray.photos = ImportBatch.remove(importTray.photos, at: index)
        importTray.problem = nil
        importTray.device = nil
    }

    /// Move up or down; returns the announcement ("Photo 2 is now photo 1"), nil when nothing moved.
    @discardableResult
    func moveImportPhoto(at index: Int, up: Bool) -> String? {
        let moved = up ? ImportBatch.moveUp(importTray.photos, at: index) : ImportBatch.moveDown(importTray.photos, at: index)
        guard moved != importTray.photos else { return nil }
        importTray.photos = moved
        importTray.device = nil
        return L10n.importMoved(index + 1, to: up ? index : index + 2)
    }

    func setImportTranslate(_ translate: Bool) {
        importTray.translate = translate
        importTray.device = nil
        updateOptions { $0.importTranslate = translate }
    }

    func dismissImportProblem() { importTray.problem = nil }

    func importPhotoData(_ photo: ImportPhoto) -> Data? { importPhotos.read(photo) }

    // MARK: Our server

    /// "Read the recipe": the tray's photos to our server, for `ImportTerms.cost` sparks.
    func importOnServer() {
        guard let terms = importTerms, !isImporting, phase == .idle, !credits.serverPaused,
              ImportBatch.canRead(count: importTray.photos.count, cap: terms.maxImages) else { return }
        // With something held, how that went is asked first: its own sparks may be the ones missing.
        guard (credits.balance ?? 0) >= terms.cost || credits.storage.pendingGeneration != nil || credits.storage.pendingImport != nil else {
            if credits.canBuy { showsBuySheet = true }
            return
        }
        let language = config.resolvedLanguage.rawValue
        // Danish only to a server that writes it; never another language instead.
        if language == RecipeLanguage.da.rawValue, !credits.storage.serverTakesDanish {
            failure = .importFailed(ImportProblem(failure: .languageNeedsUpdate))
            return
        }
        guard heldIsOurs() else {
            credits.note(RecipeServerError.offline)
            return
        }
        importTray.problem = nil
        importTray.device = nil
        let photos = importTray.photos
        let translate = importTray.translate
        importProgress = ImportProgress(photos: photos.count, sending: true)
        let credits = credits
        let uid = credits.account.uid
        // After any recipe, menu or import already on its way to our server (`queueServerWork`).
        importTask = queueServerWork { [weak self] in
            guard self?.heldIsOurs() == true else {
                self?.importProgress = nil
                return
            }
            do {
                try await credits.ensureUser()
                guard let self else { return }
                // Anything sent earlier and never answered is settled first, a recipe or menu and
                // then an import, never left behind: the server would answer BUSY to a new one
                // meanwhile anyway. One that was written is this tap's result: it is shown, and the
                // photos wait in review for another tap (Android `RecipePaid.importRecipe`).
                if await self.settleHeldServerWrite() {
                    self.importProgress = nil
                    return
                }
                guard credits.storage.pendingGeneration == nil else {
                    // Still on the server, or no answer: kept, and nothing sent past it.
                    self.importProgress = nil
                    if !credits.showsOffline, self.failure == nil { self.showImportProblem(ImportProblem(failure: .failed)) }
                    return
                }
                if let held = credits.storage.pendingImport {
                    // These very photos, sent before and not answered: the same request goes on.
                    if self.sameImport(held, photos: photos, language: language, translate: translate) {
                        await self.runImport(held, start: false, interactive: true)
                        return
                    }
                    // Other photos: asked about, never sent; kept, and these held back, while the
                    // server can't say how it went, and held back too once it was read.
                    if RecipeWire.afterEarlier(await self.runImport(held, start: false, interactive: false, mayStart: false, fromBeforeChanges: true)) == .stop { return }
                    guard credits.storage.pendingImport == nil else {
                        self.importProgress = nil
                        if !credits.showsOffline, self.failure == nil { self.showImportProblem(ImportProblem(failure: .failed)) }
                        return
                    }
                    self.importProgress = ImportProgress(photos: photos.count, sending: true)
                }
                // Signed out meanwhile, or the account deleted: not sent for the next one.
                guard uid == nil || credits.account.uid == uid else {
                    self.importProgress = nil
                    return
                }
                guard (credits.balance ?? 0) >= terms.cost else {
                    self.importProgress = nil
                    if credits.canBuy { self.showsBuySheet = true }
                    return
                }
                let requestId = UUID().uuidString
                do {
                    try self.importPhotos.stage(photos, requestId: requestId)
                } catch {
                    self.importProgress = nil
                    self.showImportProblem(ImportProblem(failure: .failed))
                    return
                }
                let pending = PendingImport(requestId: requestId, photos: photos.count, language: language, translate: translate, since: Date(), uid: credits.account.uid)
                credits.storage.pendingImport = pending
                await self.runImport(pending, start: true, interactive: true)
            } catch {
                guard let self else { return }
                self.importProgress = nil
                credits.note(error)
                if let problem = ImportRules.problem(of: error as? RecipeServerError ?? .server) { self.showImportProblem(problem) }
            }
        }
    }

    /// Whether `pending` was sent with exactly these photos, in this order, asked the same way.
    private func sameImport(_ pending: PendingImport, photos: [ImportPhoto], language: String, translate: Bool) -> Bool {
        ImportRules.sameImport(
            pending, staged: importPhotos.staged(requestId: pending.requestId, count: pending.photos),
            photos: photos.map(importPhotos.read), language: language, translate: translate
        )
    }

    /// "Try again": the held import asked after while the photos on the screen are the ones it was
    /// sent with (or there are none, the screen left); otherwise the photos on the screen, as a new
    /// import that asks about the held one first (`importOnServer`). Away from the import's own
    /// screen the held import is only asked about, and a tray left behind starts nothing. Android:
    /// `RecipePaid.retryImport`.
    func retryImport() {
        guard heldIsOurs() else { return }
        guard importOnScreen else {
            guard let held = credits.storage.pendingImport, !isImporting else { return }
            importProgress = ImportProgress(photos: held.photos)
            importTask = queueServerWork { [weak self] in await self?.runHeldImport(held, interactive: true, mayStart: false) }
            return
        }
        if let held = credits.storage.pendingImport,
           importTray.photos.isEmpty
            || sameImport(held, photos: importTray.photos, language: config.resolvedLanguage.rawValue, translate: importTray.translate) {
            guard !isImporting else { return }
            importProgress = ImportProgress(photos: held.photos)
            importTask = queueServerWork { [weak self] in await self?.runHeldImport(held, interactive: true) }
        } else {
            importOnServer()
        }
    }

    private var importOnScreen: Bool { path.last == .importReview || path.last == .importCheck }

    /// Whether a "Try again" said anywhere has something to do (`retryImport`).
    var canRetryImport: Bool { importOnScreen || credits.storage.pendingImport != nil }

    /// At launch: tray files from an earlier run swept, and an import a closed app interrupted
    /// asked after quietly (its result saved unread, or said in a snackbar).
    func startImport() {
        let held = credits.storage.pendingImport
        importPhotos.sweep(keep: importTray.photos, pending: held?.requestId)
        guard let held, credits.account.uid != nil, !isImporting else { return }
        importProgress = ImportProgress(photos: held.photos)
        importTask = queueServerWork { [weak self] in await self?.runHeldImport(held, interactive: false) }
    }

    /// `held` asked after once the work queued before it has ended, unless that settled it.
    private func runHeldImport(_ held: PendingImport, interactive: Bool, mayStart: Bool = true) async {
        guard credits.storage.pendingImport?.requestId == held.requestId else {
            importProgress = nil
            return
        }
        await runImport(held, start: false, interactive: interactive, mayStart: mayStart)
    }

    /// Sends `pending` (`start`) or asks after it until it settles, then saves or says what
    /// happened. A resend under the same id only from the staged photos, only when the server
    /// says it never got it, and never without `mayStart` (asked about away from the import's screen:
    /// its result is saved unread). `interactive`: started from the screen now (not a recovery).
    /// `fromBeforeChanges`: asked about by a tap that reads other photos: its result is shown, with
    /// the line that says so. Returns the final answer's status, nil without one.
    @discardableResult
    func runImport(_ pending: PendingImport, start: Bool, interactive: Bool, mayStart: Bool = true, fromBeforeChanges: Bool = false) async -> GenerateStatus? {
        let backend = credits.backend
        let began = Date()
        let deadline = began.addingTimeInterval(Self.importPollSeconds)
        var send = start
        var mayBeHeld = !start
        var busyAnswers = 0
        let cost = importTerms?.cost ?? credits.costs.recipeImport ?? 0
        func joinedElsewhere() -> Bool { RecipeWire.heldFor(sentFor: pending.uid, now: credits.account.uid) == .another }
        while true {
            // Joined into another account meanwhile: never asked about or sent there, and let go.
            if joinedElsewhere() {
                _ = heldIsOurs()
                importProgress = nil
                return nil
            }
            guard RecipeWire.heldFor(sentFor: pending.uid, now: credits.account.uid) == .mine else {
                // Signed out: forgotten already.
                guard credits.storage.pendingImport?.requestId == pending.requestId else {
                    importPhotos.unstage(requestId: pending.requestId)
                    importProgress = nil
                    return nil
                }
                endImport(pending, error: .offline, interactive: interactive)
                return nil
            }
            let response: GenerateResponse
            do {
                if send {
                    guard let photos = importPhotos.staged(requestId: pending.requestId, count: pending.photos) else {
                        throw RecipeServerError.unknownRequest
                    }
                    let request = ImportPhotoStore.request(requestId: pending.requestId, photos: photos, language: pending.language, translate: pending.translate)
                    response = try await sending(pending.requestId, again: !start) { try await backend.importRecipe(request) }
                } else {
                    do {
                        askedOnly = true
                        response = try await backend.generation(requestId: pending.requestId)
                    } catch let error as RecipeServerError where error.fallsBackToGenerate {
                        // Never got it: sent again from the same staged photos, under the same id.
                        guard mayStart, importPhotos.staged(requestId: pending.requestId, count: pending.photos) != nil else {
                            // Unknown so soon after it was sent: it may still be arriving, and be
                            // charged then. Asked again until it can't be, before it is let go.
                            if error == .unknownRequest, isOnItsWay(pending.requestId, began: began) {
                                try await Task.sleep(for: RecipeWire.onItsWayPoll)
                                continue
                            }
                            // One it can't be asked about stays held: what the server has isn't known.
                            throw error == .callableMissing ? RecipeServerError.server : RecipeServerError.unknownRequest
                        }
                        send = true
                        mayBeHeld = isOnItsWay(pending.requestId, began: began)
                        continue
                    }
                }
            } catch is CancellationError {
                importProgress = nil
                return nil
            } catch is RecipeServerError where joinedElsewhere() {
                // Let go above, whatever this said.
                continue
            } catch let error as RecipeServerError
                where error == .serversBusy || (mayBeHeld && error.keepsAskingAfterHeldRequest) {
                guard busyAnswers < RecipeWire.maxBusyRetries, Date() < deadline else {
                    endImport(pending, error: .server, interactive: interactive)
                    return nil
                }
                try? await Task.sleep(for: RecipeWire.busyRetryDelay(attempt: busyAnswers))
                busyAnswers += 1
                continue
            } catch {
                endImport(pending, error: error as? RecipeServerError ?? .server, interactive: interactive)
                return nil
            }
            if importProgress?.sending == true { importProgress?.sending = false }
            send = false
            mayBeHeld = true
            busyAnswers = 0
            credits.apply(response)
            credits.callSucceeded()
            if response.status == .inProgress {
                guard Date() < deadline else {
                    // Kept under its id: "Try again" asks after it, never pays twice.
                    importProgress = nil
                    if interactive { showImportProblem(ImportProblem(failure: .failed)) }
                    return nil
                }
                try? await Task.sleep(for: .seconds(3))
                if Task.isCancelled { importProgress = nil; return nil }
                continue
            }
            await settleImport(pending, response, cost: cost, interactive: interactive, opens: mayStart || fromBeforeChanges, fromBeforeChanges: fromBeforeChanges)
            return response.status
        }
    }

    /// DONE or FAILED: the recipe saved (shown when the import's screen is on screen, else unread),
    /// or the problem said; the held import and its photos let go either way. `opens` false: asked
    /// about from another screen, never opened. `fromBeforeChanges`: the photos in review are others,
    /// and stay there for another tap.
    private func settleImport(_ pending: PendingImport, _ response: GenerateResponse, cost: Int, interactive: Bool, opens: Bool, fromBeforeChanges: Bool) async {
        let staged = importPhotos.staged(requestId: pending.requestId, count: pending.photos)
        // Compared before the staged copies go: the very photos just read, asked the same way.
        let tray = importTray
        let sameTray = !tray.photos.isEmpty && tray.device == nil
            && sameImport(pending, photos: tray.photos, language: config.resolvedLanguage.rawValue, translate: tray.translate)
        // Held, and the button off, until the recipe is saved and its photos are out of review: a tap
        // meanwhile would find the photos gone and call it a failure.
        func letGo() {
            if credits.storage.pendingImport?.requestId == pending.requestId { credits.storage.pendingImport = nil }
            importPhotos.unstage(requestId: pending.requestId)
            importProgress = nil
        }
        let unread = ImportRules.unreadImages(response.unreadImages?.values ?? [], photos: pending.photos)
        guard response.status == .done, var recipe = response.recipe?.withoutLocalFields() else {
            letGo()
            let problem = ImportRules.problem(reason: response.reason?.value, unread: unread, charged: response.charged, cost: cost)
            if !interactive && response.charged {
                failure = .earlierRefused(taken: problem.taken)
            } else if opens || interactive {
                showImportProblem(problem)
            }
            return
        }
        let first = staged?.first
        let thumbnail = await Task.detached(priority: .userInitiated) { first.flatMap(RecipePictureThumbnail.make(from:)) }.value
        recipe.source = .imported
        recipe.pastDate = []
        recipe.requestId = pending.requestId
        recipe.ingredients = recipe.ingredients.map { ingredient in
            var ingredient = ingredient
            ingredient.fromPantry = false
            ingredient.pantryIndex = nil
            ingredient.optionalIndex = nil
            ingredient.stapleIndex = nil
            ingredient.stapleName = nil
            return ingredient
        }
        recipe.imported = ImportedFrom(
            photos: pending.photos, onDevice: false,
            sourceLanguage: ImportRules.sourceLanguage(response.sourceLanguage?.value),
            translated: response.translated?.value ?? false,
            unreadPhotos: unread,
            thumbnail: thumbnail.map { _ in RecipePictureSize(width: RecipePictureThumbnail.edge, height: RecipePictureThumbnail.edge) }
        )
        let entry = SavedRecipe(content: .recipe(recipe), thumbnail: thumbnail)
        // The tray goes with the import it was sent as, or Read would pay for the same photos again.
        if sameTray, importTray.photos == tray.photos { clearImportTray() }
        let shown = opens && writingScreenOnScreen && path.last == .importReview
        savedStore.save(entry)
        letGo()
        reloadSaved()
        if fromBeforeChanges { beforeChanges.insert(entry.id) }
        updateOptions { $0.unreadSaved = RecipeUnread.afterSave($0.unreadSaved, id: entry.id, shown: shown) }
        if shown {
            ReviewPrompter.shared.recipeImported()
            // Back from the result goes to Recipes, not to the photos that are gone; to others
            // still in review when those are what the tap asked for.
            if fromBeforeChanges { path.append(.result(id: entry.id)) } else { path = [.result(id: entry.id)] }
            justArrivedId = entry.id
            failure = .arrived(balance: response.balance)
        } else {
            failure = .earlierArrived(.recipe)
        }
    }

    /// An error ended the import: what the paid route deals with itself (offline, paused, out of
    /// sparks, a build that can't attest), the server's reader withdrawn (`IMPORT_UNAVAILABLE`),
    /// or a problem to say. A request that may still be held is kept for "Try again".
    private func endImport(_ pending: PendingImport, error: RecipeServerError, interactive: Bool) {
        importProgress = nil
        credits.note(error)
        let keeps = error != .unknownRequest && RecipeWire.staysHeld(after: error, askedOnly: askedOnly)
        if !keeps {
            credits.storage.pendingImport = nil
            importPhotos.unstage(requestId: pending.requestId)
        }
        switch error {
        case .offline:
            // The offline callout says it; Try again there asks after the held import.
            return
        case .unauthenticated:
            // An App Check refusal: an ordinary failure while the route stays (`AttestationGate`);
            // once refusals in a row have hidden it, our server's reader is gone from the screen.
            if interactive, credits.isPaidRouteAvailable { showImportProblem(ImportProblem(failure: .failed)) }
            return
        case .generationDisabled, .accountClosed:
            return
        case .insufficientCredits:
            if interactive, credits.canBuy { showsBuySheet = true }
            return
        case .importUnavailable, .callableMissing:
            credits.setServerTakesImport(false, maxImages: nil)
            let credits = credits
            Task { await credits.refreshBalance() }
            showImportProblem(ImportProblem(failure: .unavailable))
            return
        case .invalidRequest:
            if pending.language == RecipeLanguage.da.rawValue {
                credits.storage.serverTakesDanish = false
                let credits = credits
                Task { await credits.refreshBalance() }
            }
        default:
            break
        }
        guard interactive || keeps else { return }
        if let problem = ImportRules.problem(of: error) { showImportProblem(problem) }
    }

    /// A callout above the photos when the import's screen is on screen; a snackbar elsewhere.
    /// Either way a problem moment for the rating prompt.
    func showImportProblem(_ problem: ImportProblem) {
        if problem.isCallout { importTray.problem = problem }
        if problem.isCallout, writingScreenOnScreen, path.last == .importReview {
            ReviewPrompter.shared.importFailed()
        } else {
            failure = .importFailed(problem)
        }
    }

    // MARK: The phone

    /// "Read on this device" / "Try on this device first": the text read off the photos on the
    /// device, sorted into a recipe by the phone's model, then "Check the result". Nothing sent.
    func readImportOnDevice() {
        guard importDeviceReady, !importTray.photos.isEmpty, importDeviceTask == nil else { return }
        importTray.problem = nil
        importTray.device = .reading
        if path.last != .importCheck { path.append(.importCheck) }
        let photos = importTray.photos
        let translate = importTray.translate
        let recipeLanguage = config.resolvedLanguage.rawValue
        let model = onDeviceModel
        let datas = photos.compactMap(importPhotos.read)
        importDeviceTask = Task { [weak self] in
            let text = await ImportTextReader.text(of: datas)
            let read = await Self.deviceRead(text: text, photos: photos.count, recipeLanguage: recipeLanguage, translate: translate, model: model)
            guard let self, !Task.isCancelled else { return }
            self.importDeviceTask = nil
            if case .ready = read {} else if read != .reading { ReviewPrompter.shared.importFailed() }
            self.importTray.device = read
        }
    }

    /// Android's `readImportOnDevice` after the text: nothing found, a language the model
    /// doesn't read (or a translation, which it never does), or the model's reply checked; one
    /// more try when the first isn't faithful.
    nonisolated static func deviceRead(text: String, photos: Int, recipeLanguage: String, translate: Bool, model: OnDeviceRecipeModel) async -> ImportDeviceRead {
        guard !text.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty else { return .failed(text: "") }
        let language = ImportRules.guessLanguage(text)
        let supports: (String) -> Bool = { code in
            RecipeLanguage(rawValue: code).map { model.availability(for: $0) == .available } ?? false
        }
        guard ImportRules.deviceReads(language: language, recipeLanguage: recipeLanguage, translate: translate, supports: supports) else {
            return .language(language ?? recipeLanguage, text: text)
        }
        for _ in 0..<2 {
            do {
                let reply = try await model.readImport(text: text)
                if let recipe = ImportRules.checkedRead(reply, text: text, photos: photos) { return .ready(recipe, text: text) }
            } catch is CancellationError {
                return .reading
            } catch OnDeviceRecipeError.unsupportedLanguage {
                return .language(language ?? recipeLanguage, text: text)
            } catch {
                break
            }
        }
        return .failed(text: text)
    }

    /// Stop: the read ends and the photos are back.
    func stopImportRead() {
        importDeviceTask?.cancel()
        importDeviceTask = nil
        importTray.device = nil
        if path.last == .importCheck { path.removeLast() }
    }

    /// Save recipe on "Check the result": saved as imported, read on this device (no request id,
    /// no report), the first photo as its thumbnail; the tray let go and the recipe opened.
    func saveImportRead() {
        guard case .ready(var recipe, _) = importTray.device else { return }
        let first = importTray.photos.first.flatMap(importPhotos.read)
        let thumbnail = first.flatMap(RecipePictureThumbnail.make(from:))
        recipe.imported = ImportedFrom(
            photos: importTray.photos.count, onDevice: true,
            thumbnail: thumbnail.map { _ in RecipePictureSize(width: RecipePictureThumbnail.edge, height: RecipePictureThumbnail.edge) }
        )
        let entry = SavedRecipe(content: .recipe(recipe), thumbnail: thumbnail)
        savedStore.save(entry)
        reloadSaved()
        updateOptions { $0.unreadSaved = RecipeUnread.afterSave($0.unreadSaved, id: entry.id, shown: true) }
        clearImportTray()
        ReviewPrompter.shared.recipeImported()
        path = [.result(id: entry.id)]
        justArrivedId = entry.id
    }

    /// "Write it down from the text found", or Edit of the read: Write down my own with the text
    /// (and the first photo as its thumbnail once saved).
    func importToOwnRecipe() {
        guard let device = importTray.device else { return }
        let first = importTray.photos.first.flatMap(importPhotos.read)
        switch device {
        case .ready(let recipe, _):
            let text = ImportRules.recipeAsText(recipe, ingredientsHeading: L10n.recipeIngredientsTitle, methodHeading: L10n.recipeMethodTitle)
            ownImportDraft = OwnImportDraft(name: recipe.title, text: RecipeLibrary.cut(text, max: OwnRecipeText.maxText), thumbnail: first.flatMap(RecipePictureThumbnail.make(from:)))
        case .failed(let text), .language(_, let text):
            let own = ImportRules.textForOwn(text)
            ownImportDraft = OwnImportDraft(name: ImportRules.fallbackTitle(own) ?? "", text: own, thumbnail: first.flatMap(RecipePictureThumbnail.make(from:)))
        case .reading:
            return
        }
        path.append(.ownRecipe(id: nil))
    }

    /// "Type it in yourself": Write down my own, empty.
    func importWriteOwn() {
        ownImportDraft = nil
        path.append(.ownRecipe(id: nil))
    }

    /// "Read it on our server" from "Check the result": back to the photos and sent.
    func importCheckToServer() {
        importDeviceTask?.cancel()
        importDeviceTask = nil
        importTray.device = nil
        if path.last == .importCheck { path.removeLast() }
        importOnServer()
    }

    #if DEBUG
    /// `-demoRoute recipeImport|recipeImportCheck|recipeImportCamera` with `-demoImportPhotos <n>`
    /// (3 by default) and `-demoImportState unreadable|refused|noRecipe|translate|sending|readingServer`
    /// or, on the check, `failed|language|reading`: drawn sample pages, nothing sent. Offline, paused
    /// and a short pack come from `-demoRecipeState` / `-demoRecipeCredits` as on the form.
    func showImportDemo(route: String, photos count: Int, state: String?) async {
        clearImportTray()
        let pages = (0..<max(0, min(count, ImportRules.maxImagesLimit))).compactMap { ImportDemo.page($0) }
        await addImportPhotos(pages)
        switch state {
        case "unreadable": importTray.problem = ImportProblem(failure: .unreadable, unreadPhotos: [1])
        case "refused": importTray.problem = ImportProblem(failure: .refused, taken: 2)
        case "noRecipe": importTray.problem = ImportProblem(failure: .noRecipe)
        case "translate": importTray.translate = true
        case "sending": importProgress = ImportProgress(photos: importTray.photos.count, sending: true)
        case "readingServer": importProgress = ImportProgress(photos: importTray.photos.count)
        default: break
        }
        switch route {
        case "recipeImportCheck":
            switch state {
            case "failed": importTray.device = .failed(text: "Gran's leek pie\n3 leeks")
            case "language": importTray.device = .language("de", text: "Lauchkuchen\n3 Stangen Lauch")
            case "reading": importTray.device = .reading
            default: importTray.device = .ready(ImportDemo.recipe, text: "")
            }
            path = [.importReview, .importCheck]
        case "recipeImportCamera":
            path = [.importReview]
            showsImportCamera = true
        // A recipe read from the sample pages, saved and opened as just arrived: by our server
        // (`-demoImportState server`: 3 photos, translated from German, photo 2 unread, 0-based [1]) or, by
        // default, read on this device.
        case "recipeImportResult":
            var recipe = ImportDemo.recipe
            if state == "server" {
                recipe.difficulty = .medium
                recipe.minutes = 75
                recipe.servings = 4
                recipe.imported = ImportedFrom(photos: 3, onDevice: false, sourceLanguage: "de", translated: true, unreadPhotos: [1])
            }
            importTray.device = .ready(recipe, text: "")
            if state == "server" {
                let first = importTray.photos.first.flatMap(importPhotos.read)
                let thumbnail = first.flatMap(RecipePictureThumbnail.make(from:))
                recipe.imported?.thumbnail = thumbnail.map { _ in RecipePictureSize(width: RecipePictureThumbnail.edge, height: RecipePictureThumbnail.edge) }
                let entry = SavedRecipe(content: .recipe(recipe), thumbnail: thumbnail)
                savedStore.save(entry)
                reloadSaved()
                clearImportTray()
                path = [.result(id: entry.id)]
                justArrivedId = entry.id
            } else {
                saveImportRead()
            }
        default:
            path = [.importReview]
        }
    }
    #endif
}

#if DEBUG
/// Demo pages: a drawn card with a few lines, so the tray has something to show. Nothing real.
enum ImportDemo {
    static func page(_ index: Int) -> Data? {
        let size = CGSize(width: 600, height: 800)
        let renderer = UIGraphicsImageRenderer(size: size)
        let tints: [UIColor] = [.systemYellow, .systemTeal, .systemPink, .systemGreen, .systemOrange, .systemIndigo, .systemBrown, .systemGray]
        let image = renderer.image { context in
            UIColor(white: 0.97, alpha: 1).setFill()
            context.fill(CGRect(origin: .zero, size: size))
            tints[index % tints.count].withAlphaComponent(0.25).setFill()
            context.fill(CGRect(x: 0, y: 0, width: size.width, height: 140))
            let title = NSAttributedString(string: index == 0 ? "Gran's leek pie" : "Page \(index + 1)", attributes: [
                .font: UIFont.systemFont(ofSize: 44, weight: .bold), .foregroundColor: UIColor.darkGray,
            ])
            title.draw(at: CGPoint(x: 40, y: 44))
            UIColor.lightGray.setFill()
            for line in 0..<12 {
                context.fill(CGRect(x: 40, y: 200 + line * 46, width: line % 3 == 2 ? 300 : 500, height: 14))
            }
        }
        return image.jpegData(compressionQuality: 0.8)
    }

    /// Android's `previewImportRead`: what "Check the result" shows in a demo.
    static var recipe: Recipe {
        var recipe = Recipe(
            title: "Gran's leek pie", summary: "", minutes: 0, servings: 0, difficulty: .easy,
            ingredients: [
                RecipeIngredient(amount: "3", name: "leeks", fromPantry: false),
                RecipeIngredient(amount: "250 g", name: "flour", fromPantry: false),
                RecipeIngredient(amount: "", name: "cold butter", fromPantry: false),
            ],
            steps: ["Soften the leeks in butter.", "Rub the flour and butter together and line the dish.", "Fill and bake for 35 minutes."],
            source: .imported
        )
        recipe.imported = ImportedFrom(photos: 2, onDevice: true)
        return recipe
    }
}
#endif
