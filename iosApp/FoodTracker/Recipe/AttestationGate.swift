import Foundation

/// When an App Check refusal hides the paid route, and when it is asked about again. One rule on
/// both platforms (Android `AttestationGate` in `shared/.../recipe/AttestationGate.kt`, the same
/// table `shared/src/androidHostTest/fixtures/attestation_gate.json`, checked here by
/// `iosApp/RecipeConfigCheck/check.sh`).
///
/// A single refusal (the single-use App Attest token not got for one call, say) says little: the
/// route stays and the person gets the ordinary failure with Try again. Only the third refusal in a
/// row hides the route, and only for a while: in memory, never stored, so a relaunch starts clean;
/// meanwhile a cheap call that takes nothing is made at most every 10 minutes, when the app comes
/// to the foreground or the Recipe tab shows, and the first call the server accepts brings the
/// route back. Any reply past App Check (a business error included) resets the count.
struct AttestationGate: Equatable {
    /// Refusals in a row that hide the route.
    static let refusalsToHide = 3
    /// The quiet re-check while hidden runs no more often than this.
    static let recheckInterval: TimeInterval = 10 * 60

    /// What one server call says about App Check.
    enum Outcome: String, Equatable {
        /// The server took the call past App Check: a reply, or any error it decided itself.
        case accepted
        /// Refused for App Check (`unauthenticated` not meaning a missing sign-in), or no App
        /// Check token could be got for it.
        case refused
        /// Says nothing either way: no connection, busy servers, an internal error, a replayed token.
        case neutral
    }

    /// App Check refusals since the last accepted call.
    private(set) var refusals = 0
    /// While hidden: when it was hidden, or last asked about again. Nil while shown.
    private(set) var lastCheck: Date?

    /// The paid route is hidden for now (free routes only).
    var hidden: Bool { refusals >= Self.refusalsToHide }

    mutating func record(_ outcome: Outcome, now: Date) {
        switch outcome {
        case .accepted:
            refusals = 0
            lastCheck = nil
        case .refused:
            refusals += 1
            // The refusal that hides it counts as the first check; a later one (a re-check that
            // failed) waits the full interval again.
            if hidden { lastCheck = now }
        case .neutral:
            break
        }
    }

    /// Whether a quiet re-check may start now: only while hidden, and once the interval has passed
    /// since it was hidden or last asked. Android: `recheckDue`.
    func mayRecheck(now: Date) -> Bool {
        guard hidden else { return false }
        guard let lastCheck else { return true }
        return now.timeIntervalSince(lastCheck) >= Self.recheckInterval
    }

    /// A re-check is on its way: no other starts before the interval passes again, whatever comes
    /// of this one. Android: `rechecking`.
    mutating func recheckStarted(now: Date) {
        if hidden { lastCheck = now }
    }

    /// What a failed call's error says about App Check (Android `attestationSignalOf`; cases in the
    /// `signals` section of attestation_gate.json). A 401 whose message is the server's own
    /// "Sign-in required" (`noUser`) came after App Check passed, so it counts as accepted; the
    /// framework's plain "Unauthenticated" can also mean an invalid ID token, which can't be told
    /// apart from an App Check refusal and counts as one. Any `details.reason` but a replayed token,
    /// one this version doesn't know included (`unrecognised`), was written past App Check.
    static func outcome(of error: RecipeServerError) -> Outcome {
        switch error {
        case .unauthenticated: return .refused
        case .offline, .serversBusy, .server, .callableMissing, .appCheckReplayed: return .neutral
        default: return .accepted
        }
    }

    static func outcome(of error: Error) -> Outcome {
        (error as? RecipeServerError).map { outcome(of: $0) } ?? .neutral
    }
}
