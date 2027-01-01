import SwiftUI

/// One recipe, read on a counter at arm's length: large type, numbered steps. It is saved as
/// soon as it arrives, so there is no Save button; Share sends it as text. A saved menu opens
/// as its three days instead, and `dish` one recipe of it.
struct RecipeResultView: View {
    /// Nil when the entry was deleted while this screen was on the stack.
    let entry: SavedRecipe?
    var dish: (day: Int, course: Int)? = nil
    /// The tab's model, for the pictures kept with the entry, the lines it arrived with and the
    /// report action; nil in previews.
    var model: RecipeViewModel? = nil
    var onOpenDish: (Int, Int) -> Void = { _, _ in }

    @State private var sharing = false
    /// The entry's picture bytes once read (off the main actor); nil until then.
    @State private var pictures: SavedRecipePictures?
    @Environment(\.recipeShopping) private var shopping

    /// Shown right after it was written (or a preview): the warning it was written with. Opened
    /// later, the past-date warning is worked out live from the pantry (`withLivePastDate`).
    private var justWritten: Bool { model == nil || (entry != nil && model?.justArrivedId == entry?.id) }

    /// It arrived, but was asked for before the last changes.
    private var beforeChanges: Bool { entry.map { model?.beforeChanges.contains($0.id) == true } ?? false }

    private func shown(_ recipe: Recipe) -> Recipe {
        recipe.withShownPastDate(justWritten: justWritten, shopping.homeItems, staples: shopping.stapleNames)
    }

    private func shown(_ menu: RecipeMenu) -> RecipeMenu {
        justWritten ? menu : menu.withLivePastDate(shopping.homeItems, staples: shopping.stapleNames)
    }

    var body: some View {
        Group {
            switch entry?.content {
            case .recipe(let stored)? where stored.isOwn:
                OwnRecipeResult(entry: entry!, recipe: shown(stored), model: model)
                    .recipeCast(owner: entry!.id, recipe: shown(stored), importPhoto: entry?.thumbnail ?? ownPhoto)
            case .recipe(let stored)?:
                let recipe = shown(stored)
                RecipeDocument(
                    recipe: recipe,
                    pictures: pictures,
                    notice: entry.flatMap { model?.pictureNotices[$0.id] },
                    beforeChanges: beforeChanges,
                    foot: reportFoot(isMenu: false),
                    importNotes: recipe.isImported ? AnyView(RecipeImportedNotes(recipe: recipe, thumbnail: entry?.thumbnail, justWritten: justWritten)) : nil,
                    photos: photosSection
                )
                .task(id: entry?.id) {
                    guard recipe.hasPictures, let id = entry?.id, let model else { return }
                    pictures = await model.pictures(for: id)
                }
                .recipeCast(owner: entry?.id ?? "", recipe: recipe, pictures: pictures, importPhoto: (recipe.isImported ? entry?.thumbnail : nil) ?? ownPhoto)
                    .toolbar {
                        ToolbarItem(placement: .primaryAction) {
                            LarderIconButton(.share2, label: L10n.recipeShareRecipe, color: LarderColor.primary) {
                                sharing = true
                            }
                        }
                        favouriteItem
                        // An imported recipe is the person's: Edit makes it their own (Android: the pencil on `isPersons`).
                        if stored.isImported, let model, let id = entry?.id {
                            ToolbarItem(placement: .primaryAction) {
                                LarderIconButton(.pencil, label: L10n.ownRecipeEdit, color: LarderColor.primary) {
                                    model.path.append(.ownRecipe(id: id))
                                }
                            }
                        }
                    }
                    .sheet(isPresented: $sharing) {
                        ActivityView(activityItems: [RecipePromptBuilder.plainText(recipe)])
                    }
                    .navigationTitle(L10n.recipeResultTitle)
            case .menu(let stored)?:
                let menu = shown(stored)
                if let dish, let course = Self.course(in: menu, day: dish.day, course: dish.course) {
                    RecipeDishView(recipe: course, date: menu.days[dish.day].date, menuDays: menu.days.count, foot: reportFoot(isMenu: false))
                        .recipeCast(owner: "\(entry?.id ?? "")/\(dish.day)/\(dish.course)", recipe: course.recipe)
                } else {
                    RecipeMenuView(menu: menu, onOpenDish: onOpenDish, beforeChanges: beforeChanges, foot: reportFoot(isMenu: true))
                        .toolbar { favouriteItem }
                        .navigationTitle(L10n.recipeMenuResultTitle)
                }
            case nil:
                EmptyState(.clear, title: L10n.recipeSavedEmptyTitle, message: L10n.recipeNotFound)
                    .navigationTitle(L10n.recipeResultTitle)
            }
        }
        .frame(maxWidth: .infinity, maxHeight: .infinity)
        .background(LarderColor.background.ignoresSafeArea())
        .navigationBarTitleDisplayMode(.inline)
        .shellChromeEffect(hideNav: true)
    }

