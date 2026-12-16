import Foundation
import GoogleCast
import Network
import UIKit

// The Google Cast iOS sender SDK behind `RecipeCastLink` (RecipeCastDevices.swift), the one file
// that imports it. Swift Package https://github.com/googlecast/google-cast-ios-sdk, product
// GoogleCastDynamic (the dynamic framework: no CoreBluetooth, no extra linker flags; the app target
// only, never the widget). Setup per https://developers.google.com/cast/docs/ios_sender and
// .../ios_sender/ios_permissions_changes: Info.plist's NSBonjourServices (_googlecast._tcp and
// _<app id>._googlecast._tcp, the latter built from CAST_RECEIVER_APP_ID through the target's
// CAST_BONJOUR_APP_SERVICE) and NSLocalNetworkUsageDescription.
//
// Discovery never starts by itself: the SDK is set up only when the person taps "Show on the big
// screen" with no screen connected (`disableDiscoveryAutostart`; `startDiscoveryAfterFirstTapOnCastButton`
// off, since we draw our own chooser and no GCKUICastButton), and the chooser starts and stops it.
// So the Local Network prompt comes in context, the first time that chooser looks. The SDK's own
// diagnostics upload (`disableAnalyticsLogging`) is off. Nothing here logs recipe text.

/// The receiver app id the build carries (Info.plist `CastReceiverAppID` = `$(CAST_RECEIVER_APP_ID)`,
/// GoogleCast.xcconfig), or nil: empty or not eight upper-case hexadecimal digits turns Google Cast
/// off (no SDK set-up, no discovery, no prompt, the button as before).
enum GoogleCastConfig {
    static let receiverAppID: String? = {
        let id = (Bundle.main.object(forInfoDictionaryKey: "CastReceiverAppID") as? String ?? "").trimmingCharacters(in: .whitespaces)
        return id.count == 8 && id.allSatisfy({ ("0"..."9").contains($0) || ("A"..."F").contains($0) }) ? id : nil
    }()
}

/// Our namespace's channel on a Cast session (GCKCastChannel subclass; plain text, JSON inside).
final class RecipeCastChannel: GCKCastChannel {
    var onMessage: ((String) -> Void)?
    var onConnect: (() -> Void)?

    override func didReceiveTextMessage(_ message: String) { onMessage?(message) }
    override func didConnect() { onConnect?() }
}

final class GoogleCastLink: NSObject, RecipeCastLink, GCKDiscoveryManagerListener, GCKSessionManagerListener {
    var onEvent: ((RecipeCastLinkEvent) -> Void)?
    private let context: GCKCastContext
    private var channel: RecipeCastChannel?
    /// The device a session was asked for; a session the SDK resumes on its own (one left from an
    /// earlier run) is ended instead.
    private var wanted: RecipeCastDevice?
    /// Only to tell "local network access is off" from "nothing found": iOS has no API for the
    /// permission, but a Bonjour browse waits with kDNSServiceErr_PolicyDenied while it is refused
    /// (TN3179, "Understanding local network privacy").
    private var browser: NWBrowser?
    /// The chooser asked for discovery (`startDiscovery`), apart from a resume's.
    private var chooserDiscovering = false
    /// The session asked for is suspended (the app in the background, the network gone) and may be
    /// resumed; the showing goes on meanwhile.
    private var suspended = false
    /// Gives a suspended session up when it hasn't come back this long after the app is active again.
    private var resumeGiveUp: Task<Void, Never>?
    private var foreground: NSObjectProtocol?
    /// How long a suspended session may take to come back once the app is active again.
    static let resumeSeconds: Double = 20

    /// The SDK set up on first use (the first tap), then reused.
    static func make(appID: String) -> GoogleCastLink {
        if !GCKCastContext.isSharedInstanceInitialized() {
            let options = GCKCastOptions(discoveryCriteria: GCKDiscoveryCriteria(applicationID: appID))
            options.disableDiscoveryAutostart = true
            options.startDiscoveryAfterFirstTapOnCastButton = false
            options.disableAnalyticsLogging = true
            options.stopReceiverApplicationWhenEndingSession = true
            options.physicalVolumeButtonsWillControlDeviceVolume = false
            GCKCastContext.setSharedInstanceWith(options)
        }
        return GoogleCastLink(context: GCKCastContext.sharedInstance())
    }

    private init(context: GCKCastContext) {
        self.context = context
        super.init()
        context.discoveryManager.add(self)
        context.sessionManager.add(self)
        foreground = NotificationCenter.default.addObserver(forName: UIApplication.didBecomeActiveNotification, object: nil, queue: .main) { [weak self] _ in
            MainActor.assumeIsolated { self?.becameActive() }
        }
    }

    func startDiscovery() {
        chooserDiscovering = true
        context.discoveryManager.startDiscovery()
        publishDevices()
        watchLocalNetwork()
    }

    func stopDiscovery() {
        chooserDiscovering = false
        if !suspended { context.discoveryManager.stopDiscovery() }
        browser?.cancel()
        browser = nil
    }

    func connect(to device: RecipeCastDevice) {
        guard let found = context.discoveryManager.device(withUniqueID: device.id) else {
            onEvent?(.failedToConnect)
            return
        }
        // One session at a time: one left over (resumed by the SDK) goes first.
        if context.sessionManager.currentSession != nil { context.sessionManager.endSessionAndStopCasting(true) }
        wanted = device
        if !context.sessionManager.startSession(with: found) {
            wanted = nil
            onEvent?(.failedToConnect)
        }
    }

