import CoreGraphics
import CoreImage
import CoreText
import Foundation
import ImageIO
import Vision

// Synthetic dot-matrix dates through Vision, plain and after DateImageCleanup, on the Mac.
// Run with measure.sh. Prints how many of the pictures each pass reads.

let glyphs: [Character: [String]] = [
    "0": ["01110", "10001", "10011", "10101", "11001", "10001", "01110"],
    "1": ["00100", "01100", "00100", "00100", "00100", "00100", "01110"],
    "2": ["01110", "10001", "00001", "00010", "00100", "01000", "11111"],
    "3": ["11111", "00010", "00100", "00010", "00001", "10001", "01110"],
    "4": ["00010", "00110", "01010", "10010", "11111", "00010", "00010"],
    "5": ["11111", "10000", "11110", "00001", "00001", "10001", "01110"],
    "6": ["00110", "01000", "10000", "11110", "10001", "10001", "01110"],
    "7": ["11111", "00001", "00010", "00100", "01000", "01000", "01000"],
    "8": ["01110", "10001", "10001", "01110", "10001", "10001", "01110"],
    "9": ["01110", "10001", "10001", "01111", "00001", "00010", "01100"],
    ".": ["00000", "00000", "00000", "00000", "00000", "01100", "01100"],
    ":": ["00000", "01100", "01100", "00000", "01100", "01100", "00000"],
    "/": ["00001", "00001", "00010", "00100", "01000", "10000", "10000"],
    "*": ["00000", "00100", "10101", "01110", "10101", "00100", "00000"],
    "T": ["11111", "00100", "00100", "00100", "00100", "00100", "00100"],
    "M": ["10001", "11011", "10101", "10101", "10001", "10001", "10001"],
    "-": ["00000", "00000", "00000", "11111", "00000", "00000", "00000"],
    " ": ["00000", "00000", "00000", "00000", "00000", "00000", "00000"],
]

struct Case {
    let name: String
    let dotMatrix: String       // the date, in dots
    let after: String           // dots after it on the same line (a time, batch codes)
    let smallBefore: String?    // small ordinary text before it ("BEST FØR")
    let smallAfter: String?     // small ordinary text after it
    let expected: String        // yyyy-MM-dd
}

let cases = [
    Case(name: "carton top", dotMatrix: "07.11.22", after: "  06:43 *1503 T51", smallBefore: nil, smallAfter: nil, expected: "2022-11-07"),
    Case(name: "best før", dotMatrix: "24.04 18", after: "", smallBefore: "BEST FØR", smallAfter: "07:12M311-6 TRONDHEIM", expected: "2018-04-24"),
    Case(name: "plain", dotMatrix: "15.03.27", after: "", smallBefore: nil, smallAfter: nil, expected: "2027-03-15"),
    Case(name: "four-digit year", dotMatrix: "03.12.2026", after: "  L4", smallBefore: nil, smallAfter: nil, expected: "2026-12-03"),
    Case(name: "slashes", dotMatrix: "28/02/26", after: "  12:05", smallBefore: nil, smallAfter: nil, expected: "2026-02-28"),
]

