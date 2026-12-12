import FirebaseCore
import FirebaseFunctions
import Foundation

/// The callables in `functions/`, region europe-west1, every one with App Check. Errors come
/// out as `RecipeServerError`.
struct FirebaseRecipeBackend: RecipeBackend {
    /// The app whose Auth user makes the calls: the default one, or a second one while signing
    /// in to an account that already exists (see `RecipeAccount`).
    private let appName: String?

    init(appName: String? = nil) {
        self.appName = appName
    }

    func generate(_ request: GenerateRequest) async throws -> GenerateResponse {
        // A recipe takes up to ~40 s and a menu up to ~2 min on the server; a recipe with pictures
        // up to ~110 s for the dish and ~160 s with steps when the picture model is busy and retried
        // (reservations 115 s / 165 s; CONTRACT.md asks at least 130 s / 190 s), within the
        // function's own 180 s. A call cut off is asked after with `getGeneration`. The pictures' base64 is decoded as the response is read, here,
        // off the main actor (`WireRecipePicture`).
        try await call("generateRecipe", request, timeout: Self.timeout(for: request))
    }

    /// The callable's timeout for `request`: a menu or a recipe with step pictures 190 s, one
    /// with the dish's picture 130 s (each past the server's reservation, 165 s / 115 s), a plain
    /// recipe 70 s.
    static func timeout(for request: GenerateRequest) -> TimeInterval {
        if request.kind == .menu { return 190 }
        switch request.image {
        case .steps?: return 190
        case .dish?: return 130
        case .none?, nil: return 70
        }
    }

    /// Consumes a limited-use App Check token. The photos are read in up to about 90 s, more for
    /// the owner's test accounts (CONTRACT.md "`importRecipe`"): 240 s, as Android's, and a call
    /// cut off is asked after with `getGeneration`.
    func importRecipe(_ request: ImportRequest) async throws -> GenerateResponse {
        try await call("importRecipe", request, timeout: Self.importTimeout)
    }

    static let importTimeout: TimeInterval = 240

    /// Consumes a limited-use App Check token, as the server consumes it. Nothing but the
    /// request id, the reason and the note is sent.
    func reportRecipe(_ request: ReportRecipeRequest) async throws {
        let _: ReportRecipeResponse = try await call("reportRecipe", request)
    }

    /// Not consumed on the server, so a normal (cached) App Check token rather than a limited-use
    /// one: polling doesn't use up tokens.
    func generation(requestId: String) async throws -> GenerateResponse {
        try await call("getGeneration", GetGenerationRequest(requestId: requestId), limitedUseToken: false)
    }

    /// Not consumed either: an ordinary token, as `getGeneration`.
    func balance() async throws -> BalanceResponse {
        try await call("getBalance", EmptyRequest(), limitedUseToken: false)
    }

    /// Not consumed either: an ordinary token. Decoded leniently (`TasteQuiz`); one with no step
    /// this version can show is an error, so the last good cached one stays in use.
    func tasteQuiz(language: String) async throws -> TasteQuiz {
        let quiz: TasteQuiz = try await call("getTasteQuiz", TasteQuizRequest(language: language), limitedUseToken: false)
        guard quiz.isUsable else { throw RecipeServerError.server }
        return quiz
    }

    /// Not consumed either: an ordinary token. Needs no Auth user: with none, the call carries
    /// only App Check, and nothing here creates one.
    func welcomeOffer() async throws -> WelcomeOfferResponse {
        try await call("getWelcomeOffer", EmptyRequest(), limitedUseToken: false)
    }

    /// Consumes a limited-use App Check token, as the server consumes it.
    func claimWelcome() async throws -> ClaimWelcomeResponse {
        try await call("claimWelcome", EmptyRequest())
    }

    func verifyPurchase(signedTransaction: String, consumptionConsent: Bool) async throws -> VerifyPurchaseResponse {
        try await call(
            "verifyPurchase",
            VerifyPurchaseRequest(signedTransaction: signedTransaction, consumptionConsent: consumptionConsent)
        )
    }

    func mergeBalance(sourceIdToken: String) async throws -> MergeBalanceResponse {
        try await call("mergeBalance", MergeBalanceRequest(sourceIdToken: sourceIdToken))
    }

