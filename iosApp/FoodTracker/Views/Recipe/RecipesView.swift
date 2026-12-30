import SwiftUI

/// The Recipe tab's root, "Recipes" (owner's request 2026-12-05): Create a new recipe, the saved
/// recipes that use food in the pantry ("Cook with what you have", `RecipeLibrary.suggestions`),
/// then every saved recipe and menu ("All recipes"), with a search by name or ingredient
/// (`RecipeLibrary.matches`), the tabs (`SavedList`, Your own among them) and the order new,
/// favourites, the rest. A swipe deletes, with Undo; the leading swipe, the star or the long-press
/// menu marks a favourite; Select deletes several at once with one Undo. With nothing saved the
/// screen is the New recipe choices themselves. On a wide window (`isExpanded`) it is two panes
/// as Home is: Create and the suggestions on the left, All recipes on the right.
struct RecipesView: View {
    @ObservedObject var pantry: NativePantryViewModel
    @ObservedObject var model: RecipeViewModel
    @ObservedObject private var settingsStore = SettingsStore.shared
    @Environment(\.showSnackbar) private var showSnackbar
    @Environment(\.isExpanded) private var isExpanded
    @Environment(\.shellClearance) private var shellClearance
    @Environment(\.dynamicTypeSize) private var dynamicTypeSize
    @State private var isSelecting = false
    /// Pruned to the listed ids wherever it is read (`SavedSelection.pruned`).
    @State private var picked: Set<String> = []
    /// The tab picked; All again once it is no longer shown (`SavedList.shown`).
    @State private var pickedTab: SavedTab = .all
    @State private var query = ""
    @FocusState private var searchFocused: Bool

    private static let searchID = "recipesSearch"

    private var expiringSoonDays: Int { settingsStore.settings.expiringSoonDays }

    var body: some View {
        ScrollViewReader { scroller in
            page
                // The system leaves the field just above the keyboard, with every result behind it.
                // Not at focus: until the keyboard is up a short list can't scroll that far.
                .onReceive(NotificationCenter.default.publisher(for: UIResponder.keyboardDidShowNotification)) { _ in
                    guard searchFocused else { return }
                    withAnimation { scroller.scrollTo(Self.searchID, anchor: .top) }
                }
        }
    }

    @ViewBuilder
    private var page: some View {
        let tabs = model.savedTabs
        let tab = SavedList.shown(pickedTab, tabs: tabs)
        let entries = model.savedRows(tab: tab).filter { RecipeLibrary.matches($0, query: query, title: Self.title($0)) }
        let ids = entries.map(\.id)
        let selected = SavedSelection.pruned(picked, savedIDs: ids)
        let suggestions = isSelecting ? [] : model.suggestions(for: pantry.items, staples: RecipeLibrary.stapleMatchNames(pantry.stapleRows))
        Group {
            if !model.hasSaved {
                emptyPage
            } else if isExpanded {
                twoPanes(tabs: tabs, tab: tab, entries: entries, selected: selected, suggestions: suggestions)
            } else {
                List {
                    if !isSelecting {
                        // The header pads itself.
                        plainRow(inset: 0) { header }
                        plainRow { createButton }
                        if !suggestions.isEmpty { plainRow { suggestionsSection(suggestions, vertical: dynamicTypeSize.isAccessibilitySize) } }
                    }
                    allRecipes(tabs: tabs, tab: tab, entries: entries, selected: selected)
                }
                .larderList()
                .contentMargins(.bottom, isSelecting ? 0 : shellClearance + LarderSpace.s4, for: .scrollContent)
                .clipsBelowStatusBar()
                .scrollDismissesKeyboard(.immediately)
            }
        }
        .frame(maxWidth: .infinity, maxHeight: .infinity)
        .background(LarderColor.background.ignoresSafeArea())
        .toolbar(isSelecting ? .visible : .hidden, for: .navigationBar)
        .navigationTitle(isSelecting ? L10n.selectionCount(selected.count) : L10n.recipesTitle)
        .navigationBarTitleDisplayMode(.inline)
        .toolbar {
            if isSelecting {
                ToolbarItem(placement: .topBarLeading) {
                    let all = SavedSelection.allSelected(selected, savedIDs: ids)
                    Button(all ? L10n.deselectAllButton : L10n.selectAllButton) {
                        withAnimation(.easeInOut(duration: 0.2)) { picked = SavedSelection.toggledAll(selected, savedIDs: ids) }
                    }
                    .tint(LarderColor.primary)
                }
                ToolbarItem(placement: .topBarTrailing) {
                    Button(L10n.exitSelectionButton) { endSelection() }
                        .tint(LarderColor.primary)
                }
            }
        }
        .safeAreaInset(edge: .bottom, spacing: 0) {
            if isSelecting { selectionActions(selected) }
        }
        .onChange(of: tabs) { _, tabs in
            // Its last row deleted: back to All, and an Undo leaves it there.
            if !tabs.contains(pickedTab) { pickedTab = .all }
        }
        .onChange(of: ids) { _, ids in
            // One deleted elsewhere (its own page, an Undo) drops out; none left ends the mode.
            picked = SavedSelection.pruned(picked, savedIDs: ids)
            if ids.isEmpty && isSelecting && query.isEmpty { endSelection() }
        }
        .shellChromeEffect(hideNav: isSelecting)
        #if DEBUG
        .onAppear {
            // `-demoSavedSelect YES`: the list in selection mode with its first row selected.
            if UserDefaults.standard.bool(forKey: "demoSavedSelect"), let first = ids.first {
                isSelecting = true
                picked = [first]
            }
        }
        #endif
    }

