import Foundation
import SwiftUI

/// Groceries: "Where to buy it", ordering online and the Shopping card in Settings (2026-12-12,
/// docs/design/src/pages/grocery.html). Android: `grocery_*`. Chain and product names are the
/// shops' own and never translated; money is "13,80 kr" in every language (`GroceryOrder.formatNok`).
extension L10n {
    private static func text(_ key: String) -> String { NSLocalizedString(key, comment: "") }
    private static func groceryPlural(_ key: String, _ count: Int, _ inserts: [String: String] = [:]) -> String {
        var text = String.localizedStringWithFormat(NSLocalizedString(key, comment: ""), count)
        for (name, value) in inserts { text = text.replacingOccurrences(of: "{\(name)}", with: value) }
        return text
    }

    static func groceryMoney(_ nok: Double) -> String { GroceryOrder.formatNok(nok) }
    static func groceryMoney(ore: Int) -> String { GroceryOrder.formatNok(Double(ore) / 100) }

    // Lists of names
    /// "Meny, Joker and Spar".
    static func groceryNamesAnd(_ names: [String]) -> String { join(names, key: "grocery_join_and") }
    /// "Meny, Joker or Spar".
    static func groceryNamesOr(_ names: [String]) -> String { join(names, key: "grocery_join_or") }
    private static func join(_ names: [String], key: String) -> String {
        guard let last = names.last else { return "" }
        guard names.count > 1 else { return last }
        return String(format: text(key), names.dropLast().joined(separator: ", "), last)
    }
    /// Up to 3 names, then "and N more": "Helmelk, Egg, Norvegia and 2 more".
    static func groceryHeadlineNames(_ headline: GroceryHeadline) -> String {
        headline.moreCount > 0
            ? groceryPlural("grocery_plan_more", headline.moreCount, ["names": headline.names.joined(separator: ", ")])
            : groceryNamesAnd(headline.names)
    }

    // The way in, on the shopping list
    static var groceryWhereTitle: String { text("grocery_where_title") }
    static func groceryWhereEntrySub(_ chains: String) -> String { String(format: text("grocery_where_entry_sub"), chains) }
    static var groceryWhereEntryChoose: String { text("grocery_where_entry_choose") }
    static func groceryOrderEntry(_ shop: String) -> String { String(format: text("grocery_order_entry"), shop) }
    static func groceryOrderEntrySub(_ site: String) -> String { String(format: text("grocery_order_entry_sub"), site) }
    static func grocerySearchEntrySub(_ site: String) -> String { String(format: text("grocery_search_entry_sub"), site) }

    // The headline (chain names come in already marked for emphasis)
    static func groceryPlanPart(items: String, chain: String) -> String {
        String(format: text("grocery_plan_part"), items, chain)
    }
    static func groceryPlanParts(_ parts: [String]) -> String {
        guard let last = parts.last else { return "" }
        guard parts.count > 1 else { return last }
        return String(format: text("grocery_plan_parts"), parts.dropLast().joined(separator: ", "), last)
    }
    static func groceryPlanSentence(_ parts: String) -> String { String(format: text("grocery_plan_sentence"), parts) }
    static func groceryPlanOneShop(chain: String, total: String) -> String {
        String(format: text("grocery_plan_one_shop"), chain, total)
    }
    static func groceryPlanNotFound(_ headline: GroceryHeadline, count: Int) -> String {
        groceryPlural("grocery_plan_not_found", count, ["names": groceryHeadlineNames(headline)])
    }
    static func groceryPlanNotPricedYet(_ headline: GroceryHeadline, count: Int) -> String {
        groceryPlural("grocery_plan_not_priced_yet", count, ["names": groceryHeadlineNames(headline)])
    }
    static func grocerySavedAmount(_ money: String) -> String { String(format: text("grocery_saved_amount"), money) }
    static func grocerySecondShopSmall(_ money: String) -> String { String(format: text("grocery_second_shop_small"), money) }
    static func grocerySaved(_ amount: String, chain: String) -> String { String(format: text("grocery_saved"), amount, chain) }

    // Controls, groups and notes
    static func groceryMaxShops(_ count: Int) -> String { groceryPlural("grocery_max_shops", count) }
    static var groceryYourShops: String { text("grocery_your_shops") }
    static var groceryChange: String { text("grocery_change") }
    static var groceryDeliveryOnly: String { text("grocery_delivery_only") }
    static func groceryGroupSummary(_ count: Int, total: String) -> String {
        groceryPlural("grocery_group_summary", count, ["total": total])
    }
    static func groceryOrderPart(_ chain: String) -> String { String(format: text("grocery_order_part"), chain) }
    static func groceryShowAll(_ count: Int) -> String { String(format: text("grocery_show_all"), count) }
    static var groceryNotPriced: String { text("grocery_not_priced") }
    static var groceryShelfNote: String { text("grocery_shelf_note") }
    static func groceryDeliveryFeeNote(_ chain: String) -> String { String(format: text("grocery_delivery_fee_note"), chain) }
    static func groceryLineEach(_ quantity: Int, _ price: String) -> String {
        String(format: text("grocery_line_each"), quantity, price)
    }