/// Renders one picture: a carton-coloured ground, the date in dots `height` pixels tall.
func render(_ c: Case, height: CGFloat, dotFill: CGFloat, lightOnDark: Bool, blur: Double) -> CGImage {
    let pitch = height / 7
    let text = Array(c.dotMatrix + c.after)
    let smallFont = max(height * 0.35, 8)
    let beforeWidth: CGFloat = c.smallBefore == nil ? 0 : smallFont * 3.2
    let width = Int(beforeWidth + CGFloat(text.count) * pitch * 6 + pitch * 8 + (c.smallAfter == nil ? 0 : smallFont * 8))
    let imageHeight = Int(height * 3.2)
    let space = CGColorSpaceCreateDeviceRGB()
    let ctx = CGContext(data: nil, width: width, height: imageHeight, bitsPerComponent: 8, bytesPerRow: 0,
                        space: space, bitmapInfo: CGImageAlphaInfo.premultipliedLast.rawValue)!
    let ground = lightOnDark ? CGColor(red: 0.18, green: 0.22, blue: 0.35, alpha: 1) : CGColor(red: 0.93, green: 0.91, blue: 0.86, alpha: 1)
    let ink = lightOnDark ? CGColor(red: 0.92, green: 0.92, blue: 0.9, alpha: 1) : CGColor(red: 0.12, green: 0.14, blue: 0.2, alpha: 1)
    ctx.setFillColor(ground)
    ctx.fill(CGRect(x: 0, y: 0, width: width, height: imageHeight))
    // A fold's shading across the carton.
    ctx.setFillColor(CGColor(gray: lightOnDark ? 1 : 0, alpha: 0.06))
    ctx.fill(CGRect(x: 0, y: 0, width: width, height: imageHeight / 3))
    var x = pitch * 4 + beforeWidth
    let baseY = (CGFloat(imageHeight) - height) / 2
    let dot = pitch * dotFill
    var rng = SystemRandomNumberGenerator()
    ctx.setFillColor(ink)
    for ch in text {
        let rows = glyphs[ch] ?? glyphs[" "]!
        for (r, row) in rows.enumerated() {
            for (col, bit) in row.enumerated() where bit == "1" {
                let jitter = { CGFloat(Double.random(in: -0.08...0.08, using: &rng)) * pitch }
                let cx = x + CGFloat(col) * pitch + pitch / 2 + jitter()
                let cy = baseY + CGFloat(6 - r) * pitch + pitch / 2 + jitter()
                ctx.fillEllipse(in: CGRect(x: cx - dot / 2, y: cy - dot / 2, width: dot, height: dot))
            }
        }
        x += pitch * 6
    }
    func small(_ s: String, at px: CGFloat, lines: Int) {
        let font = CTFontCreateWithName("Helvetica-Bold" as CFString, smallFont, nil)
        let parts = lines == 2 ? s.split(separator: " ").map(String.init) : [s]
        for (i, part) in parts.enumerated() {
            let attr = NSAttributedString(string: part, attributes: [
                NSAttributedString.Key(kCTFontAttributeName as String): font,
                NSAttributedString.Key(kCTForegroundColorAttributeName as String): ink,
            ])
            let line = CTLineCreateWithAttributedString(attr)
            ctx.textPosition = CGPoint(x: px, y: baseY + height - smallFont * CGFloat(i + 1) * 1.1)
            CTLineDraw(line, ctx)
        }
    }
    if let before = c.smallBefore { small(before, at: pitch, lines: 2) }
    if let afterText = c.smallAfter { small(afterText, at: x + pitch * 2, lines: 1) }
    var image = CIImage(cgImage: ctx.makeImage()!)
    if blur > 0 {
        image = image.clampedToExtent().applyingGaussianBlur(sigma: blur).cropped(to: image.extent)
    }
    // Sensor noise.
    let noise = CIFilter(name: "CIRandomGenerator")!.outputImage!
        .applyingFilter("CIColorMatrix", parameters: [
            "inputRVector": CIVector(x: 0.08, y: 0, z: 0, w: 0), "inputGVector": CIVector(x: 0.08, y: 0, z: 0, w: 0),
            "inputBVector": CIVector(x: 0.08, y: 0, z: 0, w: 0), "inputAVector": CIVector(x: 0, y: 0, z: 0, w: 1),
            "inputBiasVector": CIVector(x: -0.04, y: -0.04, z: -0.04, w: 0),
        ])
        .cropped(to: image.extent)
    image = noise.applyingFilter("CIAdditionCompositing", parameters: [kCIInputBackgroundImageKey: image])
    return context.createCGImage(image, from: image.extent)!
}

let context = CIContext(options: [.useSoftwareRenderer: false])

