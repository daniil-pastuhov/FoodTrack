import SwiftUI
import UIKit

/// The line under a field. `.error` is the T1 tier: a problem with this one input.
enum LarderFieldMessage: Equatable {
    case help(String)
    case warning(String)
    case error(String)

    fileprivate var text: String {
        switch self {
        case .help(let text), .warning(let text), .error(let text): return text
        }
    }
}

/// Label, control outline and message line, around any control. `LarderTextField` is the common
/// case; use this directly for something that opens a picker, like the Best before date.
///
///     LarderFieldContainer("Best before", message: dateMessage) {
///         Button(action: showPicker) { ... }
///     }
struct LarderFieldContainer<Control: View>: View {
    private let label: String?
    private let message: LarderFieldMessage?
    private let count: String?
    private let isFocused: Bool
    private let control: Control

    @Environment(\.isEnabled) private var isEnabled

    init(
        _ label: String?,
        message: LarderFieldMessage? = nil,
        count: String? = nil,
        isFocused: Bool = false,
        @ViewBuilder control: () -> Control
    ) {
        self.label = label
        self.message = message
        self.count = count
        self.isFocused = isFocused
        self.control = control()
    }

    private var isError: Bool {
        if case .error = message { return true }
        return false
    }

    private var border: (color: Color, width: CGFloat) {
        if !isEnabled { return (LarderColor.onSurface.opacity(0.12), 1) }
        if isError { return (LarderColor.error, 2) }
        if isFocused { return (LarderColor.primary, 2) }
        return (LarderColor.outline, 1)
    }

    private var messageColor: Color {
        switch message {
        case .error: return LarderColor.error
        case .warning: return LarderColor.onWarningContainer
        default: return LarderColor.onSurfaceVariant
        }
    }

    var body: some View {
        VStack(alignment: .leading, spacing: LarderSpace.s1) {
            if let label {
                Text(label)
                    .larderFont(.label)
                    .foregroundStyle(isEnabled ? LarderColor.onSurface : LarderColor.onSurface.opacity(0.38))
            }
            HStack(spacing: LarderSpace.s2) { control }
                .padding(.horizontal, LarderSpace.s3)
                .frame(minHeight: LarderSize.control)
                .foregroundStyle(isEnabled ? LarderColor.onSurface : LarderColor.onSurface.opacity(0.38))
                .background(LarderColor.surface, in: RoundedRectangle(cornerRadius: LarderRadius.md))
                .overlay {
                    RoundedRectangle(cornerRadius: LarderRadius.md)
                        .strokeBorder(border.color, lineWidth: border.width)
                }
            if message != nil || count != nil {
                HStack(alignment: .top, spacing: LarderSpace.s1) {
                    if let message {
                        if isError { LarderIcon(.circleAlert, size: .small) }
                        if case .warning = message { LarderIcon(.triangleAlert, size: .small) }
                        Text(message.text)
                    }
                    if let count {
                        Spacer(minLength: LarderSpace.s2)
                        Text(count).monospacedDigit()
                    }
                }
                .larderFont(.caption)
                .foregroundStyle(messageColor)
                .accessibilityElement(children: .combine)
            }
        }
    }
}

/// Always has a visible label. Validate when the field loses focus, through `onEditingEnded`,
/// not on each keystroke.
///
///     LarderTextField("Product name", text: $name, placeholder: "e.g. Greek yoghurt",
///                     message: nameError.map { .error($0) }, onEditingEnded: validateName)
///
///     LarderTextField("Search", text: $query, icon: .search, showsClear: true)
///
/// Disable with `.disabled(_:)`. Keyboard modifiers such as `.keyboardType` and
/// `.textInputAutocapitalization` work on it as on a `TextField`.
struct LarderTextField: View {
    private let label: String?
    @Binding private var text: String
    private let placeholder: String
    private let icon: LarderIconName?
    private let showsClear: Bool
    private let message: LarderFieldMessage?
    private let count: String?
    private let axis: Axis
    private let minLines: Int?
    private let onEditingEnded: (() -> Void)?
    private let focusesOnAppear: Bool

    private let below: CGFloat

    @FocusState private var isFocused: Bool
    @Environment(\.larderForcedState) private var forcedState

