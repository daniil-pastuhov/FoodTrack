// Measures reading dot-matrix dates (run with measure.sh): renders the owner's carton layouts as
// dot grids (5x7 dots, jittered, with sensor noise, sizes, polarities, a slight blur, tilts),
// several frames each, and reads them as the scanner did before the date-scan work, as it did
// with one clean-up blur, and as it does now (DateImageCleanup.readAgain: two blurs, then the crop
// turned level), counting right and wrong days per frame and what the vote accepts per picture.
// An argument (a layout's first letters) measures only that layout; -v prints every picture.
import CoreGraphics
import CoreImage
import Foundation
import ImageIO
import Vision

let g: [Character: [String]] = [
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
    ",": ["00000", "00000", "00000", "00000", "01100", "00100", "01000"],
    ":": ["00000", "01100", "01100", "00000", "01100", "01100", "00000"],
    "/": ["00001", "00001", "00010", "00100", "01000", "10000", "10000"],
    "*": ["00000", "00100", "10101", "01110", "10101", "00100", "00000"],
    "-": ["00000", "00000", "00000", "11111", "00000", "00000", "00000"],
    " ": ["00000", "00000", "00000", "00000", "00000", "00000", "00000"],
    "A": ["01110", "10001", "10001", "11111", "10001", "10001", "10001"],
    "Å": ["00100", "01010", "01110", "10001", "11111", "10001", "10001"],
    "B": ["11110", "10001", "10001", "11110", "10001", "10001", "11110"],
    "D": ["11110", "10001", "10001", "10001", "10001", "10001", "11110"],
    "E": ["11111", "10000", "10000", "11110", "10000", "10000", "11111"],
    "F": ["11111", "10000", "10000", "11110", "10000", "10000", "10000"],
    "G": ["01110", "10001", "10000", "10111", "10001", "10001", "01111"],
    "H": ["10001", "10001", "10001", "11111", "10001", "10001", "10001"],
    "I": ["01110", "00100", "00100", "00100", "00100", "00100", "01110"],
    "K": ["10001", "10010", "10100", "11000", "10100", "10010", "10001"],
    "L": ["10000", "10000", "10000", "10000", "10000", "10000", "11111"],
    "M": ["10001", "11011", "10101", "10101", "10001", "10001", "10001"],
    "N": ["10001", "11001", "10101", "10011", "10001", "10001", "10001"],
    "O": ["01110", "10001", "10001", "10001", "10001", "10001", "01110"],
    "Ø": ["01111", "10011", "10101", "10101", "10101", "11001", "11110"],
    "R": ["11110", "10001", "10001", "11110", "10100", "10010", "10001"],
    "S": ["01111", "10000", "10000", "01110", "00001", "00001", "11110"],
    "T": ["11111", "00100", "00100", "00100", "00100", "00100", "00100"],
]

/// A column of dot lines at one scale (1 = the date's height).
struct Block { let lines: [String]; let scale: CGFloat; var fill: CGFloat? = nil }
/// A layout: rows of blocks left to right.
struct Layout { let name: String; let rows: [[Block]]; let fill: CGFloat; let expected: String; let rotations: [CGFloat] }

