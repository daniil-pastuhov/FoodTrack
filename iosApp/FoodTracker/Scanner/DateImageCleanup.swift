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
