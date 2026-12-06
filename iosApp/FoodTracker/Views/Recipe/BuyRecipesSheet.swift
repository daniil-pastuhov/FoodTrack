import AuthenticationServices
import GoogleSignInSwift
import StoreKit
import SwiftUI

/// "Buy sparks": the three packs at the store's prices, then, the first time only, where the
/// recipes should live. Payment itself is the store's own sheet.
struct BuyRecipesSheet: View {
    @ObservedObject var model: RecipeViewModel
    let onClose: () -> Void

    @Environment(\.purchase) private var purchase
    @State private var step: Step = .packs
    @State private var selectedID: String?
    @State private var storeError = false
    /// App Check refused this install as the purchase started; `true` when it was App Check's
    /// own token (Debug builds then name the cause). Nil otherwise.
    @State private var notAvailableHere: Bool?
    /// The free recipes' offer as it was when the sheet opened: an open sheet never changes.
    @State private var welcomeHint: WelcomeHint?

    init(model: RecipeViewModel, onClose: @escaping () -> Void) {
        self.model = model
        self.onClose = onClose
        _welcomeHint = State(initialValue: model.credits.welcomeHint)
    }

    private enum Step { case packs, choice }

    private var credits: RecipeCredits { model.credits }

    var body: some View {
        Group {
            switch step {
            case .packs: packs
            case .choice: RecipePurchaseChoice(model: model, onBack: { step = .packs }, onChosen: buy)
            }
        }
        .task { await credits.loadPacksIfNeeded() }
        .interactiveDismissDisabled(credits.isConfirming)
    }

    // MARK: Packs

    private var packs: some View {
        LarderSheet(L10n.recipeBuy) {
            if let appCheck = notAvailableHere {
                // Not a connection problem: no Try again, since asking again won't change it.
                LarderCallout(
                    .info,
                    icon: .circleAlert,
                    title: L10n.recipeNotAvailableTitle,
                    message: L10n.recipeNotAvailableMessage(debugCause: appCheck && Self.isDebugBuild)
                )
                LarderButton(L10n.recipeClose, variant: .outline, fullWidth: true, action: onClose)
            } else if storeError || credits.packs == .unreachable || credits.packs == .notOffered {
                LarderCallout(
                    .warning,
                    icon: .wifiOff,
                    title: L10n.recipeStoreErrorTitle,
                    message: L10n.recipeStoreErrorMessage,
                    actionTitle: L10n.settingsTryAgain,
                    action: {
                        storeError = false
                        Task { await credits.reloadPacks() }
                    }
                )
                LarderButton(L10n.recipeClose, variant: .outline, fullWidth: true, action: onClose)
            } else if case .loaded(let packs) = credits.packs {
                Text(L10n.recipeBuyMessage(credits.costs, menuSets: credits.serverTakesMenuDays))
                    .larderFont(.body)
                    .foregroundStyle(LarderColor.onSurfaceVariant)
                    .fixedSize(horizontal: false, vertical: true)
                // What pictures take, only for the levels our server prices.
                if credits.serverTakesRecipeImage, let pictures = L10n.recipeImageCostLines(credits.costs) {
                    Text(pictures)
                        .larderFont(.bodySm)
                        .foregroundStyle(LarderColor.onSurfaceVariant)
                        .fixedSize(horizontal: false, vertical: true)
                }
                // A recipe read from photos, where our server reads them.
                if let terms = credits.importTerms {
                    Text(L10n.importBuyLine(cost: terms.cost))
                        .larderFont(.bodySm)
                        .foregroundStyle(LarderColor.onSurfaceVariant)
                        .fixedSize(horizontal: false, vertical: true)
                }
                let savings = PackSavings.percents(packs.map(\.offer))
                LarderGroup {
                    ForEach(Array(zip(packs, savings)), id: \.0.id) { pack, saving in
                        packRow(pack, saving: saving, isSelected: pack.id == (selectedID ?? Self.defaultSelection(packs)))
                    }
                }
                // Seeing this and continuing is the consent the server passes on to Apple.
                Text(L10n.recipeConsumptionNote)
                    .larderFont(.bodySm)
                    .foregroundStyle(LarderColor.onSurfaceVariant)
                    .fixedSize(horizontal: false, vertical: true)
                // A quieter way than paying: never above the packs and never filled.
                if let welcomeHint, !credits.isConfirming {
                    WelcomeOfferButton(model: model, hint: welcomeHint, variant: .text, label: L10n.welcomeBuy(welcomeHint)) {
                        if welcomeHint.needsSignIn {
                            model.buySheetToWelcome()
                        } else {
                            // Signed in: claims here; the sheet closes on the answer.
                            Task {
                                await credits.claimWelcome()
                                if credits.welcomeClaimedHere {
                                    // ALREADY's dialog shows on the form once this sheet has gone.
                                    let already = credits.welcomeAlready
                                    credits.welcomeAlready = false
                                    onClose()
                                    if already { model.showWelcomeAlreadyAfterSheet() }
                                }
                            }
                        }
                    }
                }
                buttons(selected: packs.first { $0.id == (selectedID ?? Self.defaultSelection(packs)) })
            } else {
                LarderSpinner()
                    .frame(maxWidth: .infinity)
                    .padding(.vertical, LarderSpace.s8)
            }
        }
    }

