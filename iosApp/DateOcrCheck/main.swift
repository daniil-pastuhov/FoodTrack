import CoreGraphics
import Foundation

// Checks the printed-date rule against the table Android runs too,
// shared/src/androidHostTest/fixtures/date_ocr.json: what one frame's lines read
// (DateOcrParser) and what the cross-frame vote accepts (DateReadVote); then the maths of where in
// a frame dates are read and of the close-up zoom (DateReadRegion). Run with check.sh.

var failures = 0
func fail(_ message: String) {
    failures += 1
    print("FAIL \(message)")
}
func expect<T: Equatable>(_ actual: T, _ expected: T, _ what: String) {
    if actual != expected { fail("\(what): \(actual) != \(expected)") }
}

let path = CommandLine.arguments[1]
guard let data = FileManager.default.contents(atPath: path),
      let root = try? JSONSerialization.jsonObject(with: data) as? [String: Any] else {
    print("FAIL can't read \(path)")
    exit(1)
}
let referenceYear = root["referenceYear"] as! Int

// The constants are the fixture's.
func close(_ a: Double, _ b: Double) -> Bool { abs(a - b) < 0.0005 }
if !close(root["minConfidence"] as! Double, DateOcrParser.minConfidence) { fail("minConfidence") }
let voteConstants = root["vote"] as! [String: Any]
expect(Int(DateReadVote.windowSeconds * 1000), voteConstants["windowMillis"] as! Int, "vote window")
expect(Int(DateReadVote.repeatSeconds * 1000), voteConstants["repeatMillis"] as! Int, "vote repeat")
if !close(voteConstants["singleFrameConfidence"] as! Double, DateOcrParser.singleFrameConfidence) { fail("singleFrameConfidence") }

// One frame each.
var parseCount = 0
for case let item as [String: Any] in root["parse"] as! [Any] {
    parseCount += 1
    let lines = item["lines"] as! [String]
    let expected = item["date"] as? String
    let expectedConfidence = item["confidence"] as? Double
    let result = DateOcrParser.parseBestDate(lines, referenceYear: referenceYear)
        .flatMap { $0.confidence >= DateOcrParser.minConfidence ? $0 : nil }
    let confidenceOK = expectedConfidence == nil || result == nil || close(result!.confidence, expectedConfidence!)
    if result?.day.description != expected || !confidenceOK {
        fail("\(lines): expected \(expected ?? "nil") (\(expectedConfidence.map { "\($0)" } ?? "-")), got \(result?.day.description ?? "nil") (\(result.map { "\($0.confidence)" } ?? "-")) - \(item["note"] as? String ?? "")")
    }
}

// Frames through the vote.
var voteCount = 0
for case let item as [String: Any] in root["voteCases"] as! [Any] {
    voteCount += 1
    var vote = DateReadVote()
    var emitted: [String] = []
    for case let frame as [String: Any] in item["frames"] as! [Any] {
        let at = frame["at"] as! Int
        let candidates = DateOcrParser.parseCandidates(frame["lines"] as! [String], referenceYear: referenceYear)
        if let accepted = vote.add(candidates, at: TimeInterval(at) / 1000) {
            emitted.append("\(at) \(accepted.day)")
        }
    }
    let expected = (item["emits"] as! [[String: Any]]).map { "\($0["at"] as! Int) \($0["date"] as! String)" }
    if emitted != expected { fail("\(item["note"] as? String ?? ""): expected \(expected), got \(emitted)") }
}

// Where in the frame: the aim frame with its margin, kept on screen.
let bounds = CGRect(x: 0, y: 0, width: 400, height: 800)
expect(DateReadRegion.withMargin(CGRect(x: 50, y: 300, width: 300, height: 120), in: bounds, margin: DateReadRegion.dateMargin),
       CGRect(x: 20, y: 270, width: 360, height: 180), "Date mode: a quarter of the frame's height round it")
expect(DateReadRegion.withMargin(CGRect(x: 60, y: 300, width: 280, height: 160), in: bounds, margin: DateReadRegion.barcodeMargin),
       CGRect(x: 0, y: 204, width: 400, height: 352), "Barcode and Batch: 0.6 of its height, clipped to the picture")

