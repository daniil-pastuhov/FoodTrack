import CoreImage
import CoreImage.CIFilterBuiltins
import Foundation
import Vision

/// The second look at a printed date that the plain read missed: dot-matrix and inkjet dates
/// (milk cartons, yoghurt lids) are dots Vision often doesn't join into digits. This makes a
/// greyscale copy, joins the dots (a Gaussian blur scaled to the text height), stretches the
/// contrast, and offers an inverted copy for light print on a dark pack.
///
/// A blur, not a morphological closing: on the synthetic pictures `measure.sh` renders, a closing
/// read about 145 of 300 and the blur about 195 (the plain read about 87), with fewer wrong days.
/// Two strengths, tried in turn (`blurSigmas`), and, still with no date, the crop turned level
/// when the longest line Vision saw is tilted (`tiltDegrees`), as Android's `DotMatrixCleanup`
/// and `TextOcrAnalyzer` do. On `measure.sh`'s pictures (dates the vote accepted, before → after):
/// thin, widely spaced dots 0 → 3 of 16, a bold date upright and tilted 10-30° 60 → 64 of 64, small
/// sparse dots 4 → 7 of 16, the same tilted 15-25° 2 → 13 of 32 (levelling alone 11 → 14), and no
/// change on the other layouts; one wrong day in 32 tilted pictures in one of two runs, none
/// otherwise. A frame with no date costs about 0.3 s more on the Mac.
///
/// Only Core Image and Vision, so `iosApp/DateOcrCheck/measure.sh` runs it on the Mac over
/// synthetic dot-matrix pictures. Runs on the camera's text queue, one frame at a time.
enum DateImageCleanup {
    /// The blur that joins the dots of print about `textHeight` pixels tall. A 5×7 dot matrix has
    /// a dot pitch of about a seventh of the height; a sigma of under a pitch merges neighbouring
    /// dots into strokes without filling the holes of 0, 6, 8 and 9. Measured (`measure.sh`):
    /// anything from a twentieth to an eighth of the height reads about the same.
    static func blurSigma(textHeight: CGFloat) -> Double {
        Double(min(max((textHeight / 12).rounded(), 1), 8))
    }

    /// The blurs to try, in turn: the one for the text height (`blurSigma`), then a strong one
    /// for print that nearly fills the region read, a hundredth of its height (about Android's box
    /// blur of a sixtieth, `DotMatrixCleanup.radiiForCrop`).
    static func blurSigmas(textHeight: CGFloat, regionHeight: CGFloat) -> [Double] {
        let first = blurSigma(textHeight: textHeight)
        let strong = Double(min(max((regionHeight / 100).rounded(), 1), 8))
        return strong == first ? [first] : [first, strong]
    }

    /// Below this a tilted line is read as it is; above `maxTiltDegrees` it is not turned.
    static let minTiltDegrees: CGFloat = 5
    static let maxTiltDegrees: CGFloat = 45

    /// How far the print is tilted, in degrees anticlockwise as the picture is seen, from the lines
    /// Vision found in a region `size` pixels big (their corners normalised to it): the angle of
    /// the top edge of the longest line of three characters or more, when it is between
    /// `minTiltDegrees` and `maxTiltDegrees`; otherwise nil. Vision finds dot-matrix lines and
    /// their slant even where it can't read them. Android's `DotMatrixCleanup.tiltOf`.
    static func tiltDegrees(observations: [VNRecognizedTextObservation], size: CGSize) -> CGFloat? {
        var longest: (length: Int, observation: VNRecognizedTextObservation)?
        for observation in observations {
            guard let text = observation.topCandidates(1).first?.string.trimmingCharacters(in: .whitespaces),
                  text.count >= 3, text.count > (longest?.length ?? 0) else { continue }
            longest = (text.count, observation)
        }
        guard let line = longest?.observation else { return nil }
        let dx = (line.topRight.x - line.topLeft.x) * size.width
        let dy = (line.topRight.y - line.topLeft.y) * size.height
        let degrees = atan2(dy, dx) * 180 / .pi
        return (minTiltDegrees...maxTiltDegrees).contains(abs(degrees)) ? degrees : nil
    }

    /// `image` turned `degrees` clockwise about its centre, same extent (a line tilted by
    /// `tiltDegrees` comes out level); the corners take the nearest edge's colour.
    static func levelled(_ image: CIImage, degrees: CGFloat) -> CIImage {
        let extent = image.extent
        let turn = CGAffineTransform(translationX: -extent.midX, y: -extent.midY)
            .concatenating(CGAffineTransform(rotationAngle: -degrees * .pi / 180))
            .concatenating(CGAffineTransform(translationX: extent.midX, y: extent.midY))
        return image.clampedToExtent().transformed(by: turn).cropped(to: extent)
    }

