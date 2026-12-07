import CoreGraphics
import Foundation

/// Accepts a printed date only once the camera has read it in two frames within
/// `windowSeconds`, or in one frame beside a keyword at `DateOcrParser.singleFrameConfidence` or
/// more (a clean "EXP 24.11.2026"); a single weak frame never decides, since dot-matrix print is
/// misread a different way in nearly every frame. Candidates under
/// `DateOcrParser.minConfidence` don't vote.
///
/// Of the dates that qualify, one read beside a keyword wins, then the one with more frames, then
/// the more confident, then the one seen first. Accepting a date starts the votes afresh, and the
/// same date is not accepted again within `repeatSeconds`. What happens to an accepted date is
/// the scanner's business (Date mode, `BatchDateRead`'s windows and recent date), unchanged.
///
/// A port of `shared`'s `DateReadVote` (the reference): change both. Checked against
/// shared/src/androidHostTest/fixtures/date_ocr.json by `iosApp/DateOcrCheck/check.sh`.
/// Not thread-safe: the camera feeds it from its text queue only.
struct DateReadVote {
    static let windowSeconds: TimeInterval = 1.5
    static let repeatSeconds: TimeInterval = 2.0

    private struct Frame {
        let at: TimeInterval
        let candidates: [DateOcrResult]
    }

    private var frames: [Frame] = []
    private var lastAccepted: OcrDay?
    private var lastAcceptedAt: TimeInterval = 0

    /// Adds one frame's candidates (`DateOcrParser.parseCandidates`; none is a frame that read
    /// no date) read at `now` (seconds on any steady clock), and returns the date accepted with
    /// it, if any.
    mutating func add(_ candidates: [DateOcrResult], at now: TimeInterval) -> DateOcrResult? {
        frames.removeAll { now - $0.at >= Self.windowSeconds }
        var voting: [DateOcrResult] = []
        for candidate in candidates where candidate.confidence >= DateOcrParser.minConfidence {
            if let index = voting.firstIndex(where: { $0.day == candidate.day }) {
                if candidate.confidence > voting[index].confidence { voting[index] = candidate }
            } else {
                voting.append(candidate)
            }
        }
        frames.append(Frame(at: now, candidates: voting))

        struct Tally {
            var votes: Int
            var best: DateOcrResult
            var keyword: Bool
            var sure: Bool
        }
        var tallies: [Tally] = []
        for frame in frames {
            for candidate in frame.candidates {
                let sure = candidate.nearKeyword && candidate.confidence >= DateOcrParser.singleFrameConfidence
                if let index = tallies.firstIndex(where: { $0.best.day == candidate.day }) {
                    tallies[index].votes += 1
                    if candidate.confidence > tallies[index].best.confidence { tallies[index].best = candidate }
                    tallies[index].keyword = tallies[index].keyword || candidate.nearKeyword
                    tallies[index].sure = tallies[index].sure || sure
                } else {
                    tallies.append(Tally(votes: 1, best: candidate, keyword: candidate.nearKeyword, sure: sure))
                }
            }
        }
        let qualifying = tallies.filter { tally in
            (tally.votes >= 2 || tally.sure)
                && !(tally.best.day == lastAccepted && now - lastAcceptedAt < Self.repeatSeconds)
        }
        // A stable sort, so equals keep the order they were first seen in.
        let ranked = qualifying.enumerated().sorted { a, b in
            let (x, y) = (a.element, b.element)
            if x.keyword != y.keyword { return x.keyword }
            if x.votes != y.votes { return x.votes > y.votes }
            if x.best.confidence != y.best.confidence { return x.best.confidence > y.best.confidence }
            return a.offset < b.offset
        }
        guard let chosen = ranked.first?.element else { return nil }
        frames.removeAll()
        lastAccepted = chosen.best.day
        lastAcceptedAt = now
        return chosen.best
    }

    /// A mode change: nothing seen before it votes after it.
    mutating func reset() {
        frames.removeAll()
        lastAccepted = nil
        lastAcceptedAt = 0
    }
}

