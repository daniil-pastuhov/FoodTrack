import SafariServices
import SwiftUI

// Ordering online (the order sheet, opened from the Shopping card or a shop's group in Where to
// buy it) and Settings' Shopping card (docs/design/src/pages/grocery.html). Each row opens the
// shop's page in Safari inside the app; BestBefore never fills a basket and never sees an order.

private struct GroceryWebPage: Identifiable {
    let url: URL
    var id: String { url.absoluteString }
}

/// The shop's page, in Safari inside the app (the person's own cookies and sign-in there).
struct GrocerySafariView: UIViewControllerRepresentable {
    let url: URL

    func makeUIViewController(context: Context) -> SFSafariViewController {
        SFSafariViewController(url: url)
    }

    func updateUIViewController(_ controller: SFSafariViewController, context: Context) {}
}

struct GroceryOrderSheet: View {
    @ObservedObject var model: GroceryOrderModel
    /// "Remove N ordered items": the opened rows' entry ids.
    let onRemove: (Set<String>) -> Void
    let onClose: () -> Void

    @State private var page: GroceryWebPage?
    @State private var changing: String?

    var body: some View {
        let session = model.session
        let site = GroceryChains.site(model.provider)
        let searchOnly = model.source == .searchLinks
        LarderSheet(searchOnly ? L10n.grocerySearchTitle(model.provider.displayName) : L10n.groceryOrderTitle(model.provider.displayName)) {
            Text(model.source == .plan ? L10n.groceryOrderFromPlan(session.lines.count) : L10n.groceryOrderFromList(session.lines.count))
                .larderFont(.bodySm)
                .foregroundStyle(LarderColor.onSurfaceVariant)
            LarderGroup {
                ForEach(Array(session.lines.enumerated()), id: \.element.entry.id) { index, line in
                    row(line, searchOnly: searchOnly)
                    if index < session.lines.count - 1 { LarderDivider() }
                }
            }
            if model.offline {
                note(L10n.groceryOrderOffline(site))
            } else if !model.notFoundNames.isEmpty {
                note(L10n.groceryOrderNotFound(model.notFoundNames, shop: model.provider.displayName, site: site))
            }
            if !searchOnly, let total = session.estimatedTotalNok {
                HStack {
                    Text(L10n.groceryEstimatedTotal).larderFont(.body).foregroundStyle(LarderColor.onSurface)
                    Spacer(minLength: 0)
                    Text(L10n.groceryMoney(total)).larderFont(.titleSm).monospacedDigit().foregroundStyle(LarderColor.onSurface)
                }
                .accessibilityElement(children: .combine)
            }
            note(searchOnly ? L10n.grocerySearchNote(site) : L10n.groceryOrderNote(site))
            if let next = session.nextUnopenedLine {
                let first = session.openedCount == 0
                let name = next.entry.productName
                LarderButton(
                    searchOnly
                        ? (first ? L10n.grocerySearchFirst(name) : L10n.grocerySearchNext(name))
                        : (first ? L10n.groceryOpenFirst(name) : L10n.groceryOpenNext(name)),
                    icon: .externalLink,
                    variant: .primary,
                    fullWidth: true
                ) { open(next.entry.id) }
            }
            let removable = session.removableEntryIds
            if !removable.isEmpty {
                LarderButton(L10n.groceryOrderRemove(removable.count), icon: .listChecks, variant: .outline, fullWidth: true) {
                    onRemove(removable)
                }
            }
        }
        .onAppear { model.start() }
        .onDisappear { model.stop() }
        .fullScreenCover(item: $page) { page in
            GrocerySafariView(url: page.url).ignoresSafeArea()
        }
        .larderSheet(item: Binding(get: { changing.map(GroceryChangeTarget.init) }, set: { changing = $0?.id })) { target in
            changeSheet(target.id)
        }
    }

    private func open(_ entryId: String) {
        guard let url = model.open(entryId), url.scheme == "https" else { return }
        page = GroceryWebPage(url: url)
    }