    // States
    static var groceryFindingPrices: String { text("grocery_finding_prices") }
    static func groceryProgress(done: Int, total: Int, chains: String) -> String {
        groceryPlural("grocery_progress", total, ["done": "\(done)", "chains": chains])
    }
    static var groceryNothingTitle: String { text("grocery_nothing_title") }
    static func groceryNothingBody(_ count: Int, chains: String) -> String {
        groceryPlural("grocery_nothing_body", count, ["chains": chains])
    }
    static var groceryChangeShops: String { text("grocery_change_shops") }
    static var groceryWhichShops: String { text("grocery_which_shops") }
    static var groceryWhichShopsBody: String { text("grocery_which_shops_body") }
    static var groceryFindButton: String { text("grocery_find_button") }
    static var groceryYourShopsBody: String { text("grocery_your_shops_body") }
    static var groceryBusyTitle: String { text("grocery_busy_title") }
    static func groceryBusyBody(done: Int, total: Int) -> String {
        groceryPlural("grocery_busy_body", total, ["done": "\(done)"])
    }
    static var groceryOfflineTitle: String { text("grocery_offline_title") }
    static var groceryOfflineBody: String { text("grocery_offline_body") }
    static var groceryFailedTitle: String { text("grocery_failed_title") }
    static var groceryFailedBody: String { text("grocery_failed_body") }
    static var groceryTryAgain: String { text("grocery_try_again") }

    // A row's prices
    static var groceryPricesHeading: String { text("grocery_prices_heading") }
    static var groceryNotYourShop: String { text("grocery_not_your_shop") }
    static func groceryBarcode(_ ean: String) -> String { String(format: text("grocery_barcode"), ean) }
    static var groceryPricesNote: String { text("grocery_prices_note") }
    static var groceryNotThisProduct: String { text("grocery_not_this_product") }
    static var groceryLeaveOut: String { text("grocery_leave_out") }
    static func groceryLeftOut(_ name: String) -> String { String(format: text("grocery_left_out"), name) }
    static var groceryNoMatch: String { text("grocery_no_match") }

    // Choosing another product
    static func groceryWhichProduct(_ name: String) -> String { String(format: text("grocery_which_product"), name) }
    static var grocerySearchLabel: String { text("grocery_search_label") }
    static func groceryCandidatePrice(_ price: String, shop: String) -> String {
        String(format: text("grocery_candidate_price"), price, shop)
    }
    static func groceryCandidateNoPrice(_ shop: String) -> String { String(format: text("grocery_candidate_no_price"), shop) }
    static func groceryChoiceRemembered(_ name: String) -> String { String(format: text("grocery_choice_remembered"), name) }
    static var groceryUseProduct: String { text("grocery_use_product") }
    static var grocerySearching: String { text("grocery_searching") }
    static func grocerySearchNone(_ shop: String) -> String { String(format: text("grocery_search_none"), shop) }
    static var grocerySearchFailed: String { text("grocery_search_failed") }

    // Ordering online
    static func groceryOrderTitle(_ shop: String) -> String { String(format: text("grocery_order_title"), shop) }
    static func grocerySearchTitle(_ shop: String) -> String { String(format: text("grocery_search_title"), shop) }
    static func groceryOrderFromPlan(_ count: Int) -> String { groceryPlural("grocery_order_from_plan", count) }
    static func groceryOrderFromList(_ count: Int) -> String { groceryPlural("grocery_order_from_list", count) }
    static var groceryOpen: String { text("grocery_open") }
    static var groceryOpened: String { text("grocery_opened") }
    static var groceryOpenAgain: String { text("grocery_open_again") }
    static func groceryOpenFirst(_ name: String) -> String { String(format: text("grocery_open_first"), name) }
    static func groceryOpenNext(_ name: String) -> String { String(format: text("grocery_open_next"), name) }
    static func grocerySearchFirst(_ name: String) -> String { String(format: text("grocery_search_first"), name) }
    static func grocerySearchNext(_ name: String) -> String { String(format: text("grocery_search_next"), name) }
    static var grocerySearchAction: String { text("grocery_search_action") }
    static func grocerySearchSite(_ site: String) -> String { String(format: text("grocery_search_site"), site) }
    static func groceryFindingAt(_ shop: String) -> String { String(format: text("grocery_finding_at"), shop) }
    static var groceryEstimatedTotal: String { text("grocery_estimated_total") }
    static func groceryOrderNote(_ site: String) -> String { String(format: text("grocery_order_note"), site) }
    static func grocerySearchNote(_ site: String) -> String { String(format: text("grocery_search_note"), site) }
    static func groceryOrderNotFound(_ names: [String], shop: String, site: String) -> String {
        groceryPlural("grocery_order_not_found", names.count, [
            "names": groceryHeadlineNames(GroceryPlanner.headline(names)), "shop": shop, "site": site,
        ])
    }
    static func groceryOrderOffline(_ site: String) -> String { String(format: text("grocery_order_offline"), site) }
    static func groceryOrderRemove(_ count: Int) -> String { groceryPlural("grocery_order_remove", count) }
    static func groceryOrderRemoved(_ count: Int) -> String { groceryPlural("grocery_order_removed", count) }
    static var groceryOrderInclude: String { text("grocery_order_include") }

    // Settings
    static var groceryCardTitle: String { text("grocery_card_title") }
    static var groceryFab: String { text("grocery_fab") }
    static var grocerySettingsDescTester: String { text("grocery_settings_desc_tester") }
    static var grocerySettingsDesc: String { text("grocery_settings_desc") }
    static var grocerySettingsDescUnset: String { text("grocery_settings_desc_unset") }
    static var groceryCountry: String { text("grocery_country") }
    /// A country's name in the app's language, by its code.
    static func groceryCountryName(_ code: String) -> String {
        code == "NO" ? text("grocery_country_no") : code
    }
    static var groceryCountryNone: String { text("grocery_country_none") }
    static var groceryCountryNoneSub: String { text("grocery_country_none_sub") }
    static var groceryCountryBody: String { text("grocery_country_body") }
    static var groceryOnlineShop: String { text("grocery_online_shop") }
    static var groceryChains: String { text("grocery_chains") }
    static var groceryChainsNone: String { text("grocery_chains_none") }
    static var groceryChainsBody: String { text("grocery_chains_body") }
    static var groceryTestLine: String { text("grocery_test_line") }
}