    private static var isDebugBuild: Bool {
        #if DEBUG
        true
        #else
        false
        #endif
    }

    /// The middle pack, as most people buy it.
    static func defaultSelection(_ packs: [RecipePack]) -> String? {
        packs.count >= 3 ? packs[1].id : packs.first?.id
    }

    /// `saving`: how much cheaper per recipe than the smallest pack, in whole percent
    /// (`PackSavings.percents`); nil shows no badge.
    private func packRow(_ pack: RecipePack, saving: Int?, isSelected: Bool) -> some View {
        Button { selectedID = pack.id } label: {
            HStack(spacing: LarderSpace.s3) {
                LarderTick(isOn: isSelected, label: L10n.recipeCost(pack.credits)) { selectedID = pack.id }
                    .accessibilityHidden(true)
                VStack(alignment: .leading, spacing: 2) {
                    Text(L10n.recipeCost(pack.credits))
                        .larderFont(.titleSm)
                        .foregroundStyle(LarderColor.onSurface)
                    Text(L10n.recipePackEach(pack.pricePerRecipe))
                        .larderFont(.bodySm)
                        .foregroundStyle(LarderColor.onSurfaceVariant)
                }
                .frame(maxWidth: .infinity, alignment: .leading)
                VStack(alignment: .trailing, spacing: 2) {
                    Text(pack.displayPrice)
                        .larderFont(.label)
                        .monospacedDigit()
                        .foregroundStyle(LarderColor.onSurface)
                    if let saving {
                        LarderBadge(text: PackSavings.badgeText(saving))
                            .accessibilityLabel(L10n.recipePackSavingA11y(saving))
                    }
                }
            }
            .padding(.vertical, LarderSpace.s3)
            .padding(.horizontal, LarderSpace.s4)
            .frame(minHeight: LarderSize.touch)
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .disabled(credits.isConfirming)
        .accessibilityElement(children: .combine)
        .accessibilityAddTraits(isSelected ? .isSelected : [])
    }

    private func buttons(selected: RecipePack?) -> some View {
        HStack(spacing: LarderSpace.s2) {
            LarderButton(L10n.cancelButton, variant: .outline, fullWidth: true, action: onClose)
                .disabled(credits.isConfirming)
            if credits.isConfirming {
                HStack(spacing: LarderSpace.s2) {
                    LarderSpinner()
                    Text(L10n.recipeAdding).larderFont(.label)
                }
                .foregroundStyle(LarderColor.onSurfaceVariant)
                .frame(maxWidth: .infinity, minHeight: LarderSize.touch)
                .accessibilityElement(children: .combine)
            } else {
                LarderButton(L10n.recipeContinue, fullWidth: true) {
                    guard let selected else { return }
                    selectedID = selected.id
                    if credits.needsPurchaseChoice {
                        step = .choice
                    } else {
                        buy()
                    }
                }
                .disabled(selected == nil)
            }
        }
        .padding(.top, LarderSpace.s2)
    }

    // MARK: Buying

    private func buy() {
        guard case .loaded(let packs) = credits.packs,
              let pack = packs.first(where: { $0.id == (selectedID ?? Self.defaultSelection(packs)) }) else { return }
        step = .packs
        let purchase = purchase
        Task {
            let outcome = await credits.buy(pack, consumptionConsent: true) { product, options in
                try await purchase(product, options: options)
            }
            switch outcome {
            case .added, .notAddedYet, .pending, .rejected:
                onClose()
            case .storeUnavailable:
                storeError = true
            case .notAvailableHere(let appCheck):
                notAvailableHere = appCheck
            case .cancelled:
                break
            }
        }
    }
}

/// "Where should your sparks live?": asked once, before the first purchase, with both
/// consequences spelled out before any money moves.
private struct RecipePurchaseChoice: View {
    @ObservedObject var model: RecipeViewModel
    let onBack: () -> Void
    let onChosen: () -> Void