/// Text Vision reads in a picture. `languageCorrection` was on before this change.
func recognise(_ image: CGImage, languageCorrection: Bool = false) -> [VNRecognizedTextObservation] {
    let request = VNRecognizeTextRequest()
    request.recognitionLevel = .accurate
    request.usesLanguageCorrection = languageCorrection
    let handler = VNImageRequestHandler(cgImage: image, options: [:])
    try? handler.perform([request])
    return request.results ?? []
}

func lines(_ observations: [VNRecognizedTextObservation]) -> [String] {
    observations.compactMap { $0.topCandidates(1).first?.string }
}

let referenceYear = 2026
let isoDay: DateFormatter = {
    let f = DateFormatter()
    f.dateFormat = "yyyy-MM-dd"
    f.locale = Locale(identifier: "en_US_POSIX")
    return f
}()

/// Before: the frame's text with language correction, the old parser, the first date decides.
func readBefore(_ image: CGImage) -> String? {
    OldDateParser.extractDate(from: lines(recognise(image, languageCorrection: true))).map(isoDay.string)
}

/// After, one frame: the plain read, then the clean-up pass when it found nothing worth a vote,
/// as `CameraScannerViewController.readDates` does.
func readAfter(_ image: CGImage, cleansUp: Bool) -> [DateOcrResult] {
    let plain = recognise(image)
    let candidates = DateOcrParser.parseCandidates(lines(plain), referenceYear: referenceYear)
    let worth = { (found: [DateOcrResult]) in found.contains { $0.confidence >= DateOcrParser.minConfidence } }
    guard cleansUp, !worth(candidates) else { return candidates }
    let ci = CIImage(cgImage: image)
    let textHeight = DateImageCleanup.textHeight(observations: plain, regionHeight: ci.extent.height)
    for cleaned in DateImageCleanup.cleaned(ci, textHeight: textHeight, context: context) {
        guard let cg = context.createCGImage(cleaned, from: cleaned.extent) else { continue }
        let found = DateOcrParser.parseCandidates(lines(recognise(cg)), referenceYear: referenceYear)
        if worth(found) { return found }
    }
    return candidates
}

struct Config {
    let c: Case
    let height: CGFloat
    let fill: CGFloat
    let lightOnDark: Bool
    let blur: Double
}
var configs: [Config] = []
for c in cases {
    for lightOnDark in [false, true] {
        for h in [CGFloat(14), 18, 24, 32, 48] {
            for fill in [CGFloat(0.45), 0.6, 0.8] {
                for blur in [0.0, 1.0] {
                    configs.append(Config(c: c, height: h, fill: fill, lightOnDark: lightOnDark, blur: blur))
                }
            }
        }
    }
}

/// Frames per picture, as the camera sees one pack a few times a second (each with its own dot
/// jitter and noise).
let framesPerPicture = 4
let frameStep: TimeInterval = 0.15

struct Outcome {
    var beforeFrame: [String?] = []          // the old reading of each frame
    var plainFrame: [String?] = []           // the new parser on the plain read only
    var afterFrame: [String?] = []           // plain, then cleaned: the best date of each frame
    var accepted: String?                    // what the vote accepted over the frames
    var plainSeconds = 0.0
    var cleanSeconds = 0.0
}

var outcomes = [Outcome](repeating: Outcome(), count: configs.count)
let lock = NSLock()
DispatchQueue.concurrentPerform(iterations: configs.count) { index in
    let config = configs[index]
    var outcome = Outcome()
    var vote = DateReadVote()
    for frame in 0..<framesPerPicture {
        let image = render(config.c, height: config.height, dotFill: config.fill, lightOnDark: config.lightOnDark, blur: config.blur)
        outcome.beforeFrame.append(readBefore(image))
        var t = Date()
        let plainOnly = readAfter(image, cleansUp: false)
        outcome.plainSeconds += Date().timeIntervalSince(t)
        outcome.plainFrame.append(plainOnly.filter { $0.confidence >= DateOcrParser.minConfidence }.max { $0.confidence < $1.confidence }?.day.description)
        t = Date()
        let candidates = readAfter(image, cleansUp: true)
        outcome.cleanSeconds += Date().timeIntervalSince(t)
        outcome.afterFrame.append(candidates.filter { $0.confidence >= DateOcrParser.minConfidence }.max { $0.confidence < $1.confidence }?.day.description)
        if outcome.accepted == nil, let accepted = vote.add(candidates, at: Double(frame) * frameStep) {
            outcome.accepted = accepted.day.description
        }
    }
    lock.withLock { outcomes[index] = outcome }
}