    @ViewBuilder
    private func row(_ line: GroceryOrderLine, searchOnly: Bool) -> some View {
        HStack(spacing: LarderSpace.s3) {
            if model.source == .list {
                LarderTick(isOn: line.included, label: line.entry.productName) { model.toggle(line.entry.id) }
            } else {
                LarderIcon(line.openedInStore ? .circleCheck : .shoppingCart)
                    .foregroundStyle(line.openedInStore ? LarderColor.primary : LarderColor.onSurfaceVariant)
                    .accessibilityHidden(true)
            }
            VStack(alignment: .leading, spacing: 0) {
                Text(line.entry.productName).larderFont(.body).fontWeight(.semibold).foregroundStyle(LarderColor.onSurface)
                if line.isLoading {
                    HStack(spacing: LarderSpace.s1) {
                        LarderSpinner(size: 14, lineWidth: 2)
                        Text(L10n.groceryFindingAt(model.provider.displayName)).larderFont(.bodySm).foregroundStyle(LarderColor.onSurfaceVariant)
                    }
                } else if let candidate = line.selectedCandidate {
                    Button {
                        if line.candidates.count > 1 { changing = line.entry.id }
                    } label: {
                        Text([candidate.name, candidate.brand].compactMap { $0 }.joined(separator: " · "))
                            .larderFont(.bodySm)
                            .foregroundStyle(line.candidates.count > 1 ? LarderColor.primary : LarderColor.onSurfaceVariant)
                            .lineLimit(1)
                    }
                    .buttonStyle(.plain)
                    .disabled(line.candidates.count <= 1)
                    if let price = line.lineEstimatedNok {
                        Text(L10n.groceryMoney(price)).larderFont(.bodySm).fontWeight(.semibold).monospacedDigit()
                            .foregroundStyle(LarderColor.onSurface)
                    }
                } else if !searchOnly {
                    Text(L10n.grocerySearchSite(GroceryChains.site(model.provider)))
                        .larderFont(.bodySm).foregroundStyle(LarderColor.onSurfaceVariant)
                }
            }
            .frame(maxWidth: .infinity, alignment: .leading)
            if !line.isLoading {
                Button {
                    open(line.entry.id)
                } label: {
                    HStack(spacing: LarderSpace.s1) {
                        LarderIcon(line.openedInStore ? .check : (line.selectedCandidate == nil ? .search : .externalLink), size: .small)
                        Text(line.openedInStore ? L10n.groceryOpened : (line.selectedCandidate == nil ? L10n.grocerySearchAction : L10n.groceryOpen))
                            .larderFont(.label)
                    }
                    .foregroundStyle(line.openedInStore ? LarderColor.onSurfaceVariant : LarderColor.primary)
                    .frame(minWidth: LarderSize.touch, minHeight: LarderSize.touch)
                    .contentShape(Rectangle())
                }
                .buttonStyle(.plain)
                .accessibilityLabel(line.openedInStore ? "\(L10n.groceryOpenAgain), \(line.entry.productName)" : "\(L10n.groceryOpen), \(line.entry.productName)")
            }
        }
        .padding(.horizontal, LarderSpace.s4)
        .padding(.vertical, LarderSpace.s2)
        .frame(minHeight: 64)
        .opacity(line.included ? 1 : 0.5)
    }

    private func note(_ text: String) -> some View {
        HStack(alignment: .top, spacing: LarderSpace.s2) {
            LarderIcon(.info, size: .custom(16))
            Text(text).larderFont(.bodySm).fixedSize(horizontal: false, vertical: true)
        }
        .foregroundStyle(LarderColor.onSurfaceVariant)
        .accessibilityElement(children: .combine)
    }

