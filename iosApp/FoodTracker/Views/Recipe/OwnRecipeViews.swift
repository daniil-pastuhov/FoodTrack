import SwiftUI

// "Write down my own" (owner's request 2026-12-05): the editor, "Check the result" after the
// phone's model laid a recipe out, and an own recipe's page. An own recipe's text never leaves
// the device unless the person shares it; tidying uses only the phone's model.

/// "Your own recipe": a name, a meal (one at most), the recipe in the person's words, and the
/// ingredients found in it (`IngredientFinder`, kept with the person's removals and additions
/// while the text changes), which are what the recipe is suggested by. Where the phone's model
/// writes the recipe language, "Tidy into ingredients and steps" lays it out on the device.
struct OwnRecipeEditorView: View {
    @ObservedObject var pantry: NativePantryViewModel
    @ObservedObject var model: RecipeViewModel
    /// The saved own recipe being edited; nil for a new one.
    let editing: SavedRecipe?

    @State private var name = ""
    @State private var meal: RecipeMealType?
    @State private var text = ""
    @State private var edits = OwnIngredientEdits()
    @State private var adding = ""
    /// The draft as `load` filled it in, to tell whether Back would throw anything away. Nil until
    /// then, so the prefill itself is not an edit.
    @State private var initial: Draft?
    @State private var tidying = false
    @State private var tidyFailed = false
    @State private var tidyTask: Task<Void, Never>?
    @Environment(\.dynamicTypeSize) private var dynamicTypeSize

    private var found: [String] { IngredientFinder.find(text) }
    private var draft: Draft { Draft(name: name, meal: meal, text: text, edits: edits) }
    private var canSave: Bool { OwnRecipeText.canSave(name: name, text: text) }

    var body: some View {
        let shown = edits.ingredients(found: found)
        ScrollView {
            VStack(alignment: .leading, spacing: LarderSpace.s4) {
                LarderTextField(
                    L10n.ownRecipeName,
                    text: Binding(get: { name }, set: { name = RecipeLibrary.cut($0.replacingOccurrences(of: "\n", with: " "), max: OwnRecipeText.maxName) })
                )
                .textInputAutocapitalization(.sentences)
                mealChips
                LarderTextField(
                    L10n.ownRecipeText,
                    text: Binding(get: { text }, set: { text = RecipeLibrary.cut($0, max: OwnRecipeText.maxText) }),
                    placeholder: L10n.ownRecipeTextPlaceholder,
                    count: OwnRecipeText.counter(text),
                    axis: .vertical,
                    // Room for a recipe from the start (Android: minLines = 8), growing with the text.
                    minLines: 8
                )
                if model.canTidyOwn {
                    tidyRow
                }
                foundSection(shown)
                (Text(L10n.recipeCostFree).fontWeight(.semibold).foregroundColor(LarderColor.primary) + Text(" · " + L10n.ownRecipeFoot))
                    .larderFont(.bodySm)
                    .foregroundStyle(LarderColor.onSurfaceVariant)
                    .fixedSize(horizontal: false, vertical: true)
            }
            .padding(.horizontal, LarderSpace.s4)
            .padding(.top, LarderSpace.s2)
            .padding(.bottom, LarderSpace.s8)
            .frame(maxWidth: 640, alignment: .leading)
            .frame(maxWidth: .infinity)
        }
        .scrollDismissesKeyboard(.interactively)
        .background(LarderColor.background.ignoresSafeArea())
        .navigationTitle(L10n.ownRecipeTitle)
        .navigationBarTitleDisplayMode(.inline)
        .toolbar {
            ToolbarItem(placement: .confirmationAction) {
                Button(L10n.ownRecipeSave) { save(shown) }
                    .fontWeight(.bold)
                    .tint(LarderColor.primary)
                    .disabled(!canSave || tidying)
            }
        }
        .shellChromeEffect(hideNav: true)
        .confirmsDiscardOnBack(initial != nil && draft != initial, model: model, page: .ownRecipe(id: editing?.id))
        .onAppear(perform: load)
        .onDisappear {
            // Left for good (not for "Check the result"): a tidy still running is stopped.
            if model.path.last != .ownRecipeReview { tidyTask?.cancel() }
        }
    }

    // MARK: Parts

    private var mealChips: some View {
        VStack(alignment: .leading, spacing: LarderSpace.s2) {
            Text(L10n.ownRecipeMeal)
                .larderFont(.label)
                .foregroundStyle(LarderColor.onSurfaceVariant)
            FlowLayout(spacing: LarderSpace.s2, rowSpacing: LarderChip.wrapRowSpacing) {
                ForEach(RecipeChoices.meals, id: \.self) { choice in
                    LarderChip(L10n.recipeMealName(choice), isSelected: meal == choice) {
                        meal = meal == choice ? nil : choice
                    }
                }
            }
        }
    }

