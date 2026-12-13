import SwiftUI
import UIKit

// The shopping list's grocery button and its menu, and the pushed "Where to buy it" screen with its sheets
// (docs/design/src/pages/grocery.html). Android: `ui/screens/Grocery*.kt`. State and rules are in
// `Grocery/GroceryWhere.swift`.

// MARK: The shopping list's grocery button (owner's decision 2026-12-13)

/// What the grocery button's menu offers: no button while the list is empty or no country is set.
struct GroceryCardInfo: Equatable {
    let shop: GroceryProvider
    /// Where to buy it is offered (a tester's existing account).
    let compares: Bool
    /// The person's chains the server lists now; empty before they chose.
    let chains: [String]

    static func of(settings: AppSettings, listIsEmpty: Bool, catalogAvailable: Bool, offeredChains: [String]) -> GroceryCardInfo? {
        guard !listIsEmpty,
              let country = GroceryChains.country(saved: settings.groceryCountryCode, deviceRegion: GroceryChains.deviceRegion),
              let shop = GroceryProviderRegistry.resolveProvider(saved: settings.groceryProviderId, country: country.code)
        else { return nil }
        return GroceryCardInfo(
            shop: shop,
            compares: catalogAvailable,
            chains: catalogAvailable ? GroceryChains.shown(ticked: settings.groceryChains, offered: offeredChains) : []
        )
    }

    /// The menu for the shopping list as it is now (`GroceryCatalogs.current` for the catalog).
    @MainActor
    static func current(viewModel: NativePantryViewModel, credits: RecipeCredits, settings: AppSettings) -> GroceryCardInfo? {
        let catalog = GroceryCatalogs.current(credits)
        return of(
            settings: settings,
            listIsEmpty: viewModel.shoppingList.isEmpty,
            catalogAvailable: catalog.catalogAvailable,
            offeredChains: catalog.offeredChains
        )
    }
}

/// A choice in the grocery button's menu, handed to `ShoppingListView`, which opens it.
enum GroceryFabAction: Equatable {
    case whereToBuy
    case order
}

/// The grocery button and its menu over the shopping list, placed by `RootTabView` where Home's
/// Scan goes (`bottom`, `trailing`). The button ("Go shopping", the shopping cart) opens the menu
/// above it over a scrim; the scrim, the button ("Close", an X), VoiceOver's escape or choosing a
/// row closes it. With Reduce Motion everything only fades. No menu (empty list, no country) or
/// `isAllowed` false: nothing at all, so the shopping list has no floating button.
struct GroceryFabLayer: View {
    @ObservedObject var viewModel: NativePantryViewModel
    @ObservedObject var credits: RecipeCredits
    @ObservedObject private var settingsStore = SettingsStore.shared
    /// The Shopping tab is showing and nothing asked the shell to hide Scan.
    let isAllowed: Bool
    let bottom: CGFloat
    let trailing: CGFloat
    /// Whether the button is there, for the shell's clearance.
    @Binding var isShown: Bool
    @Binding var fabHeight: CGFloat
    let onAction: (GroceryFabAction) -> Void

    @State private var isOpen = false
    @Environment(\.accessibilityReduceMotion) private var reduceMotion

    private var card: GroceryCardInfo? {
        guard isAllowed else { return nil }
        return GroceryCardInfo.current(viewModel: viewModel, credits: credits, settings: settingsStore.settings)
    }

    private var motion: Animation {
        reduceMotion ? .easeInOut(duration: 0.2) : .spring(response: 0.3, dampingFraction: 0.85)
    }

    var body: some View {
        let card = card
        ZStack(alignment: .bottomTrailing) {
            if isOpen, card != nil {
                LarderColor.scrim
                    .opacity(0.32)
                    .ignoresSafeArea()
                    .contentShape(Rectangle())
                    .onTapGesture { setOpen(false) }
                    .accessibilityHidden(true)
                    .transition(.opacity)
            }
            if let card {
                VStack(alignment: .trailing, spacing: LarderSpace.s3) {
                    if isOpen {
                        GroceryFabMenu(
                            info: card,
                            onWhere: { choose(.whereToBuy) },
                            onOrder: { choose(.order) }
                        )
                        .accessibilityAction(.escape) { setOpen(false) }
                        .transition(reduceMotion ? .opacity : .opacity.combined(with: .scale(scale: 0.9, anchor: .bottomTrailing)))
                    }
                    ScanFab(
                        icon: isOpen ? .x : .shoppingCart,
                        label: isOpen ? L10n.shoppingListClose : L10n.groceryFab
                    ) {
                        setOpen(!isOpen)
                    }
                    .onGeometryChange(for: CGFloat.self, of: \.size.height) { fabHeight = $0 }
                }
                .padding(.leading, LarderSpace.s4)
                .padding(.trailing, trailing)
                .padding(.bottom, bottom)
                .transition(reduceMotion ? .opacity : .move(edge: .trailing).combined(with: .opacity))
            }
        }
        .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .bottomTrailing)
        .animation(motion, value: card != nil)
        .onChange(of: card != nil, initial: true) { _, shown in
            isShown = shown
            if !shown { isOpen = false }
            #if DEBUG
            // `-demoRoute groceries -demoGroceryState fab`: the menu open, for screenshots.
            if shown, UserDefaults.standard.string(forKey: "demoGroceryState") == "fab" { isOpen = true }
            #endif
        }
    }

    private func setOpen(_ open: Bool) {
        withAnimation(motion) { isOpen = open }
    }

    private func choose(_ action: GroceryFabAction) {
        setOpen(false)
        onAction(action)
    }
}