    // MARK: Layout

    private var header: some View {
        LedeHeader(L10n.recipesTitle, brand: L10n.appName) {
            RecipeSettingsButton(model: model)
        }
    }

    private var createButton: some View {
        RecipeGoButton(title: L10n.recipesCreate, icon: .plus) { model.showsNewRecipe = true }
            .padding(.bottom, LarderSpace.s2)
    }

    /// Nothing saved: the New recipe choices are the page, under the header.
    private var emptyPage: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: LarderSpace.s4) {
                // It pads itself, so it takes back the page's.
                header.padding(.horizontal, -LarderSpace.s4)
                Text(L10n.recipeNewTitle)
                    .larderFont(.title)
                    .foregroundStyle(LarderColor.onBackground)
                    .accessibilityAddTraits(.isHeader)
                NewRecipeChoices(model: model, onChoose: { _ in })
            }
            .padding(.horizontal, LarderSpace.s4)
            .padding(.bottom, shellClearance + LarderSpace.s4)
            .frame(maxWidth: 640, alignment: .leading)
            .frame(maxWidth: .infinity)
        }
        .clipsBelowStatusBar()
    }

    private func twoPanes(tabs: [SavedTab], tab: SavedTab, entries: [SavedRecipe], selected: Set<String>, suggestions: [RecipeSuggestion<PantryItem>]) -> some View {
        HStack(spacing: 0) {
            ScrollView {
                VStack(alignment: .leading, spacing: LarderSpace.s2) {
                    header
                    createButton.padding(.horizontal, LarderSpace.s4)
                    if !suggestions.isEmpty {
                        suggestionsSection(suggestions, vertical: true).padding(.horizontal, LarderSpace.s4)
                    }
                }
                .padding(.bottom, shellClearance + LarderSpace.s4)
            }
            .clipsBelowStatusBar()
            .frame(width: RecipesLayout.leftPaneWidth)
            Rectangle()
                .fill(LarderColor.outlineVariant)
                .frame(width: 1)
                .ignoresSafeArea()
            List {
                plainRow { Color.clear.frame(height: LarderSpace.s6) }
                allRecipes(tabs: tabs, tab: tab, entries: entries, selected: selected)
            }
            .larderList()
            .contentMargins(.bottom, isSelecting ? 0 : shellClearance + LarderSpace.s4, for: .scrollContent)
            .clipsBelowStatusBar()
            .scrollDismissesKeyboard(.immediately)
            .frame(maxWidth: 760)
            .frame(maxWidth: .infinity)
        }
    }

    // MARK: Cook with what you have

    /// The cards scroll sideways on a phone; at the accessibility sizes, and in the wide layout's
    /// left pane, they stack.
    private func suggestionsSection(_ suggestions: [RecipeSuggestion<PantryItem>], vertical: Bool) -> some View {
        VStack(alignment: .leading, spacing: LarderSpace.s1) {
            SectionHeader(L10n.recipesSuggestTitle)
            Text(L10n.recipesSuggestLine)
                .larderFont(.bodySm)
                .foregroundStyle(LarderColor.onSurfaceVariant)
                .fixedSize(horizontal: false, vertical: true)
                .padding(.horizontal, LarderSpace.s1)
                .padding(.bottom, LarderSpace.s2)
            if vertical {
                VStack(spacing: LarderSpace.s3) {
                    ForEach(suggestions, id: \.entry.id) { suggestionCard($0).frame(maxWidth: .infinity) }
                }
            } else {
                ScrollView(.horizontal, showsIndicators: false) {
                    HStack(alignment: .top, spacing: LarderSpace.s3) {
                        ForEach(suggestions, id: \.entry.id) { suggestionCard($0).frame(width: RecipesLayout.cardWidth) }
                    }
                    .padding(.vertical, LarderSpace.s2)
                    .padding(.horizontal, LarderSpace.s4)
                }
                .padding(.horizontal, -LarderSpace.s4)
                .scrollClipDisabled()
            }
        }
        .padding(.bottom, LarderSpace.s2)
    }

    private func suggestionCard(_ suggestion: RecipeSuggestion<PantryItem>) -> some View {
        let item = suggestion.soonest
        return Button {
            model.path.append(.result(id: suggestion.entry.id))
        } label: {
            LarderCard(style: .elevated) {
                VStack(alignment: .leading, spacing: LarderSpace.s2) {
                    Text(Self.title(suggestion.entry))
                        .larderFont(.titleSm)
                        .foregroundStyle(LarderColor.onSurface)
                        .lineLimit(dynamicTypeSize.isAccessibilitySize ? nil : 2)
                        .fixedSize(horizontal: false, vertical: true)
                        .frame(maxWidth: .infinity, alignment: .leading)
                    Text(L10n.recipesAtHome(suggestion.atHome, of: suggestion.total))
                        .larderFont(.bodySm)
                        .foregroundStyle(LarderColor.onSurfaceVariant)
                        .fixedSize(horizontal: false, vertical: true)
                    StatusChip(
                        status: item.expiryStatus(expiringSoonDays: expiringSoonDays),
                        text: L10n.recipesSoonest(item.name, item.statusLabel(expiringSoonDays: expiringSoonDays))
                    )
                }
            }
        }
        .buttonStyle(.plain)
        .accessibilityElement(children: .combine)
        .accessibilityAddTraits(.isButton)
    }

    // MARK: All recipes

    @ViewBuilder
    private func allRecipes(tabs: [SavedTab], tab: SavedTab, entries: [SavedRecipe], selected: Set<String>) -> some View {
        if !isSelecting {
            plainRow {
                SectionHeader(L10n.recipesAllTitle) {
                    HStack(spacing: LarderSpace.s2) {
                        Text(L10n.recipesSavedCount(model.saved.count))
                            .larderFont(.bodySm)
                            .foregroundStyle(LarderColor.onSurfaceVariant)
                        LarderButton(L10n.recipesSelect, variant: .text) { startSelection(with: nil) }
                            .disabled(entries.isEmpty)
                    }
                }
            }
            plainRow {
                LarderTextField(nil, text: $query, placeholder: L10n.recipesSearch, icon: .search, showsClear: true)
                    .accessibilityLabel(L10n.recipesSearch)
                    .focused($searchFocused)
                    .submitLabel(.search)
            }
            .id(Self.searchID)
        }
        if !tabs.isEmpty { plainRow { tabRow(tabs, shown: tab) } }
        if entries.isEmpty {
            plainRow {
                Text(L10n.recipesNoMatch)
                    .larderFont(.body)
                    .foregroundStyle(LarderColor.onSurfaceVariant)
                    .frame(maxWidth: .infinity, alignment: .center)
                    .padding(.vertical, LarderSpace.s6)
            }
        } else {
            ForEach(Array(entries.enumerated()), id: \.element.id) { index, entry in
                let isSelected = isSelecting && selected.contains(entry.id)
                row(entry, isSelected: isSelected)
                    .larderGroupRow(.init(index: index, count: entries.count), isSelected: isSelected)
                    // Swipe is off while selecting, as on Home.
                    .larderSwipeActions(
                        leading: isSelecting ? [] : [
                            LarderSwipeAction(Self.favouriteLabel(entry), icon: entry.isFavorite ? .star : .starFilled, tint: .primary) {
                                toggleFavourite(entry)
                            },
                        ],
                        trailing: isSelecting ? [] : [
                            LarderSwipeAction(L10n.swipeDelete, icon: .trash2, tint: .destructive) {
                                delete(entry)
                            },
                        ]
                    )
            }
        }
    }

    private func plainRow<Content: View>(inset: CGFloat = LarderSpace.s4, @ViewBuilder content: () -> Content) -> some View {
        content()
            .listRowInsets(EdgeInsets(top: 0, leading: inset, bottom: 0, trailing: inset))
            .listRowSeparator(.hidden)
            .listRowBackground(Color.clear)
    }

    /// All, the meals that have recipes, Your own, Menus: one line of chips that scrolls sideways.
    private func tabRow(_ tabs: [SavedTab], shown: SavedTab) -> some View {
        ScrollView(.horizontal, showsIndicators: false) {
            HStack(spacing: LarderSpace.s2) {
                ForEach(tabs, id: \.self) { tab in
                    LarderChip(L10n.recipeSavedTabName(tab), isSelected: tab == shown) {
                        withAnimation(.easeInOut(duration: 0.2)) { pickedTab = tab }
                    }
                }
            }
            .padding(.vertical, LarderSpace.s2)
        }
        .scrollClipDisabled()
    }

    static func favouriteLabel(_ entry: SavedRecipe) -> String {
        entry.isFavorite ? L10n.recipeFavouriteRemove : L10n.recipeFavouriteAdd
    }

    private func toggleFavourite(_ entry: SavedRecipe) {
        withAnimation(.easeInOut(duration: 0.2)) { model.setFavorite(id: entry.id, !entry.isFavorite) }
    }

    private func row(_ entry: SavedRecipe, isSelected: Bool) -> some View {
        HStack(spacing: 0) {
            rowButton(entry, isSelected: isSelected)
            if !isSelecting {
                // Its own button beside the row's, so a tap on it never opens the recipe.
                LarderIconButton(
                    entry.isFavorite ? .starFilled : .star,
                    label: Self.favouriteLabel(entry),
                    color: entry.isFavorite ? LarderColor.primary : LarderColor.onSurfaceVariant
                ) { toggleFavourite(entry) }
                LarderIcon(.chevronRight)
                    .foregroundStyle(LarderColor.onSurfaceVariant)
                    .padding(.trailing, LarderSpace.s3)
                    .contentShape(Rectangle())
                    .onTapGesture { model.path.append(.result(id: entry.id)) }
                    .accessibilityHidden(true)
            }
        }
        .frame(minHeight: 68)
    }

    private func rowButton(_ entry: SavedRecipe, isSelected: Bool) -> some View {
        let unread = model.isUnread(entry.id)
        return Button {
            if isSelecting {
                withAnimation(.easeInOut(duration: 0.2)) { picked = SavedSelection.toggled(picked, id: entry.id) }
            } else {
                model.path.append(.result(id: entry.id))
            }
        } label: {
            HStack(spacing: LarderSpace.s3) {
                if isSelecting {
                    // The row is what toggles; the tick only shows it.
                    LarderTick(isOn: isSelected, label: Self.title(entry)) {}
                        .allowsHitTesting(false)
                        .accessibilityHidden(true)
                        .padding(.horizontal, -LarderSpace.s2)
                }
                // The person's first photo, else the dish picture (or an import's page photo), cropped
                // square (`RecipePhotos.rowThumbnail`); the others their icon.
                if let thumbnail = entry.rowThumbnail {
                    SavedRecipeThumbnail(id: entry.id, data: thumbnail)
                } else {
                    LarderIcon(entry.kind == .menu ? .calendarRange : entry.recipe?.isOwn == true ? .pencil : entry.recipe?.isImported == true ? .camera : .utensils, size: .large)
                        .foregroundStyle(LarderColor.onSurfaceVariant)
                        .frame(width: 44, height: 44)
                        .background(isSelected ? LarderColor.surface : LarderColor.surfaceContainer, in: RoundedRectangle(cornerRadius: LarderRadius.md))
                }
                VStack(alignment: .leading, spacing: 2) {
                    Text(Self.title(entry))
                        .larderFont(.titleSm)
                        .foregroundStyle(LarderColor.onSurface)
                        .lineLimit(2)
                    Text(Self.supporting(entry))
                        .larderFont(.bodySm)
                        .foregroundStyle(LarderColor.onSurfaceVariant)
                        .lineLimit(1)
                }
                .frame(maxWidth: .infinity, alignment: .leading)
                // Not opened yet (saved while the writing screen was away): a small dot.
                if unread {
                    Circle()
                        .fill(LarderColor.primary)
                        .frame(width: 8, height: 8)
                        .accessibilityLabel(L10n.recipeSavedNew)
                }
                if entry.isFavorite && isSelecting {
                    // The star button is gone while selecting; the row still says it is one.
                    LarderIcon(.starFilled, size: .small)
                        .foregroundStyle(LarderColor.primary)
                        .accessibilityLabel(L10n.recipeSavedFavourite)
                }
            }
            .padding(.vertical, LarderSpace.s2)
            .padding(.leading, LarderSpace.s3)
            .padding(.trailing, isSelecting ? LarderSpace.s3 : 0)
            .frame(minHeight: 68)
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        // VoiceOver says "Selected" on a selected row, as in the system's own lists.
        .accessibilityAddTraits(isSelected ? .isSelected : [])
        // Swipe has a visible equivalent for VoiceOver users.
        .accessibilityAction(named: L10n.swipeDelete) { if !isSelecting { delete(entry) } }
        .accessibilityAction(named: Self.favouriteLabel(entry)) { if !isSelecting { toggleFavourite(entry) } }
        // A long press offers Select, the way in besides the toolbar's button, and the favourite.
        .contextMenu {
            if !isSelecting {
                Button(Self.favouriteLabel(entry), systemImage: entry.isFavorite ? "star.slash" : "star") { toggleFavourite(entry) }
                Button(L10n.selectItemsButton, systemImage: "checkmark.circle") { startSelection(with: entry.id) }
            }
        }
    }

    /// Delete for what is selected, at the bottom in thumb reach as on Home; off with nothing selected.
    private func selectionActions(_ selected: Set<String>) -> some View {
        VStack(spacing: 0) {
            LarderDivider()
            LarderButton(L10n.swipeDelete, icon: .trash2, variant: .dangerText, fullWidth: true) {
                deleteSelected(selected)
            }
            .disabled(selected.isEmpty)
            .padding(.vertical, LarderSpace.s3)
            .padding(.horizontal, LarderSpace.s4)
        }
        .background(LarderColor.surface.ignoresSafeArea(edges: .bottom))
    }

    private func startSelection(with id: String?) {
        withAnimation(.easeInOut(duration: 0.2)) {
            isSelecting = true
            picked = id.map { [$0] } ?? []
        }
    }

    private func endSelection() {
        withAnimation(.easeInOut(duration: 0.2)) {
            isSelecting = false
            picked = []
        }
    }

    private func delete(_ entry: SavedRecipe) {
        guard let removed = model.deleteSaved(id: entry.id) else { return }
        showSnackbar(L10n.recipeSavedDeleted) { model.restoreSaved(removed) }
    }

    /// One store call and one Undo for all of them, as single delete has one.
    private func deleteSelected(_ selected: Set<String>) {
        let removed = model.deleteSaved(ids: selected)
        endSelection()
        guard !removed.isEmpty else { return }
        showSnackbar(L10n.recipeSavedDeletedCount(removed.count)) { model.restoreSaved(removed) }
    }

    static func title(_ entry: SavedRecipe) -> String {
        switch entry.content {
        case .recipe(let recipe): return recipe.title
        case .menu(let menu): return L10n.recipeMenuHeading(days: menu.days.count)
        }
    }

    /// "Today · 15 min · Written on this iPhone", "Today · 9 dishes", "Today · Your own": only the
    /// phone's model's recipes say where they were written, and own recipes that they are.
    static func supporting(_ entry: SavedRecipe, now: Date = Date(), calendar: Calendar = .current) -> String {
        var parts = [day(entry.createdAt, now: now, calendar: calendar)]
        switch entry.content {
        case .recipe(let recipe):
            if recipe.minutes > 0 { parts.append(L10n.recipeMinutes(recipe.minutes)) }
        case .menu(let menu):
            parts.append(L10n.recipeDishes(menu.days.reduce(0) { $0 + $1.courses.count }))
        }
        if entry.source == .device { parts.append(L10n.recipeSavedFromPhone) }
        // The person's own: said in its details, never another source.
        if entry.source == .own { parts.append(L10n.ownRecipeLabel) }
        if entry.source == .imported { parts.append(L10n.importSavedLabel) }
        return parts.joined(separator: " · ")
    }

    static func day(_ date: Date, now: Date, calendar: Calendar) -> String {
        if calendar.isDate(date, inSameDayAs: now) { return L10n.recipeSavedToday }
        if let yesterday = calendar.date(byAdding: .day, value: -1, to: now),
           calendar.isDate(date, inSameDayAs: yesterday) {
            return L10n.recipeSavedYesterday
        }
        let formatter = DateFormatter()
        formatter.calendar = calendar
        let sameYear = calendar.component(.year, from: date) == calendar.component(.year, from: now)
        formatter.setLocalizedDateFormatFromTemplate(sameYear ? "dMMM" : "dMMMy")
        return formatter.string(from: date)
    }
}