    /// The second look at a region whose plain read (`plain`, normalised to the region) found no
    /// date worth a vote: `image` (the region, upright, origin at zero) cleaned up at each of
    /// `blurSigmas`, dark print then light; then, still none and the lines seen tilted, all of
    /// that once more on the region turned level, its plain read first. The first dates worth a vote,
    /// or nil. `read` is Vision on a picture, `parse` the lines' dates. `measure.sh` runs this
    /// very function, with `strongBlur` and `level` off for the pass before them.
    static func readAgain(
        _ image: CIImage,
        plain: [VNRecognizedTextObservation],
        context: CIContext,
        strongBlur: Bool = true,
        level: Bool = true,
        read: (CGImage) -> [VNRecognizedTextObservation],
        parse: ([VNRecognizedTextObservation]) -> [DateOcrResult]
    ) -> [DateOcrResult]? {
        let worthAVote = { (found: [DateOcrResult]) in found.contains { $0.confidence >= DateOcrParser.minConfidence } }
        var seen = plain
        func cleanedReads(_ picture: CIImage, plain: [VNRecognizedTextObservation]) -> [DateOcrResult]? {
            let textHeight = textHeight(observations: plain, regionHeight: picture.extent.height)
            let sigmas = strongBlur
                ? blurSigmas(textHeight: textHeight, regionHeight: picture.extent.height)
                : [blurSigma(textHeight: textHeight)]
            for sigma in sigmas {
                for cleaned in cleaned(picture, sigma: sigma, context: context) {
                    guard let cgImage = context.createCGImage(cleaned, from: cleaned.extent) else { continue }
                    let observations = read(cgImage)
                    seen += observations
                    let found = parse(observations)
                    if worthAVote(found) { return found }
                }
            }
            return nil
        }
        if let found = cleanedReads(image, plain: plain) { return found }
        guard level, let tilt = tiltDegrees(observations: seen, size: image.extent.size) else { return nil }
        let turned = levelled(image, degrees: tilt)
        guard let cgImage = context.createCGImage(turned, from: turned.extent) else { return nil }
        let turnedPlain = read(cgImage)
        let found = parse(turnedPlain)
        if worthAVote(found) { return found }
        return cleanedReads(turned, plain: turnedPlain)
    }

    /// The cleaned copies to read, dark print first, then the inverted one.
    static func cleaned(_ image: CIImage, textHeight: CGFloat, context: CIContext) -> [CIImage] {
        cleaned(image, sigma: blurSigma(textHeight: textHeight), context: context)
    }

    /// The cleaned copies with a blur of `sigma`, dark print first, then the inverted one.
    static func cleaned(_ image: CIImage, sigma: Double, context: CIContext) -> [CIImage] {
        let extent = image.extent
        let grey = image.applyingFilter("CIColorControls", parameters: [
            kCIInputSaturationKey: 0,
        ])
        let joined = grey.clampedToExtent().applyingGaussianBlur(sigma: sigma).cropped(to: extent)
        let dark = stretched(joined, context: context)
        return [dark.cropped(to: extent), dark.applyingFilter("CIColorInvert").cropped(to: extent)]
    }

    /// Closing for dark print on a light ground: dark grows by `radius` (a minimum), then shrinks
    /// back (a maximum), so gaps narrower than the dots' spacing stay filled.
    static func closed(_ image: CIImage, radius: Float) -> CIImage {
        let extent = image.extent
        let clamped = image.clampedToExtent()
        let grown = clamped.applyingFilter("CIMorphologyMinimum", parameters: [kCIInputRadiusKey: radius])
        return grown.applyingFilter("CIMorphologyMaximum", parameters: [kCIInputRadiusKey: radius])
            .cropped(to: extent)
    }

    /// Spreads the picture's own darkest to lightest over black to white.
    static func stretched(_ image: CIImage, context: CIContext) -> CIImage {
        let extent = image.extent
        guard let minMax = CIFilter(name: "CIAreaMinMaxRed", parameters: [
            kCIInputImageKey: image, kCIInputExtentKey: CIVector(cgRect: extent),
        ])?.outputImage else { return image }
        var pixel = [UInt8](repeating: 0, count: 4)
        context.render(minMax, toBitmap: &pixel, rowBytes: 4,
                       bounds: CGRect(x: 0, y: 0, width: 1, height: 1),
                       format: .RGBA8, colorSpace: nil)
        let low = CGFloat(pixel[0]) / 255
        let high = CGFloat(pixel[1]) / 255
        guard high - low > 0.05 else { return image }
        let scale = 1 / (high - low)
        let bias = -low * scale
        let column = { (index: Int) -> CIVector in
            var values: [CGFloat] = [0, 0, 0, 0]
            values[index] = scale
            return CIVector(x: values[0], y: values[1], z: values[2], w: values[3])
        }
        return image.applyingFilter("CIColorMatrix", parameters: [
            "inputRVector": column(0), "inputGVector": column(1), "inputBVector": column(2),
            "inputAVector": CIVector(x: 0, y: 0, z: 0, w: 1),
            "inputBiasVector": CIVector(x: bias, y: bias, z: bias, w: 0),
        ])
    }

    /// The text height to clean for: the tallest line the plain read found, else a third of the
    /// region read, about how big a date sits in the aim frame.
    static func textHeight(observations: [VNRecognizedTextObservation], regionHeight: CGFloat) -> CGFloat {
        let tallest = observations.map(\.boundingBox.height).max() ?? 0
        return tallest > 0 ? tallest * regionHeight : regionHeight / 3
    }
}