/// The grocery button's menu: "Where to buy it" (testers) and "Order online at Meny". Each row is a
/// whole button, at least 56pt.
struct GroceryFabMenu: View {
    let info: GroceryCardInfo
    let onWhere: () -> Void
    let onOrder: () -> Void

    var body: some View {
        let site = GroceryChains.site(info.shop)
        VStack(spacing: 0) {
            if info.compares {
                row(
                    icon: .store,
                    title: L10n.groceryWhereTitle,
                    subtitle: info.chains.isEmpty
                        ? L10n.groceryWhereEntryChoose
                        : L10n.groceryWhereEntrySub(L10n.groceryNamesAnd(info.chains.map(GroceryChains.name))),
                    action: onWhere
                )
                LarderDivider()
            }
            row(
                icon: .shoppingCart,
                title: L10n.groceryOrderEntry(info.shop.displayName),
                subtitle: info.compares ? L10n.groceryOrderEntrySub(site) : L10n.grocerySearchEntrySub(site),
                action: onOrder
            )
        }
        .background(LarderColor.surface, in: RoundedRectangle(cornerRadius: LarderRadius.lg))
        .overlay(RoundedRectangle(cornerRadius: LarderRadius.lg).stroke(LarderColor.outlineVariant, lineWidth: 1))
        .clipShape(RoundedRectangle(cornerRadius: LarderRadius.lg))
        .larderElevation(.level3)
        .frame(maxWidth: 360)
        .accessibilityElement(children: .contain)
        .accessibilityLabel(L10n.groceryCardTitle)
    }

    private func row(icon: LarderIconName, title: String, subtitle: String, action: @escaping () -> Void) -> some View {
        Button(action: action) {
            HStack(spacing: LarderSpace.s3) {
                LarderIcon(icon)
                    .foregroundStyle(LarderColor.primary)
                    .frame(width: 40, height: 40)
                    .background(LarderColor.primaryContainer, in: RoundedRectangle(cornerRadius: LarderRadius.md))
                VStack(alignment: .leading, spacing: 0) {
                    Text(title).larderFont(.body).foregroundStyle(LarderColor.onSurface)
                    Text(subtitle).larderFont(.bodySm).foregroundStyle(LarderColor.onSurfaceVariant)
                }
                .frame(maxWidth: .infinity, alignment: .leading)
                LarderIcon(.chevronRight).foregroundStyle(LarderColor.onSurfaceVariant)
            }
            .padding(.horizontal, LarderSpace.s4)
            .padding(.vertical, LarderSpace.s2)
            .frame(minHeight: 56)
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .accessibilityElement(children: .combine)
        .accessibilityAddTraits(.isButton)
    }
}

// MARK: Where to buy it

private enum GroceryWhereSheet: Identifiable {
    case row(String)
    case choose(String)
    case chains
    case order(GroceryOrderModel)

    var id: String {
        switch self {
        case .row(let id): return "row_\(id)"
        case .choose(let id): return "choose_\(id)"
        case .chains: return "chains"
        case .order(let model): return "order_\(model.id)"
        }
    }
}

struct GroceryWhereView: View {
    @ObservedObject var viewModel: NativePantryViewModel
    @ObservedObject var model: GroceryWhereModel
    /// The online shop in Settings, where "Not this product" searches when no chain of the row's is one.
    let onlineShop: GroceryProvider?

    @Environment(\.showSnackbar) private var showSnackbar
    @State private var sheet: GroceryWhereSheet?
    @State private var expanded: Set<String> = []

