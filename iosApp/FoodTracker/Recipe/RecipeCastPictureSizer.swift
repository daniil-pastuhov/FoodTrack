import Foundation
import ImageIO
import UniformTypeIdentifiers

/// Pictures for Google Cast (cast-receiver/PROTOCOL.md "Budgets and limits"): each tried at
/// `RecipeCastWire.pictureSizes` in order (long edge, JPEG quality) until it is at most
/// `RecipeCastWire.pictureMaxBytes`, never enlarged, upright, as a fresh JPEG with no metadata.
/// ImageIO only; call it off the main thread. Checked by iosApp/RecipeConfigCheck.
enum RecipeCastPictureSizer {
    static func jpeg(
        from data: Data,
        sizes: [RecipeCastWire.PictureSize] = RecipeCastWire.pictureSizes,
        maxBytes: Int = RecipeCastWire.pictureMaxBytes
    ) -> Data? {
        guard let source = CGImageSourceCreateWithData(data as CFData, [kCGImageSourceShouldCache: false] as CFDictionary),
              CGImageSourceGetCount(source) > 0,
              let properties = CGImageSourceCopyPropertiesAtIndex(source, 0, nil) as? [CFString: Any],
              let width = (properties[kCGImagePropertyPixelWidth] as? NSNumber)?.intValue,
              let height = (properties[kCGImagePropertyPixelHeight] as? NSNumber)?.intValue,
              width > 0, height > 0 else { return nil }
        let longEdge = max(width, height)
        for size in sizes {
            let options: [CFString: Any] = [
                kCGImageSourceCreateThumbnailFromImageAlways: true,
                kCGImageSourceCreateThumbnailWithTransform: true,
                kCGImageSourceShouldCacheImmediately: true,
                kCGImageSourceThumbnailMaxPixelSize: min(size.longEdge, longEdge),
            ]
            guard let image = CGImageSourceCreateThumbnailAtIndex(source, 0, options as CFDictionary) else { return nil }
            let out = NSMutableData()
            guard let destination = CGImageDestinationCreateWithData(out, UTType.jpeg.identifier as CFString, 1, nil) else { return nil }
            CGImageDestinationAddImage(destination, image, [kCGImageDestinationLossyCompressionQuality: Double(size.quality) / 100] as CFDictionary)
            guard CGImageDestinationFinalize(destination) else { return nil }
            if out.length <= maxBytes { return out as Data }
        }
        return nil
    }
}
