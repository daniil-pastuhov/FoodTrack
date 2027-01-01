import StoreKit
import SwiftUI
import UIKit

/// Root of the app: hosts the four peer tabs (Home/Recipe/Shopping/Settings) behind the
/// `FloatingNav` pill, with `ScanFab` on Home and snackbars above both. Owns the single shared
/// `NativePantryViewModel` so all four tabs (and the scan/add sheets) operate on the same pantry
/// state, and the Recipe tab's `RecipeViewModel`, so a recipe being written outlives a trip to
/// another tab.
struct RootTabView: View {
    @StateObject private var viewModel = NativePantryViewModel()
    @StateObject private var recipeViewModel = RecipeViewModel()
    @ObservedObject private var router = AppRouter.shared
    @State private var selectedTab: RootTab = .home
    /// Whether the system has moved the status bar and navigation bar into a strip down the
    /// side of the screen, as iPhone Duo does on its folded display. Scan then joins the
    /// dashboard's toolbar in that strip instead of floating over the list.
    private var barsInSideStrip: Bool { hasSideSafeAreaInset && horizontalSizeClass == .compact }
    /// See `safeAreaReader`.
    @State private var hasSideSafeAreaInset: Bool = false
    @State private var bottomSafeArea: CGFloat = 0
    @State private var pillHeight: CGFloat = ShellMetrics.defaultPillHeight
    @State private var scanHeight: CGFloat = ScanFab.minHeight
    @Environment(\.horizontalSizeClass) private var horizontalSizeClass
    @Environment(\.isExpanded) private var isExpanded
    /// The OS rating prompt, asked for only when `ReviewPrompter` says so.
    @Environment(\.requestReview) private var requestReview
    @Environment(\.scenePhase) private var scenePhase

    /// What the scanner should open in, or nil while it is closed.
    @State private var isKeyboardVisible = false
    @State private var scannerRequest: ScannerRequest?
    /// What the add/edit sheet should open with, or nil while it is closed. See `AddEditRequest`.
    @State private var addEditRequest: AddEditRequest?
    @State private var productDetailItem: PantryItem?
    /// Runs once the product detail sheet has gone, so a second sheet or a snackbar isn't lost
    /// behind it.
    @State private var afterProductDetail: (() -> Void)?
    /// The row picked for the right-hand pane on expanded Home.
    @State private var homePaneItemID: String?
    @State private var remindersCalloutDismissed = false
    @State private var showCategories: Bool = false
    @State private var showOnboarding: Bool = false
    /// A tab a link asked for while onboarding was up, opened when it finishes.
    @State private var tabAfterOnboarding: RootTab?
    /// The one snackbar on screen. Hosted here, rather than in each tab, so it sits above the
    /// pill and Scan; tabs reach it through `\.showSnackbar`.
    @State private var snackbar: LarderSnackbarContent?
    /// Lets the tabs hide the pill or Scan. See `shellChromeEffect`.
    @StateObject private var shellChrome = ShellChrome()
    /// The shopping list's grocery button is up (`GroceryFabLayer` says), and the menu choice it
    /// hands to `ShoppingListView`.
    @State private var groceryFabShown = false
    @State private var groceryAction: GroceryFabAction?

    /// Sends a fresh install to onboarding. The same switch as Android's
    /// `SHOW_ONBOARDING_ON_FIRST_RUN`.
    private static let showOnboardingOnFirstRun = true

    private var isScanFloating: Bool {
        selectedTab.showsScan && !shellChrome.scanHidden && !(selectedTab == .home && barsInSideStrip)
    }

    private var metrics: ShellMetrics {
        ShellMetrics(
            pillHeight: pillHeight,
            bottomSafeArea: bottomSafeArea,
            scanHeight: scanHeight,
            isNavVisible: !shellChrome.navHidden,
            isScanVisible: isScanFloating || groceryFabShown,
            isExpanded: isExpanded
        )
    }

    private var showSnackbar: ShowSnackbarAction {
        ShowSnackbarAction { content in
            withAnimation { snackbar = content }
        }
    }