    @ViewBuilder
    private func changeSheet(_ entryId: String) -> some View {
        if let line = model.session.lines.first(where: { $0.entry.id == entryId }) {
            LarderSheet(L10n.groceryWhichProduct(line.entry.productName)) {
                LarderGroup {
                    ForEach(Array(line.candidates.enumerated()), id: \.element.id) { index, candidate in
                        Button {
                            model.choose(candidate, for: entryId)
                            changing = nil
                        } label: {
                            HStack(spacing: LarderSpace.s3) {
                                VStack(alignment: .leading, spacing: 0) {
                                    Text(candidate.name).larderFont(.body).foregroundStyle(LarderColor.onSurface)
                                    let price = candidate.priceNok.map { L10n.groceryCandidatePrice(L10n.groceryMoney($0), shop: model.provider.displayName) }
                                        ?? L10n.groceryCandidateNoPrice(model.provider.displayName)
                                    Text([candidate.brand, price].compactMap { $0 }.joined(separator: " · "))
                                        .larderFont(.bodySm).foregroundStyle(LarderColor.onSurfaceVariant)
                                }
                                .frame(maxWidth: .infinity, alignment: .leading)
                                if candidate == line.selectedCandidate {
                                    LarderIcon(.check).foregroundStyle(LarderColor.primary)
                                }
                            }
                            .padding(.horizontal, LarderSpace.s4)
                            .frame(minHeight: 56)
                            .contentShape(Rectangle())
                        }
                        .buttonStyle(.plain)
                        if index < line.candidates.count - 1 { LarderDivider() }
                    }
                }
                Text(L10n.groceryChoiceRemembered(line.entry.productName))
                    .larderFont(.bodySm).foregroundStyle(LarderColor.onSurfaceVariant)
                    .fixedSize(horizontal: false, vertical: true)
            }
        }
    }
}

private struct GroceryChangeTarget: Identifiable {
    let id: String
}

// MARK: Settings › Your kitchen › Shopping

/// Country (Norway / Not set), the online shop, and for testers the chains and a line saying the
/// comparison is a test. Country and shop are in the backup file; so are the chains.
struct GrocerySettingsCard: View {
    @ObservedObject var viewModel: NativePantryViewModel
    @ObservedObject var credits: RecipeCredits
    @ObservedObject private var store = SettingsStore.shared

    @State private var showCountry = false
    @State private var showChains = false

    var body: some View {
        let settings = store.settings
        let country = GroceryChains.country(saved: settings.groceryCountryCode, deviceRegion: GroceryChains.deviceRegion)
        let tester = credits.groceryCatalogAvailable
        let shops = country.map { GroceryProviderRegistry.providers(forCountry: $0.code) } ?? []
        let shop = GroceryProviderRegistry.resolveProvider(saved: settings.groceryProviderId, country: country?.code)
        VStack(alignment: .leading, spacing: LarderSpace.s3) {
            HStack(spacing: LarderSpace.s2) {
                LarderIcon(.shoppingCart).foregroundStyle(LarderColor.primary)
                Text(L10n.groceryCardTitle).larderFont(.titleSm).foregroundStyle(LarderColor.onSurface)
                    .accessibilityAddTraits(.isHeader)
            }
            Text(country == nil ? L10n.grocerySettingsDescUnset : (tester ? L10n.grocerySettingsDescTester : L10n.grocerySettingsDesc))
                .larderFont(.bodySm)
                .foregroundStyle(LarderColor.onSurfaceVariant)
                .fixedSize(horizontal: false, vertical: true)
            navRow(
                icon: .globe,
                title: L10n.groceryCountry,
                value: country.map { L10n.groceryCountryName($0.code) } ?? L10n.groceryCountryNone,
                subtitle: nil
            ) { showCountry = true }
            if let country, let shop, shops.count > 1 {
                Text(L10n.groceryOnlineShop).larderFont(.label).foregroundStyle(LarderColor.onSurfaceVariant)
                LarderSegmented(
                    selection: Binding(
                        get: { shop.id },
                        set: { viewModel.setGroceryChoice(countryCode: settings.groceryCountryCode ?? country.code, providerId: $0) }
                    ),
                    options: shops.map(\.id),
                    fill: true
                ) { id in GroceryProviderRegistry.provider(id: id)?.displayName ?? id }
            }
            if country != nil && tester {
                let chains = GroceryChains.shown(ticked: settings.groceryChains, offered: credits.groceryChains)
                navRow(
                    icon: .store,
                    title: L10n.groceryChains,
                    value: nil,
                    subtitle: chains.isEmpty ? L10n.groceryChainsNone : chains.map(GroceryChains.name).joined(separator: ", ")
                ) { showChains = true }
                HStack(alignment: .top, spacing: LarderSpace.s2) {
                    LarderIcon(.info, size: .custom(16))
                    Text(L10n.groceryTestLine).larderFont(.bodySm).fixedSize(horizontal: false, vertical: true)
                }
                .foregroundStyle(LarderColor.onSurfaceVariant)
                .accessibilityElement(children: .combine)
            }
        }
        .task { await credits.refreshForGroceries() }
        .larderSheet(isPresented: $showCountry, fitsContent: true) {
            countrySheet(current: settings.groceryCountryCode == GroceryChains.countryNotSet ? nil : country?.code)
        }
        .larderSheet(isPresented: $showChains) {
            GroceryChainsSheet(
                offered: credits.groceryChains,
                ticked: GroceryChains.shown(ticked: settings.groceryChains, offered: credits.groceryChains),
                onDone: { chains in
                    showChains = false
                    let hidden = (settings.groceryChains ?? []).filter { !credits.groceryChains.contains($0) }
                    viewModel.setGroceryChains(chains + hidden.filter { !chains.contains($0) })
                },
                onCancel: { showChains = false }
            )
        }
    }