/// Where in a camera frame a printed date is read, and how close the camera is told to focus.
/// Pure maths, checked by `iosApp/DateOcrCheck/check.sh`.
enum DateReadRegion {
    /// Around Date mode's aim frame, as a share of its height on every side: the frame is shallow,
    /// so this keeps a date that touches its edge whole without reaching the next line. Android's
    /// `DateCrop.DATE_MARGIN`.
    static let dateMargin: CGFloat = 0.25
    /// Barcode and Batch: the frame is drawn for a barcode and the date is often printed beside
    /// it, so a wider margin; still never the whole picture. Android's `DateCrop.BARCODE_MARGIN`.
    static let barcodeMargin: CGFloat = 0.6

    /// The aim frame drawn on screen, grown by `margin` × its height on every side and kept
    /// within the picture.
    static func withMargin(_ rect: CGRect, in bounds: CGRect, margin: CGFloat) -> CGRect {
        let grow = rect.height * margin
        return rect.insetBy(dx: -grow, dy: -grow).intersection(bounds)
    }

    /// A rect in the sensor's own normalised space (origin top left, unrotated: what
    /// `AVCaptureVideoPreviewLayer.metadataOutputRectConverted(fromLayerRect:)` gives) as Vision's
    /// `regionOfInterest` (normalised, origin bottom left) in frames rotated clockwise by
    /// `rotationAngle` degrees (the video connection's `videoRotationAngle`). Nil when the rect
    /// is empty or the angle isn't a right angle, so the caller reads the whole frame instead.
    static func visionRegion(sensorRect: CGRect, rotationAngle: CGFloat) -> CGRect? {
        let unit = CGRect(x: 0, y: 0, width: 1, height: 1)
        let r = sensorRect.standardized.intersection(unit)
        guard !r.isNull, r.width > 0, r.height > 0 else { return nil }
        let quarterTurns = Int((rotationAngle / 90).rounded())
        guard abs(rotationAngle - CGFloat(quarterTurns) * 90) < 1 else { return nil }
        // Top-left-origin rect in the rotated frame. A quarter turn clockwise takes (x, y) to
        // (1 - y, x).
        let rotated: CGRect
        switch ((quarterTurns % 4) + 4) % 4 {
        case 1: rotated = CGRect(x: 1 - r.maxY, y: r.minX, width: r.height, height: r.width)
        case 2: rotated = CGRect(x: 1 - r.maxX, y: 1 - r.maxY, width: r.width, height: r.height)
        case 3: rotated = CGRect(x: r.minY, y: 1 - r.maxX, width: r.height, height: r.width)
        default: rotated = r
        }
        return CGRect(x: rotated.minX, y: 1 - rotated.maxY, width: rotated.width, height: rotated.height)
    }

    /// Date mode zooms in where the lens can't focus as close as this, so a small date still fills
    /// the aim frame from where the camera can focus. Android's `DateCrop.CLOSE_UP_METRES`.
    static let closeUpMillimetres: Float = 100
    static let maxCloseUpZoom: CGFloat = 2

    /// The close-up zoom for a lens whose `minimumFocusDistance` is that many millimetres (-1
    /// when unknown, as AVFoundation says): the nearest focus over `closeUpMillimetres`, between
    /// 1 and `maxCloseUpZoom` and never past `maximum` (the device's); under 1.2 it is not worth
    /// it and is 1; rounded to a tenth. The same rule as Android's `DateCrop.closeUpZoom`, after
    /// Apple's guidance to zoom by the minimum focus distance rather than switch lenses
    /// ("What's new in camera capture", WWDC21).
    static func closeUpZoom(minimumFocusDistance: Int, maximum: CGFloat) -> CGFloat {
        guard minimumFocusDistance > 0 else { return 1 }
        let zoom = min(max(CGFloat(Float(minimumFocusDistance) / closeUpMillimetres), 1), min(maxCloseUpZoom, max(1, maximum)))
        return zoom < 1.2 ? 1 : (zoom * 10).rounded() / 10
    }
}