    /// `label` is nil only where the design has none and something else names the field, such
    /// as the Add an item row on Shopping; pass an `.accessibilityLabel` then.
    init(
        _ label: String?,
        text: Binding<String>,
        placeholder: String = "",
        icon: LarderIconName? = nil,
        showsClear: Bool = false,
        message: LarderFieldMessage? = nil,
        count: String? = nil,
        axis: Axis = .horizontal,
        /// A vertical field's starting height in lines; it still grows with the text.
        minLines: Int? = nil,
        /// Takes focus, and so the keyboard, as soon as it shows: for a field the person opened
        /// on purpose, such as search.
        focusesOnAppear: Bool = false,
        /// How much under the field stays above the keyboard while its last line is typed, such
        /// as the buttons that save it.
        below: CGFloat = 0,
        onEditingEnded: (() -> Void)? = nil
    ) {
        self.label = label
        _text = text
        self.placeholder = placeholder
        self.icon = icon
        self.showsClear = showsClear
        self.message = message
        self.count = count
        self.axis = axis
        self.minLines = minLines
        self.onEditingEnded = onEditingEnded
        self.focusesOnAppear = focusesOnAppear
        self.below = below
    }

    /// From the text's last line to the end of `below`: the field's padding and counter too.
    private var underText: CGFloat {
        guard below > 0 else { return 0 }
        return below + LarderSpace.s3 + (count == nil ? 0 : LarderSpace.s1 + UIFont.preferredFont(forTextStyle: .caption1).lineHeight)
    }

    var body: some View {
        LarderFieldContainer(
            label,
            message: message,
            count: count,
            isFocused: isFocused || forcedState == .focus
        ) {
            if let icon {
                LarderIcon(icon).foregroundStyle(LarderColor.onSurfaceVariant)
            }
            TextField(
                label ?? placeholder,
                text: $text,
                prompt: Text(placeholder).foregroundStyle(LarderColor.onSurfaceVariant),
                axis: axis
            )
            .lineLimit(minLines.map { $0... } ?? 1...)
            .larderFont(.body)
            .focused($isFocused)
            .larderCaretInView(isFocused && axis == .vertical, below: underText)
            .onReceive(NotificationCenter.default.publisher(for: UITextView.textDidChangeNotification), perform: showKept)
            .onReceive(NotificationCenter.default.publisher(for: UITextField.textDidChangeNotification), perform: showKept)
            .padding(.vertical, LarderSpace.s3)
            if showsClear, !text.isEmpty {
                LarderIconButton(.x, label: L10n.clearFieldButton) { text = "" }
                    .padding(.trailing, -LarderSpace.s3)
            }
        }
        .onChange(of: isFocused) { _, focused in
            if !focused { onEditingEnded?() }
        }
        .task {
            guard focusesOnAppear else { return }
            // Focus set in the same pass as the field's insertion is dropped, so wait a frame.
            try? await Task.sleep(for: .milliseconds(50))
            isFocused = true
        }
    }

    /// Where `text` kept less than was typed or pasted (cut at a limit, or a letter in a number),
    /// SwiftUI leaves the rest on screen or puts the whole text in again later, losing the cursor and
    /// keys typed meanwhile, so the field is cut here at once. SwiftUI has passed the edit on to
    /// `text` by now: the two differ only where something was left out.
    private func showKept(_ note: Notification) {
        guard isFocused, let field = note.object as? (UIResponder & UITextInput),
              field.isFirstResponder, field.markedTextRange == nil, field.larderText != text else { return }
        field.larderKeep(text)
        field.larderForgetUndo()
    }
}

extension View {
    /// Keeps the caret's line of a `TextField` of several lines above the keyboard while the
    /// person types in it. `active` is whether that field has focus, `below` how much under the
    /// text comes along with its last line.
    func larderCaretInView(_ active: Bool, below: CGFloat = 0) -> some View {
        modifier(LarderCaretInView(active: active, below: below))
    }
}

/// SwiftUI scrolls a page for a field only as it takes focus, and then for the field rather than
/// the caret, so a long text goes on being typed behind the keyboard. The page is scrolled here
/// when the keyboard comes up, on each edit and as the field grows with it, by no more than the
/// line needs; a scroll of the person's own is left alone until they type again.
private struct LarderCaretInView: ViewModifier {
    let active: Bool
    let below: CGFloat

    @State private var textView: UITextView?
    /// Where the keyboard was last scrolled for: letting go of a half-finished swipe on it
    /// announces the same place again.
    @State private var keyboard: CGRect?