    private func navRow(icon: LarderIconName, title: String, value: String?, subtitle: String?, action: @escaping () -> Void) -> some View {
        Button(action: action) {
            HStack(spacing: LarderSpace.s3) {
                LarderIcon(icon)
                VStack(alignment: .leading, spacing: 0) {
                    Text(title).larderFont(.body).foregroundStyle(LarderColor.onSurface)
                    if let subtitle {
                        Text(subtitle).larderFont(.bodySm).foregroundStyle(LarderColor.onSurfaceVariant)
                    }
                }
                .frame(maxWidth: .infinity, alignment: .leading)
                if let value {
                    Text(value).larderFont(.body).fontWeight(.semibold).foregroundStyle(LarderColor.onSurface)
                }
                LarderIcon(.chevronRight)
            }
            .foregroundStyle(LarderColor.onSurfaceVariant)
            .padding(.horizontal, LarderSpace.s3)
            .padding(.vertical, LarderSpace.s2)
            .frame(minHeight: LarderSize.control)
            .background(LarderColor.surfaceContainer, in: RoundedRectangle(cornerRadius: LarderRadius.md))
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .accessibilityElement(children: .combine)
    }

    private func countrySheet(current: String?) -> some View {
        let options: [String?] = GroceryProviderRegistry.countries.map(\.code) + [nil]
        return LarderSheet(L10n.groceryCountry) {
            Text(L10n.groceryCountryBody)
                .larderFont(.bodySm)
                .foregroundStyle(LarderColor.onSurfaceVariant)
                .fixedSize(horizontal: false, vertical: true)
            LarderGroup {
                ForEach(Array(options.enumerated()), id: \.offset) { index, code in
                    Button {
                        showCountry = false
                        viewModel.setGroceryChoice(
                            countryCode: code ?? GroceryChains.countryNotSet,
                            providerId: store.settings.groceryProviderId
                        )
                    } label: {
                        HStack(spacing: LarderSpace.s3) {
                            VStack(alignment: .leading, spacing: 0) {
                                Text(code.map(L10n.groceryCountryName) ?? L10n.groceryCountryNone)
                                    .larderFont(.body).foregroundStyle(LarderColor.onSurface)
                                if code == nil {
                                    Text(L10n.groceryCountryNoneSub).larderFont(.bodySm).foregroundStyle(LarderColor.onSurfaceVariant)
                                }
                            }
                            .frame(maxWidth: .infinity, alignment: .leading)
                            if code == current {
                                LarderIcon(.check).foregroundStyle(LarderColor.primary)
                            }
                        }
                        .padding(.horizontal, LarderSpace.s4)
                        .frame(minHeight: 56)
                        .contentShape(Rectangle())
                    }
                    .buttonStyle(.plain)
                    .accessibilityAddTraits(code == current ? [.isButton, .isSelected] : .isButton)
                    if index < options.count - 1 { LarderDivider() }
                }
            }
        }
    }
}
