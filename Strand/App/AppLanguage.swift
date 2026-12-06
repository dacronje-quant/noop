import Foundation

/// NOOP is English-only. What remains here is the formatting locale: English words (month, weekday)
/// with the device's regional conventions (24-hour clock, date order, decimal separator), so an English
/// UI on a German device formats through `en_DE`.
enum AppLanguage {
    /// Locale used by SwiftUI format styles and formatters across the app.
    static var activeLocale: Locale {
        if let region = Locale.autoupdatingCurrent.region?.identifier {
            return Locale(identifier: "en_\(region)")
        }
        return Locale(identifier: "en")
    }
}