    /// The star beside Share on a saved recipe's or menu's page (not a menu's single dish).
    @ToolbarContentBuilder
    private var favouriteItem: some ToolbarContent {
        if let model, let id = entry?.id {
            ToolbarItem(placement: .primaryAction) {
                RecipeFavouriteButton(model: model, id: id)
            }
        }
    }

    /// The person's first own photo, which stands in on the big screen when the recipe has no other
    /// picture (no AI dish picture, no imported page photo); uncaptioned, as theirs. The full photo
    /// once the section has read it, its row thumbnail until then.
    private var ownPhoto: Data? {
        guard let entry, RecipePhotos.offered(entry) else { return nil }
        return model?.recipePhotos[entry.id]?.first?.data ?? entry.photoThumbnail
    }

    /// "Your photos" on a saved single recipe (`RecipePhotos.offered`); none in previews.
    private var photosSection: AnyView? {
        guard let model, let entry, RecipePhotos.offered(entry) else { return nil }
        // "Your note" (RecipeNoteViews.swift) first, then the photos: both the person's, on the device.
        return AnyView(VStack(alignment: .leading, spacing: 0) {
            RecipeNoteSection(model: model, id: entry.id)
            RecipePhotosSection(model: model, id: entry.id)
        })
    }

    /// "Report this recipe / menu" at the very end, where it applies (`RecipeViewModel.reportFoot`).
    private func reportFoot(isMenu: Bool) -> AnyView? {
        guard let model, let entry else { return nil }
        return AnyView(RecipeReportFootHost(model: model, entry: entry, isMenu: isMenu))
    }

    static func course(in menu: RecipeMenu, day: Int, course: Int) -> RecipeMenuCourse? {
        guard menu.days.indices.contains(day), menu.days[day].courses.indices.contains(course) else { return nil }
        return menu.days[day].courses[course]
    }
}

/// A saved recipe's or menu's favourite star, following the saved row as it changes.
struct RecipeFavouriteButton: View {
    @ObservedObject var model: RecipeViewModel
    let id: String

    var body: some View {
        if let entry = model.savedRecipe(id: id) {
            LarderIconButton(
                entry.isFavorite ? .starFilled : .star,
                label: RecipesView.favouriteLabel(entry),
                color: LarderColor.primary
            ) {
                withAnimation(.easeInOut(duration: 0.2)) { model.setFavorite(id: id, !entry.isFavorite) }
            }
        }
    }
}

