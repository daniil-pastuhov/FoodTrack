import Combine
import SwiftUI
import UIKit

// "Show on the big screen" (2026-12-06, docs/design/src/pages/cast.html): a saved recipe on the
// screen the phone already shows its screen on (a cable, or AirPlay screen mirroring started from
// Control Center), one page at a time, moved from the phone. The rules are `RecipeCast`
// (Recipe/RecipeCast.swift, checked by RecipeConfigCheck); Android: `RecipeCastUi.kt`. Nothing is
// sent anywhere: the system draws the window on that screen. While nothing is shown, iOS keeps
// mirroring the phone there.
//
// Google Cast (owner's decision 2026-12-09; cast-receiver/PROTOCOL.md) is a second route to the
// same pages, used when no such screen is connected and the build has a receiver app id
// (`GoogleCastConfig`): the button opens the app's chooser (RecipeCastChooserView.swift), and the
// deck goes to our receiver over the session (`RecipeCastDeviceSession`, RecipeCastDevices.swift;
// the SDK in GoogleCastLink.swift). A connected screen wins when both could show it.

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
    /// The Google Cast device it shows on; nil for the connected screen.
    var device: RecipeCastDevice? = nil
}

/// The connected screen and what is on it. The external display's scene reports itself here
/// (`RecipeCastSceneDelegate`); the recipe pages start, move and stop it.
@MainActor
final class RecipeCastController: ObservableObject {
    static let shared = RecipeCastController()

    /// A screen the app may draw on is connected (its scene exists).
    @Published private(set) var screenConnected = false
    @Published private(set) var showing: RecipeCastShowing? {
        didSet { updateIdleTimer() }
    }

    /// The recipe pages on screen now (`RecipeCastHost`): the phone stays awake on every one,
    /// showing or not, since people cook from it, and while it moves a recipe on the big screen.
    private var awakePages: Set<UUID> = []

    func keepAwake(_ page: UUID, _ on: Bool) {
        if on { awakePages.insert(page) } else { awakePages.remove(page) }
        updateIdleTimer()
    }

    private func updateIdleTimer() {
        let awake = !awakePages.isEmpty || showing != nil
        if UIApplication.shared.isIdleTimerDisabled != awake { UIApplication.shared.isIdleTimerDisabled = awake }
    }

    /// Debug demo (`-demoCastStep <n>`): the next recipe page opened while a screen is connected
    /// (or, with `-demoCastDevice showing`, on the demo device) starts showing at page n without a tap.
    var demoStartPage: Int?

    /// Debug demo (`-demoCastDevice searching|devices|none|refused|connecting|failed|showing`): the
    /// next recipe page opened shows the chooser in that state, or shows on a demo device, through
    /// `DemoCastLink` (nothing discovered, nothing sent). Turns Google Cast on for the run.
    var demoDevice: String? {
        didSet { if demoDevice != nil { demoCast = true } }
    }
    private var demoCast = false

    /// The Google Cast chooser while it is open, and the page it opened for.
    @Published private(set) var chooser: RecipeCastDeviceSession.Chooser?
    @Published private(set) var chooserOwner: String?
    private var session: RecipeCastDeviceSession?
    /// What will show once the chosen device's receiver answers.
    private var pending: RecipeCastShowing?
    private var searchTimer: Task<Void, Never>?

    /// Google Cast is on: this build carries a receiver app id (or a demo launch). Off, nothing of
    /// it runs and the button shows only for a connected screen, as before.
    var deviceCastEnabled: Bool { GoogleCastConfig.receiverAppID != nil || demoCast }

    func setScreenConnected(_ connected: Bool) {
        screenConnected = connected
        if !connected, showing?.device == nil { showing = nil }
    }

    /// "Show on the big screen": the connected screen when there is one, else the Cast chooser.
    func offer(_ showing: RecipeCastShowing) {
        if screenConnected {
            start(showing)
        } else if deviceCastEnabled {
            openChooser(showing)
        }
    }

    private func openChooser(_ showing: RecipeCastShowing) {
        guard let session = deviceSession() else { return }
        pending = showing
        session.open(owner: showing.owner, frame: Self.frame(of: showing))
        searchTimer?.cancel()
        if !demoCast {
            searchTimer = Task { [weak self] in
                try? await Task.sleep(for: .seconds(RecipeCastDeviceSession.searchSeconds))
                guard !Task.isCancelled else { return }
                self?.session?.searchTimedOut()
            }
        }
    }