    @discardableResult
    func send(_ message: String) -> Bool {
        guard let channel, channel.isConnected else { return false }
        return channel.sendTextMessage(message, error: nil)
    }

    func end() {
        wanted = nil
        endSuspension()
        detachChannel()
        if context.sessionManager.currentSession != nil {
            context.sessionManager.endSessionAndStopCasting(true)
        }
    }

    // MARK: - Discovery

    private func publishDevices() {
        let manager = context.discoveryManager
        let devices = (0..<manager.deviceCount).map { index -> RecipeCastDevice in
            let device = manager.device(at: index)
            let name = [device.friendlyName, device.modelName].compactMap { $0 }.first { !$0.isEmpty } ?? device.deviceID
            return RecipeCastDevice(id: device.uniqueID, name: name)
        }
        onEvent?(.devices(devices))
    }

    func didUpdateDeviceList() { publishDevices() }
    func didHaveDiscoveredDeviceWhenStartingDiscovery() { publishDevices() }

    private func watchLocalNetwork() {
        guard browser == nil else { return }
        let browser = NWBrowser(for: .bonjour(type: "_googlecast._tcp", domain: nil), using: NWParameters())
        browser.stateUpdateHandler = { [weak self] state in
            switch state {
            case .waiting(let error), .failed(let error):
                if case .dns(let code) = error, code == DNSServiceErrorType(kDNSServiceErr_PolicyDenied) {
                    self?.onEvent?(.localNetworkDenied(true))
                }
            case .ready:
                self?.onEvent?(.localNetworkDenied(false))
            default:
                break
            }
        }
        browser.browseResultsChangedHandler = { [weak self] results, _ in
            if !results.isEmpty { self?.onEvent?(.localNetworkDenied(false)) }
        }
        browser.start(queue: .main)
        self.browser = browser
    }

    // MARK: - Sessions

    private func attachChannel(to session: GCKCastSession) {
        guard channel == nil else { return }
        let channel = RecipeCastChannel(namespace: RecipeCastWire.namespace)
        let device = RecipeCastDevice(id: session.device.uniqueID, name: wanted?.name ?? session.device.friendlyName ?? "")
        channel.onConnect = { [weak self] in self?.onEvent?(.channelConnected(device)) }
        channel.onMessage = { [weak self] text in self?.onEvent?(.message(text)) }
        session.add(channel)
        self.channel = channel
    }

    private func detachChannel() {
        if let channel { context.sessionManager.currentCastSession?.remove(channel) }
        channel = nil
    }

    // The channel goes on before the session connects, so the receiver's "ready", sent the moment
    // this sender connects, isn't missed.
    func sessionManager(_ sessionManager: GCKSessionManager, willStart session: GCKCastSession) {
        guard wanted != nil else { return }
        attachChannel(to: session)
    }

    func sessionManager(_ sessionManager: GCKSessionManager, didStart session: GCKCastSession) {
        guard wanted != nil else {
            sessionManager.endSessionAndStopCasting(true)
            return
        }
        attachChannel(to: session)
    }

    func sessionManager(_ sessionManager: GCKSessionManager, didResumeCastSession session: GCKCastSession) {
        // Never asked for in this run: a session the SDK brought back by itself.
        guard wanted != nil else {
            sessionManager.endSessionAndStopCasting(true)
            return
        }
        // Ours, back after a suspension: the channel reconnects (didConnect) and the session
        // resends everything; the receiver kept the recipe up meanwhile.
        endSuspension()
        if channel == nil { attachChannel(to: session) } else if channel?.isConnected == true { channel?.onConnect?() }
    }

    func sessionManager(_ sessionManager: GCKSessionManager, didFailToStart session: GCKCastSession, withError error: Error) {
        guard wanted != nil else { return }
        wanted = nil
        detachChannel()
        onEvent?(.failedToConnect)
    }

    func sessionManager(_ sessionManager: GCKSessionManager, didEnd session: GCKCastSession, withError error: Error?) {
        sessionGone()
    }

    func sessionManager(_ sessionManager: GCKSessionManager, didSuspend session: GCKCastSession, with reason: GCKConnectionSuspendReason) {
        // The app went to the background (the phone locked: suspendSessionsWhenBackgrounded is
        // on, as iOS suspends the app's sockets anyway) or the network dropped. The showing goes
        // on: the receiver keeps the recipe up for a phone that comes back (AWAY_KEEP_MS), and the
        // SDK resumes the session once it finds the device again, so discovery runs while it is
        // suspended (it never starts by itself here). Not back within `resumeSeconds` of the app
        // being active: given up.
        guard wanted != nil else { return }
        suspended = true
        if UIApplication.shared.applicationState == .active { becameActive() }
    }

    private func becameActive() {
        guard suspended, wanted != nil else { return }
        context.discoveryManager.startDiscovery()
        resumeGiveUp?.cancel()
        resumeGiveUp = Task { @MainActor [weak self] in
            try? await Task.sleep(for: .seconds(Self.resumeSeconds))
            guard !Task.isCancelled, let self, self.suspended else { return }
            self.sessionGone()
            self.context.sessionManager.endSessionAndStopCasting(true)
        }
    }

    private func endSuspension() {
        resumeGiveUp?.cancel()
        resumeGiveUp = nil
        guard suspended else { return }
        suspended = false
        if !chooserDiscovering { context.discoveryManager.stopDiscovery() }
    }

    private func sessionGone() {
        let had = wanted != nil
        wanted = nil
        endSuspension()
        channel = nil
        if had { onEvent?(.ended) }
    }
}
