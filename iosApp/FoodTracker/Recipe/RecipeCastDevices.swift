import Foundation

// "Show on the big screen" on a Google Cast device (owner's decision 2026-12-09; protocol in
// cast-receiver/PROTOCOL.md): what one showing sends and when (`RecipeCastSender`), and the
// chooser and session around it (`RecipeCastDeviceSession`), both pure: the Cast SDK stays
// behind `RecipeCastLink` (GoogleCastLink.swift), so iosApp/RecipeConfigCheck runs this file
// with a fake link. Android: `recipe/cast/` (its own state holder over the same wire).

/// A Cast device as the chooser lists it: the SDK's unique id and the name its owner gave it.
struct RecipeCastDevice: Identifiable, Equatable {
    let id: String
    let name: String
}

/// What the link reports.
enum RecipeCastLinkEvent: Equatable {
    /// The devices discovery has found now (the receiver's app id supported), in the SDK's order.
    case devices([RecipeCastDevice])
    /// Local network access is refused (a Bonjour browse waiting with PolicyDenied), or no longer.
    case localNetworkDenied(Bool)
    /// Our channel to `device`'s receiver can carry messages (after a start or a reconnect).
    case channelConnected(RecipeCastDevice)
    /// A text message from the receiver on our namespace.
    case message(String)
    /// The session asked for could not be started.
    case failedToConnect
    /// The session went: ended by the device or the system, the device lost, or a suspension
    /// (the app in the background, the network gone) that didn't come back (GoogleCastLink).
    case ended
}

/// The Cast SDK as the session needs it (GoogleCastLink.swift; a fake in RecipeConfigCheck and in
/// demo launches). Called on the main thread only.
protocol RecipeCastLink: AnyObject {
    var onEvent: ((RecipeCastLinkEvent) -> Void)? { get set }
    func startDiscovery()
    func stopDiscovery()
    func connect(to device: RecipeCastDevice)
    @discardableResult func send(_ message: String) -> Bool
    /// Ends the session and stops the receiver app, so the TV leaves it. Sends nothing itself.
    func end()
}

/// One showing on a Cast device as the wire carries it (PROTOCOL.md "Lifecycle"): waits for the
/// receiver's `ready`, sends the deck (text first) and then the pictures once downsized, the page
/// on Previous / Next, the deck again with the same id on a theme or text change or on `need`, a
/// new id and new pictures when the recipe or its pictures change, and everything again when the
/// channel comes back.
struct RecipeCastSender {
    /// What the receiver should show.
    struct Frame: Equatable {
        var deck: RecipeCast.Deck
        var page: Int
        var facts: [String]
        var dark: Bool
        /// The app's language, a BCP 47 tag (the page's lang attribute).
        var language: String
        /// The overview's picture as the phone has it (any size), the AI dish picture or a photo.
        var dish: Data?
        var dishMadeByAi = true
        /// Step index (0-based) to its AI picture.
        var stepPictures: [Int: Data] = [:]

        var wirePictures: RecipeCastWire.Pictures {
            RecipeCastWire.Pictures(dish: dish != nil, dishMadeByAi: dishMadeByAi, steps: Set(stepPictures.keys))
        }

        /// The same recipe and pictures: only the page, theme, facts or language may differ.
        func sameContent(as other: Frame) -> Bool {
            deck == other.deck && dish == other.dish && dishMadeByAi == other.dishMadeByAi && stepPictures == other.stepPictures
        }
    }

    /// The pictures of a new deck to downsize, in the order they are sent, with the phone's bytes.
    struct PictureJob: Equatable {
        struct Item: Equatable {
            let id: String
            let data: Data
        }
        let deckId: String
        let items: [Item]
    }

    /// A downsized picture: its JPEG, or nil when it couldn't be read or made small enough.
    struct Prepared: Equatable {
        let id: String
        let jpeg: Data?
    }

    struct Output: Equatable {
        var messages: [String] = []
        var job: PictureJob? = nil
        /// The screen moved to this page (clamped to the deck): show it as Previous / Next would,
        /// sending nothing.
        var page: Int? = nil
    }