    var body: some View {
        // The tabs run edge to edge with the floating parts over them. Their clearance is one
        // safe area inset around all of them, which a screen's List or ScrollView takes up as
        // content inset, so everything scrolls under the pill and still clears it at the end.
        ZStack(alignment: .bottom) {
            // Exactly the screen, whatever a tab asks for: a tab taller than the screen (a stack
            // that can't shrink, at the largest text sizes) would otherwise grow the shell with it
            // and carry the pill and Scan off the bottom.
            TakesOfferedSpace {
                tabContent
                    .frame(maxWidth: .infinity, maxHeight: .infinity)
                    .safeAreaInset(edge: .bottom, spacing: 0) {
                        Color.clear
                            .frame(height: metrics.contentClearance)
                            .allowsHitTesting(false)
                    }
            }

            floatingLayer
        }
        .background(LarderColor.background.ignoresSafeArea())
        .environment(\.showSnackbar, showSnackbar)
        .environment(\.shellChrome, shellChrome)
        .environment(\.shellClearance, metrics.contentClearance)
        .animation(.spring(response: 0.35, dampingFraction: 0.8), value: isScanFloating)
        .animation(.spring(response: 0.35, dampingFraction: 0.8), value: shellChrome.navHidden)
        .background(safeAreaReader)
        // Store transactions waiting for the server are sent at launch, not when Recipe opens.
        .task { recipeViewModel.start() }
        // App Check refusals hid the paid route for a while: asked about again on coming to the
        // foreground, whatever the tab (at most every 10 minutes; the Recipe tab asks too).
        .onChange(of: scenePhase) { _, phase in
            guard phase == .active else { return }
            // The widget extension writes from its own process, so nothing tells this one: what
            // its buttons (or a notification action) changed is read back on coming forward.
            viewModel.reloadFromStore()
            let credits = recipeViewModel.credits
            Task { await credits.recheckAttestationIfHidden() }
        }
        #if DEBUG
        .onAppear(perform: applyScreenshotLaunchArguments)
        #endif
        .fullScreenCover(item: $scannerRequest) { request in
            ScannerSheetView(
                viewModel: viewModel,
                initialMode: request.mode,
                onUseOne: { item in useOne(item) },
                onShoppingListScanned: { payload in
                    let result = viewModel.importShoppingList(payload)
                    showSnackbar(
                        result.added > 0 ? L10n.shoppingListImportAdded(result.added)
                            : result.found > 0 ? L10n.shoppingListImportAllPresent
                            : L10n.shoppingListImportNothing
                    )
                },
                onBatchCommitted: { added in
                    viewModel.homeConfirmation = .batchAdded(count: added)
                }
            ) { barcode, name, brand, imageUrl, date, category, suggestion in
                addEditRequest = AddEditRequest(prefill: AddItemPrefill(
                    barcode: barcode, name: name, brand: brand, imageUrl: imageUrl,
                    date: date, category: category, suggestion: suggestion
                ))
            }
        }
        .sheet(item: $addEditRequest) { request in
            AddEditItemView(
                viewModel: viewModel,
                editingItem: request.editing,
                prefillBarcode: request.prefill.barcode,
                prefillName: request.prefill.name,
                prefillBrand: request.prefill.brand,
                prefillImageUrl: request.prefill.imageUrl,
                prefillDate: request.prefill.date,
                prefillCategory: request.prefill.category,
                prefillSuggestion: request.prefill.suggestion,
                onDuplicateMerged: { updated in
                    viewModel.homeConfirmation = .oneMoreAdded(name: updated.name, quantity: updated.quantity)
                }
            )
        }
        .larderSheet(item: $productDetailItem, fitsContent: true, onDismiss: {
            afterProductDetail?()
            afterProductDetail = nil
        }) { item in
            productDetail(
                item,
                actions: productDetailActions(item) { action in
                    afterProductDetail = action
                    productDetailItem = nil
                },
                onClose: { productDetailItem = nil }
            )
        }
        .sheet(isPresented: $showCategories) {
            NavigationStack {
                CategorySettingsView(viewModel: viewModel)
                    .toolbar {
                        ToolbarItem(placement: .confirmationAction) {
                            Button(L10n.doneButton) { showCategories = false }
                        }
                    }
            }
        }
        // Over the shell rather than a cover of its own, so it is up from the first frame and the
        // scanner or the add sheet can open as it goes, with no wait for a dismissal.
        .accessibilityHidden(showOnboarding)
        .overlay {
            if showOnboarding {
                OnboardingView(
                    startingAt: onboardingStart,
                    staples: viewModel.staples,
                    applyStaples: { [viewModel] changes in
                        for staple in changes.remove { viewModel.removeStaple(id: staple.id) }
                        for id in changes.add {
                            if let preset = StaplePresets.byId(id) {
                                viewModel.addStaple(name: preset.name(Staples.appLanguage), presetId: id)
                            }
                        }
                    },
                    onFinish: finishOnboarding
                )
                    .accessibilityElement(children: .contain)
                    .accessibilityAddTraits(.isModal)
                    .transition(.opacity)
            }
        }
        // Onboarding rules the rating prompt out for the session.
        .onChange(of: showOnboarding) { _, shown in
            if shown { ReviewPrompter.shared.onboardingShown() }
        }
        // A link or quick action can take the shopping list away with its add form or scanner still
        // up, and their `onDismiss` doesn't run then. The entry they were filling in goes with
        // them, or the next unrelated new item would take it off the list.
        .onChange(of: selectedTab) { old, _ in
            if old == .shopping { viewModel.clearScanState() }
        }
        .onChange(of: router.route) { _, route in
            guard let route else { return }
            // First run finishes before anything else opens; a tab link waits for it.
            // A form with unsaved changes asks about them before a link takes it away.
            if showOnboarding {
                holdUntilOnboarded(route)
            } else if route == .tab(.recipe), selectedTab == .recipe, addEditRequest == nil {
                // Already there: the page open in the tab stays, so there is nothing to ask about.
            } else if let route = router.heldLink.open(route) {
                apply(route)
            }
            router.route = nil
        }
        .onChange(of: viewModel.homeConfirmation) { _, confirmation in
            guard let confirmation else { return }
            // A save confirms where the person already is, such as Shopping's scans. The
            // scanner's Add all and Add one more land on Home.
            if case .saved = confirmation {} else { selectedTab = .home }
            showSnackbar(confirmation.message)
            viewModel.homeConfirmation = nil
        }
        .onAppear {
            // A quick action that launched the app cold arrives before any view exists to
            // observe the router, so it waits here until there is one.
            let isFirstRun = Self.showOnboardingOnFirstRun && viewModel.needsOnboarding
                && !FoodTrackerApp.isTakingScreenshots
            if let pending = router.pendingLaunchRoute {
                router.pendingLaunchRoute = nil
                if !isFirstRun { apply(pending) } else { holdUntilOnboarded(pending) }
            }
            // A route set before this view was observing, such as a notification action or a
            // `foodtracker://` link that started the app, would otherwise wait for the next one.
            if let pending = router.route {
                router.route = nil
                if !isFirstRun { apply(pending) } else { holdUntilOnboarded(pending) }
            }
            if isFirstRun { showOnboarding = true }
        }
    }