/// The recipe itself. Titles wrap, never cut; amounts keep a fixed column so names line up.
struct RecipeDocument: View {
    let recipe: Recipe
    /// The line at the end, in place of where the recipe was written.
    var footer: String? = nil
    /// The bytes of the pictures the recipe was saved with (`Recipe.picture` / `stepPictures`
    /// say which); nil while they are read, when a plain surface holds their place.
    var pictures: SavedRecipePictures? = nil
    /// The quiet lines of a result that has just arrived with fewer pictures than asked.
    var notice: RecipePictureNotice? = nil
    /// The quiet line of a result that was asked for before the person's last changes.
    var beforeChanges = false
    /// "Report this recipe" at the very end, after the method and tips.
    var foot: AnyView? = nil
    /// Above the title: "Check the result"'s callout.
    var header: AnyView? = nil
    /// An imported recipe's photo and lines, after its facts (`RecipeImportedNotes`).
    var importNotes: AnyView? = nil
    /// "Your photos" (`RecipePhotosSection`): after the method and the tip, before the source line
    /// and "Report this recipe".
    var photos: AnyView? = nil

    @Environment(\.recipeShopping) private var shopping
    @Environment(\.recipeCast) private var cast

    /// An own recipe's ingredients are marked from the pantry as it is now (`RecipeLibrary`),
    /// staples and water never; other recipes keep the marks they were written with.
    private var shown: Recipe { OwnRecipeMarks.marked(recipe, pantryNames: shopping.pantryNames, staples: shopping.stapleNames) }

    @ScaledMetric(relativeTo: .body) private var amountWidth: CGFloat = 72
    @ScaledMetric(relativeTo: .body) private var stepNumberSide: CGFloat = 28
    @Environment(\.dynamicTypeSize) private var dynamicTypeSize