    let texts: RecipeCastWire.Texts
    private let idPrefix: String
    private var counter = 0
    private(set) var deckId: String?
    private(set) var frame: Frame?
    /// The receiver said `ready` with our version (or never answered: `readyTimedOut`).
    private(set) var ready = false
    /// The receiver doesn't read our version: don't cast to it.
    private(set) var unsupported = false
    /// Our `page` messages the receiver hasn't answered yet (PROTOCOL.md, "Moving between pages"):
    /// a receiver `page` is taken only once they all are, so quick taps don't flicker. Back to 0
    /// on (re)connecting and whenever the deck is sent in full.
    private(set) var pending = 0
    /// The current deck's pictures once downsized, in order; nil while they are being made.
    private var prepared: [Prepared]?

    init(texts: RecipeCastWire.Texts, idPrefix: String = String(UUID().uuidString.prefix(8))) {
        self.texts = texts
        self.idPrefix = idPrefix
    }

    /// Shows `new`: on the first frame or a new recipe or pictures a new deck id (and the
    /// pictures to downsize), else the page alone or the deck again under the same id.
    mutating func show(_ new: Frame) -> Output {
        guard new != frame else { return Output() }
        let old = frame
        frame = new
        if let old, deckId != nil, old.sameContent(as: new) {
            guard ready else { return Output() }
            var page = new
            page.page = old.page
            if page == old {
                guard RecipeCast.pageIn(new.page, new.deck) != RecipeCast.pageIn(old.page, old.deck) else { return Output() }
                pending += 1
                return Output(messages: [RecipeCastWire.pageMessage(deckId: deckId!, page: RecipeCast.pageIn(new.page, new.deck))])
            }
            return Output(messages: deckMessages())
        }
        counter += 1
        let id = "\(idPrefix)-\(counter)"
        deckId = id
        let order = RecipeCastWire.pictureOrder(new.deck, new.wirePictures)
        let items = order.compactMap { pictureId -> PictureJob.Item? in
            let data = pictureId == RecipeCastWire.dishPictureId ? new.dish : Int(pictureId.dropFirst("step-".count)).flatMap { new.stepPictures[$0] }
            return data.map { PictureJob.Item(id: pictureId, data: $0) }
        }
        prepared = items.isEmpty ? [] : nil
        pending = 0
        return Output(messages: ready ? deckMessages() : [], job: items.isEmpty ? nil : PictureJob(deckId: id, items: items))
    }

    /// The channel (re)connected: the receiver may have been reloaded, so wait for its `ready`.
    mutating func connected() {
        ready = false
        unsupported = false
        pending = 0
    }

    /// A message from the receiver.
    mutating func received(_ text: String) -> Output {
        switch RecipeCastWire.receiverMessage(text) {
        case .ready(let versions):
            guard versions.contains(RecipeCastWire.protocolVersion) else {
                unsupported = true
                ready = false
                return Output()
            }
            ready = true
            return Output(messages: everything())
        case .need(let id):
            guard ready, id == nil || id == deckId else { return Output() }
            return Output(messages: everything())
        case .page(let id, let shown):
            guard ready, id == deckId, var current = frame else { return Output() }
            pending = max(0, pending - 1)
            guard pending == 0 else { return Output() }
            let page = RecipeCast.pageIn(shown, current.deck)
            guard page != RecipeCast.pageIn(current.page, current.deck) else { return Output() }
            // Kept as ours first, so the update it brings back sends nothing.
            current.page = page
            frame = current
            return Output(page: page)
        case nil:
            return Output()
        }
    }

    /// No `ready` came after the channel connected (it can go out before our channel is on the
    /// session): read as a receiver of our version, which is the only one there is.
    mutating func readyTimedOut() -> Output {
        guard !ready, !unsupported else { return Output() }
        ready = true
        return Output(messages: everything())
    }

    /// The pictures of `deckId` are downsized: sent now when it is still the deck shown.
    mutating func picturesPrepared(deckId: String, _ pictures: [Prepared]) -> Output {
        guard deckId == self.deckId, prepared == nil else { return Output() }
        prepared = pictures
        return Output(messages: ready ? pictureMessages() : [])
    }

    /// Before ending the session.
    func stop() -> [String] { [RecipeCastWire.stopMessage()] }

    private func deckMessages() -> [String] {
        guard let frame, let deckId else { return [] }
        return RecipeCastWire.deckMessages(
            deckId: deckId, deck: frame.deck, page: frame.page, dark: frame.dark, language: frame.language,
            facts: frame.facts, texts: texts, pictures: frame.wirePictures
        )
    }