    func body(content: Content) -> some View {
        content
            .onReceive(NotificationCenter.default.publisher(for: UITextView.textDidBeginEditingNotification)) { note in
                // Before `active` is up to date, so any field's; only the active one's is used.
                textView = note.object as? UITextView
            }
            .onReceive(NotificationCenter.default.publisher(for: UITextView.textDidChangeNotification)) { note in
                guard active else { return }
                textView = note.object as? UITextView
                scroll()
            }
            .onReceive(NotificationCenter.default.publisher(for: UIResponder.keyboardDidShowNotification)) { note in
                let frame = note.userInfo?[UIResponder.keyboardFrameEndUserInfoKey] as? CGRect
                guard active, frame != keyboard else { return }
                keyboard = frame
                scroll()
            }
            .onGeometryChange(for: CGFloat.self, of: \.size.height) { _ in
                if active { scroll() }
            }
            .onChange(of: active) { _, active in
                if !active { keyboard = nil }
            }
    }

    /// Once the text just typed is laid out.
    private func scroll() {
        DispatchQueue.main.async {
            guard let textView, textView.isFirstResponder, let caret = textView.selectedTextRange?.end else { return }
            var page = textView.superview
            while let view = page, !(view is UIScrollView) { page = view.superview }
            var line = textView.caretRect(for: caret)
            guard let page = page as? UIScrollView, !line.isNull, !line.isInfinite else { return }
            if line.maxY + line.height > textView.bounds.maxY { line.size.height += below }
            page.scrollRectToVisible(
                page.convert(line, from: textView).insetBy(dx: 0, dy: -LarderSpace.s3),
                animated: true
            )
        }
    }
}

private extension UITextInput where Self: UIResponder {
    /// Leaves `kept` in the field after an edit went past it, with the cursor where it was: before
    /// the same text when that is all still there, so a refused letter doesn't move it.
    func larderKeep(_ kept: String) {
        let cursor = selectedTextRange.map { offset(from: beginningOfDocument, to: $0.end) } ?? 0
        let after = (larderText as NSString).substring(from: cursor)
        let rest = (kept as NSString).range(of: after, options: [.literal, .backwards, .anchored])
        let end = rest.location == NSNotFound ? min(cursor, (kept as NSString).length) : rest.location
        // A paste sets the cursor itself when it is done, for the text before the cut.
        DispatchQueue.main.async {
            if self.larderText == kept { self.larderMoveCursor(to: end) }
        }
        let same = (kept.commonPrefix(with: larderText, options: .literal) as NSString).length
        if let start = position(from: beginningOfDocument, offset: same),
           let rest = textRange(from: start, to: endOfDocument) {
            replace(rest, withText: (kept as NSString).substring(from: same))
        }
        larderMoveCursor(to: end)
    }

    func larderMoveCursor(to offset: Int) {
        guard let position = position(from: beginningOfDocument, offset: offset) else { return }
        selectedTextRange = textRange(from: position, to: position)
    }

    /// Empties the field's Undo history after a cut: its steps are for the text before the cut, and
    /// going back through them crashes. Waits for the group the edit opened to close, at the end
    /// of this turn of the run loop.
    func larderForgetUndo() {
        guard let undoManager else { return }
        guard undoManager.groupingLevel > 0 else { return undoManager.removeAllActions() }
        RunLoop.main.perform { self.larderForgetUndo() }
    }
}

private extension UITextInput {
    var larderText: String { textRange(from: beginningOfDocument, to: endOfDocument).flatMap { text(in: $0) } ?? "" }
}

private struct FieldGallery: View {
    @State private var empty = ""
    @State private var brand = "Fage"
    @State private var search = "yogh"

    var body: some View {
        ScrollView {
            VStack(spacing: LarderSpace.s4) {
                LarderTextField("Product name", text: $empty, placeholder: "e.g. Greek yoghurt")
                LarderTextField("Brand", text: $brand).environment(\.larderForcedState, .focus)
                LarderTextField("Product name", text: $empty, message: .error("Add a name so you can find this later"))
                LarderTextField("Barcode", text: .constant("5012345678900")).disabled(true)
                LarderTextField("Search", text: $search, icon: .search, showsClear: true)
                LarderTextField("Notes", text: $brand, message: .help("Only you see this"), count: "4/200", axis: .vertical)
                LarderFieldContainer("Best before", message: .warning("This date is over 10 years away. Check the year.")) {
                    LarderIcon(.calendarDays)
                    Text("24 Nov 2062").larderFont(.body)
                    Spacer()
                }
            }
            .padding(LarderSpace.s4)
        }
        .background(LarderColor.background)
    }
}

#Preview("Text fields") { FieldGallery() }
#Preview("Text fields, dark") { FieldGallery().preferredColorScheme(.dark) }