    private static let maxWidth: CGFloat = 640

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: LarderSpace.s4) {
                content
            }
            .padding(.horizontal, LarderSpace.s4)
            .padding(.top, LarderSpace.s2)
            .padding(.bottom, LarderSpace.s8 * 2)
            .frame(maxWidth: Self.maxWidth)
            .frame(maxWidth: .infinity)
        }
        .background(LarderColor.background)
        .navigationTitle(L10n.groceryWhereTitle)
        .navigationBarTitleDisplayMode(.inline)
        .shellChromeEffect(hideNav: true)
        .onAppear { model.start() }
        .onDisappear { model.stop() }
        .onChange(of: viewModel.shoppingList) { _, _ in
            model.listChanged(viewModel.shoppingEntriesInListOrder)
        }
        .onChange(of: model.finishedAt) { _, finished in
            guard finished != nil, model.failure == nil, !model.askingForChains else { return }
            UIAccessibility.post(notification: .announcement, argument: String(headline.characters))
            #if DEBUG
            openDemoSheet()
            #endif
        }
        .larderSheet(item: $sheet) { route in
            sheetContent(route)
        }
    }

    // MARK: States

    @ViewBuilder
    private var content: some View {
        if model.askingForChains {
            GroceryChainPicker(
                title: L10n.groceryWhichShops,
                message: L10n.groceryWhichShopsBody,
                offered: model.offeredChains,
                ticked: $model.draftChains
            )
            LarderButton(L10n.groceryFindButton, variant: .primary, fullWidth: true) {
                model.confirmChains(save: viewModel.setGroceryChains)
            }
            .disabled(model.draftChains.isEmpty)
        } else if let failure = model.failure, failure != .busy {
            ScreenError(
                failure == .offline ? .wifiOff : .cloud,
                title: failure == .offline ? L10n.groceryOfflineTitle : L10n.groceryFailedTitle,
                message: failure == .offline ? L10n.groceryOfflineBody : L10n.groceryFailedBody
            ) {
                LarderButton(L10n.groceryTryAgain, variant: .primary) { model.retry() }
            }
            .frame(minHeight: 420)
        } else if model.isPricing {
            loading
        } else if model.result.plan.groups.isEmpty && !model.hasUnasked {
            nothingFound
        } else {
            planView
        }
    }

    private var chainNames: String { L10n.groceryNamesAnd(model.shownChains.map(GroceryChains.name)) }

    private var loading: some View {
        VStack(alignment: .leading, spacing: LarderSpace.s4) {
            VStack(alignment: .leading, spacing: LarderSpace.s2) {
                HStack(spacing: LarderSpace.s2) {
                    LarderSpinner()
                    Text(L10n.groceryFindingPrices).larderFont(.headline).foregroundStyle(LarderColor.onSurface)
                }
                Text(L10n.groceryProgress(done: model.progressDone, total: model.progressTotal, chains: chainNames))
                    .larderFont(.bodySm)
                    .foregroundStyle(LarderColor.onSurfaceVariant)
                ProgressView(value: Double(model.progressDone), total: Double(max(model.progressTotal, 1)))
                    .tint(LarderColor.primary)
            }
            .padding(LarderSpace.s4)
            .frame(maxWidth: .infinity, alignment: .leading)
            .background(LarderColor.surfaceContainer, in: RoundedRectangle(cornerRadius: LarderRadius.xl))
            .accessibilityElement(children: .combine)
            controls
            LarderGroup {
                ForEach(Array(model.comparedEntries.enumerated()), id: \.element.id) { index, entry in
                    HStack(spacing: LarderSpace.s3) {
                        entryIcon(entry)
                        Text(entry.productName).larderFont(.body).foregroundStyle(LarderColor.onSurface)
                        Spacer(minLength: 0)
                    }
                    .padding(.horizontal, LarderSpace.s4)
                    .frame(minHeight: 56)
                    .opacity(model.priced[entry.id] == nil ? 0.6 : 1)
                    if index < model.comparedEntries.count - 1 { LarderDivider() }
                }
            }
        }
    }

    private var nothingFound: some View {
        VStack(spacing: LarderSpace.s4) {
            EmptyState(
                .basket,
                title: L10n.groceryNothingTitle,
                message: L10n.groceryNothingBody(model.comparedEntries.count, chains: chainNames)
            ) {
                LarderButton(L10n.groceryChangeShops, variant: .outline) { sheet = .chains }
            }
        }
        .frame(minHeight: 420)
    }

    // MARK: The plan

    private var planView: some View {
        let result = model.result
        let plan = result.plan
        return VStack(alignment: .leading, spacing: LarderSpace.s4) {
            VStack(alignment: .leading, spacing: LarderSpace.s3) {
                Text(headline)
                    .larderFont(.title)
                    .foregroundStyle(LarderColor.onSurface)
                    .fixedSize(horizontal: false, vertical: true)
                    .accessibilityAddTraits(.isHeader)
                if let saved = plan.saved {
                    HStack(alignment: .firstTextBaseline, spacing: LarderSpace.s2) {
                        LarderIcon(.circleCheck, size: .small).foregroundStyle(LarderColor.primary)
                        Text(Self.highlighted(
                            L10n.grocerySaved(
                                Self.mark(L10n.grocerySavedAmount(L10n.groceryMoney(ore: saved.ore))),
                                chain: GroceryChains.name(saved.comparedWith)
                            ),
                            bold: true
                        ))
                        .larderFont(.body)
                        .foregroundStyle(LarderColor.onSurface)
                        .fixedSize(horizontal: false, vertical: true)
                    }
                    .accessibilityElement(children: .combine)
                }
                if let small = result.secondShopWouldSaveOre {
                    Text(L10n.grocerySecondShopSmall(L10n.groceryMoney(ore: small)))
                        .larderFont(.bodySm)
                        .foregroundStyle(LarderColor.onSurfaceVariant)
                }
            }
            .padding(LarderSpace.s4)
            .frame(maxWidth: .infinity, alignment: .leading)
            .background(LarderColor.surfaceContainer, in: RoundedRectangle(cornerRadius: LarderRadius.xl))

            if model.failure == .busy {
                LarderCallout(
                    .warning,
                    title: L10n.groceryBusyTitle,
                    message: L10n.groceryBusyBody(done: model.progressDone, total: model.progressTotal),
                    actionTitle: L10n.groceryTryAgain,
                    action: { model.retry() }
                )
            }

            controls

            ForEach(plan.groups, id: \.chain) { group in
                groupView(group)
            }

            if !plan.notPriced.isEmpty {
                notPricedView(plan.notPriced)
            }

            VStack(alignment: .leading, spacing: LarderSpace.s2) {
                note(L10n.groceryShelfNote)
                ForEach(plan.groups.map(\.chain).filter(GroceryChains.isDeliveryOnly), id: \.self) { chain in
                    note(L10n.groceryDeliveryFeeNote(GroceryChains.name(chain)))
                }
            }
        }
    }

    /// The owner's sentence, chain names in the accent colour.
    private var headline: AttributedString {
        let plan = model.result.plan
        var text: String
        if plan.groups.count == 1, let only = plan.groups.first {
            text = L10n.groceryPlanOneShop(chain: Self.mark(GroceryChains.name(only.chain)), total: L10n.groceryMoney(ore: only.totalOre))
        } else if plan.groups.isEmpty {
            text = ""
        } else {
            let parts = plan.groups.map { group in
                L10n.groceryPlanPart(items: L10n.groceryHeadlineNames(group.headline), chain: Self.mark(GroceryChains.name(group.chain)))
            }
            text = L10n.groceryPlanSentence(L10n.groceryPlanParts(parts))
        }
        let unasked = plan.notPriced.filter { model.priced[$0.key] == nil }
        let notFound = plan.notPriced.filter { model.priced[$0.key] != nil }
        if !notFound.isEmpty {
            text += (text.isEmpty ? "" : " ") + L10n.groceryPlanNotFound(GroceryPlanner.headline(notFound.map(\.name)), count: notFound.count)
        }
        if !unasked.isEmpty {
            text += (text.isEmpty ? "" : " ") + L10n.groceryPlanNotPricedYet(GroceryPlanner.headline(unasked.map(\.name)), count: unasked.count)
        }
        return Self.highlighted(text)
    }

    private static let markOpen: Character = "\u{E000}"
    private static let markClose: Character = "\u{E001}"
    private static func mark(_ name: String) -> String { "\(markOpen)\(name)\(markClose)" }

    private static func highlighted(_ text: String, bold: Bool = false) -> AttributedString {
        var out = AttributedString()
        var buffer = ""
        var marked = false
        func flush() {
            guard !buffer.isEmpty else { return }
            var piece = AttributedString(buffer)
            if marked {
                piece.foregroundColor = LarderColor.primary
                if bold { piece.inlinePresentationIntent = .stronglyEmphasized }
            }
            out += piece
            buffer = ""
        }
        for character in text {
            if character == markOpen { flush(); marked = true }
            else if character == markClose { flush(); marked = false }
            else { buffer.append(character) }
        }
        flush()
        return out
    }

    private var controls: some View {
        VStack(spacing: 0) {
            HStack(spacing: LarderSpace.s3) {
                Text(L10n.groceryMaxShops(model.maxShops))
                    .larderFont(.body)
                    .foregroundStyle(LarderColor.onSurface)
                    .frame(maxWidth: .infinity, alignment: .leading)
                LarderSegmented(
                    selection: Binding(get: { model.maxShops }, set: { model.setMaxShops($0) }),
                    options: GroceryPreferences.maxShopChoices
                ) { "\($0)" }
                .fixedSize()
            }
            .padding(.vertical, LarderSpace.s2)
            LarderDivider()
            HStack(spacing: LarderSpace.s3) {
                Text(L10n.groceryYourShops).larderFont(.body).foregroundStyle(LarderColor.onSurface)
                Spacer(minLength: LarderSpace.s2)
                Text(model.shownChains.map(GroceryChains.name).joined(separator: ", "))
                    .larderFont(.bodySm)
                    .foregroundStyle(LarderColor.onSurfaceVariant)
                    .lineLimit(1)
                LarderButton(L10n.groceryChange, variant: .text) { sheet = .chains }
            }
            .frame(minHeight: LarderSize.touch)
        }
        .padding(.horizontal, LarderSpace.s4)
        .padding(.vertical, LarderSpace.s1)
        .background(LarderColor.surface, in: RoundedRectangle(cornerRadius: LarderRadius.xl))
        .overlay(RoundedRectangle(cornerRadius: LarderRadius.xl).stroke(LarderColor.outlineVariant, lineWidth: 1))
    }

    private func groupView(_ group: GroceryPlanGroup) -> some View {
        let showsAll = expanded.contains(group.chain) || group.items.count <= GroceryWhereModel.groupRows + 1
        let lines = showsAll ? group.items : Array(group.items.prefix(GroceryWhereModel.groupRows))
        return VStack(alignment: .leading, spacing: LarderSpace.s2) {
            HStack(spacing: LarderSpace.s3) {
                GroceryMonogram(chain: group.chain)
                VStack(alignment: .leading, spacing: 0) {
                    Text(GroceryChains.name(group.chain)).larderFont(.titleSm).foregroundStyle(LarderColor.onSurface)
                    if GroceryChains.isDeliveryOnly(group.chain) {
                        Text(L10n.groceryDeliveryOnly).larderFont(.caption).foregroundStyle(LarderColor.onSurfaceVariant)
                    }
                }
                Spacer(minLength: LarderSpace.s2)
                Text(L10n.groceryGroupSummary(group.items.count, total: L10n.groceryMoney(ore: group.totalOre)))
                    .larderFont(.bodySm)
                    .monospacedDigit()
                    .foregroundStyle(LarderColor.onSurfaceVariant)
            }
            .accessibilityElement(children: .combine)
            .accessibilityAddTraits(.isHeader)
            LarderGroup {
                ForEach(Array(lines.enumerated()), id: \.element.key) { index, line in
                    planRow(line, chain: group.chain)
                    if index < lines.count - 1 || !showsAll { LarderDivider() }
                }
                if !showsAll {
                    Button {
                        expanded.insert(group.chain)
                    } label: {
                        Text(L10n.groceryShowAll(group.items.count))
                            .larderFont(.label)
                            .foregroundStyle(LarderColor.primary)
                            .frame(maxWidth: .infinity, minHeight: LarderSize.touch)
                    }
                    .buttonStyle(.plain)
                }
            }
            if let shop = GroceryChains.onlineShop(group.chain) {
                LarderButton(L10n.groceryOrderPart(GroceryChains.name(group.chain)), icon: .shoppingCart, variant: .outline, fullWidth: true) {
                    let entries = group.items.compactMap { model.entry($0.key) }
                    sheet = .order(GroceryOrderModel(part: entries, prices: model.priced, chain: group.chain, provider: shop))
                }
            }
        }
    }

    private func planRow(_ line: GroceryPlanLine, chain: String) -> some View {
        let entry = model.entry(line.key)
        let known = model.prices(of: line.key)
        let quantity = max(entry?.quantity ?? 1, 1)
        return Button {
            sheet = .row(line.key)
        } label: {
            HStack(spacing: LarderSpace.s3) {
                if let entry { entryIcon(entry) }
                VStack(alignment: .leading, spacing: 0) {
                    Text(line.name).larderFont(.body).fontWeight(.semibold).foregroundStyle(LarderColor.onSurface)
                    if let label = known?.product?.label, !label.isEmpty {
                        Text(label).larderFont(.bodySm).foregroundStyle(LarderColor.onSurfaceVariant).lineLimit(1)
                    }
                }
                .frame(maxWidth: .infinity, alignment: .leading)
                VStack(alignment: .trailing, spacing: 0) {
                    Text(L10n.groceryMoney(ore: line.priceOre))
                        .larderFont(.body).fontWeight(.semibold).monospacedDigit()
                        .foregroundStyle(LarderColor.onSurface)
                    if quantity > 1, let one = known?.prices[chain]?.priceNok {
                        Text(L10n.groceryLineEach(quantity, L10n.groceryMoney(one)))
                            .larderFont(.caption).monospacedDigit()
                            .foregroundStyle(LarderColor.onSurfaceVariant)
                    }
                }
            }
            .padding(.horizontal, LarderSpace.s4)
            .padding(.vertical, LarderSpace.s2)
            .frame(minHeight: 56)
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .accessibilityElement(children: .combine)
    }

    private func notPricedView(_ items: [GroceryNotPriced]) -> some View {
        VStack(alignment: .leading, spacing: LarderSpace.s2) {
            HStack(spacing: LarderSpace.s3) {
                LarderIcon(.search, size: .small)
                    .foregroundStyle(LarderColor.onSurfaceVariant)
                    .frame(width: 32, height: 32)
                    .background(LarderColor.surface, in: RoundedRectangle(cornerRadius: LarderRadius.md))
                Text(L10n.groceryNotPriced).larderFont(.titleSm).foregroundStyle(LarderColor.onSurface)
                Spacer(minLength: 0)
                Text("\(items.count)").larderFont(.bodySm).foregroundStyle(LarderColor.onSurfaceVariant)
            }
            .accessibilityElement(children: .combine)
            .accessibilityAddTraits(.isHeader)
            LarderGroup {
                ForEach(Array(items.enumerated()), id: \.element.key) { index, item in
                    Button {
                        sheet = .row(item.key)
                    } label: {
                        HStack(spacing: LarderSpace.s3) {
                            if let entry = model.entry(item.key) { entryIcon(entry) }
                            Text(item.name).larderFont(.body).fontWeight(.semibold).foregroundStyle(LarderColor.onSurface)
                            Spacer(minLength: 0)
                        }
                        .padding(.horizontal, LarderSpace.s4)
                        .frame(minHeight: 56)
                        .contentShape(Rectangle())
                    }
                    .buttonStyle(.plain)
                    if index < items.count - 1 { LarderDivider() }
                }
            }
        }
    }

    private func entryIcon(_ entry: ShoppingListEntry) -> some View {
        LarderIcon(LarderIconName.forCategory(entry.category ?? entry.productName))
            .foregroundStyle(LarderColor.onSurfaceVariant)
            .frame(width: 40, height: 40)
            .background(LarderColor.surfaceContainer, in: RoundedRectangle(cornerRadius: LarderRadius.md))
            .accessibilityHidden(true)
    }

    private func note(_ text: String) -> some View {
        HStack(alignment: .top, spacing: LarderSpace.s2) {
            LarderIcon(.info, size: .custom(16))
            Text(text).larderFont(.bodySm).fixedSize(horizontal: false, vertical: true)
        }
        .foregroundStyle(LarderColor.onSurfaceVariant)
        .accessibilityElement(children: .combine)
    }

    // MARK: Sheets

    @ViewBuilder
    private func sheetContent(_ route: GroceryWhereSheet) -> some View {
        switch route {
        case .row(let id):
            if let entry = model.entry(id) {
                GroceryRowPricesSheet(
                    entry: entry,
                    prices: model.prices(of: id),
                    mine: model.shownChains,
                    canSearch: model.catalog.catalogAvailable,
                    onNotThis: { sheet = .choose(id) },
                    onLeaveOut: {
                        sheet = nil
                        model.leaveOut(id)
                        showSnackbar(L10n.groceryLeftOut(entry.productName)) { model.putBack(id) }
                    }
                )
            }
        case .choose(let id):
            if let entry = model.entry(id) {
                let shop = model.searchChain(onlineShop: chooserShop(for: id))
                GroceryChooseProductSheet(
                    entryName: entry.productName,
                    shop: shop,
                    catalog: model.catalog,
                    current: model.prices(of: id)?.product?.ean,
                    onChoose: { candidate in
                        sheet = nil
                        model.choose(candidate, for: id)
                    },
                    onCancel: { sheet = nil }
                )
            }
        case .chains:
            GroceryChainsSheet(
                offered: model.offeredChains,
                ticked: model.shownChains,
                onDone: { chains in
                    sheet = nil
                    model.setChains(chains, save: viewModel.setGroceryChains)
                },
                onCancel: { sheet = nil }
            )
        case .order(let order):
            GroceryOrderSheet(model: order, onRemove: removeOrdered, onClose: { sheet = nil })
        }
    }

    /// The row's own chain when it is an online shop, else the first of the person's that is, else
    /// the online shop in Settings (Android `groceryChooserChain`).
    private func chooserShop(for id: String) -> GroceryProvider? {
        let rowChain = model.result.plan.groups.first { $0.items.contains { $0.key == id } }?.chain
        if let rowChain, let shop = GroceryChains.onlineShop(rowChain) { return shop }
        if let shop = model.shownChains.lazy.compactMap(GroceryChains.onlineShop).first { return shop }
        return onlineShop
    }

    #if DEBUG
    /// `-demoGroceryState row|choose|yourShops|order` once the demo's prices are in.
    private func openDemoSheet() {
        guard UserDefaults.standard.string(forKey: "demoRoute") == "groceries", sheet == nil else { return }
        let plan = model.result.plan
        let yoghurt = model.entries.first { $0.productName.lowercased().hasPrefix("yoghurt") }?.id ?? model.entries.first?.id
        switch UserDefaults.standard.string(forKey: "demoGroceryState") {
        case "row": if let yoghurt { sheet = .row(yoghurt) }
        case "choose": if let yoghurt { sheet = .choose(yoghurt) }
        case "yourShops": sheet = .chains
        case "order":
            if let group = plan.groups.first(where: { GroceryChains.onlineShop($0.chain) != nil }),
               let shop = GroceryChains.onlineShop(group.chain) {
                let entries = group.items.compactMap { model.entry($0.key) }
                sheet = .order(GroceryOrderModel(part: entries, prices: model.priced, chain: group.chain, provider: shop))
            }
        default: break
        }
    }
    #endif

    private func removeOrdered(_ ids: Set<String>) {
        sheet = nil
        removeOrderedEntries(ids, viewModel: viewModel, showSnackbar: showSnackbar)
    }
}