    @ViewBuilder
    private var tabContent: some View {
        Group {
            switch selectedTab {
            case .home:
                PantryDashboardView(
                    viewModel: viewModel,
                    pickedItemID: homePaneItemID,
                    remindersCalloutDismissed: $remindersCalloutDismissed,
                    onOpenItem: { apply(.productDetail(itemId: $0.id)) },
                    onUseOne: useOne,
                    onItemRemoved: offerItemUndo,
                    onItemsDeleted: offerDeletedItemsUndo,
                    onScan: { presentScanner() },
                    onAddByHand: { presentAddEdit(editing: nil) },
                    onGetRecipeIdeas: { apply(.recipeIdeas(itemIds: $0)) },
                    showsHeaderScan: barsInSideStrip
                ) { item in
                    productDetail(item, actions: productDetailActions(item) { action in
                        // Acting on the product shown picks it, so when the action removes it the
                        // pane goes blank even if it was only there as the first row.
                        homePaneItemID = item.id
                        action()
                    })
                }
                .transition(.opacity)
            case .recipe:
                RecipeView(pantry: viewModel, model: recipeViewModel, onScan: { presentScanner() }, onOpenShopping: { selectedTab = .shopping })
                    .transition(.opacity)
            case .shopping:
                ShoppingListView(
                    viewModel: viewModel,
                    credits: recipeViewModel.credits,
                    groceryAction: $groceryAction,
                    onItemRemoved: { removed in
                        showSnackbar(L10n.itemRemovedToast(removed.productName)) {
                            viewModel.restoreShoppingListEntry(removed)
                        }
                    }
                )
                .transition(.opacity)
            case .settings:
                SettingsView(viewModel: viewModel, credits: recipeViewModel.credits, onDataCleared: { selectedTab = .home })
                    .transition(.opacity)
            }
        }
        .animation(.easeInOut(duration: 0.2), value: selectedTab)
    }

