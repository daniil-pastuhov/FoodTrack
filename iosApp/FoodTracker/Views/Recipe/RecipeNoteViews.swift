import SwiftUI

/// "Your note" at the end of a saved single recipe (`RecipeNotes.offered`), before "Your photos":
/// the note or a line and "Add a note", the editor, Remove with Undo, and where the device's own
/// model is ready "Adjust the recipe with this note" with what it comes to ("Check the result",
/// Apply with Undo or Keep as a note). Always the quiet line that the note stays on this device.
/// Android: `RecipeNoteHost` / `RecipeNoteSection` in ui/screens/RecipeNotesUi.kt.
struct RecipeNoteSection: View {
    @ObservedObject var model: RecipeViewModel
    /// The saved recipe's id.
    let id: String

    @Environment(\.showSnackbar) private var showSnackbar
    @State private var editing = false
    @State private var draft = ""
    /// The editor was just opened and the keyboard hasn't come up for it yet.
    @State private var awaitsKeyboard = false

    /// Save and Cancel, which stay above the keyboard with the note's last line.
    @State private var buttonsHeight: CGFloat = 0

    private static let editorID = "recipeNoteEditor"

    private var recipe: Recipe? { model.savedRecipe(id: id)?.recipe }
    private var note: String? { recipe?.note }
    private var adjust: NoteAdjustState? { model.noteAdjust.flatMap { $0.id == id ? $0 : nil } }

    var body: some View {
        VStack(alignment: .leading, spacing: LarderSpace.s3) {
            SectionHeader(L10n.recipeNoteHeader)
            if editing {
                ScrollViewReader { scroller in
                    editor
                        // A little past the buttons, so they don't end up flush with the keyboard.
                        .background { Color.clear.id(Self.editorID).padding(.bottom, -LarderSpace.s3) }
                        // The system scrolls only the field clear of the keyboard, which leaves Save
                        // and Cancel behind it. Once per opening: after that the scroll is the person's.
                        .onReceive(NotificationCenter.default.publisher(for: UIResponder.keyboardDidShowNotification)) { _ in
                            guard awaitsKeyboard else { return }
                            awaitsKeyboard = false
                            withAnimation { scroller.scrollTo(Self.editorID, anchor: .bottom) }
                        }
                }
            } else if let note {
                Text(note)
                    .larderFont(.body)
                    .foregroundStyle(LarderColor.onSurface)
                    .fixedSize(horizontal: false, vertical: true)
                    .textSelection(.enabled)
                    .padding(LarderSpace.s4)
                    .frame(maxWidth: .infinity, alignment: .leading)
                    .background(LarderColor.surfaceContainer, in: RoundedRectangle(cornerRadius: LarderRadius.md))
                FlowLayout(spacing: LarderSpace.s2, rowSpacing: LarderSpace.s1) {
                    LarderButton(L10n.recipeNoteEdit, icon: .pencil, variant: .text) { startEditing() }
                    LarderButton(L10n.recipeNoteRemove, icon: .trash2, variant: .text) { remove() }
                }
                adjustArea
            } else {
                Text(L10n.recipeNoteEmpty)
                    .larderFont(.body)
                    .foregroundStyle(LarderColor.onSurfaceVariant)
                    .fixedSize(horizontal: false, vertical: true)
                LarderButton(L10n.recipeNoteAdd, icon: .plus, variant: .outline) { startEditing() }
            }
            HStack(alignment: .top, spacing: LarderSpace.s2) {
                LarderIcon(.smartphone, size: .custom(16))
                Text(L10n.recipeNoteKept)
                    .larderFont(.caption)
                    .fixedSize(horizontal: false, vertical: true)
            }
            .foregroundStyle(LarderColor.onSurfaceVariant)
            .accessibilityElement(children: .combine)
        }
        .padding(.top, LarderSpace.s6)
        // Back, or a link, asks only while the editor is open and its note is not the saved one.
        .confirmsDiscardOnBack(editing && RecipeNotes.clean(draft) != note, model: model, page: .result(id: id))
        .onAppear {
            guard model.demoNoteEditing else { return }
            model.demoNoteEditing = false
            startEditing()
        }
        .larderSheet(isPresented: checking) {
            if case .ready(_, _, _, _, _, let diff)? = adjust {
                NoteAdjustCheckSheet(diff: diff, onApply: apply, onKeep: { model.clearNoteAdjust() })
            }
        }
    }

