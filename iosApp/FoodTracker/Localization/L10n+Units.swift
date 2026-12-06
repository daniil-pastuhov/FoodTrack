import Foundation

// "Other measures" wording (Android: the recipe_units_* strings in values/strings.xml, the same keys).
extension L10n {
    private static func unitsText(_ key: String) -> String { NSLocalizedString(key, comment: "") }

    static var unitsTitle: String { unitsText("recipe_units_title") }
    static var unitsAction: String { unitsText("recipe_units_action") }
    static func unitsAbout(_ value: String) -> String { String(format: unitsText("recipe_units_about"), value) }
    static func unitsReadAs(_ variant: KitchenUnits.Variant) -> String { String(format: unitsText("recipe_units_read_as"), unitsVariant(variant)) }
    static func unitsVariant(_ variant: KitchenUnits.Variant) -> String {
        switch variant {
        case .usCup: return unitsText("recipe_units_us_cup")
        case .metricCup: return unitsText("recipe_units_metric_cup")
        case .auTbsp: return unitsText("recipe_units_au_tbsp")
        case .usFlOz: return unitsText("recipe_units_us_fl_oz")
        case .ukFlOz: return unitsText("recipe_units_uk_fl_oz")
        }
    }
    static func unitsWeightNote(_ name: String) -> String { String(format: unitsText("recipe_units_weight_note"), name) }
    static var unitsRoundedNote: String { unitsText("recipe_units_rounded_note") }
    static var unitsOnlineNote: String { unitsText("recipe_units_online_note") }
    static var unitsNoBrowser: String { unitsText("recipe_units_no_browser") }
    static func unitsOnline(_ target: KitchenUnits.OnlineTarget) -> String {
        switch target {
        case .grams: return unitsText("recipe_units_online_grams")
        case .ounces: return unitsText("recipe_units_online_ounces")
        case .millilitres: return unitsText("recipe_units_online_millilitres")
        case .decilitres: return unitsText("recipe_units_online_decilitres")
        case .cups: return unitsText("recipe_units_online_cups")
        }
    }
    /// What is searched: the amount and the name as the recipe has them, and the unit wanted.
    static func unitsQuery(_ target: KitchenUnits.OnlineTarget, amount: String, name: String) -> String {
        let key: String
        switch target {
        case .grams: key = "recipe_units_query_grams"
        case .ounces: key = "recipe_units_query_ounces"
        case .millilitres: key = "recipe_units_query_millilitres"
        case .decilitres: key = "recipe_units_query_decilitres"
        case .cups: key = "recipe_units_query_cups"
        }
        return String(format: unitsText(key), amount, name)
    }
}