func tally(_ reads: [String?], _ expected: String) -> (right: Int, wrong: Int) {
    (reads.filter { $0 == expected }.count, reads.filter { $0 != nil && $0 != expected }.count)
}
var frameTotal = 0
var before = (right: 0, wrong: 0), plain = (right: 0, wrong: 0), after = (right: 0, wrong: 0)
var beforeDecides = (right: 0, wrong: 0), voted = (right: 0, wrong: 0)
var plainSeconds = 0.0, cleanSeconds = 0.0
var perCase: [String: (Int, Int, Int)] = [:]
for (config, outcome) in zip(configs, outcomes) {
    let expected = config.c.expected
    frameTotal += framesPerPicture
    for (sum, reads) in [(\Outcome.beforeFrame, 0), (\Outcome.plainFrame, 1), (\Outcome.afterFrame, 2)].map({ (outcome[keyPath: $0.0], $0.1) }) {
        let t = tally(sum, expected)
        switch reads {
        case 0: before.right += t.right; before.wrong += t.wrong
        case 1: plain.right += t.right; plain.wrong += t.wrong
        default: after.right += t.right; after.wrong += t.wrong
        }
    }
    // Before, the first frame that read a date decided.
    let first = outcome.beforeFrame.compactMap { $0 }.first
    if first == expected { beforeDecides.right += 1 } else if first != nil { beforeDecides.wrong += 1 }
    if outcome.accepted == expected { voted.right += 1 } else if outcome.accepted != nil { voted.wrong += 1 }
    var row = perCase[config.c.name] ?? (0, 0, 0)
    row.0 += 1
    if first == expected { row.1 += 1 }
    if outcome.accepted == expected { row.2 += 1 }
    perCase[config.c.name] = row
    if CommandLine.arguments.contains("-v") {
        print("\(config.c.name)\t\(config.lightOnDark ? "light" : "dark")\th=\(Int(config.height))\tfill=\(config.fill)\tblur=\(config.blur)\tbefore=\(outcome.beforeFrame.map { $0 ?? "-" })\tafter=\(outcome.afterFrame.map { $0 ?? "-" })\taccepted=\(outcome.accepted ?? "-")")
    }
    plainSeconds += outcome.plainSeconds
    cleanSeconds += outcome.cleanSeconds
}
print("\(configs.count) pictures × \(framesPerPicture) frames (dot-matrix dates beside times, codes and small text; 14–48 px tall, three dot sizes, sharp and blurred, dark and light print)")
print("Per frame (\(frameTotal)):            right  wrong date")
print(String(format: "  before (old parser, correction on) %5d  %5d", before.right, before.wrong))
print(String(format: "  new parser, plain read only        %5d  %5d", plain.right, plain.wrong))
print(String(format: "  new parser, plain then clean-up    %5d  %5d", after.right, after.wrong))
print("Per picture (\(configs.count)), what the scanner takes:")
print(String(format: "  before: first frame with a date    %5d  %5d", beforeDecides.right, beforeDecides.wrong))
print(String(format: "  after: the vote over the frames    %5d  %5d", voted.right, voted.wrong))
for name in cases.map(\.name) {
    let row = perCase[name]!
    print("    \(name): before \(row.1)/\(row.0), after \(row.2)/\(row.0)")
}
print(String(format: "Time per frame on this Mac (\(ProcessInfo.processInfo.activeProcessorCount) reads at once): plain read %.0f ms, plain then clean-up %.0f ms",
             plainSeconds / Double(frameTotal) * 1000, cleanSeconds / Double(frameTotal) * 1000))