    private func pictureMessages() -> [String] {
        guard let deckId, let prepared else { return [] }
        let taken = Set(RecipeCastWire.picturePlan(prepared.map { ($0.id, $0.jpeg?.count) }))
        return prepared.flatMap { picture -> [String] in
            if taken.contains(picture.id), let jpeg = picture.jpeg {
                return RecipeCastWire.pictureMessages(deckId: deckId, pictureId: picture.id, jpeg: jpeg)
            }
            return [RecipeCastWire.noPictureMessage(deckId: deckId, pictureId: picture.id)]
        }
    }

    /// The deck, then the pictures that are ready (the rest follow when they are).
    private mutating func everything() -> [String] {
        pending = 0
        return deckMessages() + pictureMessages()
    }
}

/// The chooser and the session on a Cast device: what the app's sheet shows (`chooser`), the
/// device a recipe is showing on (`device`), and the messages between them through the link. The
/// page that asked is `owner`; one at a time. Timers are the caller's (`searchTimedOut`,
/// `readyTimedOut`), downsizing too (`onPictureJob`, then `picturesPrepared`).
final class RecipeCastDeviceSession {
    /// The chooser sheet.
    struct Chooser: Equatable {
        enum Status: Equatable { case searching, devices, noneFound, refused }

        var devices: [RecipeCastDevice] = []
        /// Discovery has run for a while without finding anything.
        var searchedLong = false
        var localNetworkDenied = false
        /// The device asked for, until its receiver answers.
        var connecting: RecipeCastDevice?
        /// The last device that couldn't be reached.
        var failed: RecipeCastDevice?

        var status: Status {
            if !devices.isEmpty { return .devices }
            if localNetworkDenied { return .refused }
            return searchedLong ? .noneFound : .searching
        }
    }

    /// How long discovery runs before the chooser says nothing was found (it keeps looking).
    static let searchSeconds: Double = 10
    /// How long to wait for the receiver's `ready` after the channel connected.
    static let readySeconds: Double = 3

    let link: RecipeCastLink
    private let texts: RecipeCastWire.Texts
    private(set) var chooser: Chooser?
    private(set) var owner: String?
    /// The device a recipe is showing on.
    private(set) var device: RecipeCastDevice?
    private var sender: RecipeCastSender?
    private var frame: RecipeCastSender.Frame?

    /// Something above changed.
    var onChange: (() -> Void)?
    /// Pictures to downsize off the main thread; answer with `picturesPrepared`.
    var onPictureJob: ((RecipeCastSender.PictureJob) -> Void)?
    /// The channel connected: call `readyTimedOut` after `readySeconds`.
    var onAwaitReady: (() -> Void)?
    /// The screen moved to this page by itself (touch, a remote's key) or another phone moved it:
    /// show it as Previous / Next would; nothing is sent back.
    var onScreenPage: ((Int) -> Void)?

    init(link: RecipeCastLink, texts: RecipeCastWire.Texts) {
        self.link = link
        self.texts = texts
        link.onEvent = { [weak self] event in self?.handle(event) }
    }

    /// The chooser opens for `owner`'s recipe, and discovery starts (the first time, iOS asks for
    /// Local Network access here, in context). Call `searchTimedOut` after `searchSeconds`.
    func open(owner: String, frame: RecipeCastSender.Frame) {
        if device != nil { stop() }
        self.owner = owner
        self.frame = frame
        chooser = Chooser()
        link.startDiscovery()
        onChange?()
    }

    func searchTimedOut() {
        guard chooser != nil else { return }
        chooser?.searchedLong = true
        onChange?()
    }

    /// The person picked `device`. Nothing connects by itself.
    func choose(_ device: RecipeCastDevice) {
        guard chooser != nil, chooser?.connecting == nil else { return }
        chooser?.connecting = device
        chooser?.failed = nil
        sender = nil
        onChange?()
        link.connect(to: device)
    }

    /// The sheet closed (swiped away or Cancel): a connection still being made is given up.
    func closeChooser() {
        guard chooser != nil else { return }
        let wasConnecting = chooser?.connecting != nil
        chooser = nil
        link.stopDiscovery()
        if wasConnecting {
            sender = nil
            link.end()
        }
        if device == nil { owner = nil; frame = nil }
        onChange?()
    }