// Sensor space (top left, unrotated) to Vision's region (bottom left) in rotated frames.
func near(_ a: CGRect?, _ b: CGRect, _ what: String) {
    guard let a else { return fail("\(what): nil") }
    let d = [a.minX - b.minX, a.minY - b.minY, a.width - b.width, a.height - b.height].map(abs).max()!
    if d > 1e-9 { fail("\(what): \(a) != \(b)") }
}
let sensor = CGRect(x: 0.1, y: 0.2, width: 0.3, height: 0.4)
near(DateReadRegion.visionRegion(sensorRect: sensor, rotationAngle: 0), CGRect(x: 0.1, y: 0.4, width: 0.3, height: 0.4), "no rotation flips y only")
// A quarter turn clockwise (a back camera held upright): the sensor's left edge becomes the top.
near(DateReadRegion.visionRegion(sensorRect: sensor, rotationAngle: 90), CGRect(x: 0.4, y: 0.6, width: 0.4, height: 0.3), "90°")
near(DateReadRegion.visionRegion(sensorRect: sensor, rotationAngle: 180), CGRect(x: 0.6, y: 0.2, width: 0.3, height: 0.4), "180°")
near(DateReadRegion.visionRegion(sensorRect: sensor, rotationAngle: 270), CGRect(x: 0.2, y: 0.1, width: 0.4, height: 0.3), "270°")
near(DateReadRegion.visionRegion(sensorRect: sensor, rotationAngle: -90), CGRect(x: 0.2, y: 0.1, width: 0.4, height: 0.3), "-90° is 270°")
// The well-known portrait rule for a metadata rect: sensor = (y, 1 - x - w, h, w) of the screen's.
let screen = CGRect(x: 0.2, y: 0.3, width: 0.5, height: 0.1)
let portraitSensor = CGRect(x: screen.minY, y: 1 - screen.maxX, width: screen.height, height: screen.width)
near(DateReadRegion.visionRegion(sensorRect: portraitSensor, rotationAngle: 90),
     CGRect(x: screen.minX, y: 1 - screen.maxY, width: screen.width, height: screen.height), "portrait round trip")
near(DateReadRegion.visionRegion(sensorRect: CGRect(x: -0.2, y: 0.5, width: 0.5, height: 0.8), rotationAngle: 0),
     CGRect(x: 0, y: 0, width: 0.3, height: 0.5), "clipped to the frame")
expect(DateReadRegion.visionRegion(sensorRect: CGRect(x: 1.2, y: 0, width: 0.1, height: 0.1), rotationAngle: 0), nil, "off the frame")
expect(DateReadRegion.visionRegion(sensorRect: sensor, rotationAngle: 45), nil, "not a right angle")

// Close-up zoom, as Android's DateCrop.closeUpZoom.
expect(DateReadRegion.closeUpZoom(minimumFocusDistance: 200, maximum: 10), 2, "focuses at 20 cm: 2×")
expect(DateReadRegion.closeUpZoom(minimumFocusDistance: 300, maximum: 10), 2, "never past 2×")
expect(DateReadRegion.closeUpZoom(minimumFocusDistance: 150, maximum: 10), 1.5, "15 cm: 1.5×")
expect(DateReadRegion.closeUpZoom(minimumFocusDistance: 137, maximum: 10), 1.4, "rounded to a tenth")
expect(DateReadRegion.closeUpZoom(minimumFocusDistance: 110, maximum: 10), 1, "under 1.2 isn't worth it")
expect(DateReadRegion.closeUpZoom(minimumFocusDistance: 200, maximum: 1.6), 1.6, "never past the device's zoom")
expect(DateReadRegion.closeUpZoom(minimumFocusDistance: -1, maximum: 10), 1, "unknown distance")
if failures == 0 {
    print("OK: \(parseCount) frames, \(voteCount) votes, regions and zoom")
} else {
    print("\(failures) failure(s)")
    exit(1)
}