    /// Pill, Scan and snackbar. Left out of the keyboard's safe area, so the keyboard covers
    /// them rather than pushing them up the screen.
    private var floatingLayer: some View {
        ZStack(alignment: .bottom) {
            floatingChrome

            // Outside the chrome, which ignores the keyboard: a snackbar has to stay above it,
            // or its Undo sits out of reach behind the keys.
            // Over the list on expanded Home, so it never covers the product pane's buttons.
            let overList = isExpanded && selectedTab == .home
            LarderSnackbarHost(content: $snackbar)
                .frame(maxWidth: overList ? HomeLayout.listPaneWidth : .infinity)
                .frame(maxWidth: .infinity, alignment: overList ? .leading : .center)
                .padding(.bottom, isKeyboardVisible ? LarderSpace.s2 : metrics.snackbarBottom)
        }
        .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .bottom)
        .onReceive(NotificationCenter.default.publisher(for: UIResponder.keyboardWillShowNotification)) { _ in
            isKeyboardVisible = true
        }
        .onReceive(NotificationCenter.default.publisher(for: UIResponder.keyboardWillHideNotification)) { _ in
            isKeyboardVisible = false
        }
    }

    private var floatingChrome: some View {
        let metrics = metrics
        return ZStack(alignment: .bottom) {
            if isScanFloating {
                ScanFab { presentScanner() }
                    .onGeometryChange(for: CGFloat.self, of: \.size.height) { scanHeight = $0 }
                    .frame(maxWidth: .infinity, alignment: .trailing)
                    .padding(.trailing, metrics.scanTrailing)
                    .padding(.bottom, metrics.scanBottom)
                    .transition(.move(edge: .trailing).combined(with: .opacity))
            }

            if !shellChrome.navHidden {
                FloatingNav(selection: $selectedTab, shoppingCount: viewModel.shoppingList.count, recipeCount: recipeViewModel.unreadCount)
                    .onGeometryChange(for: CGFloat.self, of: \.size.height) { pillHeight = $0 }
                    .padding(.horizontal, LarderSpace.s3)
                    .padding(.bottom, metrics.pillBottom)
                    .transition(.move(edge: .bottom).combined(with: .opacity))
            }

            // After the pill, so the open menu's scrim covers it too.
            GroceryFabLayer(
                viewModel: viewModel,
                credits: recipeViewModel.credits,
                isAllowed: selectedTab == .shopping && !shellChrome.scanHidden,
                bottom: metrics.scanBottom,
                trailing: metrics.scanTrailing,
                isShown: $groceryFabShown,
                fabHeight: $scanHeight,
                onAction: { groceryAction = $0 }
            )
        }
        .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .bottom)
        .ignoresSafeArea(.keyboard, edges: .bottom)
    }

    private func apply(_ route: AppRoute) {
        switch route {
        case .tab(let tab):
            selectedTab = tab
        case .scanner(let mode):
            selectedTab = .home
            presentScanner(mode: mode)
        case .addItem(.new):
            selectedTab = .home
            addEditRequest = AddEditRequest()
        case .addItem(.prefilled(let prefill)):
            selectedTab = .home
            addEditRequest = AddEditRequest(prefill: prefill)
        case .addItem(.edit(let itemId)):
            if let item = viewModel.items.first(where: { $0.id == itemId }) {
                presentAddEdit(editing: item)
            }
        case .productDetail(let itemId):
            if isExpanded && selectedTab == .home {
                homePaneItemID = itemId
            } else {
                productDetailItem = viewModel.items.first { $0.id == itemId }
            }
        case .categories:
            showCategories = true
        case .onboarding:
            showOnboarding = true
        case .recipeIdeas(let itemIds):
            recipeViewModel.select(itemIds, from: viewModel.items)
            // Straight to the form ("Cook from my pantry") with them ticked.
            recipeViewModel.path = [.create]
            selectedTab = .recipe
        }
    }

    private func productDetail(
        _ item: PantryItem,
        actions: ProductDetailActions,
        onClose: (() -> Void)? = nil
    ) -> PantryProductDetail {
        let nutrition = viewModel.nutrition(for: item)
        let settings = SettingsStore.shared.settings
        return PantryProductDetail(
            item: item,
            categoryName: resolveCategoryDisplayName(item.category, viewModel.categoryPreferences)
                .flatMap { $0.isEmpty ? nil : L10n.categoryName($0) },
            expiringSoonDays: settings.expiringSoonDays,
            nutrition: nutrition,
            warnings: nutrition.matchedAllergens(settings.allergens),
            actions: actions,
            onClose: onClose
        )
    }

    /// `perform` decides when an action runs: straight away in the pane, after the sheet has gone.
    private func productDetailActions(
        _ item: PantryItem,
        perform: @escaping (@escaping () -> Void) -> Void
    ) -> ProductDetailActions {
        ProductDetailActions(
            useOne: { perform { useOne(item) } },
            edit: { perform { presentAddEdit(editing: item) } },
            moveToShoppingList: {
                perform { viewModel.moveToShoppingList(item.id, onItemRemoved: offerItemUndo) }
            },
            delete: { perform { viewModel.deleteItem(item.id, onItemRemoved: offerItemUndo) } }
        )
    }

    /// "Use one", from a row, the product detail or the scanner: the last unit goes through the
    /// same removal (essential items land on the shopping list, with an undo), and any other unit
    /// gets its own undo, since a count changing is easy to miss.
    private func useOne(_ item: PantryItem) {
        // Used before its date: one of the rating prompt's moments, from the third on.
        ReviewPrompter.shared.usedOne(daysRemaining: item.daysRemaining) { requestReview() }
        if item.quantity <= 1 {
            viewModel.decrementQuantity(item.id, onItemRemoved: offerItemUndo)
        } else {
            viewModel.decrementQuantity(item.id)
            showSnackbar(L10n.homeUsedOneSnackbar(item.name, item.quantity - 1)) {
                viewModel.incrementQuantity(item.id)
            }
        }
    }

    /// Offers a removed pantry item back through the snackbar, reversing the shopping-list add
    /// too when the removal made one (per the flag every removal hands its `onItemRemoved`).
    private func offerItemUndo(_ removed: PantryItem, _ removedFromShoppingList: Bool) {
        let message = removedFromShoppingList
            ? L10n.itemAddedToShoppingListToast(removed.name)
            : L10n.itemRemovedToast(removed.name)
        showSnackbar(message) {
            viewModel.restoreItem(removed, removedFromShoppingList: removedFromShoppingList)
        }
    }

    private func offerDeletedItemsUndo(_ deleted: DeletedItems) {
        showSnackbar(L10n.itemsDeleted(deleted.items.count)) {
            viewModel.restoreItems(deleted)
        }
    }

    /// SwiftUI has no signal for where the system puts the bars, so `barsInSideStrip` goes by
    /// the safe area: a side strip is the only thing that insets the app on the left or right
    /// (the app is portrait-only on other iPhones, and iPads have no side insets). Only in
    /// compact width does the toolbar move into the strip with the status bar; iPhone Duo's open
    /// display held sideways has a strip too, but with just the status bar in it.
    ///
    /// Reads the bottom inset for `ShellMetrics` too, keyboard left out.
    private var safeAreaReader: some View {
        GeometryReader { geometry in
            let insets = geometry.safeAreaInsets
            Color.clear
                .onAppear { readSafeArea(insets) }
                .onChange(of: insets) { _, insets in readSafeArea(insets) }
        }
        .ignoresSafeArea(.keyboard, edges: .bottom)
    }

    private func readSafeArea(_ insets: EdgeInsets) {
        hasSideSafeAreaInset = insets.leading > 0 || insets.trailing > 0
        bottomSafeArea = insets.bottom
    }

    /// Where onboarding opens: the start, or in Debug `-demoOnboardingStep <step>` (with
    /// `-demoRoute onboarding`; `declined` as with both refused).
    private var onboardingStart: OnboardingFlow {
        #if DEBUG
        if let raw = UserDefaults.standard.string(forKey: "demoOnboardingStep"), let step = OnboardingStep(rawValue: raw) {
            return .at(step, remindersDeclined: step == .declined, cameraDeclined: step == .declined)
        }
        #endif
        return OnboardingFlow()
    }

    private func finishOnboarding(_ exit: OnboardingExit) {
        viewModel.completeOnboarding()
        withAnimation { showOnboarding = false }
        let held = tabAfterOnboarding
        tabAfterOnboarding = nil
        switch exit {
        case .scanner: presentScanner(mode: .barcode)
        case .addByHand: presentAddEdit(editing: nil)
        // A tab a link asked for during first run (`foodtracker://recipe` from the App Store's
        // event) opens now, as if tapped; a scanner or form the person chose wins over it.
        case .home: if let held { selectedTab = held }
        }
    }

    /// Keeps a tab route that arrived during first run for `finishOnboarding`. Other routes
    /// (a sheet, the scanner) are dropped, as before: onboarding offers its own way in.
    private func holdUntilOnboarded(_ route: AppRoute) {
        if case .tab(let tab) = route { tabAfterOnboarding = tab }
    }

    private func presentScanner(mode: IOSCameraMode? = nil) {
        scannerRequest = ScannerRequest(mode: mode)
    }

    private func presentAddEdit(editing item: PantryItem?) {
        addEditRequest = AddEditRequest(editing: item)
    }
}