    /// The page shown changed (Previous / Next, the theme, an edit, its pictures).
    func update(_ new: RecipeCastSender.Frame) {
        frame = new
        guard device != nil, var sender else { return }
        let output = sender.show(new)
        self.sender = sender
        perform(output)
    }

    /// Stop on the phone, the page left: "stop", then the session ends. (The app in the background
    /// doesn't stop a Cast device's showing: cast-receiver/PROTOCOL.md, "Lifecycle".)
    func stop() {
        if let sender, device != nil {
            for message in sender.stop() { link.send(message) }
        }
        let had = device != nil || chooser?.connecting != nil
        device = nil
        sender = nil
        chooser = nil
        owner = nil
        frame = nil
        link.stopDiscovery()
        if had { link.end() }
        onChange?()
    }

    func readyTimedOut() {
        guard var sender, chooser?.connecting != nil || device != nil else { return }
        let output = sender.readyTimedOut()
        self.sender = sender
        perform(output)
        becameReady()
    }

    func picturesPrepared(deckId: String, _ pictures: [RecipeCastSender.Prepared]) {
        guard var sender else { return }
        let output = sender.picturesPrepared(deckId: deckId, pictures)
        self.sender = sender
        perform(output)
    }

    private func handle(_ event: RecipeCastLinkEvent) {
        switch event {
        case .devices(let devices):
            guard chooser != nil else { return }
            chooser?.devices = devices
            onChange?()
        case .localNetworkDenied(let denied):
            guard chooser != nil else { return }
            chooser?.localNetworkDenied = denied
            onChange?()
        case .channelConnected(let connected):
            // A new session for the device asked for, or the same device's channel back.
            let target = chooser?.connecting ?? device
            guard let target, target.id == connected.id, let frame else { return }
            var sender = self.sender ?? RecipeCastSender(texts: texts)
            sender.connected()
            let output = sender.show(frame)
            self.sender = sender
            perform(output)
            onAwaitReady?()
        case .message(let text):
            guard var sender else { return }
            let output = sender.received(text)
            self.sender = sender
            if sender.unsupported {
                fail()
                return
            }
            perform(output)
            becameReady()
            if let page = output.page, device != nil {
                frame?.page = page
                onScreenPage?(page)
            }
        case .failedToConnect:
            fail()
        case .ended:
            if chooser?.connecting != nil {
                fail()
            } else if device != nil {
                device = nil
                sender = nil
                owner = nil
                frame = nil
                onChange?()
            }
        }
    }

    /// While connecting, the receiver's `ready` (or its timeout) is the moment the recipe shows.
    private func becameReady() {
        guard let connecting = chooser?.connecting, sender?.ready == true else { return }
        device = connecting
        chooser = nil
        link.stopDiscovery()
        onChange?()
    }

    private func fail() {
        let target = chooser?.connecting ?? device
        let wasShowing = device != nil
        sender = nil
        device = nil
        link.end()
        if chooser != nil {
            chooser?.connecting = nil
            chooser?.failed = target
        } else if wasShowing {
            owner = nil
            frame = nil
        }
        onChange?()
    }

    private func perform(_ output: RecipeCastSender.Output) {
        for message in output.messages { link.send(message) }
        if let job = output.job { onPictureJob?(job) }
    }
}

/// The link in demo launches (`-demoCastDevice`): discovers nothing and sends nothing; the demo
/// says what it "finds" (`emit`), and a device chosen "connects" a second later (`answer`), so
/// every state can be shown, and the whole flow walked, without a Cast device.
final class DemoCastLink: RecipeCastLink {
    enum Answer { case connect, hold, fail }

    var onEvent: ((RecipeCastLinkEvent) -> Void)?
    var answer = Answer.connect

    func emit(_ event: RecipeCastLinkEvent) { onEvent?(event) }
    func startDiscovery() {}
    func stopDiscovery() {}
    func connect(to device: RecipeCastDevice) {
        let answer = answer
        self.answer = .connect
        guard answer != .hold else { return }
        DispatchQueue.main.asyncAfter(deadline: .now() + 1) { [weak self] in
            guard answer == .connect else { self?.onEvent?(.failedToConnect); return }
            self?.onEvent?(.channelConnected(device))
            self?.onEvent?(.message(#"{"v":1,"t":"ready","versions":[1]}"#))
        }
    }
    func send(_ message: String) -> Bool { true }
    func end() {}
}