/// "Remove N ordered items" through the shopping list's ordinary delete, with one Undo for all.
@MainActor
func removeOrderedEntries(_ ids: Set<String>, viewModel: NativePantryViewModel, showSnackbar: ShowSnackbarAction) {
    let entries = viewModel.shoppingList.filter { ids.contains($0.id) }
    guard !entries.isEmpty else { return }
    for entry in entries { viewModel.deleteShoppingListEntry(entry.id) }
    showSnackbar(L10n.groceryOrderRemoved(entries.count)) {
        for entry in entries { viewModel.restoreShoppingListEntry(entry) }
    }
}

// MARK: Pieces

/// A chain's monogram on a tinted square (no chain logos: the design's stand-in).
struct GroceryMonogram: View {
    let chain: String
    var muted = false

    var body: some View {
        Text(GroceryChains.monogram(chain))
            .larderFont(.label)
            .foregroundStyle(LarderColor.onSurface.opacity(muted ? 0.6 : 1))
            .frame(width: 32, height: 32)
            .background(GroceryChains.tint(chain).opacity(muted ? 0.5 : 1), in: RoundedRectangle(cornerRadius: LarderRadius.md))
            .accessibilityHidden(true)
    }
}

/// A tick list of the chains the server offers, in its order.
struct GroceryChainPicker: View {
    let title: String
    let message: String
    let offered: [String]
    @Binding var ticked: [String]

