import Foundation

/// Google Cast's wire for "Show on the big screen" (owner's decision 2026-12-09, "Chromecast should
/// be inbuild"; protocol in cast-receiver/PROTOCOL.md): what the phone sends our receiver page on a
/// Cast device, built from the same `RecipeCast.Deck` the second screen draws. A port of Android's
/// `shared/.../recipe/RecipeCastWire.kt`; both run
/// `shared/src/androidHostTest/fixtures/recipe_cast_wire.json` (iOS: `iosApp/RecipeConfigCheck/check.sh`).
/// Pure: no UIKit and no Cast SDK type.
///
/// Messages are written by one JSON writer (`json(_:)`): keys in a fixed order, compact, only the
/// quote, the backslash and U+0000 to U+001F escaped, everything else as itself in UTF-8, so a
/// message's size, and so where a long recipe is split, is the same as on Android.
/// `JSONSerialization` would escape "/" and is not used to write.
enum RecipeCastWire {
    /// The protocol's version, the "v" of every message.
    static let protocolVersion = 1
    /// Our channel's namespace, on the sender and in the receiver's CastReceiverOptions.
    static let namespace = "urn:x-cast:com.foodtracker.recipe"
    /// Google's limit on one message, 64 KB (developers.google.com/cast/docs/media/messages).
    static let transportLimitBytes = 65_536
    /// The most one of our messages takes, in UTF-8 bytes: room for the transport's envelope.
    static let messageMaxBytes = 60_000
    /// Base64 characters in one picture part.
    static let picturePartChars = 40_000
    /// The largest picture sent, in bytes after downsizing.
    static let pictureMaxBytes = 100_000
    /// Most pictures in one deck.
    static let picturesMax = 4
    /// Most picture bytes in one deck.
    static let picturesMaxTotalBytes = 300_000
    static let stepMaxChars = 2_000
    static let titleMaxChars = 200
    static let labelMaxChars = 100
    static let amountMaxChars = 60
    static let nameMaxChars = 120
    static let factsMax = 4
    static let pictureType = "image/jpeg"
    /// The overview's picture: the AI dish picture, an imported recipe's photo or the person's first photo.
    static let dishPictureId = "dish"
    /// Step `index` (0-based)'s AI picture.
    static func stepPictureId(_ index: Int) -> String { "step-\(index)" }

    /// One downsizing try: the long edge in pixels and the JPEG quality (0 to 100).
    struct PictureSize: Equatable {
        let longEdge: Int
        let quality: Int
    }

    /// Tried in order until the JPEG is at most `pictureMaxBytes`; never enlarging. None small
    /// enough: the picture is not sent (`RecipeCastPictureSizer`).
    static let pictureSizes = [
        PictureSize(longEdge: 960, quality: 75),
        PictureSize(longEdge: 800, quality: 70),
        PictureSize(longEdge: 720, quality: 60),
        PictureSize(longEdge: 560, quality: 55),
    ]

    /// Every text the big screen shows that is not the recipe's own, already in the app's language.
    struct Texts {
        var ingredients: String
        var tip: String
        var hint: String
        var dishCaption: String
        var stepCaption: String
        var stepLabel: (_ step: Int, _ of: Int) -> String
        var more: (_ count: Int) -> String
        /// The overview's hint on a screen that can be touched ("Tap or swipe to move between
        /// steps."); nil sends none and the receiver shows `hint` there too.
        var touchHint: String? = nil
    }

    /// The pictures the phone has: the overview's (`dishMadeByAi` false for the person's or an
    /// imported photo, which get no caption) and the 0-based steps with an AI picture.
    struct Pictures: Equatable {
        var dish = false
        var dishMadeByAi = true
        var steps: Set<Int> = []
    }

    // MARK: - The JSON writer

    /// A JSON value as the wire writes it; objects keep their keys in the order given.
    indirect enum Value {
        case null
        case string(String)
        case int(Int)
        case bool(Bool)
        case array([Value])
        case object([(String, Value)])
        /// JSON already written.
        case raw(String)
    }

