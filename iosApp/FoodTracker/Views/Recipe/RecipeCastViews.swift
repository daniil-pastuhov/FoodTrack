import Combine
import SwiftUI
import UIKit

// "Show on the big screen" (2026-12-06, docs/design/src/pages/cast.html): a saved recipe on the
// screen the phone already shows its screen on (a cable, or AirPlay screen mirroring started from
// Control Center), one page at a time, moved from the phone. The rules are `RecipeCast`
// (Recipe/RecipeCast.swift, checked by RecipeConfigCheck); Android: `RecipeCastUi.kt`. Nothing is
// sent anywhere: the system draws the window on that screen. While nothing is shown, iOS keeps
// mirroring the phone there.

/// The pictures the big screen shows: the dish's (AI, captioned) or an imported recipe's photo
/// (the person's, no caption), and the step pictures by step index.
struct RecipeCastPictures: Equatable {
    var dish: Data? = nil
    var dishMadeByAi = true
    var steps: [Int: Data] = [:]
}

/// What the big screen shows and who asked: the page that opened it.
struct RecipeCastShowing: Equatable {
    var owner: String
    var deck: RecipeCast.Deck
    var page: Int
    var pictures: RecipeCastPictures
    var facts: [String]
    var dark: Bool
}

/// The connected screen and what is on it. The external display's scene reports itself here
/// (`RecipeCastSceneDelegate`); the recipe pages start, move and stop it.
@MainActor
final class RecipeCastController: ObservableObject {
    static let shared = RecipeCastController()

    /// A screen the app may draw on is connected (its scene exists).
    @Published private(set) var screenConnected = false
    @Published private(set) var showing: RecipeCastShowing? {
        didSet {
            // The phone stays awake while it moves a recipe on the big screen.
            UIApplication.shared.isIdleTimerDisabled = showing != nil
        }
    }

    /// Debug demo (`-demoCastStep <n>`): the next recipe page opened while a screen is connected
    /// starts showing at page n without a tap.
    var demoStartPage: Int?

    func setScreenConnected(_ connected: Bool) {
        screenConnected = connected
        if !connected { showing = nil }
    }

    func start(_ showing: RecipeCastShowing) {
        guard screenConnected else { return }
        self.showing = showing
    }

    /// The recipe or its pictures changed under the page showing it: the page kept in range.
    func update(owner: String, deck: RecipeCast.Deck?, pictures: RecipeCastPictures, facts: [String], dark: Bool) {
        guard var current = showing, current.owner == owner else { return }
        guard let deck else { showing = nil; return }
        current.deck = deck
        current.page = RecipeCast.pageIn(current.page, deck)
        current.pictures = pictures
        current.facts = facts
        current.dark = dark
        if current != showing { showing = current }
    }

    func next() {
        guard var current = showing else { return }
        current.page = RecipeCast.next(current.page, current.deck)
        showing = current
    }

    func previous() {
        guard var current = showing else { return }
        current.page = RecipeCast.previous(current.page, current.deck)
        showing = current
    }

    /// Ends showing; with an [owner], only when that page is the one showing.
    func stop(owner: String? = nil) {
        guard let current = showing else { return }
        if let owner, current.owner != owner { return }
        showing = nil
    }
}

/// The external display's scene (`windowExternalDisplayNonInteractive`, handed out by
/// `QuickActionDelegate`). It draws a window only while a recipe is shown; otherwise it has none
/// and iOS mirrors the phone as before.
final class RecipeCastSceneDelegate: NSObject, UIWindowSceneDelegate {
    var window: UIWindow?
    private var scene: UIWindowScene?
    private var watching: AnyCancellable?

    func scene(_ scene: UIScene, willConnectTo session: UISceneSession, options connectionOptions: UIScene.ConnectionOptions) {
        guard let windowScene = scene as? UIWindowScene else { return }
        self.scene = windowScene
        MainActor.assumeIsolated {
            let controller = RecipeCastController.shared
            controller.setScreenConnected(true)
            watching = controller.$showing
                .map { $0.map { $0.dark } }
                .removeDuplicates()
                .sink { [weak self] dark in self?.show(dark: dark) }
        }
    }