    var body: some View {
        let recipe = shown
        return ScrollView {
            VStack(alignment: .leading, spacing: 0) {
                if let header { header.padding(.bottom, LarderSpace.s4) }
                // The dish picture opens the recipe, its caption always under it.
                if recipe.picture != nil {
                    RecipePictureFrame(data: pictures?.dish, label: L10n.recipeImageDescription(recipe.title))
                    RecipePictureLine(L10n.recipeImageCaption)
                        .padding(.top, LarderSpace.s2)
                        .padding(.bottom, LarderSpace.s4)
                }
                Text(recipe.title)
                    .larderFont(.headline)
                    .foregroundStyle(LarderColor.onBackground)
                    .fixedSize(horizontal: false, vertical: true)
                    .accessibilityAddTraits(.isHeader)
                    .padding(.bottom, LarderSpace.s2)
                if !recipe.summary.isEmpty {
                    Text(recipe.summary)
                        .larderFont(.body)
                        .foregroundStyle(LarderColor.onSurfaceVariant)
                        .fixedSize(horizontal: false, vertical: true)
                        .padding(.bottom, LarderSpace.s3)
                }
                facts
                RecipeCastButton().padding(.top, LarderSpace.s4)
                if let importNotes { importNotes.padding(.top, LarderSpace.s3) }
                if beforeChanges {
                    RecipePictureLine(L10n.recipeBeforeChanges)
                        .padding(.top, LarderSpace.s2)
                }
                if notice?.dishFailed == true {
                    RecipePictureLine(L10n.recipeImageFailed)
                        .padding(.top, LarderSpace.s2)
                }
                // Above the ingredients, never in a footer: seen as the recipe opens.
                if let warning = L10n.recipePastDateWarning(recipe.pastDate) {
                    LarderCallout(.error, icon: .triangleAlert, message: warning)
                        .padding(.top, LarderSpace.s3)
                }

                SectionHeader(L10n.recipeIngredientsTitle) {
                    if recipe.isPersons {
                        let stand = OwnRecipeMarks.atHome(recipe, pantryNames: shopping.pantryNames, staples: shopping.stapleNames)
                        if stand.total > 0 {
                            Text(L10n.recipesAtHome(stand.atHome, of: stand.total))
                                .larderFont(.bodySm)
                                .foregroundStyle(LarderColor.onSurfaceVariant)
                        }
                    }
                }
                .padding(.top, LarderSpace.s2)
                LarderGroup {
                    ForEach(Array(recipe.ingredients.enumerated()), id: \.offset) { _, ingredient in
                        ingredientRow(ingredient)
                    }
                }
                // True for staples and extras alike, so no row is labelled wrongly; not needed when
                // every such row says it is one of the person's staples.
                // An import's ingredients are marked live; the line only once one of them is at home.
                if !recipe.isOwn, !recipe.isImported || recipe.ingredients.contains(where: { $0.fromPantry }),
                   recipe.ingredients.contains(where: { !$0.fromPantry && $0.stapleName == nil }) {
                    Text(L10n.recipeNotFromPantryHint)
                        .larderFont(.caption)
                        .foregroundStyle(LarderColor.onSurfaceVariant)
                        .fixedSize(horizontal: false, vertical: true)
                        .padding(.top, LarderSpace.s2)
                }
                RecipeShoppingButton(recipes: [recipe])
                    .padding(.top, LarderSpace.s3)

                SectionHeader(L10n.recipeMethodTitle)
                    .padding(.top, LarderSpace.s2)
                // One caption for every step picture, never one per picture.
                if !recipe.stepPictures.isEmpty {
                    RecipePictureLine(L10n.recipeImageStepsCaption)
                        .padding(.bottom, LarderSpace.s2)
                }
                if notice?.stepsFailed == true {
                    RecipePictureLine(L10n.recipeImageStepsFailed)
                        .padding(.bottom, LarderSpace.s2)
                }
                VStack(alignment: .leading, spacing: LarderSpace.s4) {
                    ForEach(Array(recipe.steps.enumerated()), id: \.offset) { index, step in
                        stepRow(number: index + 1, text: step, hasPicture: recipe.stepPictures.contains { $0.step == index }, picture: pictures?.steps[index])
                    }
                }

                if let tip = recipe.tip, !tip.isEmpty {
                    LarderCallout(.info, icon: .lightbulb, title: L10n.recipeTipTitle, message: tip)
                        .padding(.top, LarderSpace.s4)
                }

                if let photos { photos }

                // A dish says which menu it is part of; a recipe from the phone's model, under its
                // chip, that nothing was sent. A server-written recipe has no source line.
                if let line = footer ?? (recipe.source == .device || (recipe.isImported && recipe.imported?.onDevice == true) ? L10n.recipeSourceDevice : nil) {
                    HStack(alignment: .top, spacing: LarderSpace.s2) {
                        LarderIcon(footer == nil ? .smartphone : .utensils, size: .custom(16))
                        Text(line)
                            .larderFont(.caption)
                            .fixedSize(horizontal: false, vertical: true)
                    }
                    .foregroundStyle(LarderColor.onSurfaceVariant)
                    .padding(.top, LarderSpace.s6)
                }
                if let foot { foot }
            }
            .padding(.horizontal, LarderSpace.s4)
            .padding(.top, LarderSpace.s2)
            .padding(.bottom, LarderSpace.s8)
            .frame(maxWidth: 640, alignment: .leading)
            .frame(maxWidth: .infinity)
        }
        .defaultScrollAnchor(Self.opensAt)
    }

    /// `-demoRecipeResultAt middle|end` (Debug): the result opens scrolled there, for layout
    /// checks of the step pictures and the report foot.
    static var opensAt: UnitPoint {
        #if DEBUG
        switch UserDefaults.standard.string(forKey: "demoRecipeResultAt") {
        case "middle": return .center
        case "end": return .bottom
        default: return .top
        }
        #else
        return .top
        #endif
    }