private extension HomeConfirmation {
    var message: String {
        switch self {
        case .saved(let name, let location):
            return L10n.itemSavedTo(name, L10n.storageLocationName(location))
        case .batchAdded(let count):
            return L10n.batchAdded(count)
        case .oneMoreAdded(let name, let quantity):
            return L10n.duplicateAdded(name, quantity)
        }
    }
}

private struct ScannerRequest: Identifiable {
    let id = UUID()
    var mode: IOSCameraMode?
}

/// Everything the add/edit sheet opens with, presented with `.sheet(item:)`.
///
/// These used to be separate `@State` values next to an `isPresented` flag. SwiftUI could then
/// build the sheet from the previous values: a scanned product opened an empty form, with its
/// name, brand and picture missing. Handing the sheet a single value means it can only ever see
/// the values it was opened with.
private struct AddEditRequest: Identifiable {
    let id = UUID()
    var editing: PantryItem? = nil
    var prefill = AddItemPrefill()
}

/// Takes the size offered and offers it on to its content, which can never make it larger: the
/// app shell stays the size of the screen however tall a tab's content would like to be.
private struct TakesOfferedSpace: Layout {
    func sizeThatFits(proposal: ProposedViewSize, subviews: Subviews, cache: inout ()) -> CGSize {
        proposal.replacingUnspecifiedDimensions()
    }

    func placeSubviews(in bounds: CGRect, proposal: ProposedViewSize, subviews: Subviews, cache: inout ()) {
        for subview in subviews {
            subview.place(at: bounds.origin, proposal: ProposedViewSize(bounds.size))
        }
    }
}

#if DEBUG
extension RootTabView {
    /// Screenshot support for scripts/ios_screenshots.sh, compiled out of release builds:
    /// `-demoBackup <path>` replaces the pantry with a backup file, `-demoTab <name>` (home,
    /// recipe, shopping, settings) opens that tab, `-demoSnackbar <text>` shows a snackbar with
    /// an Undo, and `-demoRoute <name>` (onboarding, categories, staples, productDetail with `-demoItem <name>`,
    /// recipeSettings, savedRecipes, recipeResult, which saves a sample recipe first, or the one in
    /// `-demoRecipe <file>`, likewise recipeMenu, and scan, see below) goes to that route, and
    /// `-demoAllergen <name>` adds to the allergen list.
    ///
    /// `-demoRoute scan -demoScanImage <png> -demoScanBarcode <code> -demoScanDate <yyyy-mm-dd>`
    /// opens the scanner on that picture instead of the camera, which the simulator lacks, and
    /// hands the scanner the barcode and then the date as if the camera had read them off it: the
    /// barcode is looked up as usual (the screenshots put it in the product cache) and the date
    /// lands on the product as Scan date's does. scripts/demo_scan_image.py draws the picture.
    /// `-demoScanPace <seconds>` waits that long before each, for the preview video.
    /// `-demoRoute groceries` (and `groceriesSettings`): the shopping list with the design's seven
    /// entries (when it is empty), Norway and the chains Meny, Joker and Spar, over a demo catalog
    /// that sends nothing. `-demoGroceryState where|loading|busy|offline|failed|nothing|chains|row|
    /// choose|yourShops|order|orderList|fab` picks what opens (`where` by default; `card` opens
    /// nothing, `fab` the grocery button's menu), `-demoGroceryTester NO` the variant for everyone else (search links only), and
    /// `-demoGroceryShop oda_no` the online shop.
    private func startGroceryDemo(_ arguments: UserDefaults) {
        let state = arguments.string(forKey: "demoGroceryState") ?? "where"
        let tester = arguments.object(forKey: "demoGroceryTester") == nil || arguments.bool(forKey: "demoGroceryTester")
        let catalog = GroceryDemoCatalog(tester: tester)
        switch state {
        case "busy": catalog.failAfterFirstBatch = .busy
        case "offline": catalog.failAfterFirstBatch = .offline
        case "failed": catalog.failAfterFirstBatch = .server
        case "loading": catalog.delay = 600
        case "nothing": catalog.findsNothing = true
        default: break
        }
        GroceryDemoCatalog.shared = catalog
        viewModel.setGroceryChoice(countryCode: "NO", providerId: arguments.string(forKey: "demoGroceryShop"))
        viewModel.setGroceryChains(state == "chains" ? [] : ["MENY_NO", "JOKER_NO", "SPAR_NO"])
        if viewModel.shoppingList.isEmpty {
            _ = viewModel.addShoppingListEntries(["Helmelk", "Egg", "Norvegia", "Yoghurt skogsbær", "Kaffe", "Grovbrød", "Oppvaskmiddel"])
            if let yoghurt = viewModel.shoppingList.first(where: { $0.productName == "Yoghurt skogsbær" }) {
                viewModel.incrementShoppingListQuantity(yoghurt.id)
            }
        }
    }