    func sceneDidDisconnect(_ scene: UIScene) {
        watching = nil
        window?.isHidden = true
        window = nil
        MainActor.assumeIsolated { RecipeCastController.shared.setScreenConnected(false) }
    }

    /// A window while something is shown (in the phone's light or dark), none otherwise.
    @MainActor
    private func show(dark: Bool?) {
        guard let dark, let scene else {
            window?.isHidden = true
            window = nil
            return
        }
        let window = self.window ?? UIWindow(windowScene: scene)
        window.overrideUserInterfaceStyle = dark ? .dark : .light
        if window.rootViewController == nil {
            let host = UIHostingController(rootView: RecipeCastScreenHost(controller: .shared))
            host.view.backgroundColor = .clear
            window.rootViewController = host
        }
        window.isHidden = false
        self.window = window
    }
}

/// The big screen's content, following the controller.
private struct RecipeCastScreenHost: View {
    @ObservedObject var controller: RecipeCastController

    var body: some View {
        if let showing = controller.showing {
            RecipeCastScreen(deck: showing.deck, page: showing.page, pictures: showing.pictures, facts: showing.facts)
                .environment(\.colorScheme, showing.dark ? .dark : .light)
        } else {
            LarderColor.background.ignoresSafeArea()
        }
    }
}

// MARK: - The big screen

/// The recipe on the big screen, for reading across a kitchen: page 0 the overview, page n step n
/// with the ingredients beside it. Drawn at 960 × 540 points and scaled to fit (letterboxed on the
/// background), Dynamic Type left out: the distance does that work. Not interactive.
struct RecipeCastScreen: View {
    let deck: RecipeCast.Deck
    let page: Int
    let pictures: RecipeCastPictures
    let facts: [String]

    static let size = CGSize(width: 960, height: 540)

    var body: some View {
        GeometryReader { geometry in
            let scale = min(geometry.size.width / Self.size.width, geometry.size.height / Self.size.height)
            ZStack {
                LarderColor.background
                Group {
                    if page <= 0 || deck.steps.isEmpty { overview } else { step(RecipeCast.pageIn(page, deck)) }
                }
                .padding(.horizontal, 40)
                .padding(.vertical, 28)
                .frame(width: Self.size.width, height: Self.size.height)
                .scaleEffect(scale)
                .frame(width: geometry.size.width, height: geometry.size.height)
            }
        }
        .ignoresSafeArea()
        .environment(\.dynamicTypeSize, .large)
        .accessibilityHidden(true)
    }

    private func serif(_ size: CGFloat) -> Font { .custom(LarderFont.serifName, fixedSize: size) }
    private func sans(_ size: CGFloat, _ weight: Font.Weight = .regular) -> Font { .system(size: size, weight: weight) }