enum RecipesLayout {
    /// The wide layout's left pane, as Home's list pane.
    static let leftPaneWidth: CGFloat = 380
    /// A suggestion card on a phone: most of a narrow screen, so the next one peeks in.
    static let cardWidth: CGFloat = 248
}

/// Recipe settings, with a dot while the taste profile has questions not yet been through: on
/// the Recipes screen and the form's header alike.
struct RecipeSettingsButton: View {
    @ObservedObject var model: RecipeViewModel

    var body: some View {
        let isNew = model.hasNewTasteQuestions
        LarderIconButton(
            .slidersHorizontal,
            label: isNew ? "\(L10n.recipeSettingsButton), \(L10n.tasteSettingsBadge)" : L10n.recipeSettingsButton
        ) { model.path.append(.settings) }
            .overlay(alignment: .topTrailing) {
                if isNew {
                    // Centred where a count badge's corner would be.
                    LarderBadge.dot
                        .padding(.top, 9 - 2)
                        .padding(.trailing, 7 - 2)
                        .allowsHitTesting(false)
                        .accessibilityHidden(true)
                }
            }
    }
}

/// What "New recipe" offers, as card rows (an icon tile, a title, one line, a chevron): Cook
/// from my pantry (the form), Describe what you want, Write down my own (free). In the sheet that
/// Create a new recipe opens, and as the Recipes screen itself while nothing is saved.
/// `onChoose` runs before the screen is opened (the sheet closes then).
struct NewRecipeChoices: View {
    @ObservedObject var model: RecipeViewModel
    let onChoose: (RecipeDestination) -> Void