    func applyScreenshotLaunchArguments() {
        let arguments = UserDefaults.standard
        if let path = arguments.string(forKey: "demoBackup"),
           let raw = try? String(contentsOfFile: path, encoding: .utf8) {
            _ = viewModel.restoreBackup(raw, mode: .replace)
        }
        if let allergen = arguments.string(forKey: "demoAllergen") {
            var settings = SettingsStore.shared.settings
            settings.allergens.insert(allergen)
            SettingsStore.shared.save(settings)
        }
        switch arguments.string(forKey: "demoTab") {
        case "recipe": selectedTab = .recipe
        case "shopping": selectedTab = .shopping
        case "settings": selectedTab = .settings
        default: break
        }
        if let text = arguments.string(forKey: "demoSnackbar") {
            snackbar = LarderSnackbarContent(message: text, actionTitle: L10n.undoAction, action: {})
        }
        // Before the route, so a demo menu has the demo's menu set.
        if arguments.object(forKey: "demoRecipeCredits") != nil {
            recipeViewModel.credits.showDemo(
                balance: arguments.integer(forKey: "demoRecipeCredits"),
                state: arguments.string(forKey: "demoRecipeState"),
                menuSets: arguments.object(forKey: "demoRecipeMenuSets") == nil || arguments.bool(forKey: "demoRecipeMenuSets"),
                // `-demoRecipePictureLevels both|dish|off`: which picture levels the demo server prices.
                pictures: arguments.string(forKey: "demoRecipePictureLevels")
            )
            // `-demoPictureLevel none|dish|steps`: the Pictures row's remembered choice (with a small
            // `-demoRecipeCredits` the row shows the level really sent and why).
            if let level = arguments.string(forKey: "demoPictureLevel").flatMap(RecipePictureLevel.init(rawValue:)) {
                recipeViewModel.setPictureLevel(level)
            }
            // `-demoRecipeState writingDish|writingSteps`: the writing screen of a recipe with pictures.
            switch arguments.string(forKey: "demoRecipeState") {
            case "writingDish": recipeViewModel.showDemoWritingPictures(.dish)
            case "writingSteps": recipeViewModel.showDemoWritingPictures(.steps)
            default: break
            }
            if arguments.string(forKey: "demoRecipeMode") == "menu" { recipeViewModel.mode = .menu }
            // `-demoRecipeCourses 1|2|3` and `-demoRecipeDays 1|2|3|4`: the menu set, and so what it
            // takes (one course and days other than 3 only as from a server with menu sets, the
            // demo's default; `-demoRecipeMenuSets NO` shows the older server's 3-day menu).
            if arguments.object(forKey: "demoRecipeCourses") != nil {
                recipeViewModel.setMenuCourses(arguments.integer(forKey: "demoRecipeCourses"))
            }
            if arguments.object(forKey: "demoRecipeDays") != nil {
                recipeViewModel.setMenuDays(arguments.integer(forKey: "demoRecipeDays"))
            }
            if arguments.string(forKey: "demoRecipeState") == "busy" { recipeViewModel.showDemoServerBusy() }
            // Free recipes for signing in, without a server: `-demoWelcomeOffer <n>` (the offer;
            // `-demoRecipeState none` for no account, `account` for signed in), `-demoWelcomeDelay
            // <s>` (it arrives after that, with the motion), `-demoWelcomeClaimed YES`,
            // `-demoWelcomeClaiming YES`, `-demoWelcomeOutcome granted|already|off|notReached`
            // (what a claim answers; with `-demoWelcomeShowOutcome YES` delivered 1.5 s after
            // launch), `-demoRoute welcomeSignIn` (the sign-in sheet).
            if arguments.object(forKey: "demoWelcomeOffer") != nil || arguments.object(forKey: "demoWelcomeOutcome") != nil {
                recipeViewModel.credits.showWelcomeDemo(
                    offer: arguments.object(forKey: "demoWelcomeOffer") == nil ? nil : arguments.integer(forKey: "demoWelcomeOffer"),
                    delay: arguments.double(forKey: "demoWelcomeDelay"),
                    claimed: arguments.bool(forKey: "demoWelcomeClaimed"),
                    claiming: arguments.bool(forKey: "demoWelcomeClaiming"),
                    outcome: arguments.string(forKey: "demoWelcomeOutcome"),
                    showOutcome: arguments.bool(forKey: "demoWelcomeShowOutcome"),
                    // `-demoWelcomeOutcomeDelay <s>`: when it is delivered (1.5 s by default).
                    outcomeDelay: arguments.object(forKey: "demoWelcomeOutcomeDelay") == nil ? 1.5 : arguments.double(forKey: "demoWelcomeOutcomeDelay")
                )
            }
        }
        switch arguments.string(forKey: "demoRoute") {
        case "groceries":
            startGroceryDemo(arguments)
            selectedTab = .shopping
        case "groceriesSettings":
            startGroceryDemo(arguments)
            selectedTab = .settings
        case "onboarding": apply(.onboarding)
        case "categories": apply(.categories)
        case "productDetail":
            let item = viewModel.items.first { $0.name == arguments.string(forKey: "demoItem") }
            apply(.productDetail(itemId: (item ?? viewModel.filteredItems.first)?.id ?? ""))
        case "recipeSettings":
            selectedTab = .recipe
            recipeViewModel.path = [.settings]
        // Saved recipes are the Recipes screen, the tab's root, now.
        case "savedRecipes", "recipesEmpty":
            selectedTab = .recipe
            recipeViewModel.path = []
        // The Recipes screen with saved recipes to look at: two meals, a menu, a favourite, an
        // unread one and an own recipe (suggestions from the demo pantry).
        case "recipes":
            selectedTab = .recipe
            recipeViewModel.showDemoSavedTabs()
            recipeViewModel.saveDemoOwnRecipe(tidied: false)
            recipeViewModel.path = []
        // Create a new recipe's sheet.
        case "recipeNew":
            selectedTab = .recipe
            recipeViewModel.path = []
            recipeViewModel.showsNewRecipe = true
        // "Your own recipe" with the demo's text (`ownRecipeReview`: "Check the result" over it, as
        // the phone's model would lay it out; nothing runs).
        case "ownRecipe":
            selectedTab = .recipe
            recipeViewModel.demoOwnDraft = (RecipeViewModel.demoOwnName, RecipeViewModel.demoOwnText)
            recipeViewModel.path = [.ownRecipe(id: nil)]
        case "ownRecipeReview":
            selectedTab = .recipe
            recipeViewModel.showDemoOwnReview()
        // "Describe what you want", with `-demoWish <text>` typed.
        case "recipeWish":
            selectedTab = .recipe
            recipeViewModel.path = [.wish]
            recipeViewModel.wishDraft = RecipeWish.cut(arguments.string(forKey: "demoWish") ?? "")
            // `-demoWishIdea <n>`: the field's example idea, fixed for screenshots.
            if arguments.object(forKey: "demoWishIdea") != nil {
                recipeViewModel.wishIdeaSeed = arguments.integer(forKey: "demoWishIdea")
            }
        // "Import from photos": the photos to read, "Check the result" of the phone's read, or the
        // camera over them; `-demoImportPhotos <n>` drawn sample pages (3 by default) and
        // `-demoImportState unreadable|refused|noRecipe|translate|sending|readingServer` (review) or
        // `failed|language|reading` (check). Nothing is sent or read.
        case "recipeImport", "recipeImportCheck", "recipeImportCamera", "recipeImportResult":
            selectedTab = .recipe
            let route = arguments.string(forKey: "demoRoute") ?? ""
            let photos = arguments.object(forKey: "demoImportPhotos") == nil ? 3 : arguments.integer(forKey: "demoImportPhotos")
            let state = arguments.string(forKey: "demoImportState")
            Task { await recipeViewModel.showImportDemo(route: route, photos: photos, state: state) }
        // The Staples screen, over the Recipe tab (its line under Cook with opens it there too).
        case "staples":
            selectedTab = .recipe
            recipeViewModel.path = [.staples]
        // `-demoRecipePictures dish|steps|failed|stepsFailed`: a recipe from a pack with generated
        // sample pictures (`failed`: the dish's picture not made; `stepsFailed`: some steps'), and
        // `-demoReport sheet|noReason|sending|failed|limit|unknown|sent` (with `-demoRecipeCredits`, which
        // gives the demo an account and a server that says acceptsReports): the report sheet over
        // it, or its foot once reported. Nothing is sent.
        //
        // "Your photos" on it: `-demoRecipePhotos <0-4>` sample photos drawn on the device (kept on
        // that saved recipe), `-demoPhotoViewer <index>` the viewer open at one, `-demoPhotoSheet YES`
        // the Add sheet open, `-demoPhotoAdding YES` the add tile busy. Nothing is read or sent.
        case "recipeResult" where arguments.string(forKey: "demoNote") != nil:
            // "Your note": `-demoNote <text>` ("" for none) with `-demoNoteState
            // editing|adjusting|check|failed|nothing|adjusted|noModel`; nothing is asked of the model.
            selectedTab = .recipe
            recipeViewModel.showNoteDemo(note: arguments.string(forKey: "demoNote") ?? "", state: arguments.string(forKey: "demoNoteState"), given: demoFile(Recipe.self))
        case "recipeResult":
            selectedTab = .recipe
            let id: String
            if let kind = arguments.string(forKey: "demoRecipePictures") {
                id = recipeViewModel.saveDemoPictureRecipe(kind, given: demoFile(Recipe.self))
                recipeViewModel.openAsJustWritten(id)
                recipeViewModel.showDemoPictureNotice(kind, entryID: id)
                if let report = arguments.string(forKey: "demoReport") { recipeViewModel.showReportDemo(report, entryID: id, isMenu: false) }
            } else {
                id = recipeViewModel.saveDemoRecipe(demoFile(Recipe.self))
                recipeViewModel.openAsJustWritten(id)
            }
            if arguments.object(forKey: "demoRecipePhotos") != nil || arguments.bool(forKey: "demoPhotoAdding") {
                recipeViewModel.saveDemoRecipePhotos(arguments.integer(forKey: "demoRecipePhotos"), to: id, adding: arguments.bool(forKey: "demoPhotoAdding"))
            }
            let viewer = arguments.object(forKey: "demoPhotoViewer") == nil ? nil : arguments.integer(forKey: "demoPhotoViewer")
            if viewer != nil || arguments.bool(forKey: "demoPhotoSheet") {
                recipeViewModel.photoDemo = RecipePhotoDemo(viewer: viewer, sheet: arguments.bool(forKey: "demoPhotoSheet"))
            }
        case "recipeMenu":
            selectedTab = .recipe
            let id = recipeViewModel.saveDemoMenu(demoFile(RecipeMenu.self))
            recipeViewModel.openAsJustWritten(id)
            if let report = arguments.string(forKey: "demoReport") { recipeViewModel.showReportDemo(report, entryID: id, isMenu: true) }
        case "scan":
            if let path = arguments.string(forKey: "demoScanImage"), let image = UIImage(contentsOfFile: path),
               let barcode = arguments.string(forKey: "demoScanBarcode"),
               let day = arguments.string(forKey: "demoScanDate"),
               case let parts = day.split(separator: "-").compactMap({ Int($0) }), parts.count == 3,
               let date = Calendar.current.date(from: DateComponents(year: parts[0], month: parts[1], day: parts[2])) {
                ScannerSheetView.demoFeed = ScanDemoFeed(
                    image: image, barcode: barcode, date: date, pace: arguments.double(forKey: "demoScanPace"))
                scannerRequest = ScannerRequest(mode: .barcode)
            }
        case "buyRecipes":
            selectedTab = .recipe
            recipeViewModel.showsBuySheet = true
        // The Pictures sheet over the form (with `-demoRecipeCredits` and `-demoPictureLevel`).
        case "picturesSheet":
            selectedTab = .recipe
            recipeViewModel.path = [.create]
            recipeViewModel.showsPicturesSheet = true
        case "welcomeSignIn":
            selectedTab = .recipe
            recipeViewModel.welcomeSheet = WelcomeSheetRequest(recipes: recipeViewModel.credits.welcomeHint?.recipes ?? 0)
        // The taste profile from a bundled sample definition in the app's language (en, de, ru;
        // English otherwise), nothing fetched or stored: `tasteQuiz` (`-demoTasteStep N` from 1),
        // `tasteQuizError`, `tasteQuizLoading`, `tastePromo` (over Recipe settings). With
        // `-demoTasteAnswers YES` a saved profile comes along (also for `recipeSettings` and the
        // form's "Uses your taste profile"); `-demoTasteNew N` leaves the last N steps unseen.
        case "tasteQuiz", "tasteQuizError", "tasteQuizLoading":
            selectedTab = .recipe
            showTasteDemo(failing: arguments.string(forKey: "demoRoute") == "tasteQuizError")
            if arguments.string(forKey: "demoRoute") == "tasteQuizLoading" { recipeViewModel.showTasteLoadingForDemo() }
            if arguments.object(forKey: "demoTasteStep") != nil {
                recipeViewModel.demoTasteStep = arguments.integer(forKey: "demoTasteStep") - 1
            }
            recipeViewModel.path = [.settings, .tasteQuiz]
        case "tastePromo":
            selectedTab = .recipe
            showTasteDemo(failing: false)
            recipeViewModel.path = [.settings]
            recipeViewModel.showsTastePromo = true
        default: break
        }
        // The form is pushed from Recipes now: a launch that sets up the form (`-demoTab recipe` with
        // its mode, menu set, writing state or scroll position, as the store screenshots' menu-set
        // shot does) opens it, so those launches show what they always showed.
        if arguments.string(forKey: "demoTab") == "recipe", arguments.string(forKey: "demoRoute") == nil,
           ["demoRecipeMode", "demoRecipeCourses", "demoRecipeDays", "demoRecipeScrollEnd", "demoRecipeOnDevice", "demoPictureLevel"]
               .contains(where: { arguments.object(forKey: $0) != nil })
               || ["writingDish", "writingSteps", "busy", "offline", "paused"].contains(arguments.string(forKey: "demoRecipeState") ?? "") {
            recipeViewModel.path = [.create]
        }
        // `-demoTasteQuiz YES`: the sample definition cached, nothing answered or seen (the dot).
        if arguments.bool(forKey: "demoTasteAnswers") || arguments.bool(forKey: "demoTasteQuiz"),
           recipeViewModel.demoTasteQuiz == nil { showTasteDemo(failing: false) }
        // `-demoRecipeIntro YES`: "How recipes work" as on a first visit (demo launches never
        // open it by themselves).
        if arguments.bool(forKey: "demoRecipeIntro") { recipeViewModel.showIntroForDemo() }
        // `-demoCastStep <n>` (with `-demoRoute recipeResult`): the recipe starts showing at page n
        // (0 the overview) once a screen is connected (Simulator: I/O › External Displays).
        if arguments.object(forKey: "demoCastStep") != nil { RecipeCastController.shared.demoStartPage = arguments.integer(forKey: "demoCastStep") }
        // `-demoCastDevice searching|devices|none|refused|connecting|failed|showing` (with a recipe
        // route): Google Cast's chooser in that state, or the recipe on a demo device, with nothing
        // discovered or sent (`DemoCastLink`), whatever CAST_RECEIVER_APP_ID says.
        if let state = arguments.string(forKey: "demoCastDevice") { RecipeCastController.shared.demoDevice = state }
        // `-demoRecipeUnread YES`: a recipe and a menu saved unseen (the badge, the list's dots).
        if arguments.bool(forKey: "demoRecipeUnread") { recipeViewModel.showDemoUnread() }
        // `-demoSavedTabs YES`: saved recipes of two meals, an older one without, a menu, a
        // favourite and an unread one (Saved recipes' tabs, order and stars; the Recipe tab's badge).
        if arguments.bool(forKey: "demoSavedTabs") { recipeViewModel.showDemoSavedTabs() }
        // `-demoRecipeOnDevice YES|NO`: "Generate on this device" offered or not, whatever the device has.
        if arguments.object(forKey: "demoRecipeOnDevice") != nil {
            recipeViewModel.demoOnDevice = arguments.bool(forKey: "demoRecipeOnDevice")
        }
    }