    private var overview: some View {
        VStack(alignment: .leading, spacing: 0) {
            HStack(alignment: .top, spacing: 40) {
                if let dish = pictures.dish {
                    VStack(alignment: .leading, spacing: 8) {
                        RecipePictureFrame(data: dish, label: L10n.recipeImageDescription(deck.title))
                        if pictures.dishMadeByAi {
                            Text(L10n.recipeImageCaption).font(sans(16)).foregroundStyle(LarderColor.onSurfaceVariant)
                        }
                    }
                    .frame(width: 340)
                }
                VStack(alignment: .leading, spacing: 0) {
                    Text(deck.title)
                        .font(serif(40))
                        .foregroundStyle(LarderColor.onBackground)
                        .lineLimit(3)
                    if !facts.isEmpty {
                        Text(facts.joined(separator: " · "))
                            .font(sans(22))
                            .foregroundStyle(LarderColor.onSurfaceVariant)
                            .padding(.top, 8)
                    }
                    if !deck.ingredients.isEmpty {
                        sectionLabel(L10n.recipeIngredientsTitle).padding(.top, 20).padding(.bottom, 8)
                        ingredients(RecipeCast.overview(deck), columns: pictures.dish == nil ? 2 : 1, small: false)
                    }
                }
                .frame(maxWidth: .infinity, alignment: .leading)
            }
            Spacer(minLength: 0)
            if !deck.steps.isEmpty {
                HStack(spacing: 8) {
                    LarderIcon(.smartphone, size: .custom(22))
                    Text(L10n.recipeCastHint).font(sans(18))
                }
                .foregroundStyle(LarderColor.onSurfaceVariant)
                .padding(.top, 12)
            }
        }
        .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .topLeading)
    }

    private func step(_ page: Int) -> some View {
        let index = page - 1
        let picture = deck.numbered ? pictures.steps[index] : nil
        let tip = page == deck.lastPage ? deck.tip : nil
        return VStack(alignment: .leading, spacing: 20) {
            HStack(spacing: 24) {
                Text(deck.title)
                    .font(serif(22))
                    .foregroundStyle(LarderColor.onSurfaceVariant)
                    .lineLimit(1)
                    .frame(maxWidth: .infinity, alignment: .leading)
                // The body face: the title face's old-style figures read "1" as "I" from across a room.
                Text(L10n.recipeCastStep(page, of: deck.lastPage))
                    .font(sans(22, .bold))
                    .foregroundStyle(LarderColor.primary)
            }
            HStack(alignment: .top, spacing: 40) {
                if !deck.ingredients.isEmpty {
                    VStack(alignment: .leading, spacing: 0) {
                        sectionLabel(L10n.recipeIngredientsTitle).padding(.bottom, 10)
                        ingredients(RecipeCast.side(deck), columns: 1, small: true)
                        Spacer(minLength: 0)
                    }
                    .padding(20)
                    .frame(width: 290)
                    .frame(maxHeight: .infinity, alignment: .top)
                    .background(LarderColor.surfaceContainer, in: RoundedRectangle(cornerRadius: LarderRadius.lg))
                }
                VStack(alignment: .leading, spacing: 16) {
                    if deck.numbered {
                        Text("\(page)")
                            .font(sans(28, .bold))
                            .foregroundStyle(LarderColor.onPrimaryContainer)
                            .frame(width: 56, height: 56)
                            .background(LarderColor.primaryContainer, in: Circle())
                    }
                    Text(deck.steps[index])
                        .font(sans(deck.numbered ? 44 : 34))
                        .lineSpacing(6)
                        .minimumScaleFactor(0.5)
                        .foregroundStyle(LarderColor.onBackground)
                        .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .topLeading)
                    if let picture {
                        HStack(alignment: .bottom, spacing: 16) {
                            RecipePictureFrame(data: picture, label: L10n.recipeImageStepDescription(page)).frame(width: 200)
                            Text(L10n.recipeImageStepsCaption).font(sans(16)).foregroundStyle(LarderColor.onSurfaceVariant)
                        }
                    }
                    if let tip {
                        LarderCallout(.info, icon: .lightbulb, title: L10n.recipeTipTitle, message: tip)
                    }
                }
                .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .topLeading)
            }
        }
        .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .topLeading)
    }

    private func sectionLabel(_ text: String) -> some View {
        Text(text.uppercased())
            .font(sans(18, .bold))
            .tracking(0.7)
            .foregroundStyle(LarderColor.onSurfaceVariant)
    }

    private func ingredients(_ list: RecipeCast.Ingredients, columns: Int, small: Bool) -> some View {
        let amounts = list.shown.contains { !$0.amount.isEmpty }
        let rows = stride(from: 0, to: list.shown.count, by: max(columns, 1)).map { Array(list.shown[$0..<min($0 + columns, list.shown.count)]) }
        return VStack(alignment: .leading, spacing: small ? 6 : 8) {
            ForEach(Array(rows.enumerated()), id: \.offset) { _, row in
                HStack(alignment: .top, spacing: 24) {
                    ForEach(Array(row.enumerated()), id: \.offset) { _, ingredient in
                        ingredientRow(ingredient, small: small, amounts: amounts)
                    }
                    if row.count < columns { ForEach(row.count..<columns, id: \.self) { _ in Color.clear.frame(maxWidth: .infinity, maxHeight: 1) } }
                }
            }
            if list.more > 0 {
                Text(L10n.recipeCastMore(list.more))
                    .font(sans(small ? 18 : 20))
                    .foregroundStyle(LarderColor.onSurfaceVariant)
            }
        }
    }

    private func ingredientRow(_ ingredient: RecipeCast.Ingredient, small: Bool, amounts: Bool) -> some View {
        HStack(alignment: .top, spacing: 10) {
            if amounts {
                Text(ingredient.amount)
                    .font(sans(small ? 18 : 22, .bold))
                    .foregroundStyle(LarderColor.onBackground)
                    .lineLimit(2)
                    .frame(width: small ? 72 : 92, alignment: .leading)
            }
            Text(ingredient.name)
                .font(sans(small ? 18 : 22))
                .foregroundStyle(LarderColor.onBackground)
                .lineLimit(2)
                .frame(maxWidth: .infinity, alignment: .leading)
            if ingredient.atHome {
                LarderIcon(.check, size: .custom(small ? 14 : 16))
                    .foregroundStyle(LarderColor.onSuccessContainer)
                    .frame(width: small ? 20 : 24, height: small ? 20 : 24)
                    .background(LarderColor.successContainer, in: Circle())
                    .padding(.top, 3)
            }
        }
        .frame(maxWidth: .infinity, alignment: .leading)
    }
}