    private var tidyRow: some View {
        VStack(alignment: .leading, spacing: LarderSpace.s2) {
            LarderGroup {
                RecipeWayRow(
                    L10n.ownRecipeTidy,
                    icon: .sparkles,
                    free: tidying ? nil : L10n.recipeCostFree,
                    supporting: tidying ? L10n.ownRecipeTidying : L10n.ownRecipeTidyDescription,
                    chevron: !tidying,
                    showsTile: !dynamicTypeSize.isAccessibilitySize
                ) { tidy() }
                .disabled(!canSave || tidying)
                .overlay(alignment: .trailing) {
                    if tidying { LarderSpinner().padding(.trailing, LarderSpace.s4) }
                }
            }
            if tidyFailed {
                Text(L10n.ownRecipeTidyFailed)
                    .larderFont(.bodySm)
                    .foregroundStyle(LarderColor.error)
                    .fixedSize(horizontal: false, vertical: true)
                    .padding(.horizontal, LarderSpace.s1)
            }
        }
    }

    private func foundSection(_ shown: [String]) -> some View {
        VStack(alignment: .leading, spacing: LarderSpace.s2) {
            SectionHeader(L10n.ownRecipeFoundTitle)
            Text(L10n.ownRecipeFoundLine)
                .larderFont(.bodySm)
                .foregroundStyle(LarderColor.onSurfaceVariant)
                .fixedSize(horizontal: false, vertical: true)
                .padding(.horizontal, LarderSpace.s1)
            if shown.isEmpty {
                Text(L10n.ownRecipeFoundNone)
                    .larderFont(.bodySm)
                    .foregroundStyle(LarderColor.onSurfaceVariant)
                    .padding(.horizontal, LarderSpace.s1)
            } else {
                FlowLayout(spacing: LarderSpace.s2, rowSpacing: LarderChip.wrapRowSpacing) {
                    ForEach(shown, id: \.self) { ingredient in
                        foundChip(ingredient)
                    }
                }
                .padding(.vertical, LarderSpace.s1)
            }
            HStack(alignment: .bottom, spacing: LarderSpace.s2) {
                LarderTextField(nil, text: Binding(get: { adding }, set: { adding = RecipeLibrary.cut($0, max: IngredientFinder.maxNameLength) }), placeholder: L10n.ownRecipeAddPlaceholder)
                    .accessibilityLabel(L10n.ownRecipeAddPlaceholder)
                    .submitLabel(.done)
                    .onSubmit(addTyped)
                LarderButton(L10n.ownRecipeAdd, icon: .plus, variant: .outline, action: addTyped)
                    .disabled(IngredientFinder.cleaned(adding) == nil)
            }
        }
    }

    /// A found name: ticked and emphasised when the pantry has it; a tap removes it.
    private func foundChip(_ ingredient: String) -> some View {
        let atHome = OwnRecipeMarks.isAtHome(ingredient, pantryNames: pantry.items.map(\.name), staples: RecipeLibrary.stapleMatchNames(pantry.stapleRows))
        return Button {
            withAnimation(.easeInOut(duration: 0.2)) { edits = edits.removing(ingredient) }
        } label: {
            HStack(spacing: LarderSpace.s1) {
                if atHome { LarderIcon(.check, size: .custom(16)) }
                Text(ingredient)
                    .fontWeight(atHome ? .semibold : .regular)
                LarderIcon(.x, size: .custom(14))
                    .foregroundStyle(atHome ? LarderColor.onSuccessContainer : LarderColor.onSurfaceVariant)
            }
            .larderFont(.label)
            .foregroundStyle(atHome ? LarderColor.onSuccessContainer : LarderColor.onSurface)
            .padding(.horizontal, LarderSpace.s3)
            .frame(minHeight: 32)
            .background(atHome ? LarderColor.successContainer : Color.clear, in: Capsule())
            .overlay {
                if !atHome { Capsule().strokeBorder(LarderColor.outlineVariant, lineWidth: 1) }
            }
            .contentShape(Rectangle().inset(by: -LarderSpace.s2))
        }
        .buttonStyle(.plain)
        .accessibilityLabel(atHome ? L10n.ownRecipeAtHome(ingredient) : ingredient)
        .accessibilityHint(L10n.ownRecipeRemove(ingredient))
    }