    static func json(_ value: Value) -> String {
        var out = ""
        write(value, into: &out)
        return out
    }

    private static func write(_ value: Value, into out: inout String) {
        switch value {
        case .null: out += "null"
        case .string(let s): out += jsonString(s)
        case .int(let i): out += String(i)
        case .bool(let b): out += b ? "true" : "false"
        case .raw(let r): out += r
        case .array(let items):
            out += "["
            for (i, item) in items.enumerated() {
                if i > 0 { out += "," }
                write(item, into: &out)
            }
            out += "]"
        case .object(let entries):
            out += "{"
            for (i, (key, item)) in entries.enumerated() {
                if i > 0 { out += "," }
                out += jsonString(key)
                out += ":"
                write(item, into: &out)
            }
            out += "}"
        }
    }

    private static let hex = Array("0123456789abcdef".unicodeScalars)

    /// A JSON string escaping only the quote, the backslash and U+0000 to U+001F (b, t, n, f, r by
    /// letter, the rest as a lower-case \\u00xx).
    static func jsonString(_ text: String) -> String {
        var scalars = String.UnicodeScalarView()
        scalars.append("\"")
        for s in text.unicodeScalars {
            switch s.value {
            case 0x22: scalars.append("\\"); scalars.append("\"")
            case 0x5C: scalars.append("\\"); scalars.append("\\")
            case 0x08: scalars.append("\\"); scalars.append("b")
            case 0x09: scalars.append("\\"); scalars.append("t")
            case 0x0A: scalars.append("\\"); scalars.append("n")
            case 0x0C: scalars.append("\\"); scalars.append("f")
            case 0x0D: scalars.append("\\"); scalars.append("r")
            case 0..<0x20:
                scalars.append("\\"); scalars.append("u"); scalars.append("0"); scalars.append("0")
                scalars.append(hex[Int(s.value >> 4)]); scalars.append(hex[Int(s.value & 15)])
            default: scalars.append(s)
            }
        }
        scalars.append("\"")
        return String(scalars)
    }

    /// A message's size on the wire, in UTF-8 bytes.
    static func jsonBytes(_ message: String) -> Int { message.utf8.count }

    /// `text` cut to at most `max` Unicode code points.
    static func cut(_ text: String, _ max: Int) -> String {
        let scalars = text.unicodeScalars
        guard scalars.count > max else { return text }
        return String(String.UnicodeScalarView(scalars.prefix(max)))
    }

    private static func object(_ entries: (String, Value)...) -> Value { .object(entries) }
    private static func string(_ s: String?) -> Value { s.map(Value.string) ?? .null }

    // MARK: - Messages