// MARK: - The phone

/// What a recipe page needs to offer and mark showing: the button's action while a screen is
/// there and nothing is shown, and the page shown (that step is framed).
struct RecipeCastState {
    var show: (() -> Void)? = nil
    var page: Int? = nil
}

private struct RecipeCastStateKey: EnvironmentKey {
    static let defaultValue = RecipeCastState()
}

extension EnvironmentValues {
    var recipeCast: RecipeCastState {
        get { self[RecipeCastStateKey.self] }
        set { self[RecipeCastStateKey.self] = newValue }
    }
}

/// "Show on the big screen": under a saved recipe's facts, only while a screen is connected.
struct RecipeCastButton: View {
    @Environment(\.recipeCast) private var cast

    var body: some View {
        if let show = cast.show {
            LarderButton(L10n.recipeCastShow, icon: .cast, variant: .outline, fullWidth: true, action: show)
        }
    }
}

/// The bar at the foot of the page while showing: where it is, Stop, and Previous / Next.
struct RecipeCastBar: View {
    let page: Int
    let lastPage: Int
    let onPrevious: () -> Void
    let onNext: () -> Void
    let onStop: () -> Void

    var body: some View {
        VStack(spacing: 0) {
            LarderDivider()
            VStack(spacing: LarderSpace.s3) {
                HStack(spacing: LarderSpace.s3) {
                    LarderIcon(.cast).foregroundStyle(LarderColor.primary)
                    VStack(alignment: .leading, spacing: 0) {
                        Text(L10n.recipeCastShowing)
                            .larderFont(.label)
                            .foregroundStyle(LarderColor.onSurfaceVariant)
                        Text(Self.position(page, lastPage))
                            .larderFont(.title)
                            .foregroundStyle(LarderColor.onSurface)
                    }
                    .frame(maxWidth: .infinity, alignment: .leading)
                    .accessibilityElement(children: .combine)
                    LarderButton(L10n.recipeCastStop, variant: .text, action: onStop)
                }
                HStack(spacing: LarderSpace.s3) {
                    LarderButton(L10n.recipeCastPrevious, icon: .chevronLeft, variant: .outline, fullWidth: true, action: onPrevious)
                        .disabled(page <= 0)
                    LarderButton(L10n.recipeCastNext, icon: .chevronRight, fullWidth: true, action: onNext)
                        .disabled(page >= lastPage)
                }
            }
            .padding(.horizontal, LarderSpace.s4)
            .padding(.vertical, LarderSpace.s3)
        }
        .background(LarderColor.surfaceContainer.ignoresSafeArea(edges: .bottom))
    }

    /// "Ingredients" on the overview, else "Step 2 of 5".
    static func position(_ page: Int, _ lastPage: Int) -> String {
        page == 0 ? L10n.recipeIngredientsTitle : L10n.recipeCastStep(page, of: lastPage)
    }
}

extension View {
    /// Offers showing [recipe] on a connected screen, and runs it while this page is open: the
    /// button and the step marking through the environment, the bar at the foot, and the end when
    /// the page goes, the app goes to the background, the screen goes or the recipe can't be shown.
    func recipeCast(owner: String, recipe: Recipe?, pictures: SavedRecipePictures? = nil, importPhoto: Data? = nil) -> some View {
        modifier(RecipeCastHost(owner: owner, recipe: recipe, pictures: pictures, importPhoto: importPhoto))
    }
}