let layouts: [Layout] = [
    Layout(name: "a carton top", rows: [[Block(lines: ["07.11.22"], scale: 1), Block(lines: ["06:43 *1503 T51"], scale: 0.45)]], fill: 0.6, expected: "2022-11-07", rotations: [0]),
    Layout(name: "b best før", rows: [[Block(lines: ["BEST", "FØR"], scale: 0.45), Block(lines: ["24.04 18"], scale: 1)], [Block(lines: ["07:12M311-6 TRONDHEIM"], scale: 0.4)]], fill: 0.6, expected: "2018-04-24", rotations: [0]),
    Layout(name: "c thin, wide gaps", rows: [[Block(lines: ["BEST FØR: 11.  11.  25"], scale: 1)], [Block(lines: ["19516:05F1 OFTE GOD ETTER"], scale: 0.8)]], fill: 0.3, expected: "2025-11-11", rotations: [0]),
    Layout(name: "d bold, tilted", rows: [[Block(lines: ["BEST", "FØR,"], scale: 0.45, fill: 0.55), Block(lines: ["21.09.17"], scale: 1), Block(lines: ["13:32", "*1503"], scale: 0.45, fill: 0.55)], [Block(lines: ["MEN IKKE DÅRLIG ETTER"], scale: 0.45, fill: 0.55)]], fill: 0.85, expected: "2017-09-21", rotations: [0, 10, 20, 30]),
    Layout(name: "e small sparse", rows: [[Block(lines: ["BBF 17/03/2026"], scale: 1)], [Block(lines: ["BI 01:11:19"], scale: 1)]], fill: 0.3, expected: "2026-03-17", rotations: [0]),
    Layout(name: "e tilted", rows: [[Block(lines: ["BBF 17/03/2026"], scale: 1)], [Block(lines: ["BI 01:11:19"], scale: 1)]], fill: 0.3, expected: "2026-03-17", rotations: [15, 25]),
    Layout(name: "plain", rows: [[Block(lines: ["15.03.27"], scale: 1)]], fill: 0.6, expected: "2027-03-15", rotations: [0]),
    Layout(name: "four-digit year", rows: [[Block(lines: ["03.12.2026"], scale: 1), Block(lines: ["L4"], scale: 0.45)]], fill: 0.6, expected: "2026-12-03", rotations: [0]),
    Layout(name: "slashes", rows: [[Block(lines: ["28/02/26"], scale: 1), Block(lines: ["12:05"], scale: 0.45)]], fill: 0.6, expected: "2026-02-28", rotations: [0]),
]
for l in layouts { for r in l.rows { for b in r { for line in b.lines { for ch in line where g[ch] == nil { print("missing glyph \(ch)") } } } } }

let context = CIContext(options: [.useSoftwareRenderer: false])

func render(_ l: Layout, height h: CGFloat, lightOnDark: Bool, blur: Double, rotation: CGFloat) -> CGImage {
    let pitch = h / 7
    // Size: rows stacked, each row as tall as its tallest block.
    func blockWidth(_ b: Block) -> CGFloat { CGFloat(b.lines.map(\.count).max()!) * pitch * b.scale * 6 }
    func blockHeight(_ b: Block) -> CGFloat { CGFloat(b.lines.count) * h * b.scale + CGFloat(b.lines.count - 1) * pitch * b.scale * 2 }
    let rowHeights = l.rows.map { $0.map(blockHeight).max()! }
    let rowWidths = l.rows.map { $0.map(blockWidth).reduce(0, +) + CGFloat($0.count - 1) * pitch * 2 }
    let contentW = rowWidths.max()!, contentH = rowHeights.reduce(0, +) + CGFloat(l.rows.count - 1) * pitch * 2
    // The crop: the content rotated, with margin round it (about as Date mode's crop holds a date).
    let rad = rotation * .pi / 180
    let rw = abs(contentW * cos(rad)) + abs(contentH * sin(rad)), rh = abs(contentW * sin(rad)) + abs(contentH * cos(rad))
    let width = Int(rw + h * 3), height = Int(rh + h * 3)
    let ctx = CGContext(data: nil, width: width, height: height, bitsPerComponent: 8, bytesPerRow: 0,
                        space: CGColorSpaceCreateDeviceRGB(), bitmapInfo: CGImageAlphaInfo.premultipliedLast.rawValue)!
    let ground = lightOnDark ? CGColor(red: 0.16, green: 0.17, blue: 0.2, alpha: 1) : CGColor(red: 0.93, green: 0.92, blue: 0.9, alpha: 1)
    let ink = lightOnDark ? CGColor(red: 0.92, green: 0.92, blue: 0.9, alpha: 1) : CGColor(red: 0.12, green: 0.13, blue: 0.16, alpha: 1)
    ctx.setFillColor(ground); ctx.fill(CGRect(x: 0, y: 0, width: width, height: height))
    ctx.translateBy(x: CGFloat(width) / 2, y: CGFloat(height) / 2)
    ctx.rotate(by: rad)   // counter-clockwise, y up: the line rises to the right
    ctx.translateBy(x: -contentW / 2, y: contentH / 2)  // top-left of content at origin, y up
    var rng = SystemRandomNumberGenerator()
    ctx.setFillColor(ink)
    var top: CGFloat = 0
    for (ri, row) in l.rows.enumerated() {
        var x: CGFloat = 0
        for b in row {
            let p = pitch * b.scale, dot = p * (b.fill ?? l.fill)
            for (li, line) in b.lines.enumerated() {
                let lineTop = top + CGFloat(li) * (h * b.scale + p * 2)
                var cx0 = x
                for ch in line {
                    for (r, bits) in g[ch]!.enumerated() {
                        for (c, bit) in bits.enumerated() where bit == "1" {
                            let j = { CGFloat(Double.random(in: -0.08...0.08, using: &rng)) * p }
                            let cx = cx0 + CGFloat(c) * p + p / 2 + j()
                            let cy = -(lineTop + CGFloat(r) * p + p / 2) + j()
                            ctx.fillEllipse(in: CGRect(x: cx - dot / 2, y: cy - dot / 2, width: dot, height: dot))
                        }
                    }
                    cx0 += p * 6
                }
            }
            x += blockWidth(b) + pitch * 2
        }
        top += rowHeights[ri] + pitch * 2
    }
    var image = CIImage(cgImage: ctx.makeImage()!)
    if blur > 0 { image = image.clampedToExtent().applyingGaussianBlur(sigma: blur).cropped(to: image.extent) }
    let noise = CIFilter(name: "CIRandomGenerator")!.outputImage!
        .applyingFilter("CIColorMatrix", parameters: [
            "inputRVector": CIVector(x: 0.08, y: 0, z: 0, w: 0), "inputGVector": CIVector(x: 0.08, y: 0, z: 0, w: 0),
            "inputBVector": CIVector(x: 0.08, y: 0, z: 0, w: 0), "inputAVector": CIVector(x: 0, y: 0, z: 0, w: 1),
            "inputBiasVector": CIVector(x: -0.04, y: -0.04, z: -0.04, w: 0),
        ]).cropped(to: image.extent)
    image = noise.applyingFilter("CIAdditionCompositing", parameters: [kCIInputBackgroundImageKey: image])
    return context.createCGImage(image, from: image.extent)!
}