    func choose(_ device: RecipeCastDevice) { session?.choose(device) }

    func closeChooser() {
        searchTimer?.cancel()
        session?.closeChooser()
    }

    private func deviceSession() -> RecipeCastDeviceSession? {
        if let session { return session }
        let link: RecipeCastLink
        if demoCast {
            link = DemoCastLink()
        } else if let appID = GoogleCastConfig.receiverAppID {
            link = GoogleCastLink.make(appID: appID)
        } else {
            return nil
        }
        let session = RecipeCastDeviceSession(link: link, texts: Self.wireTexts)
        session.onChange = { [weak self] in self?.sessionChanged() }
        session.onPictureJob = { [weak self] job in
            Task.detached(priority: .userInitiated) {
                let prepared = job.items.map { RecipeCastSender.Prepared(id: $0.id, jpeg: RecipeCastPictureSizer.jpeg(from: $0.data)) }
                await MainActor.run { self?.session?.picturesPrepared(deckId: job.deckId, prepared) }
            }
        }
        session.onAwaitReady = { [weak self] in
            Task { [weak self] in
                try? await Task.sleep(for: .seconds(RecipeCastDeviceSession.readySeconds))
                self?.session?.readyTimedOut()
            }
        }
        session.onScreenPage = { [weak self] page in
            // The screen moved (touch, a remote's key): the bar and the framed step follow, nothing is sent.
            guard let self, var current = self.showing, current.device != nil else { return }
            current.page = page
            self.showing = current
        }
        self.session = session
        return session
    }

    private func sessionChanged() {
        guard let session else { return }
        chooser = session.chooser
        chooserOwner = session.chooser == nil ? nil : session.owner
        if session.chooser == nil { searchTimer?.cancel() }
        if let device = session.device {
            if showing?.device != device, var showing = pending ?? showing {
                showing.device = device
                self.showing = showing
            }
        } else {
            if showing?.device != nil { showing = nil }
            if session.chooser == nil { pending = nil }
        }
    }

    /// The deck's texts in the app's language, for the receiver (which has no translations).
    private static var wireTexts: RecipeCastWire.Texts {
        RecipeCastWire.Texts(
            ingredients: L10n.recipeIngredientsTitle,
            tip: L10n.recipeTipTitle,
            hint: L10n.recipeCastHint,
            dishCaption: L10n.recipeImageCaption,
            stepCaption: L10n.recipeImageStepsCaption,
            stepLabel: { L10n.recipeCastStep($0, of: $1) },
            more: { L10n.recipeCastMore($0) },
            touchHint: L10n.recipeCastTouchHint
        )
    }

    /// The app's language as the page's lang attribute.
    private static var language: String {
        (Bundle.main.preferredLocalizations.first ?? "en").replacingOccurrences(of: "_", with: "-")
    }

    private static func frame(of showing: RecipeCastShowing) -> RecipeCastSender.Frame {
        RecipeCastSender.Frame(
            deck: showing.deck,
            page: showing.page,
            facts: showing.facts,
            dark: showing.dark,
            language: language,
            dish: showing.pictures.dish,
            dishMadeByAi: showing.pictures.dishMadeByAi,
            stepPictures: showing.pictures.steps
        )
    }

    /// A change to what shows on a Cast device goes to its receiver.
    private func sendIfOnDevice() {
        guard let showing, showing.device != nil else { return }
        session?.update(Self.frame(of: showing))
    }

    /// Debug demo: the chooser in `demoDevice`'s state, or showing on a demo device, for `showing`.
    func runDemo(_ showing: RecipeCastShowing) {
        guard let state = demoDevice else { return }
        demoDevice = nil
        openChooser(showing)
        guard let session, let link = session.link as? DemoCastLink else { return }
        let devices = [RecipeCastDevice(id: "demo-1", name: "Living room TV"), RecipeCastDevice(id: "demo-2", name: "Kitchen")]
        switch state {
        case "none": session.searchTimedOut()
        case "refused": link.emit(.localNetworkDenied(true))
        case "devices": link.emit(.devices(devices))
        case "connecting", "failed", "showing":
            link.emit(.devices(devices))
            link.answer = state == "connecting" ? .hold : state == "failed" ? .fail : .connect
            session.choose(devices[0])
        default: break
        }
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
        if current != showing {
            showing = current
            sendIfOnDevice()
        }
    }

    func next() {
        guard var current = showing else { return }
        current.page = RecipeCast.next(current.page, current.deck)
        showing = current
        sendIfOnDevice()
    }