    /// The messages that put `deck` on the receiver at `page` (kept on the deck): "deck", then,
    /// only when the steps don't all fit in it, "steps" messages with the rest in order.
    /// `deckId` names this content and its pictures: the same id when only the page, theme or texts
    /// changed, a new one when the recipe or its pictures changed.
    static func deckMessages(
        deckId: String,
        deck: RecipeCast.Deck,
        page: Int,
        dark: Bool,
        language: String,
        facts: [String],
        texts: Texts,
        pictures: Pictures = Pictures()
    ) -> [String] {
        let overview = RecipeCast.overview(deck)
        let side = RecipeCast.side(deck)
        // Only what some page lists; the rest is counted in "more".
        let sent = deck.ingredients.prefix(max(overview.shown.count, side.shown.count))
        let lastIndex = deck.steps.count - 1
        let steps: [Value] = deck.steps.enumerated().map { index, text in
            let picture: Value = deck.numbered && pictures.steps.contains(index)
                ? object(("id", .string(stepPictureId(index))), ("caption", .string(cut(texts.stepCaption, labelMaxChars))))
                : .null
            let tip: Value = index == lastIndex ? string(deck.tip.map { cut($0, stepMaxChars) }) : .null
            return object(
                ("label", .string(cut(texts.stepLabel(index + 1, deck.steps.count), labelMaxChars))),
                ("text", .string(cut(text, stepMaxChars))),
                ("picture", picture),
                ("tip", tip)
            )
        }
        func moreOf(_ count: Int) -> Value { count > 0 ? .string(cut(texts.more(count), labelMaxChars)) : .null }
        let dish: Value = pictures.dish
            ? object(("id", .string(dishPictureId)), ("caption", pictures.dishMadeByAi ? .string(cut(texts.dishCaption, labelMaxChars)) : .null))
            : .null
        // Everything but the steps, written once.
        let ingredients = json(.array(sent.map {
            object(("amount", .string(cut($0.amount, amountMaxChars))), ("name", .string(cut($0.name, nameMaxChars))), ("atHome", .bool($0.atHome)))
        }))
        let head: [(String, Value)] = [
            ("v", .int(protocolVersion)),
            ("t", .string("deck")),
            ("deck", .string(deckId)),
            ("page", .int(RecipeCast.pageIn(page, deck))),
            ("theme", .string(dark ? "dark" : "light")),
            ("lang", .string(language)),
            ("title", .string(cut(deck.title, titleMaxChars))),
            ("facts", .array(facts.prefix(factsMax).map { .string(cut($0, labelMaxChars)) })),
            ("labels", object(
                ("ingredients", .string(cut(texts.ingredients, labelMaxChars))),
                ("tip", .string(cut(texts.tip, labelMaxChars))),
                ("hint", deck.steps.isEmpty ? .null : .string(cut(texts.hint, labelMaxChars))),
                ("touchHint", deck.steps.isEmpty ? .null : texts.touchHint.map { .string(cut($0, labelMaxChars)) } ?? .null)
            )),
            ("ingredients", .raw(ingredients)),
            ("overview", object(("count", .int(overview.shown.count)), ("more", moreOf(overview.more)))),
            ("side", object(("count", .int(side.shown.count)), ("more", moreOf(side.more)))),
            ("picture", dish),
            ("numbered", .bool(deck.numbered)),
            ("stepCount", .int(steps.count)),
        ]
        let writtenSteps = steps.map { json($0) }
        func deckWith(_ count: Int) -> String {
            json(.object(head + [("steps", .array(writtenSteps.prefix(count).map(Value.raw)))]))
        }

        // As many steps as fit in the deck message, the rest in "steps" messages packed in order.
        var inDeck = steps.count
        var first = deckWith(inDeck)
        while inDeck > 0 && jsonBytes(first) > messageMaxBytes {
            inDeck -= 1
            first = deckWith(inDeck)
        }
        var messages = [first]
        var from = inDeck
        while from < steps.count {
            let start = from
            func stepsMessage(_ end: Int) -> String {
                json(object(
                    ("v", .int(protocolVersion)),
                    ("t", .string("steps")),
                    ("deck", .string(deckId)),
                    ("from", .int(start)),
                    ("steps", .array(writtenSteps[start..<end].map(Value.raw)))
                ))
            }
            var end = start + 1
            while end < steps.count && jsonBytes(stepsMessage(end + 1)) <= messageMaxBytes { end += 1 }
            messages.append(stepsMessage(end))
            from = end
        }
        return messages
    }

    /// Shows `page` of the deck `deckId`; the sender keeps it on the deck (`RecipeCast.pageIn`).
    static func pageMessage(deckId: String, page: Int) -> String {
        json(object(("v", .int(protocolVersion)), ("t", .string("page")), ("deck", .string(deckId)), ("page", .int(page))))
    }

    /// Ends the showing; the sender then ends the session.
    static func stopMessage() -> String {
        json(object(("v", .int(protocolVersion)), ("t", .string("stop"))))
    }

    /// Picture `pictureId` of `deckId` won't come: the page is laid out without it.
    static func noPictureMessage(deckId: String, pictureId: String) -> String {
        json(object(("v", .int(protocolVersion)), ("t", .string("noPicture")), ("deck", .string(deckId)), ("id", .string(pictureId))))
    }