func recognise(_ image: CGImage) -> [VNRecognizedTextObservation] {
    let request = VNRecognizeTextRequest()
    request.recognitionLevel = .accurate
    request.usesLanguageCorrection = false
    try? VNImageRequestHandler(cgImage: image, options: [:]).perform([request])
    return request.results ?? []
}
func lines(_ o: [VNRecognizedTextObservation]) -> [String] { o.compactMap { $0.topCandidates(1).first?.string } }
let referenceYear = 2026
func worth(_ f: [DateOcrResult]) -> Bool { f.contains { $0.confidence >= DateOcrParser.minConfidence } }

func parse(_ o: [VNRecognizedTextObservation]) -> [DateOcrResult] { DateOcrParser.parseCandidates(lines(o), referenceYear: referenceYear) }

/// Before the date-scan work: the frame's text with language correction, the old parser.
func readOld(_ image: CGImage) -> String? {
    let request = VNRecognizeTextRequest()
    request.recognitionLevel = .accurate
    request.usesLanguageCorrection = true
    try? VNImageRequestHandler(cgImage: image, options: [:]).perform([request])
    return OldDateParser.extractDate(from: lines(request.results ?? [])).map(isoDay.string)
}
let isoDay: DateFormatter = {
    let f = DateFormatter()
    f.dateFormat = "yyyy-MM-dd"
    f.locale = Locale(identifier: "en_US_POSIX")
    return f
}()

/// One frame as CameraScannerViewController.readDates reads its region: the plain read, then
/// DateImageCleanup.readAgain (one blur only and no levelling for the pass before this change).
func readNew(_ image: CGImage, plainObs: [VNRecognizedTextObservation], strongBlur: Bool, level: Bool) -> [DateOcrResult] {
    let candidates = parse(plainObs)
    guard !worth(candidates) else { return candidates }
    return DateImageCleanup.readAgain(CIImage(cgImage: image), plain: plainObs, context: context,
                                      strongBlur: strongBlur, level: level, read: recognise, parse: parse) ?? candidates
}