    func previous() {
        guard var current = showing else { return }
        current.page = RecipeCast.previous(current.page, current.deck)
        showing = current
        sendIfOnDevice()
    }

    /// Ends showing; with an [owner], only when that page is the one showing (or choosing). On a
    /// Cast device the receiver gets "stop" and the session ends, so the TV leaves our app.
    func stop(owner: String? = nil) {
        if chooser != nil, owner == nil || chooserOwner == owner { closeChooser() }
        guard let current = showing else { return }
        if let owner, current.owner != owner { return }
        if current.device != nil {
            session?.stop()
        }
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
            // Only what is shown on this screen: a recipe on a Cast device leaves it mirroring.
            watching = controller.$showing
                .map { $0.flatMap { $0.device == nil ? $0.dark : nil } }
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
        if let showing = controller.showing, showing.device == nil {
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
    /// "On Living room TV" while on a Cast device; "On the big screen" otherwise.
    var title: String = L10n.recipeCastShowing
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
                        Text(title)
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
    /// the page goes, the screen goes or the recipe can't be shown, and on a connected screen also
    /// when the app goes to the background (a Google Cast showing goes on then). Keeps the phone
    /// awake while the page is on screen.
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
    /// This page's hold on the idle timer (`RecipeCastController.keepAwake`).
    @State private var awakeToken = UUID()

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

    private func showing(at page: Int = 0) -> RecipeCastShowing? {
        guard let deck else { return nil }
        return RecipeCastShowing(owner: owner, deck: deck, page: RecipeCast.pageIn(page, deck), pictures: castPictures, facts: facts, dark: colorScheme == .dark)
    }

    private func start(at page: Int = 0) {
        if let showing = showing(at: page) { cast.start(showing) }
    }

    private func offer() {
        if let showing = showing() { cast.offer(showing) }
    }

    func body(content: Content) -> some View {
        let mine = cast.showing?.owner == owner ? cast.showing : nil
        let deck = deck
        return content
            .environment(\.recipeCast, RecipeCastState(
                // A connected screen, or Google Cast (nothing can be found before the tap, so the
                // button is there whenever it is on; the tap opens the chooser).
                show: (cast.screenConnected || cast.deviceCastEnabled) && deck != nil && mine == nil ? { offer() } : nil,
                page: mine?.page
            ))
            .safeAreaInset(edge: .bottom, spacing: 0) {
                if let mine {
                    RecipeCastBar(
                        page: mine.page, lastPage: mine.deck.lastPage,
                        title: mine.device.map { L10n.recipeCastOnDevice($0.name) } ?? L10n.recipeCastShowing,
                        onPrevious: cast.previous, onNext: cast.next, onStop: { cast.stop(owner: owner) }
                    )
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
                // Backgrounded (the phone locked, another app): the connected screen's showing
                // ends, as iOS stops drawing the app's scenes and a locked phone stops mirroring.
                // A Google Cast showing goes on: the Cast device draws the recipe itself, the SDK
                // suspends the session and resumes it on return (GoogleCastLink), and the receiver
                // keeps the recipe up meanwhile (cast-receiver/PROTOCOL.md, "Lifecycle").
                if phase == .background, cast.showing?.owner == owner, cast.showing?.device == nil {
                    cast.stop(owner: owner)
                }
            }
            .task(id: cast.screenConnected && deck != nil) {
                if cast.screenConnected, deck != nil, let page = cast.demoStartPage {
                    cast.demoStartPage = nil
                    start(at: page)
                }
            }
            .task(id: deck != nil) {
                // -demoCastDevice: the chooser in a given state, or this page on a demo device.
                if !cast.screenConnected, cast.demoDevice != nil, let showing = showing(at: cast.demoStartPage ?? 0) {
                    cast.demoStartPage = nil
                    cast.runDemo(showing)
                }
            }
            .larderSheet(isPresented: Binding(
                get: { cast.chooser != nil && cast.chooserOwner == owner },
                set: { if !$0 { cast.closeChooser() } }
            ), fitsContent: true) {
                if let chooser = cast.chooser {
                    RecipeCastChooserSheet(chooser: chooser, onChoose: cast.choose, onCancel: cast.closeChooser)
                }
            }
            .onAppear { cast.keepAwake(awakeToken, true) }
            .onDisappear {
                cast.keepAwake(awakeToken, false)
                cast.stop(owner: owner)
            }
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
