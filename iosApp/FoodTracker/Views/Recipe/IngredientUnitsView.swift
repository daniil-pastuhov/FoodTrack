import SwiftUI
import UIKit

/// "Other measures" on a recipe's page (design docs/design/src/pages/units.html; rule
/// Recipe/KitchenUnits.swift, Android RecipeUnitsUi.kt): an amount the rule can read is drawn as a
/// link, and the ingredient row becomes a button that opens a sheet with the same amount in other
/// units, and "Convert to <unit> online" where the table has no value for this food. Nothing is
/// stored and nothing reaches our server; the online search leaves the phone only on that tap.
struct IngredientUnitsButton<Label: View>: View {
    let ingredient: RecipeIngredient
    /// The row, told whether its amount is a link.
    @ViewBuilder let label: (Bool) -> Label

    @State private var showing = false

    var body: some View {
        if let conversion = IngredientUnits.conversion(for: ingredient) {
            Button { showing = true } label: {
                label(true).contentShape(Rectangle())
            }
            .buttonStyle(.plain)
            .frame(minHeight: LarderSize.touch)
            .accessibilityHint(L10n.unitsAction)
            .larderSheet(isPresented: $showing, fitsContent: true) {
                IngredientUnitsSheet(ingredient: ingredient, conversion: conversion, onDone: { showing = false })
            }
            .onAppear {
                if IngredientUnits.takeDemo(for: ingredient) { showing = true }
            }
        } else {
            label(false)
        }
    }
}

enum IngredientUnits {
    /// The reader: the device's region (cups, spoons, which units first), the app's language (how
    /// units are written).
    static var context: KitchenUnits.Context {
        KitchenUnits.Context(region: Locale.current.region?.identifier, language: Bundle.main.preferredLocalizations.first ?? "en")
    }

    static func conversion(for ingredient: RecipeIngredient) -> KitchenUnits.Conversion? {
        guard let c = KitchenUnits.convert(ingredient.amount, name: ingredient.name, context: context),
              !c.rows.isEmpty || c.online != nil else { return nil }
        return c
    }

    #if DEBUG
    /// -demoUnits <name>: the first ingredient whose name contains it opens its sheet, once.
    private static var demo: String? = UserDefaults.standard.string(forKey: "demoUnits")
    #endif

    static func takeDemo(for ingredient: RecipeIngredient) -> Bool {
        #if DEBUG
        guard let wanted = demo, ingredient.name.localizedCaseInsensitiveContains(wanted) else { return false }
        demo = nil
        return true
        #else
        return false
        #endif
    }

    /// Safari's search with the person's default engine (x-web-search, Apple's own scheme, not
    /// documented by Apple); the search page in the browser when that can't open.
    static func searchURLs(_ query: String) -> [URL] {
        var allowed = CharacterSet.alphanumerics
        allowed.insert(charactersIn: "-._~")
        let encoded = query.addingPercentEncoding(withAllowedCharacters: allowed) ?? ""
        return [URL(string: "x-web-search://?" + encoded), URL(string: "https://www.google.com/search?q=" + encoded)].compactMap { $0 }
    }

    static func open(_ urls: [URL], done: @escaping (Bool) -> Void) {
        guard let first = urls.first else { return done(false) }
        UIApplication.shared.open(first, options: [:]) { ok in
            if ok { done(true) } else { open(Array(urls.dropFirst()), done: done) }
        }
    }
}

struct IngredientUnitsSheet: View {
    let ingredient: RecipeIngredient
    let conversion: KitchenUnits.Conversion
    var onDone: () -> Void = {}

    @State private var searchFailed = false