    // MARK: Actions

    private func load() {
        guard initial == nil else { return }
        if let recipe = editing?.recipe {
            name = recipe.title
            meal = recipe.meal
            text = recipe.own?.text ?? ""
            edits = OwnIngredientEdits(removed: recipe.own?.removed ?? [], added: recipe.own?.added ?? [])
            // A laid-out one keeps its layout while its text stays the same.
            if recipe.isTidied { model.ownStructure = OwnRecipeStructure(text: text, recipe: recipe, editingID: editing?.id) }
            // An imported recipe (no text of its own) is edited as its text; saved, it is the
            // person's own and keeps its photo.
            if recipe.isImported, recipe.own == nil {
                text = RecipeLibrary.cut(ImportRules.recipeAsText(recipe, ingredientsHeading: L10n.recipeIngredientsTitle, methodHeading: L10n.recipeMethodTitle), max: OwnRecipeText.maxText)
            }
        } else if let draft = model.ownImportDraft {
            // From "Import from photos": what was read, as text.
            name = RecipeLibrary.cut(draft.name, max: OwnRecipeText.maxName)
            text = draft.text
        }
        #if DEBUG
        if let draft = model.demoOwnDraft {
            name = draft.name
            text = draft.text
            model.demoOwnDraft = nil
        }
        #endif
        initial = draft
    }

    private func addTyped() {
        guard IngredientFinder.cleaned(adding) != nil else { return }
        edits = edits.adding(adding, found: found)
        adding = ""
    }

    private func tidy() {
        guard canSave, !tidying else { return }
        tidyFailed = false
        tidying = true
        let name = name.trimmingCharacters(in: .whitespacesAndNewlines)
        let text = text
        let meal = meal
        let edits = edits
        let editingID = editing?.id
        tidyTask = Task {
            do {
                let recipe = try await model.tidyOwn(name: name, text: text)
                tidying = false
                model.ownStructure = OwnRecipeStructure(text: text, recipe: recipe, meal: meal, edits: edits, editingID: editingID)
                model.path.append(.ownRecipeReview)
            } catch is CancellationError {
                tidying = false
            } catch {
                tidying = false
                tidyFailed = true
            }
        }
    }

    private func save(_ shown: [String]) {
        guard canSave else { return }
        let id = model.saveOwnRecipe(id: editing?.id, name: name, meal: meal, text: text, edits: edits)
        model.openSavedOwnRecipe(id, edited: editing != nil)
    }

    /// What the person typed and chose. Android: `OwnDraft`.
    private struct Draft: Equatable {
        var name: String
        var meal: RecipeMealType?
        var text: String
        var edits: OwnIngredientEdits
    }
}

extension View {
    /// On a pushed page: while `changed`, Back asks "Discard changes?" instead of dropping what was
    /// typed. The bar's own Back can't be held back, so one of the app's takes its place; the swipe
    /// from the edge is off with it. Unchanged, the page keeps the system's Back. A link into the app
    /// (`HeldLink`) asks the same; `page` is where this page is in `model.path`.
    func confirmsDiscardOnBack(_ changed: Bool, model: RecipeViewModel, page: RecipeDestination) -> some View {
        modifier(DiscardConfirmation(changed: changed, model: model, page: page))
    }
}

private struct DiscardConfirmation: ViewModifier {
    let changed: Bool
    let model: RecipeViewModel
    let page: RecipeDestination

    @ObservedObject private var router = AppRouter.shared
    @State private var asking = false
    @Environment(\.dismiss) private var dismiss

    func body(content: Content) -> some View {
        content
            .navigationBarBackButtonHidden(changed)
            .toolbar {
                if changed {
                    ToolbarItem(placement: .topBarLeading) {
                        LarderIconButton(.chevronLeft, label: L10n.backButton, color: LarderColor.primary) { asking = true }
                    }
                }
            }
            .larderDialog(
                L10n.discardChangesTitle,
                isPresented: $asking,
                actions: [
                    .cancel(L10n.discardChangesKeep) { router.heldLink.keepEditing() },
                    .destructive(L10n.discardChangesConfirm) { dismiss() }
                ]
            )
            // That the page has gone is `RecipeView`'s to say, from the path: it also disappears
            // under a page pushed over it.
            .onChange(of: changed, initial: true) { _, changed in
                if changed {
                    router.heldLink.formShown(.recipe(page), hasChanges: true)
                } else {
                    router.formClosed(.recipe(page))
                }
            }
            .onChange(of: router.heldLink.waiting) { askAboutLink() }
            .onAppear(perform: askAboutLink)
    }