    var body: some View {
        VStack(alignment: .leading, spacing: LarderSpace.s3) {
            Text(title).larderFont(.title).foregroundStyle(LarderColor.onSurface).accessibilityAddTraits(.isHeader)
            Text(message)
                .larderFont(.bodySm)
                .foregroundStyle(LarderColor.onSurfaceVariant)
                .fixedSize(horizontal: false, vertical: true)
            LarderGroup {
                ForEach(Array(offered.enumerated()), id: \.element) { index, chain in
                    let isOn = ticked.contains(chain)
                    Button {
                        ticked = GroceryChains.toggled(ticked, chain)
                    } label: {
                        HStack(spacing: LarderSpace.s3) {
                            GroceryMonogram(chain: chain)
                            VStack(alignment: .leading, spacing: 0) {
                                Text(GroceryChains.name(chain)).larderFont(.body).foregroundStyle(LarderColor.onSurface)
                                if GroceryChains.isDeliveryOnly(chain) {
                                    Text(L10n.groceryDeliveryOnly).larderFont(.caption).foregroundStyle(LarderColor.onSurfaceVariant)
                                }
                            }
                            Spacer(minLength: 0)
                            LarderTick(isOn: isOn, label: GroceryChains.name(chain)) {
                                ticked = GroceryChains.toggled(ticked, chain)
                            }
                            .accessibilityHidden(true)
                        }
                        .padding(.horizontal, LarderSpace.s4)
                        .frame(minHeight: 56)
                        .contentShape(Rectangle())
                    }
                    .buttonStyle(.plain)
                    .accessibilityElement(children: .combine)
                    .accessibilityAddTraits(isOn ? [.isButton, .isSelected] : .isButton)
                    if index < offered.count - 1 { LarderDivider() }
                }
            }
        }
    }
}