    @Environment(\.dynamicTypeSize) private var dynamicTypeSize
    @State private var width: CGFloat = 400

    /// The tiles go at very large text, and at large text on a narrow screen, as "Other ways".
    private var showsTiles: Bool {
        if dynamicTypeSize >= .accessibility1 { return false }
        if dynamicTypeSize >= .xxxLarge && width < 360 { return false }
        return true
    }

    var body: some View {
        LarderGroup {
            RecipeWayRow(L10n.recipeNewPantry, icon: .chefHat, supporting: L10n.recipeNewPantryDescription, chevron: true, showsTile: showsTiles) {
                open(.create)
            }
            RecipeWayRow(L10n.recipeNewWish, icon: .sparkles, supporting: L10n.recipeNewWishDescription, chevron: true, showsTile: showsTiles) {
                open(.wish)
            }
            RecipeWayRow(L10n.recipeNewOwn, icon: .pencil, free: L10n.recipeCostFree, supporting: L10n.recipeNewOwnDescription, chevron: true, showsTile: showsTiles) {
                open(.ownRecipe(id: nil))
            }
            // Import from photos, where some reader is here: as free with no spark packs here.
            switch model.importEntry {
            case .hidden:
                EmptyView()
            case .server:
                RecipeWayRow(L10n.importNewTitle, icon: .camera, supporting: L10n.importNewBody, chevron: true, showsTile: showsTiles) {
                    onChoose(.importReview)
                    model.openImport()
                }
            case .deviceOnly:
                RecipeWayRow(L10n.importNewTitle, icon: .camera, free: L10n.recipeCostFree, supporting: L10n.importNewBodyDevice, chevron: true, showsTile: showsTiles) {
                    onChoose(.importReview)
                    model.openImport()
                }
            }
        }
        .onGeometryChange(for: CGFloat.self) { $0.size.width } action: { width = $0 }
    }

