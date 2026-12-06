import Foundation

// BarcodeSightings: what the camera hands the scanner. A code is reported once when it comes into
// view and not again while it stays there; it counts as new again only after being out of view
// for `goneAfter`. Each case feeds frames as the metadata output does (about 30 a second).

var failures = 0
func check(_ condition: Bool, _ what: String) {
    if !condition {
        failures += 1
        print("FAIL: \(what)")
    }
}

let t0 = Date(timeIntervalSince1970: 1_800_000_000)
let frame = 1.0 / 30

/// Feeds `codesAt(i)` for `seconds`, returning every report with its time.
func run(_ sightings: inout BarcodeSightings, from start: Date = t0, seconds: Double,
         _ codesAt: (Int) -> [String]) -> [(TimeInterval, String)] {
    var reports: [(TimeInterval, String)] = []
    var i = 0
    while Double(i) * frame < seconds {
        let now = start.addingTimeInterval(Double(i) * frame)
        if let code = sightings.sighted(codesAt(i), at: now) {
            reports.append((now.timeIntervalSince(t0), code))
        }
        i += 1
    }
    return reports
}

// 1. One code held in view for 15 s (an unknown product left on the "not found" card):
//    reported once. Before the fix it was reported, with a vibration, every 2 s.
do {
    var s = BarcodeSightings()
    let reports = run(&s, seconds: 15) { _ in ["2009876504320"] }
    check(reports.count == 1, "one code held 15 s: \(reports.count) reports, expected 1")
}

// 2. Two codes in view at once (an EAN beside a QR or a DataMatrix), in either order each
//    frame: one report in all. Before the fix the two took turns and every frame was reported
//    with a vibration: the phone vibrated without a break.
do {
    var s = BarcodeSightings()
    let reports = run(&s, seconds: 15) { i in i % 2 == 0 ? ["2009876504320", "https://example.com/r"] : ["https://example.com/r", "2009876504320"] }
    check(reports.count == 1, "two codes held 15 s: \(reports.count) reports, expected 1")
    check(reports.first?.1 == "2009876504320", "two codes: the first one in the first frame is reported")
}

// 3. A second code that comes into view later is reported once, when it appears.
do {
    var s = BarcodeSightings()
    let reports = run(&s, seconds: 6) { i in Double(i) * frame < 3 ? ["A"] : ["A", "B"] }
    check(reports.map(\.1) == ["A", "B"], "a code joining later: \(reports.map(\.1)), expected [A, B]")
}

// 4. A code that flickers out for a few frames (under goneAfter) is not reported again.
do {
    var s = BarcodeSightings()
    let reports = run(&s, seconds: 10) { i in (i / 10) % 3 == 2 ? [] : ["A"] } // out 1/3 s at a time
    check(reports.count == 1, "flickering code: \(reports.count) reports, expected 1")
}

// 5. A code taken out of view and brought back (the next pack of the same product in Batch
//    mode) is reported again.
do {
    var s = BarcodeSightings()
    var reports = run(&s, seconds: 2) { _ in ["A"] }
    reports += run(&s, from: t0.addingTimeInterval(2), seconds: BarcodeSightings.goneAfter + 0.2) { _ in [] }
    reports += run(&s, from: t0.addingTimeInterval(2 + BarcodeSightings.goneAfter + 0.2), seconds: 2) { _ in ["A"] }
    check(reports.count == 2, "code out of view and back: \(reports.count) reports, expected 2")
}

// 6. Nothing in view reports nothing; forget() makes a code in view count as new.
do {
    var s = BarcodeSightings()
    check(run(&s, seconds: 1) { _ in [] }.isEmpty, "empty frames report nothing")
    _ = s.sighted(["A"], at: t0)
    check(s.sighted(["A"], at: t0.addingTimeInterval(0.1)) == nil, "same code next frame: nothing")
    s.forget()
    check(s.sighted(["A"], at: t0.addingTimeInterval(0.2)) == "A", "after forget(): reported again")
}

if failures > 0 {
    print("\(failures) failure(s)")
    exit(1)
}
print("BarcodeSightings: all checks passed")