    /// A link is waiting: asks the same question as Back, once nothing is pushed over this page
    /// (`RecipeView` takes that away).
    private func askAboutLink() {
        guard changed, router.heldLink.waiting != nil, model.path.last == page else { return }
        asking = true
    }
}

/// "Check the result": what the phone's model laid out from the person's text, laid out like the
/// app's own results ("Your own" among the facts, the pantry marks), before anything is saved.
/// Save recipe keeps the layout and the text; Keep my text as written goes back with the layout
/// dropped; Edit goes back keeping it (saved with the text while that stays the same).
struct OwnRecipeReviewView: View {
    @ObservedObject var pantry: NativePantryViewModel
    @ObservedObject var model: RecipeViewModel

    var body: some View {
        Group {
            if let structure = model.ownStructure {
                RecipeDocument(
                    recipe: structure.recipe,
                    foot: AnyView(actions(structure)),
                    header: AnyView(LarderCallout(.info, icon: .smartphone, message: L10n.ownReviewCallout))
                )
            } else {
                Color.clear
            }
        }
        .frame(maxWidth: .infinity, maxHeight: .infinity)
        .background(LarderColor.background.ignoresSafeArea())
        .navigationTitle(L10n.ownReviewTitle)
        .navigationBarTitleDisplayMode(.inline)
        .toolbar {
            ToolbarItem(placement: .primaryAction) {
                Button(L10n.ownRecipeEdit) { back() }
                    .tint(LarderColor.primary)
            }
        }
        .shellChromeEffect(hideNav: true)
    }

    private func actions(_ structure: OwnRecipeStructure) -> some View {
        VStack(spacing: LarderSpace.s2) {
            RecipeGoButton(title: L10n.ownReviewSave, icon: .check) {
                saveFromReview(structure)
            }
            LarderButton(L10n.ownReviewKeep, variant: .text, fullWidth: true) {
                model.ownStructure = nil
                back()
            }
        }
        .padding(.top, LarderSpace.s6)
    }

    private func back() {
        if model.path.last == .ownRecipeReview { model.path.removeLast() }
    }

    /// With the editor's fields as they were when the layout was made.
    private func saveFromReview(_ structure: OwnRecipeStructure) {
        let id = model.saveOwnRecipe(
            id: structure.editingID, name: structure.recipe.title, meal: structure.meal,
            text: structure.text, edits: structure.edits
        )
        model.openSavedOwnRecipe(id, edited: structure.editingID != nil)
    }
}

/// An own recipe's page. Laid out ones read like any result, with "See my text as written"; the
/// others show the text as written and the ingredients found. Edit reopens the editor; Share
/// sends the text (nothing is sent by itself); no report, no source line but "Your own".
struct OwnRecipeResult: View {
    let entry: SavedRecipe
    let recipe: Recipe
    var model: RecipeViewModel?

    @Environment(\.recipeShopping) private var shopping
    @State private var sharing = false
    @State private var seeingText = false
    @ObservedObject private var settingsStore = SettingsStore.shared

    /// Only for one that came from an import (`ImportRules.keptOnEdit`), which warned before the
    /// edit; matched on every open against what the recipe says now, never stored.
    private var allergens: [String] {
        guard recipe.imported != nil else { return [] }
        return ImportRules.allergenMatches(recipe, allergens: settingsStore.settings.allergens.sorted())
    }

    var body: some View {
        let allergens = allergens
        Group {
            if recipe.isTidied {
                RecipeDocument(
                    recipe: recipe,
                    foot: AnyView(
                        VStack(alignment: .leading, spacing: 0) {
                            LarderButton(L10n.ownRecipeSeeText, icon: .pencil, variant: .text, fullWidth: true) { seeingText = true }
                                .padding(.top, LarderSpace.s6)
                            // "Your photos" after the own text's toggle (an own recipe has no source line).
                            photos
                        }
                    ),
                    importNotes: allergens.isEmpty ? nil : AnyView(RecipeImportAllergens(allergens: allergens))
                )
            } else {
                asWritten
            }
        }
        .toolbar {
            ToolbarItem(placement: .primaryAction) {
                LarderIconButton(.share2, label: L10n.recipeShareRecipe, color: LarderColor.primary) { sharing = true }
            }
            if let model {
                ToolbarItem(placement: .primaryAction) {
                    RecipeFavouriteButton(model: model, id: entry.id)
                }
                ToolbarItem(placement: .primaryAction) {
                    LarderIconButton(.pencil, label: L10n.ownRecipeEdit, color: LarderColor.primary) {
                        model.path.append(.ownRecipe(id: entry.id))
                    }
                }
            }
        }
        .sheet(isPresented: $sharing) {
            ActivityView(activityItems: [RecipePromptBuilder.ownPlainText(recipe)])
        }
        .larderSheet(isPresented: $seeingText) {
            LarderSheet(L10n.ownRecipeTextSheet) {
                Text(recipe.own?.text ?? "")
                    .larderFont(.body)
                    .foregroundStyle(LarderColor.onSurface)
                    .textSelection(.enabled)
                    .fixedSize(horizontal: false, vertical: true)
                    .frame(maxWidth: .infinity, alignment: .leading)
            }
        }
        .navigationTitle(L10n.recipeResultTitle)
    }

