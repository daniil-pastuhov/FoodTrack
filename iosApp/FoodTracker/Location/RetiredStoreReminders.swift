import CoreLocation
import Foundation
import UserNotifications

/// Clears what the retired "Remind me near a shop" feature (removed after 2.2.4) may have left with the
/// OS on a phone updated from an earlier version. The app no longer asks for or declares any
/// location permission; this reads no location and needs none.
///
/// Region monitoring is an OS-level registration that outlives the process and survives an app
/// update, and iOS relaunches the app in the background on entering a monitored region. With the
/// feature gone such a relaunch would do nothing, so the regions are stopped here instead of left
/// to wake the app at every saved shop until it is deleted. `monitoredRegions` and
/// `stopMonitoring(for:)` need no authorization. Run at every launch, from `FoodTrackerApp.init`
/// (so a background relaunch by a region clears it too): after the first it finds nothing and
/// costs one `CLLocationManager`. Can go once no one updates from 2.2.4 or older.
enum RetiredStoreReminders {
    /// The old reminder's notification id and its rate-limit key.
    private static let notificationIdentifier = "com.foodtracker.store_reminder"
    private static let lastNotifiedKey = "com.foodtracker.store_reminder_last_notified"

    @MainActor
    static func clear() {
        let manager = CLLocationManager()
        for region in manager.monitoredRegions {
            manager.stopMonitoring(for: region)
        }
        let center = UNUserNotificationCenter.current()
        center.removePendingNotificationRequests(withIdentifiers: [notificationIdentifier])
        center.removeDeliveredNotifications(withIdentifiers: [notificationIdentifier])
        UserDefaults.standard.removeObject(forKey: lastNotifiedKey)
    }
}