let variants = ["old parser, first frame decides", "one blur (before)", "two blurs + level (after)"]
struct Config { let l: Layout; let h: CGFloat; let light: Bool; let blur: Double; let rot: CGFloat }
var configs: [Config] = []
let only = CommandLine.arguments.dropFirst().first { !$0.hasPrefix("-") }
for l in layouts where only == nil || l.name.hasPrefix(only!) {
    for light in [false, true] { for h in [CGFloat(18), 24, 32, 48] { for blur in [0.0, 1.0] { for rot in l.rotations {
        configs.append(Config(l: l, h: h, light: light, blur: blur, rot: rot)) } } } }
}
let framesPer = 4
struct Out { var frame = [[String?]](repeating: [], count: variants.count); var voted = [String?](repeating: nil, count: variants.count); var ms = [Double](repeating: 0, count: variants.count) }
var outs = [Out](repeating: Out(), count: configs.count)
let lock = NSLock()
DispatchQueue.concurrentPerform(iterations: configs.count) { i in
    let c = configs[i]
    var o = Out()
    var votes = [DateReadVote](repeating: DateReadVote(), count: variants.count)
    for fi in 0..<framesPer {
        let cg = render(c.l, height: c.h, lightOnDark: c.light, blur: c.blur, rotation: c.rot)
        let old = readOld(cg)
        o.frame[0].append(old)
        if o.voted[0] == nil { o.voted[0] = old }   // the first frame with a date decided
        let plainObs = recognise(cg)
        for v in 1..<variants.count {
            let t = Date()
            let cands = readNew(cg, plainObs: plainObs, strongBlur: v == 2, level: v == 2)
            o.ms[v] += Date().timeIntervalSince(t) * 1000
            o.frame[v].append(cands.filter { $0.confidence >= DateOcrParser.minConfidence }.max { $0.confidence < $1.confidence }?.day.description)
            if o.voted[v] == nil, let a = votes[v].add(cands, at: Double(fi) * 0.15) { o.voted[v] = a.day.description }
        }
        if fi == 0 && CommandLine.arguments.contains("-save") {
            let url = URL(fileURLWithPath: "/private/tmp/claude-502/s/418657313966/scratchpad/iosmeas/\(c.l.name.prefix(1))-h\(Int(c.h))-\(c.light ? "L" : "D")-b\(Int(c.blur))-r\(Int(c.rot)).png")
            let d = CGImageDestinationCreateWithURL(url as CFURL, "public.png" as CFString, 1, nil)!
            CGImageDestinationAddImage(d, cg, nil); CGImageDestinationFinalize(d)
        }
    }
    if CommandLine.arguments.contains("-v") { lock.withLock { print(c.l.name, "h=\(Int(c.h))", c.light ? "light" : "dark", "blur=\(c.blur)", "rot=\(Int(c.rot))", o.frame.map { $0.map { $0 ?? "-" } }, o.voted.map { $0 ?? "-" }) } }
    lock.withLock { outs[i] = o }
}
print("Synthetic dot-matrix dates through Vision on this Mac (\(ProcessInfo.processInfo.activeProcessorCount) reads at once): per layout, 18-48 px tall, dark and light print, sharp and blurred; frames read right/wrong, and per picture what the scanner takes")
for l in layouts where only == nil || l.name.hasPrefix(only!) {
    let idx = configs.indices.filter { configs[$0].l.name == l.name }
    print("\(l.name) (\(idx.count) pictures × \(framesPer) frames)")
    for v in variants.indices {
        var fr = 0, fw = 0, pr = 0, pw = 0
        for i in idx {
            for d in outs[i].frame[v] { if d == l.expected { fr += 1 } else if d != nil { fw += 1 } }
            if outs[i].voted[v] == l.expected { pr += 1 } else if outs[i].voted[v] != nil { pw += 1 }
        }
        print(String(format: "  %-32@ frames right %3d wrong %3d | voted right %3d wrong %3d", variants[v] as NSString, fr, fw, pr, pw))
    }
    if l.rotations.count > 1 {
        for r in l.rotations {
            let ri = idx.filter { configs[$0].rot == r }
            print("    rot \(Int(r)): " + variants.indices.map { v in "\(ri.filter { outs[$0].voted[v] == l.expected }.count)/\(ri.count)" }.joined(separator: " "))
        }
    }
}

let frameCount = Double(configs.count * framesPer)
print(String(format: "Time per frame: one blur %.0f ms, two blurs + level %.0f ms", outs.map { $0.ms[1] }.reduce(0, +) / frameCount, outs.map { $0.ms[2] }.reduce(0, +) / frameCount))