private struct RecipeCastHost: ViewModifier {
    let owner: String
    let recipe: Recipe?
    let pictures: SavedRecipePictures?
    let importPhoto: Data?

    @ObservedObject private var cast = RecipeCastController.shared
    @Environment(\.recipeShopping) private var shopping
    @Environment(\.colorScheme) private var colorScheme
    @Environment(\.scenePhase) private var scenePhase
    @AccessibilityFocusState private var barFocused: Bool

    /// The recipe as its page shows it: an own recipe's "at home" marks from the pantry now.
    private var deck: RecipeCast.Deck? {
        recipe.flatMap { RecipeCast.deck(of: OwnRecipeMarks.marked($0, pantryNames: shopping.pantryNames, staples: shopping.stapleNames)) }
    }

    private var castPictures: RecipeCastPictures {
        let dish = pictures?.dish
        return RecipeCastPictures(dish: dish ?? importPhoto, dishMadeByAi: dish != nil, steps: pictures?.steps ?? [:])
    }

    private var facts: [String] {
        guard let recipe else { return [] }
        var facts: [String] = []
        if recipe.minutes > 0 { facts.append(L10n.recipeMinutes(recipe.minutes)) }
        if recipe.servings > 0 { facts.append(L10n.recipeServings(recipe.servings)) }
        return facts
    }

    private func start(at page: Int = 0) {
        guard let deck else { return }
        cast.start(RecipeCastShowing(owner: owner, deck: deck, page: RecipeCast.pageIn(page, deck), pictures: castPictures, facts: facts, dark: colorScheme == .dark))
    }

    func body(content: Content) -> some View {
        let mine = cast.showing?.owner == owner ? cast.showing : nil
        let deck = deck
        return content
            .environment(\.recipeCast, RecipeCastState(
                show: cast.screenConnected && deck != nil && mine == nil ? { start() } : nil,
                page: mine?.page
            ))
            .safeAreaInset(edge: .bottom, spacing: 0) {
                if let mine {
                    RecipeCastBar(page: mine.page, lastPage: mine.deck.lastPage, onPrevious: cast.previous, onNext: cast.next, onStop: { cast.stop(owner: owner) })
                        .accessibilityFocused($barFocused)
                }
            }
            .onChange(of: mine != nil) { _, showing in
                barFocused = showing
            }
            .onChange(of: deck) { _, deck in
                cast.update(owner: owner, deck: deck, pictures: castPictures, facts: facts, dark: colorScheme == .dark)
            }
            .onChange(of: castPictures) { _, pictures in
                cast.update(owner: owner, deck: deck, pictures: pictures, facts: facts, dark: colorScheme == .dark)
            }
            .onChange(of: colorScheme) { _, scheme in
                cast.update(owner: owner, deck: deck, pictures: castPictures, facts: facts, dark: scheme == .dark)
            }
            .onChange(of: scenePhase) { _, phase in
                // Backgrounded: the big screen would show a recipe nobody is moving through.
                if phase == .background { cast.stop(owner: owner) }
            }
            .task(id: cast.screenConnected && deck != nil) {
                if cast.screenConnected, deck != nil, let page = cast.demoStartPage {
                    cast.demoStartPage = nil
                    start(at: page)
                }
            }
            .onDisappear { cast.stop(owner: owner) }
    }
}

#Preview("Big screen, a step") {
    RecipeCastScreen(
        deck: RecipeCast.Deck(
            title: "Spinach and yoghurt eggs on sourdough toast",
            ingredients: [
                .init(amount: "4 slices", name: "Sourdough bread", atHome: true),
                .init(amount: "100 g", name: "Baby spinach", atHome: true),
                .init(amount: "1 clove", name: "Garlic", atHome: false),
            ],
            steps: ["Stir the grated garlic into the yoghurt.", "Toast the bread. Day-old sourdough toasts better than fresh."],
            tip: "Check the bread before using it."
        ),
        page: 2,
        pictures: RecipeCastPictures(),
        facts: ["15 min", "2 servings"]
    )
    .frame(width: 960, height: 540)
}

#Preview("Phone bar") {
    VStack {
        Spacer()
        RecipeCastBar(page: 2, lastPage: 5, onPrevious: {}, onNext: {}, onStop: {})
    }
}