    private var facts: some View {
        FlowLayout(spacing: LarderSpace.s2, rowSpacing: LarderSpace.s2) {
            if recipe.isOwn { fact(.pencil, L10n.ownRecipeLabel) }
            if recipe.isImported, let imported = recipe.imported, imported.photos > 0 { fact(.camera, L10n.importFactPhotos(imported.photos)) }
            if recipe.minutes > 0 { fact(.timer, L10n.recipeMinutes(recipe.minutes)) }
            if recipe.servings > 0 { fact(.users, L10n.recipeServings(recipe.servings)) }
            // An own recipe's difficulty isn't the person's to have chosen, nor is one the phone
            // copied off photos: not shown.
            if !recipe.isOwn, !(recipe.isImported && recipe.imported?.onDevice == true) { fact(.gauge, L10n.recipeDifficultyName(recipe.difficulty)) }
            // Never mistaken for one from our server: the phone's model is the weaker writer.
            if recipe.source == .device, footer == nil { fact(.smartphone, L10n.recipeSavedFromPhone) }
            if recipe.isImported, recipe.imported?.onDevice == true { fact(.smartphone, L10n.recipeSavedFromPhone) }
            if recipe.isImported, let language = recipe.imported?.translatedFrom { fact(.languages, L10n.importFactTranslated(L10n.importLanguageName(language))) }
            // Changed with the person's note by the device's model (`RecipeNotes`).
            if recipe.adjustedOnDevice { fact(.sparkles, L10n.recipeNoteAdjustedFact) }
        }
    }

    private func fact(_ icon: LarderIconName, _ text: String) -> some View {
        HStack(spacing: LarderSpace.s1) {
            LarderIcon(icon, size: .custom(16))
            Text(text).larderFont(.label)
        }
        .foregroundStyle(LarderColor.onSurfaceVariant)
        .padding(.vertical, LarderSpace.s1)
        .padding(.horizontal, LarderSpace.s2)
        .background(LarderColor.surfaceContainer, in: RoundedRectangle(cornerRadius: LarderRadius.sm))
        .accessibilityElement(children: .combine)
    }

    /// An amount that can be shown in other units makes the row a button for them
    /// (IngredientUnitsView.swift), its amount drawn as a link.
    private func ingredientRow(_ ingredient: RecipeIngredient) -> some View {
        IngredientUnitsButton(ingredient: ingredient) { link in
            ingredientRowContent(ingredient, link: link)
        }
    }

    private func ingredientRowContent(_ ingredient: RecipeIngredient, link: Bool) -> some View {
        // At accessibility sizes the chip goes under the name: beside it, the amount column, the
        // name and the chip are wider than a phone and the whole recipe would scroll sideways.
        let stacked = dynamicTypeSize.isAccessibilitySize
        return HStack(alignment: .firstTextBaseline, spacing: LarderSpace.s3) {
            Text(ingredient.amount)
                .larderFont(.label)
                .monospacedDigit()
                .underline(link)
                .foregroundStyle(link ? LarderColor.primary : LarderColor.onSurfaceVariant)
                .frame(width: stacked ? amountWidth * 0.75 : amountWidth, alignment: .leading)
                .fixedSize(horizontal: false, vertical: true)
            if stacked {
                VStack(alignment: .leading, spacing: LarderSpace.s1) {
                    ingredientName(ingredient)
                    ingredientChip(ingredient)
                }
                .frame(maxWidth: .infinity, alignment: .leading)
            } else {
                ingredientName(ingredient)
                ingredientChip(ingredient)
            }
        }
        .padding(.vertical, LarderSpace.s3)
        .padding(.horizontal, LarderSpace.s4)
        .accessibilityElement(children: .combine)
    }

    private func ingredientName(_ ingredient: RecipeIngredient) -> some View {
        Text(ingredient.name)
            .larderFont(.body)
            .foregroundStyle(LarderColor.onSurface)
            .fixedSize(horizontal: false, vertical: true)
            .frame(maxWidth: .infinity, alignment: .leading)
    }