/// "Your shops": the chain list again, saved on Done.
struct GroceryChainsSheet: View {
    let offered: [String]
    let onDone: ([String]) -> Void
    let onCancel: () -> Void
    @State private var ticked: [String]

    init(offered: [String], ticked: [String], onDone: @escaping ([String]) -> Void, onCancel: @escaping () -> Void) {
        self.offered = offered
        self.onDone = onDone
        self.onCancel = onCancel
        _ticked = State(initialValue: ticked)
    }

    var body: some View {
        LarderSheet {
            GroceryChainPicker(title: L10n.groceryYourShops, message: L10n.groceryYourShopsBody, offered: offered, ticked: $ticked)
            HStack(spacing: LarderSpace.s2) {
                Spacer(minLength: 0)
                LarderButton(L10n.cancelButton, variant: .text, action: onCancel)
                LarderButton(L10n.doneButton, variant: .primary) { onDone(ticked) }
                    .disabled(ticked.isEmpty)
            }
            .padding(.top, LarderSpace.s2)
        }
    }
}

/// A row's prices: the matched product, the price of one at every chain the reply lists (the
/// person's first, cheapest first), "Not this product" and "Leave it out of the comparison".
struct GroceryRowPricesSheet: View {
    let entry: ShoppingListEntry
    let prices: GroceryEntryPrices?
    let mine: [String]
    let canSearch: Bool
    let onNotThis: () -> Void
    let onLeaveOut: () -> Void

