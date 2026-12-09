import Foundation

/// "Show on the big screen" (2026-12-06, docs/design/src/pages/cast.html). Android: `recipe_cast_*`.
extension L10n {
    static var recipeCastShow: String { NSLocalizedString("recipe_cast_show", comment: "") }
    static var recipeCastShowing: String { NSLocalizedString("recipe_cast_showing", comment: "") }
    static func recipeCastStep(_ step: Int, of count: Int) -> String {
        String(format: NSLocalizedString("recipe_cast_step", comment: ""), step, count)
    }
    static var recipeCastPrevious: String { NSLocalizedString("recipe_cast_previous", comment: "") }
    static var recipeCastNext: String { NSLocalizedString("recipe_cast_next", comment: "") }
    static var recipeCastStop: String { NSLocalizedString("recipe_cast_stop", comment: "") }
    static func recipeCastMore(_ count: Int) -> String {
        String.localizedStringWithFormat(NSLocalizedString("recipe_cast_more", comment: ""), count)
    }
    static var recipeCastHint: String { NSLocalizedString("recipe_cast_hint", comment: "") }
    static var recipeCastTouchHint: String { NSLocalizedString("recipe_cast_touch_hint", comment: "") }
    // Google Cast (2026-12-09): the chooser and the bar on a Cast device. The names are the
    // devices' own, as their owners named them.
    static var recipeCastChoose: String { NSLocalizedString("recipe_cast_choose", comment: "") }
    static var recipeCastSearching: String { NSLocalizedString("recipe_cast_searching", comment: "") }
    static var recipeCastNoneFound: String { NSLocalizedString("recipe_cast_none_found", comment: "") }
    static func recipeCastConnecting(_ device: String) -> String {
        String(format: NSLocalizedString("recipe_cast_connecting", comment: ""), device)
    }
    static func recipeCastFailed(_ device: String) -> String {
        String(format: NSLocalizedString("recipe_cast_failed", comment: ""), device)
    }
    static func recipeCastOnDevice(_ device: String) -> String {
        String(format: NSLocalizedString("recipe_cast_on_device", comment: ""), device)
    }
    /// iOS only: Local Network access refused for the app (its system prompt, asked in context).
    static var recipeCastLocalNetworkOff: String { NSLocalizedString("recipe_cast_local_network_off", comment: "") }
    static var helpRecipeCastTitle: String { NSLocalizedString("help_recipe_cast_title", comment: "") }
    static var helpRecipeCastBody: String { NSLocalizedString("help_recipe_cast_body", comment: "") }
}