    @ViewBuilder
    private func ingredientChip(_ ingredient: RecipeIngredient) -> some View {
        if ingredient.fromPantry {
            HStack(spacing: 2) {
                LarderIcon(.check, size: .custom(14))
                Text(L10n.recipeInYourPantry).larderFont(.caption)
            }
            .foregroundStyle(LarderColor.onSuccessContainer)
            .padding(.vertical, 1)
            .padding(.leading, LarderSpace.s1)
            .padding(.trailing, LarderSpace.s2)
            .background(LarderColor.successContainer, in: RoundedRectangle(cornerRadius: LarderRadius.sm))
            .fixedSize(horizontal: !dynamicTypeSize.isAccessibilitySize, vertical: true)
        } else if ingredient.stapleName != nil {
            // One of the person's staples: the same shape, neutral.
            HStack(spacing: 2) {
                LarderIcon(.wheat, size: .custom(14))
                Text(L10n.recipeYourStaple).larderFont(.caption)
            }
            .foregroundStyle(LarderColor.onSurfaceVariant)
            .padding(.vertical, 1)
            .padding(.leading, LarderSpace.s1)
            .padding(.trailing, LarderSpace.s2)
            .background(LarderColor.surfaceContainerHigh, in: RoundedRectangle(cornerRadius: LarderRadius.sm))
            .fixedSize(horizontal: !dynamicTypeSize.isAccessibilitySize, vertical: true)
        }
    }

    /// A step, and its picture under its text at the text's width (past the step number) when it has one.
    private func stepRow(number: Int, text: String, hasPicture: Bool = false, picture: Data? = nil) -> some View {
        HStack(alignment: .top, spacing: LarderSpace.s3) {
            Text("\(number)")
                .larderFont(.label)
                .monospacedDigit()
                .foregroundStyle(LarderColor.onPrimaryContainer)
                .frame(width: stepNumberSide, height: stepNumberSide)
                .background(LarderColor.primaryContainer, in: Circle())
                .accessibilityHidden(hasPicture)
            VStack(alignment: .leading, spacing: LarderSpace.s3) {
                Text(text)
                    .larderFont(.body)
                    .foregroundStyle(LarderColor.onSurface)
                    .fixedSize(horizontal: false, vertical: true)
                    .frame(maxWidth: .infinity, alignment: .leading)
                    .padding(.top, 2)
                    .accessibilityLabel(hasPicture ? "\(number). \(text)" : text)
                if hasPicture {
                    RecipePictureFrame(data: picture, label: L10n.recipeImageStepDescription(number))
                }
            }
        }
        .accessibilityElement(children: hasPicture ? .contain : .combine)
        // The step on the big screen, framed around it so the page doesn't move.
        .background {
            if cast.page == number {
                RoundedRectangle(cornerRadius: LarderRadius.md)
                    .fill(LarderColor.surfaceContainerHigh)
                    .overlay(RoundedRectangle(cornerRadius: LarderRadius.md).strokeBorder(LarderColor.primary, lineWidth: 2))
                    .padding(-LarderSpace.s2)
            }
        }
        .accessibilityValue(cast.page == number ? L10n.recipeCastShowing : "")
    }
}

#Preview("Recipe, from the phone") {
    NavigationStack {
        RecipeResultView(entry: SavedRecipe(content: .recipe(Recipe(
            title: "Slow-roasted salmon with spinach, yoghurt and sourdough crumb",
            summary: "A longer cook for a weekend, using the salmon before Saturday.",
            minutes: 70,
            servings: 4,
            difficulty: .ambitious,
            ingredients: [
                RecipeIngredient(amount: "2", name: "Salmon fillet", fromPantry: true),
                RecipeIngredient(amount: "4 slices", name: "Sourdough bread, blitzed to coarse crumbs", fromPantry: true),
                RecipeIngredient(amount: "", name: "Flaky salt", fromPantry: false),
            ],
            steps: ["Heat the oven to 120°C.", "Toast the crumbs with the oil until deep gold."],
            tip: "Low oven temperatures vary.",
            source: .device
        ))))
    }
}

// MARK: Add to shopping list