    func deleteAccount(appleAuthorizationCode: String?) async throws -> DeleteAccountResponse {
        // The server's own limit is 120 s (it revokes the Apple token and deletes the user).
        try await call(
            "deleteAccount", DeleteAccountRequest(appleAuthorizationCode: appleAuthorizationCode), timeout: 120
        )
    }

    /// Consumes a limited-use App Check token, as the server consumes it.
    func registerAppleSignIn(authorizationCode: String) async throws {
        let _: RegisterAppleSignInResponse = try await call(
            "registerAppleSignIn", RegisterAppleSignInRequest(appleAuthorizationCode: authorizationCode)
        )
    }

    /// Not consumed: an ordinary token. Nothing is charged; the entries aren't logged.
    func priceGroceryList(_ request: GroceryPriceRequest) async throws -> GroceryPriceReply {
        try await call("priceGroceryList", request, timeout: 60, limitedUseToken: false)
    }

    /// Not consumed either: an ordinary token.
    func searchGroceryCatalog(_ request: GroceryCatalogSearchRequest) async throws -> GroceryCatalogSearchReply {
        try await call("searchGroceryCatalog", request, limitedUseToken: false)
    }

    private func call<Request: Encodable, Response: Decodable>(
        _ name: String,
        _ request: Request,
        timeout: TimeInterval = 30,
        limitedUseToken: Bool = true
    ) async throws -> Response {
        guard let app = appName.flatMap(FirebaseApp.app(name:)) ?? FirebaseApp.app() else {
            throw RecipeServerError.unauthenticated
        }
        // A limited-use App Check token for `generateRecipe`, `verifyPurchase`, `mergeBalance`,
        // `deleteAccount`, `registerAppleSignIn`, `claimWelcome`, `reportRecipe` and `importRecipe`, which consume theirs (CONTRACT.md, "Calling"), so none may be
        // reused: the SDK asks App Check for a new one on every `call`, which covers each
        // fallback to `generateRecipe` and each purchase resubmission, and nothing here keeps a
        // token. `getGeneration`, `getBalance`, `getTasteQuiz` and `getWelcomeOffer` take an ordinary one.
        var callable = FirebaseBootstrap.functions(app: app).httpsCallable(
            name,
            options: HTTPSCallableOptions(requireLimitedUseAppCheckTokens: limitedUseToken),
            requestAs: Request.self,
            responseAs: Response.self
        )
        callable.timeoutInterval = timeout
        var attempt = 0
        while true {
            do {
                return try await callable.call(request)
            } catch {
                let mapped = Self.mapped(error)
                // A replayed token: once more, with the new token the next call fetches.
                guard RecipeServerError.retriesImmediately(mapped, attempt: attempt) else { throw mapped }
                attempt += 1
            }
        }
    }

    static func mapped(_ error: Error) -> RecipeServerError {
        let nsError = error as NSError
        if nsError.domain == NSURLErrorDomain { return .offline }
        if let underlying = nsError.userInfo[NSUnderlyingErrorKey] as? NSError, underlying.domain == NSURLErrorDomain {
            return .offline
        }
        guard nsError.domain == FunctionsErrorDomain, let code = FunctionsErrorCode(rawValue: nsError.code) else {
            return .server
        }
        let details = nsError.userInfo[FunctionsErrorDetailsKey] as? [String: Any]
        return RecipeServerError.from(
            code: name(of: code),
            reason: details?["reason"] as? String,
            charged: details?["charged"] as? Bool,
            field: details?["field"] as? String,
            message: nsError.userInfo[NSLocalizedDescriptionKey] as? String
        )
    }

    private static func name(of code: FunctionsErrorCode) -> String {
        switch code {
        case .invalidArgument: return "invalid-argument"
        case .deadlineExceeded: return "deadline-exceeded"
        case .notFound: return "not-found"
        case .unimplemented: return "unimplemented"
        case .failedPrecondition: return "failed-precondition"
        case .permissionDenied: return "permission-denied"
        case .resourceExhausted: return "resource-exhausted"
        case .unavailable: return "unavailable"
        case .unauthenticated: return "unauthenticated"
        default: return "internal"
        }
    }
}