    var body: some View {
        let sorted = (prices?.prices.values.map { $0 } ?? []).sorted { $0.priceNok < $1.priceNok }
        let rows = sorted.filter { mine.contains($0.chain) } + sorted.filter { !mine.contains($0.chain) }
        LarderSheet(entry.productName) {
            if let product = prices?.product, let name = product.name {
                HStack(spacing: LarderSpace.s3) {
                    LarderIcon(LarderIconName.forCategory(entry.category ?? entry.productName))
                        .foregroundStyle(LarderColor.onSurfaceVariant)
                        .frame(width: 44, height: 44)
                        .background(LarderColor.surfaceContainer, in: RoundedRectangle(cornerRadius: LarderRadius.md))
                    VStack(alignment: .leading, spacing: 0) {
                        Text(name).larderFont(.body).fontWeight(.semibold).foregroundStyle(LarderColor.onSurface)
                        let details = [product.brand, product.ean.map(L10n.groceryBarcode)].compactMap { $0 }.joined(separator: " · ")
                        if !details.isEmpty {
                            Text(details).larderFont(.bodySm).foregroundStyle(LarderColor.onSurfaceVariant)
                        }
                    }
                }
                .accessibilityElement(children: .combine)
            } else {
                Text(L10n.groceryNoMatch).larderFont(.body).foregroundStyle(LarderColor.onSurfaceVariant)
            }
            if !rows.isEmpty {
                Text(L10n.groceryPricesHeading).larderFont(.label).foregroundStyle(LarderColor.onSurfaceVariant)
                    .accessibilityAddTraits(.isHeader)
                LarderGroup {
                    ForEach(Array(rows.enumerated()), id: \.element.chain) { index, price in
                        let isMine = mine.contains(price.chain)
                        HStack(spacing: LarderSpace.s3) {
                            GroceryMonogram(chain: price.chain, muted: !isMine)
                            VStack(alignment: .leading, spacing: 0) {
                                Text(GroceryChains.name(price.chain)).larderFont(.body)
                                    .foregroundStyle(isMine ? LarderColor.onSurface : LarderColor.onSurfaceVariant)
                                let sub = [price.unitPriceLabel, isMine ? nil : L10n.groceryNotYourShop].compactMap { $0 }.joined(separator: " · ")
                                if !sub.isEmpty {
                                    Text(sub).larderFont(.bodySm).foregroundStyle(LarderColor.onSurfaceVariant)
                                }
                            }
                            Spacer(minLength: 0)
                            Text(L10n.groceryMoney(price.priceNok))
                                .larderFont(.body).fontWeight(.semibold).monospacedDigit()
                                .foregroundStyle(isMine ? LarderColor.onSurface : LarderColor.onSurfaceVariant)
                        }
                        .padding(.horizontal, LarderSpace.s4)
                        .frame(minHeight: 56)
                        .accessibilityElement(children: .combine)
                        if index < rows.count - 1 { LarderDivider() }
                    }
                }
                Text(L10n.groceryPricesNote).larderFont(.bodySm).foregroundStyle(LarderColor.onSurfaceVariant)
                    .fixedSize(horizontal: false, vertical: true)
            }
            if canSearch {
                LarderButton(L10n.groceryNotThisProduct, icon: .search, variant: .outline, fullWidth: true, action: onNotThis)
            }
            LarderButton(L10n.groceryLeaveOut, variant: .text, fullWidth: true, action: onLeaveOut)
        }
    }
}