    private var editor: some View {
        VStack(alignment: .leading, spacing: LarderSpace.s3) {
            LarderTextField(
                nil,
                text: Binding(get: { draft }, set: { draft = RecipeNotes.input($0) }),
                placeholder: L10n.recipeNoteHint,
                count: RecipeNotes.counter(draft),
                axis: .vertical,
                minLines: 3,
                focusesOnAppear: true,
                below: LarderSpace.s3 + buttonsHeight
            )
            HStack(spacing: LarderSpace.s3) {
                LarderButton(L10n.recipeNoteSave, fullWidth: true) {
                    model.setRecipeNote(id: id, draft)
                    editing = false
                }
                LarderButton(L10n.cancelButton, variant: .outline, fullWidth: true) { editing = false }
            }
            .onGeometryChange(for: CGFloat.self, of: \.size.height) { buttonsHeight = $0 }
        }
    }

    @ViewBuilder
    private var adjustArea: some View {
        let offered = RecipeNotes.adjustOffered(recipe, modelReady: model.canAdjustWithNote)
        if case .writing? = adjust {
            LarderGroup {
                HStack(spacing: LarderSpace.s3) {
                    LarderSpinner()
                    Text(L10n.recipeNoteAdjusting)
                        .larderFont(.body)
                        .foregroundStyle(LarderColor.onSurface)
                        .fixedSize(horizontal: false, vertical: true)
                        .frame(maxWidth: .infinity, alignment: .leading)
                }
                .padding(.vertical, LarderSpace.s2)
                .padding(.horizontal, LarderSpace.s4)
                .frame(minHeight: 56)
                .accessibilityElement(children: .combine)
            }
        } else if offered {
            LarderGroup {
                RecipeWayRow(
                    L10n.recipeNoteAdjust,
                    icon: .sparkles,
                    free: L10n.recipeCostFree,
                    supporting: L10n.recipeNoteAdjustBody,
                    chevron: true
                ) { model.adjustWithNote(id: id) }
            }
        }
        switch adjust {
        case .failed?:
            LarderCallout(.warning, message: L10n.recipeNoteFailed, onDismiss: { model.clearNoteAdjust() })
        case .nothingToChange?:
            LarderCallout(.info, message: L10n.recipeNoteNothing, onDismiss: { model.clearNoteAdjust() })
        default:
            EmptyView()
        }
    }

    private var checking: Binding<Bool> {
        Binding(
            get: { if case .ready? = adjust { return true } else { return false } },
            set: { shown in
                if !shown, case .ready? = adjust { model.clearNoteAdjust() }
            }
        )
    }

    private func startEditing() {
        draft = note ?? ""
        awaitsKeyboard = true
        editing = true
    }

    private func remove() {
        let previous = model.setRecipeNote(id: id, nil)
        guard let previous else { return }
        let model = model, id = id
        showSnackbar(L10n.recipeNoteRemoved, undo: { model.setRecipeNote(id: id, previous) })
    }

    private func apply() {
        guard let previous = model.applyNoteAdjust() else { return }
        let model = model
        showSnackbar(L10n.recipeNoteApplied, undo: { model.undoNoteAdjust(previous) })
    }
}