    /// Picture `pictureId` of `deckId` (`jpeg`, already downsized) as "picture" messages: its
    /// standard base64 (padding, no line breaks) in parts of `picturePartChars`, sent in order.
    static func pictureMessages(deckId: String, pictureId: String, jpeg: Data) -> [String] {
        let data = Array(jpeg.base64EncodedString().utf8)
        let parts = max(1, (data.count + picturePartChars - 1) / picturePartChars)
        return (0..<parts).map { part in
            let slice = data[min(data.count, part * picturePartChars)..<min(data.count, (part + 1) * picturePartChars)]
            return json(object(
                ("v", .int(protocolVersion)),
                ("t", .string("picture")),
                ("deck", .string(deckId)),
                ("id", .string(pictureId)),
                ("type", .string(pictureType)),
                ("bytes", .int(jpeg.count)),
                ("part", .int(part)),
                ("parts", .int(parts)),
                ("data", .string(String(decoding: slice, as: UTF8.self)))
            ))
        }
    }

    /// The ids of the pictures a deck names, in the order they are sent: the overview's, then
    /// steps by index (numbered decks only, steps the deck has).
    static func pictureOrder(_ deck: RecipeCast.Deck, _ pictures: Pictures) -> [String] {
        (pictures.dish ? [dishPictureId] : [])
            + (deck.numbered ? pictures.steps.filter { $0 >= 0 && $0 < deck.steps.count }.sorted().map(stepPictureId) : [])
    }

    /// Which pictures to send, in `pictureOrder`'s order: `sizes` gives each id's bytes after
    /// downsizing (nil when it couldn't be made small enough). Taken while at most
    /// `pictureMaxBytes`, fewer than `picturesMax` are taken and the total stays within
    /// `picturesMaxTotalBytes` (a later, smaller one can still fit); the rest get `noPictureMessage`.
    static func picturePlan(_ sizes: [(String, Int?)]) -> [String] {
        var taken: [String] = []
        var total = 0
        for (id, size) in sizes {
            guard let size, size > 0, size <= pictureMaxBytes else { continue }
            if taken.count >= picturesMax || total + size > picturesMaxTotalBytes { continue }
            taken.append(id)
            total += size
        }
        return taken
    }

    /// What the receiver says to the sender.
    enum ReceiverMessage: Equatable {
        /// Sent when a sender connects: the protocol versions it reads.
        case ready(versions: [Int])
        /// It has no deck `deckId`: send the deck again, then its pictures.
        case need(deckId: String?)
        /// The screen shows `page` of deck `deckId`: it moved by itself (touch, a remote's key),
        /// another phone moved it, or it answers one of our own `page` messages (PROTOCOL.md,
        /// "Moving between pages"). Never answered.
        case page(deckId: String, page: Int)
    }

    /// `text` from the receiver, or nil when it is not one we read: ignore it.
    static func receiverMessage(_ text: String) -> ReceiverMessage? {
        guard let root = (try? JSONSerialization.jsonObject(with: Data(text.utf8))) as? [String: Any] else { return nil }
        switch root["t"] as? String {
        case "ready":
            let versions = (root["versions"] as? [Any] ?? []).compactMap { item -> Int? in
                guard let number = item as? NSNumber, CFGetTypeID(number) != CFBooleanGetTypeID(),
                      !CFNumberIsFloatType(number) else { return nil }
                return number.intValue
            }
            return .ready(versions: versions)
        case "need":
            return .need(deckId: root["deck"] as? String)
        case "page":
            guard let deck = root["deck"] as? String, let number = root["page"] as? NSNumber,
                  CFGetTypeID(number) != CFBooleanGetTypeID(), !CFNumberIsFloatType(number), number.intValue >= 0 else { return nil }
            return .page(deckId: deck, page: number.intValue)
        default:
            return nil
        }
    }
}