/// "Not this product": a search at an online shop's catalog, the person's pick remembered for the
/// list name on this phone. Only products with a barcode can be chosen (the price request sends it).
struct GroceryChooseProductSheet: View {
    let entryName: String
    let shop: GroceryProvider
    let catalog: GroceryCatalog
    let current: String?
    let onChoose: (GroceryProductCandidate) -> Void
    let onCancel: () -> Void

    @State private var query: String
    @State private var results: [GroceryProductCandidate] = []
    @State private var searching = false
    @State private var failed = false
    @State private var selected: String?
    @State private var task: Task<Void, Never>?

    init(entryName: String, shop: GroceryProvider, catalog: GroceryCatalog, current: String?,
         onChoose: @escaping (GroceryProductCandidate) -> Void, onCancel: @escaping () -> Void) {
        self.entryName = entryName
        self.shop = shop
        self.catalog = catalog
        self.current = current
        self.onChoose = onChoose
        self.onCancel = onCancel
        _query = State(initialValue: entryName)
        _selected = State(initialValue: current)
    }

    var body: some View {
        LarderSheet(L10n.groceryWhichProduct(entryName)) {
            LarderTextField(L10n.grocerySearchLabel, text: $query, showsClear: true)
                .submitLabel(.search)
                .onSubmit(search)
            if searching {
                HStack(spacing: LarderSpace.s2) {
                    LarderSpinner()
                    Text(L10n.grocerySearching).larderFont(.bodySm).foregroundStyle(LarderColor.onSurfaceVariant)
                }
            } else if failed {
                LarderCallout(.warning, message: L10n.grocerySearchFailed, actionTitle: L10n.groceryTryAgain, action: search)
            } else if results.isEmpty {
                Text(L10n.grocerySearchNone(shop.displayName)).larderFont(.bodySm).foregroundStyle(LarderColor.onSurfaceVariant)
            } else {
                LarderGroup {
                    ForEach(Array(results.enumerated()), id: \.element.id) { index, candidate in
                        let isOn = selected == candidate.ean
                        Button {
                            selected = candidate.ean
                        } label: {
                            HStack(spacing: LarderSpace.s3) {
                                VStack(alignment: .leading, spacing: 0) {
                                    Text(candidate.name).larderFont(.body).foregroundStyle(LarderColor.onSurface)
                                    let price = candidate.priceNok.map { L10n.groceryCandidatePrice(L10n.groceryMoney($0), shop: shop.displayName) }
                                        ?? L10n.groceryCandidateNoPrice(shop.displayName)
                                    Text([candidate.brand, price].compactMap { $0 }.joined(separator: " · "))
                                        .larderFont(.bodySm).foregroundStyle(LarderColor.onSurfaceVariant)
                                }
                                .frame(maxWidth: .infinity, alignment: .leading)
                                LarderIcon(isOn ? .circleCheck : .circleMinus)
                                    .foregroundStyle(isOn ? LarderColor.primary : LarderColor.outlineVariant)
                                    .opacity(isOn ? 1 : 0.0)
                            }
                            .padding(.horizontal, LarderSpace.s4)
                            .frame(minHeight: 56)
                            .contentShape(Rectangle())
                        }
                        .buttonStyle(.plain)
                        .accessibilityElement(children: .combine)
                        .accessibilityAddTraits(isOn ? [.isButton, .isSelected] : .isButton)
                        if index < results.count - 1 { LarderDivider() }
                    }
                }
            }
            Text(L10n.groceryChoiceRemembered(entryName))
                .larderFont(.bodySm).foregroundStyle(LarderColor.onSurfaceVariant)
                .fixedSize(horizontal: false, vertical: true)
            HStack(spacing: LarderSpace.s2) {
                Spacer(minLength: 0)
                LarderButton(L10n.cancelButton, variant: .text, action: onCancel)
                LarderButton(L10n.groceryUseProduct, variant: .primary) {
                    if let pick = results.first(where: { $0.ean == selected }) { onChoose(pick) }
                }
                .disabled(selected == nil || selected == current || !results.contains { $0.ean == selected })
            }
        }
        .onAppear(perform: search)
        .onDisappear { task?.cancel() }
    }

    private func search() {
        task?.cancel()
        let text = GroceryPriceEntry.wireName(query)
        guard !text.isEmpty else { return }
        searching = true
        failed = false
        task = Task { @MainActor in
            do {
                let found = try await catalog.search(chainCode: shop.kassalChainCode, query: text, ean: nil)
                guard !Task.isCancelled else { return }
                results = found.filter { GroceryPriceEntry.validEan($0.ean) != nil }
            } catch {
                guard !Task.isCancelled else { return }
                failed = true
            }
            searching = false
        }
    }
}