    private func showTasteDemo(failing: Bool) {
        let arguments = UserDefaults.standard
        let quiz = TasteQuizSample.quiz(language: RecipeLanguage.app.rawValue)
        let unseen = max(0, arguments.integer(forKey: "demoTasteNew"))
        let answers: [String: [String]] = arguments.bool(forKey: "demoTasteAnswers") ? [
            "cuisines": ["italian", "nordic"], "heat": ["medium"], "flavours": ["garlic", "citrus"],
            "favourites": ["tomatoes", "eggs", "berries"], "avoid": ["mushrooms", "olives"], "methods": ["oven"],
        ] : [:]
        let seen = answers.isEmpty && arguments.bool(forKey: "demoTasteQuiz") ? [] : Set(quiz.steps.dropLast(unseen).map(\.id))
        recipeViewModel.showTasteDemo(quiz: quiz, profile: TasteProfile(answers: answers, version: quiz.version), seen: seen, failing: failing)
    }

    /// The JSON file `-demoRecipe` names, decoded, or nil.
    private func demoFile<T: Decodable>(_ type: T.Type) -> T? {
        guard let path = UserDefaults.standard.string(forKey: "demoRecipe"),
              let data = FileManager.default.contents(atPath: path) else { return nil }
        return try? JSONDecoder().decode(type, from: data)
    }
}
#endif