/// What a result screen needs to offer "Add to shopping list": the shopping list's names now, and
/// how to add some (returning how many were added). Handed down by `RecipeView`; without it
/// (previews) nothing is offered. Android: `RecipeShoppingActions`.
struct RecipeShoppingContext {
    var listedNames: [String] = []
    /// The pantry's names and the person's staples' shown names now: an own recipe's "at home"
    /// marks (`OwnRecipeMarks`).
    var pantryNames: [String] = []
    /// Every name the person's staples answer to (`RecipeLibrary.stapleMatchNames`).
    var stapleNames: [String] = []
    /// The pantry with each item's days left: a saved recipe's live past-date warning.
    var homeItems: [RecipeLibrary.HomeItem] = []
    /// The person's staples not on the list (`Staples.currentKeys`): never offered.
    var stapleKeys: Set<String> = []
    var add: (([String]) -> Int)? = nil
    var openShoppingList: () -> Void = {}
}

private struct RecipeShoppingKey: EnvironmentKey {
    static let defaultValue = RecipeShoppingContext()
}

extension EnvironmentValues {
    var recipeShopping: RecipeShoppingContext {
        get { self[RecipeShoppingKey.self] }
        set { self[RecipeShoppingKey.self] = newValue }
    }
}

/// "Add to shopping list" under a recipe's ingredients, or under a menu's title for every day of
/// it: shown only when `recipes` has an ingredient the cook doesn't have that isn't on the list
/// already. Opens the sheet; nothing
/// opens by itself.
struct RecipeShoppingButton: View {
    let recipes: [Recipe]

    @Environment(\.recipeShopping) private var shopping
    @Environment(\.showSnackbar) private var showSnackbar
    @State private var candidates: [ShoppingCandidate]?

    var body: some View {
        // Hidden when nothing can be added (nothing to buy, or every row on the list already);
        // `listedNames` is the live list, so it comes back when the list changes.
        if shopping.add != nil, RecipeShopping.hasSomethingToAdd(RecipeShopping.candidates(recipes, listedNames: shopping.listedNames, stapleKeys: shopping.stapleKeys)) {
            LarderButton(L10n.recipeShoppingAdd, icon: .listPlus, variant: .outline, fullWidth: true) {
                candidates = RecipeShopping.candidates(recipes, listedNames: shopping.listedNames, stapleKeys: shopping.stapleKeys)
            }
            .larderSheet(isPresented: Binding(get: { candidates != nil }, set: { if !$0 { candidates = nil } }), fitsContent: true) {
                if let candidates {
                    RecipeShoppingSheet(candidates: candidates) { names in
                        self.candidates = nil
                        guard let add = shopping.add else { return }
                        let added = add(names)
                        let open = shopping.openShoppingList
                        showSnackbar(L10n.recipeShoppingAdded(added), actionTitle: L10n.navShopping) { open() }
                    } onCancel: {
                        self.candidates = nil
                    }
                }
            }
        }
    }
}

/// The ingredients to buy, every one ticked at first (the owner's rule) except those already on
/// the list, which are shown but can't be ticked. The confirm button counts the ticks.
struct RecipeShoppingSheet: View {
    let candidates: [ShoppingCandidate]
    let onAdd: ([String]) -> Void
    let onCancel: () -> Void

    @State private var ticked: Set<String>

    init(candidates: [ShoppingCandidate], onAdd: @escaping ([String]) -> Void, onCancel: @escaping () -> Void) {
        self.candidates = candidates
        self.onAdd = onAdd
        self.onCancel = onCancel
        _ticked = State(initialValue: RecipeShopping.defaultSelection(candidates))
    }

