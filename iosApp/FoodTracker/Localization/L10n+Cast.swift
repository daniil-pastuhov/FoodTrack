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
    static var helpRecipeCastTitle: String { NSLocalizedString("help_recipe_cast_title", comment: "") }
    static var helpRecipeCastBody: String { NSLocalizedString("help_recipe_cast_body", comment: "") }
}