    /// Not laid out: the title, "Your own" (and the meal), the text as written, and the
    /// ingredients it is suggested by, marked where the pantry has them.
    private var asWritten: some View {
        let stand = OwnRecipeMarks.atHome(recipe, pantryNames: shopping.pantryNames, staples: shopping.stapleNames)
        let names = RecipeLibrary.indexNames(of: recipe)
        return ScrollView {
            VStack(alignment: .leading, spacing: LarderSpace.s3) {
                Text(recipe.title)
                    .larderFont(.headline)
                    .foregroundStyle(LarderColor.onBackground)
                    .fixedSize(horizontal: false, vertical: true)
                    .accessibilityAddTraits(.isHeader)
                FlowLayout(spacing: LarderSpace.s2, rowSpacing: LarderSpace.s2) {
                    fact(.pencil, L10n.ownRecipeLabel)
                    if let meal = recipe.meal { fact(.utensils, L10n.recipeMealName(meal)) }
                    if recipe.adjustedOnDevice { fact(.sparkles, L10n.recipeNoteAdjustedFact) }
                }
                RecipeCastButton().padding(.top, LarderSpace.s1)
                // As on every recipe page: the items it uses that are past their date now.
                if let warning = L10n.recipePastDateWarning(recipe.pastDate) {
                    LarderCallout(.error, icon: .triangleAlert, message: warning)
                }
                if !allergens.isEmpty { RecipeImportAllergens(allergens: allergens) }
                Text(recipe.own?.text ?? "")
                    .larderFont(.body)
                    .foregroundStyle(LarderColor.onSurface)
                    .textSelection(.enabled)
                    .fixedSize(horizontal: false, vertical: true)
                    .frame(maxWidth: .infinity, alignment: .leading)
                    .padding(.top, LarderSpace.s2)
                if !names.isEmpty {
                    SectionHeader(L10n.ownRecipeFoundTitle) {
                        if stand.total > 0 {
                            Text(L10n.recipesAtHome(stand.atHome, of: stand.total))
                                .larderFont(.bodySm)
                                .foregroundStyle(LarderColor.onSurfaceVariant)
                        }
                    }
                    .padding(.top, LarderSpace.s2)
                    FlowLayout(spacing: LarderSpace.s2, rowSpacing: LarderSpace.s2) {
                        ForEach(names, id: \.self) { name in
                            let atHome = OwnRecipeMarks.isAtHome(name, pantryNames: shopping.pantryNames, staples: shopping.stapleNames)
                            HStack(spacing: 2) {
                                if atHome { LarderIcon(.check, size: .custom(14)) }
                                Text(name).larderFont(.caption)
                            }
                            .foregroundStyle(atHome ? LarderColor.onSuccessContainer : LarderColor.onSurfaceVariant)
                            .padding(.vertical, 2)
                            .padding(.horizontal, LarderSpace.s2)
                            .background(atHome ? LarderColor.successContainer : LarderColor.surfaceContainer, in: RoundedRectangle(cornerRadius: LarderRadius.sm))
                            .accessibilityElement(children: .combine)
                            .accessibilityLabel(atHome ? L10n.ownRecipeAtHome(name) : name)
                        }
                    }
                }
                RecipeShoppingButton(recipes: [recipe])
                    .padding(.top, LarderSpace.s3)
                photos
            }
            .padding(.horizontal, LarderSpace.s4)
            .padding(.top, LarderSpace.s2)
            .padding(.bottom, LarderSpace.s8)
            .frame(maxWidth: 640, alignment: .leading)
            .frame(maxWidth: .infinity)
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

    /// "Your photos" at the end of the recipe; none in previews.
    @ViewBuilder
    private var photos: some View {
        if let model, RecipePhotos.offered(entry) {
            RecipeNoteSection(model: model, id: entry.id)
            RecipePhotosSection(model: model, id: entry.id)
        }
    }
}