    var body: some View {
        LarderSheet(L10n.recipeShoppingTitle(candidates.filter { !$0.alreadyListed }.count)) {
            Text(L10n.recipeShoppingMessage)
                .larderFont(.body)
                .foregroundStyle(LarderColor.onSurfaceVariant)
                .fixedSize(horizontal: false, vertical: true)
            LarderGroup {
                ForEach(candidates, id: \.key) { candidate in
                    row(candidate)
                }
            }
            VStack(spacing: LarderSpace.s1) {
                LarderButton(L10n.recipeShoppingConfirm(ticked.count), fullWidth: true) {
                    onAdd(candidates.filter { ticked.contains($0.key) }.map(\.name))
                }
                .disabled(ticked.isEmpty)
                LarderButton(L10n.cancelButton, variant: .text, fullWidth: true, action: onCancel)
            }
            .padding(.top, LarderSpace.s2)
        }
    }

    private func row(_ candidate: ShoppingCandidate) -> some View {
        let enabled = !candidate.alreadyListed
        return HStack(spacing: LarderSpace.s2) {
            LarderTick(isOn: ticked.contains(candidate.key), label: candidate.name) {
                if ticked.contains(candidate.key) { ticked.remove(candidate.key) } else { ticked.insert(candidate.key) }
            }
            .disabled(!enabled)
            VStack(alignment: .leading, spacing: 0) {
                Text(candidate.name)
                    .larderFont(.body)
                    .foregroundStyle(enabled ? LarderColor.onSurface : LarderColor.onSurfaceVariant)
                    .fixedSize(horizontal: false, vertical: true)
                if !enabled {
                    Text(L10n.recipeShoppingAlready)
                        .larderFont(.caption)
                        .foregroundStyle(LarderColor.onSurfaceVariant)
                }
            }
            .frame(maxWidth: .infinity, alignment: .leading)
        }
        .padding(.horizontal, LarderSpace.s2)
        .padding(.vertical, LarderSpace.s1)
        .accessibilityElement(children: .combine)
    }
}

/// "Contains: milk": the person's allergens an import's ingredients seem to contain, on its page and,
/// once edited into the person's own, on that one (`OwnRecipeResult`).
struct RecipeImportAllergens: View {
    let allergens: [String]

    var body: some View {
        LarderCallout(.error, icon: .triangleAlert, title: L10n.importAllergensTitle(allergens), message: L10n.importAllergensBody)
    }
}

/// An imported recipe's notes under its facts (Android `ImportedNotes`): the first photo, kept on
/// this device; the photos that couldn't be read (only on the result that just arrived); the
/// person's allergens its ingredients seem to contain (loose, and said so); and the line about
/// amounts left blank.
struct RecipeImportedNotes: View {
    let recipe: Recipe
    let thumbnail: Data?
    let justWritten: Bool

    @ObservedObject private var settingsStore = SettingsStore.shared

    var body: some View {
        let allergens = ImportRules.allergenMatches(recipe, allergens: settingsStore.settings.allergens.sorted())
        let unread = recipe.imported?.unreadPhotos ?? []
        VStack(alignment: .leading, spacing: LarderSpace.s3) {
            if let thumbnail, let image = UIImage(data: thumbnail) {
                HStack(spacing: LarderSpace.s3) {
                    Image(uiImage: image)
                        .resizable()
                        .scaledToFill()
                        .frame(width: 72, height: 72)
                        .clipShape(RoundedRectangle(cornerRadius: LarderRadius.md))
                        .accessibilityHidden(true)
                    Text(L10n.importPhotoCaption)
                        .larderFont(.caption)
                        .foregroundStyle(LarderColor.onSurfaceVariant)
                        .fixedSize(horizontal: false, vertical: true)
                }
                .accessibilityElement(children: .combine)
            }
            if justWritten, !unread.isEmpty {
                LarderCallout(.info, icon: .camera, message: L10n.importPartial(unread))
            }
            if !allergens.isEmpty {
                RecipeImportAllergens(allergens: allergens)
            }
            if ImportRules.hasBlankAmounts(recipe) {
                Text(L10n.importBlankAmounts)
                    .larderFont(.caption)
                    .foregroundStyle(LarderColor.onSurfaceVariant)
                    .fixedSize(horizontal: false, vertical: true)
            }
        }
    }
}