    private func open(_ destination: RecipeDestination) {
        onChoose(destination)
        model.path.append(destination)
    }
}

/// The sheet Create a new recipe opens: the choices, closed as one is opened.
struct NewRecipeSheet: View {
    @ObservedObject var model: RecipeViewModel

    var body: some View {
        LarderSheet(L10n.recipeNewTitle) {
            NewRecipeChoices(model: model) { _ in model.showsNewRecipe = false }
        }
    }
}

/// A Saved row's picture: the stored square thumbnail (`RecipePictureThumbnail`, 240 px, a few KB),
/// decoded off the main actor and kept in a small cache, so scrolling the list never decodes a
/// JPEG on the main thread and a row scrolled back shows at once. While it is read, the tile's
/// plain surface of the same size, so nothing moves.
private struct SavedRecipeThumbnail: View {
    let id: String
    let data: Data

    @State private var image: UIImage?

    private static let cache: NSCache<NSString, UIImage> = {
        let cache = NSCache<NSString, UIImage>()
        cache.countLimit = 200
        return cache
    }()

    private var key: NSString { "\(id)#\(data.count)" as NSString }

    var body: some View {
        RoundedRectangle(cornerRadius: LarderRadius.md)
            .fill(LarderColor.surfaceContainer)
            .frame(width: 44, height: 44)
            .overlay {
                if let shown = image ?? Self.cache.object(forKey: key) {
                    Image(uiImage: shown)
                        .resizable()
                        .scaledToFill()
                }
            }
            .clipShape(RoundedRectangle(cornerRadius: LarderRadius.md))
            .accessibilityHidden(true)
            .task(id: key) {
                if let cached = Self.cache.object(forKey: key) {
                    image = cached
                    return
                }
                let data = data
                let decoded = await Task.detached(priority: .userInitiated) {
                    UIImage(data: data)?.preparingForDisplay()
                }.value
                guard let decoded, !Task.isCancelled else { return }
                Self.cache.setObject(decoded, forKey: key)
                image = decoded
            }
    }
}