    var body: some View {
        LarderSheet(L10n.unitsTitle) {
            VStack(alignment: .leading, spacing: LarderSpace.s1) {
                Text(L10n.isolated(ingredient.amount.trimmingCharacters(in: .whitespaces)) + " " + L10n.isolated(ingredient.name.trimmingCharacters(in: .whitespaces)))
                    .larderFont(.titleSm)
                    .foregroundStyle(LarderColor.onSurface)
                    .fixedSize(horizontal: false, vertical: true)
                if let readAs = conversion.readAs {
                    Text(L10n.unitsReadAs(readAs))
                        .larderFont(.bodySm)
                        .foregroundStyle(LarderColor.onSurfaceVariant)
                        .fixedSize(horizontal: false, vertical: true)
                }
            }
            LarderGroup {
                ForEach(Array(conversion.rows.enumerated()), id: \.offset) { _, row in
                    VStack(alignment: .leading, spacing: 2) {
                        Text(row.approximate ? L10n.unitsAbout(row.text) : row.text)
                            .larderFont(.body)
                            .foregroundStyle(LarderColor.onSurface)
                        if let variant = row.variant {
                            Text(L10n.unitsVariant(variant))
                                .larderFont(.bodySm)
                                .foregroundStyle(LarderColor.onSurfaceVariant)
                        }
                    }
                    .fixedSize(horizontal: false, vertical: true)
                    .frame(maxWidth: .infinity, alignment: .leading)
                    .padding(.vertical, LarderSpace.s3)
                    .padding(.horizontal, LarderSpace.s4)
                    .frame(minHeight: LarderSize.touch)
                    .accessibilityElement(children: .combine)
                }
                if let target = conversion.online {
                    Button {
                        let query = L10n.unitsQuery(target, amount: ingredient.amount.trimmingCharacters(in: .whitespaces), name: ingredient.name.trimmingCharacters(in: .whitespaces))
                        IngredientUnits.open(IngredientUnits.searchURLs(query)) { ok in
                            if ok { onDone() } else { searchFailed = true }
                        }
                    } label: {
                        HStack(spacing: LarderSpace.s3) {
                            LarderIcon(.search)
                                .foregroundStyle(LarderColor.primary)
                                .accessibilityHidden(true)
                            Text(L10n.unitsOnline(target))
                                .larderFont(.body)
                                .foregroundStyle(LarderColor.primary)
                                .frame(maxWidth: .infinity, alignment: .leading)
                                .fixedSize(horizontal: false, vertical: true)
                            LarderIcon(.globe)
                                .foregroundStyle(LarderColor.onSurfaceVariant)
                                .accessibilityHidden(true)
                        }
                        .padding(.vertical, LarderSpace.s3)
                        .padding(.horizontal, LarderSpace.s4)
                        .frame(minHeight: LarderSize.touch)
                        .contentShape(Rectangle())
                    }
                    .buttonStyle(.plain)
                }
            }
            ForEach(notes, id: \.self) { note in
                Text(note)
                    .larderFont(.bodySm)
                    .foregroundStyle(LarderColor.onSurfaceVariant)
                    .fixedSize(horizontal: false, vertical: true)
            }
            if searchFailed {
                Text(L10n.unitsNoBrowser)
                    .larderFont(.bodySm)
                    .foregroundStyle(LarderColor.error)
                    .fixedSize(horizontal: false, vertical: true)
            }
        }
    }

    private var notes: [String] {
        var out: [String] = []
        if conversion.rows.contains(where: \.byWeight) { out.append(L10n.unitsWeightNote(ingredient.name.trimmingCharacters(in: .whitespaces))) }
        if !conversion.rows.isEmpty { out.append(L10n.unitsRoundedNote) }
        if conversion.online != nil { out.append(L10n.unitsOnlineNote) }
        return out
    }
}

#Preview("Flour, UK") {
    let ingredient = RecipeIngredient(amount: "1 cup", name: "plain flour", fromPantry: false)
    return IngredientUnitsSheet(ingredient: ingredient, conversion: KitchenUnits.convert("1 cup", name: "plain flour", context: .init(region: "GB", language: "en"))!)
}