    var body: some View {
        LarderSheet(L10n.recipeChoiceTitle) {
            Text(L10n.recipeChoiceMessage)
                .larderFont(.body)
                .foregroundStyle(LarderColor.onSurfaceVariant)
                .fixedSize(horizontal: false, vertical: true)

            Button {
                model.credits.chosePurchaseLocation()
                onChosen()
            } label: {
                option(icon: .smartphone, title: L10n.recipeChoicePhoneTitle, message: L10n.recipeChoicePhoneMessage) {
                    EmptyView()
                }
            }
            .buttonStyle(.plain)
            .disabled(model.credits.isSigningIn)

            option(
                icon: .userRound,
                title: L10n.recipeChoiceAccountTitle,
                message: L10n.recipeChoiceAccountMessage(googleAvailable: GoogleSignInSupport.isConfigured)
            ) {
                // A sign-in here claims the free recipes quietly while an offer shows: only a
                // grant is said, never a dialog over the payment.
                RecipeSignInButtons(credits: model.credits, quietClaim: true) { signedIn in
                    if signedIn {
                        model.credits.chosePurchaseLocation()
                        onChosen()
                    }
                }
            }

            LarderButton(L10n.backButton, variant: .text, action: onBack)
                .frame(maxWidth: .infinity)
        }
    }

    private func option<Extra: View>(
        icon: LarderIconName,
        title: String,
        message: String,
        @ViewBuilder extra: () -> Extra
    ) -> some View {
        VStack(alignment: .leading, spacing: LarderSpace.s2) {
            HStack(spacing: LarderSpace.s2) {
                LarderIcon(icon).foregroundStyle(LarderColor.primary)
                Text(title)
                    .larderFont(.titleSm)
                    .foregroundStyle(LarderColor.onSurface)
            }
            Text(message)
                .larderFont(.bodySm)
                .foregroundStyle(LarderColor.onSurfaceVariant)
                .fixedSize(horizontal: false, vertical: true)
            extra()
        }
        .padding(LarderSpace.s4)
        .frame(maxWidth: .infinity, alignment: .leading)
        .background(LarderColor.surface, in: RoundedRectangle(cornerRadius: LarderRadius.md))
        .overlay {
            RoundedRectangle(cornerRadius: LarderRadius.md).strokeBorder(LarderColor.outlineVariant, lineWidth: 1)
        }
        .contentShape(RoundedRectangle(cornerRadius: LarderRadius.md))
    }
}

/// Apple's and Google's own buttons. Google's shows only once the project has a Google client
/// for iOS (see `GoogleSignInSupport`). `only` limits it to one provider, as adding a
/// second sign-in to an account does.
struct RecipeSignInButtons: View {
    @ObservedObject var credits: RecipeCredits
    var only: RecipeSignInProvider? = nil
    /// A cancelled sign-in says nothing (the free recipes' sheet stays as it was).
    var quietCancel = false
    /// The first purchase's account choice: the free recipes' claim runs beside it, quietly.
    var quietClaim = false
    /// Whether a sign-in here claims (nil: while an offer shows).
    var claims: Bool? = nil
    let onFinished: (Bool) -> Void

    @Environment(\.colorScheme) private var colorScheme
    @State private var appleRequest = AppleSignInRequest()

    var body: some View {
        VStack(spacing: LarderSpace.s2) {
            if only == nil || only == .apple {
                SignInWithAppleButton(.signIn) { request in
                    appleRequest.configure(request)
                } onCompletion: { result in
                    let request = appleRequest
                    Task {
                        let signedIn = await credits.signIn(quietCancel: quietCancel, quietClaim: quietClaim, claims: claims) { try request.credential(from: result) }
                        onFinished(signedIn)
                    }
                }
                .signInWithAppleButtonStyle(colorScheme == .dark ? .white : .black)
                .frame(height: LarderSize.touch)
            }
            // Google's own button also when adding Google to an account: its branding allows no
            // other title or logo; the hint above it and the accessibility label say what adding does.
            if only == nil || only == .google, GoogleSignInSupport.isConfigured {
                GoogleSignInButton(scheme: colorScheme == .dark ? .dark : .light, style: .wide) {
                    signInWithGoogle()
                }
                .frame(height: LarderSize.touch)
            }
        }
        .disabled(credits.isSigningIn)
        .opacity(credits.isSigningIn ? 0.6 : 1)
    }

    private func signInWithGoogle() {
        Task {
            let signedIn = await credits.signIn(quietCancel: quietCancel, quietClaim: quietClaim, claims: claims) { try await GoogleSignInSupport.signIn() }
            onFinished(signedIn)
        }
    }
}