/// "Check the result" of an adjustment: what changed, was added or removed, with the device
/// model's caution; Apply changes or Keep as a note. Android: `NoteAdjustCheckBody`.
struct NoteAdjustCheckSheet: View {
    let diff: NoteAdjustDiff
    let onApply: () -> Void
    let onKeep: () -> Void

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: LarderSpace.s4) {
                Text(L10n.ownReviewTitle)
                    .larderFont(.headline)
                    .foregroundStyle(LarderColor.onSurface)
                    .accessibilityAddTraits(.isHeader)
                LarderCallout(.info, icon: .smartphone, message: L10n.recipeNoteCheckNote + " " + L10n.recipeOnDeviceCaption)
                Text(L10n.recipeNoteChanges(diff.changeCount))
                    .larderFont(.title)
                    .foregroundStyle(LarderColor.onSurface)
                if diff.servings != nil || diff.minutes != nil {
                    VStack(alignment: .leading, spacing: LarderSpace.s2) {
                        if let servings = diff.servings { factChange(L10n.recipeNoteServings(servings.before, servings.after)) }
                        if let minutes = diff.minutes { factChange(L10n.recipeNoteTime(minutes.before, minutes.after)) }
                    }
                }
                section(L10n.recipeIngredientsTitle) {
                    ForEach(Array(diff.ingredients.enumerated()), id: \.offset) { _, line in
                        row(kind: line.kind, text: Self.line(line.after ?? line.before), was: line.kind == .changed ? Self.line(line.before) : nil)
                    }
                }
                section(L10n.recipeMethodTitle) {
                    ForEach(Array(diff.steps.enumerated()), id: \.offset) { _, line in
                        row(kind: line.kind, text: line.after ?? line.before ?? "", was: line.kind == .changed ? line.before : nil)
                    }
                }
                if let tip = diff.tip {
                    section(L10n.recipeTipTitle) {
                        switch (tip.before, tip.after) {
                        case let (before?, after?): row(kind: .changed, text: after, was: before)
                        case let (nil, after?): row(kind: .added, text: after, was: nil)
                        case let (before?, nil): row(kind: .removed, text: before, was: nil)
                        default: EmptyView()
                        }
                    }
                }
                VStack(spacing: LarderSpace.s3) {
                    LarderButton(L10n.recipeNoteApply, fullWidth: true, action: onApply)
                    LarderButton(L10n.recipeNoteKeep, variant: .outline, fullWidth: true, action: onKeep)
                }
                .padding(.top, LarderSpace.s2)
            }
            .padding(LarderSpace.s4)
        }
    }

    private static func line(_ ingredient: RecipeIngredient?) -> String {
        guard let ingredient else { return "" }
        return [ingredient.amount, ingredient.name]
            .map { $0.trimmingCharacters(in: .whitespacesAndNewlines) }
            .filter { !$0.isEmpty }
            .joined(separator: " ")
    }

    private func section<Rows: View>(_ title: String, @ViewBuilder rows: () -> Rows) -> some View {
        VStack(alignment: .leading, spacing: LarderSpace.s2) {
            Text(title)
                .larderFont(.label)
                .foregroundStyle(LarderColor.onSurfaceVariant)
                .accessibilityAddTraits(.isHeader)
            LarderGroup { rows() }
        }
    }

    private func factChange(_ text: String) -> some View {
        HStack(spacing: LarderSpace.s2) {
            tag(.changed)
            Text(text).larderFont(.body).foregroundStyle(LarderColor.onSurface)
        }
        .accessibilityElement(children: .combine)
    }

    private func row(kind: NoteDiffKind, text: String, was: String?) -> some View {
        HStack(alignment: .top, spacing: LarderSpace.s3) {
            VStack(alignment: .leading, spacing: 2) {
                Text(text)
                    .larderFont(.body)
                    .strikethrough(kind == .removed)
                    .foregroundStyle(kind == .same ? LarderColor.onSurfaceVariant : LarderColor.onSurface)
                    .fixedSize(horizontal: false, vertical: true)
                if let was {
                    Text(L10n.recipeNoteWas(was))
                        .larderFont(.bodySm)
                        .foregroundStyle(LarderColor.onSurfaceVariant)
                        .fixedSize(horizontal: false, vertical: true)
                }
            }
            .frame(maxWidth: .infinity, alignment: .leading)
            if kind != .same { tag(kind) }
        }
        .padding(.vertical, LarderSpace.s3)
        .padding(.horizontal, LarderSpace.s4)
        .accessibilityElement(children: .combine)
    }

    @ViewBuilder
    private func tag(_ kind: NoteDiffKind) -> some View {
        let (label, background, foreground): (String, Color, Color) = {
            switch kind {
            case .added: return (L10n.recipeNoteLineAdded, LarderColor.successContainer, LarderColor.onSuccessContainer)
            case .removed: return (L10n.recipeNoteLineRemoved, LarderColor.errorContainer, LarderColor.onErrorContainer)
            default: return (L10n.recipeNoteLineChanged, LarderColor.infoContainer, LarderColor.onInfoContainer)
            }
        }()
        Text(label)
            .larderFont(.label)
            .foregroundStyle(foreground)
            .padding(.vertical, 2)
            .padding(.horizontal, LarderSpace.s2)
            .background(background, in: Capsule())
            .fixedSize()
    }
}

#Preview("Check the result") {
    let recipe: Recipe = {
        var recipe = RecipeViewModel.demoNoteRecipe
        recipe.note = "Less salt, and I used oat milk"
        return recipe
    }()
    let diff: NoteAdjustDiff = {
        if case .changed(let proposal, _) = RecipeNotes.checkReply(RecipeViewModel.demoNoteReply, original: recipe, note: recipe.note ?? "") {
            return RecipeNotes.diff(recipe, proposal)
        }
        return RecipeNotes.diff(recipe, recipe)
    }()
    NoteAdjustCheckSheet(diff: diff, onApply: {}, onKeep: {})
        .background(LarderColor.surfaceContainerHigh)
}
