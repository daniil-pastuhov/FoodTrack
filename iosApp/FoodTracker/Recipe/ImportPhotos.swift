import Foundation
import ImageIO
import UniformTypeIdentifiers
import Vision

/// The import's photos on this device (Android: `ImportPhotoStore` / `RecipeImportFiles.kt`): the
/// tray's prepared JPEGs under Application Support/recipe_import/tray, and an import's photos staged
/// under its request id (staged/<id>/<n>.jpg) until it settles, so a retry, a recovery after a
/// relaunch or a resend after `UNKNOWN_REQUEST` sends the same bytes under the same id. Excluded
/// from iCloud and device backups; nothing here leaves the phone but through `importRecipe`.
struct ImportPhotoStore: Sendable {
    let root: URL

    init(root: URL? = nil) {
        self.root = root ?? FileManager.default.urls(for: .applicationSupportDirectory, in: .userDomainMask)[0]
            .appendingPathComponent("recipe_import", isDirectory: true)
    }

    private var tray: URL { root.appendingPathComponent("tray", isDirectory: true) }
    private var staging: URL { root.appendingPathComponent("staged", isDirectory: true) }

    private func ensure(_ directory: URL) throws {
        try FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true)
        var values = URLResourceValues()
        values.isExcludedFromBackup = true
        var rootURL = root
        try? rootURL.setResourceValues(values)
    }

    private func file(_ photo: ImportPhoto) -> URL { tray.appendingPathComponent(photo.id + ".jpg") }

    /// A photo as the camera or the gallery gave it, prepared for sending (`ImportPhotoPreparer`)
    /// and kept in the tray; nil when it can't be read as an image. Off the main actor.
    func add(_ data: Data, cap: Int) async -> ImportPhoto? {
        let budget = ImportRules.photoBudget(cap: cap)
        let prepared = await Task.detached(priority: .userInitiated) { ImportPhotoPreparer.prepare(data, budget: budget) }.value
        guard let prepared else { return nil }
        let photo = ImportPhoto(id: UUID().uuidString, width: prepared.width, height: prepared.height, bytes: prepared.data.count)
        do {
            try ensure(tray)
            try prepared.data.write(to: file(photo), options: .atomic)
            return photo
        } catch {
            return nil
        }
    }

    func read(_ photo: ImportPhoto) -> Data? { try? Data(contentsOf: file(photo)) }

    func discard(_ photo: ImportPhoto) { try? FileManager.default.removeItem(at: file(photo)) }

    /// Copies the tray's photos, in order, under `requestId`. Throws when one is missing.
    func stage(_ photos: [ImportPhoto], requestId: String) throws {
        let folder = staging.appendingPathComponent(requestId, isDirectory: true)
        try? FileManager.default.removeItem(at: folder)
        try ensure(folder)
        for (index, photo) in photos.enumerated() {
            guard let data = read(photo) else { throw CocoaError(.fileNoSuchFile) }
            try data.write(to: folder.appendingPathComponent("\(index).jpg"), options: .atomic)
        }
    }

    /// The photos staged under `requestId`, in order; nil when they are gone (or any one is).
    func staged(requestId: String, count: Int) -> [Data]? {
        let folder = staging.appendingPathComponent(requestId, isDirectory: true)
        let photos = (0..<count).compactMap { try? Data(contentsOf: folder.appendingPathComponent("\($0).jpg")) }
        return photos.count == count && count > 0 ? photos : nil
    }

    func unstage(requestId: String) {
        try? FileManager.default.removeItem(at: staging.appendingPathComponent(requestId, isDirectory: true))
    }

    /// At launch: tray files that are not in `keep` and staged imports other than `pending` go.
    func sweep(keep: [ImportPhoto], pending: String?) {
        let fm = FileManager.default
        let kept = Set(keep.map { $0.id + ".jpg" })
        for name in (try? fm.contentsOfDirectory(atPath: tray.path)) ?? [] where !kept.contains(name) {
            try? fm.removeItem(at: tray.appendingPathComponent(name))
        }
        for name in (try? fm.contentsOfDirectory(atPath: staging.path)) ?? [] where name != pending {
            try? fm.removeItem(at: staging.appendingPathComponent(name))
        }
    }

    /// The import request for `photos` (JPEG bytes, in order): standard base64, no prefix.
    static func request(requestId: String, photos: [Data], language: String, translate: Bool) -> ImportRequest {
        ImportRequest(requestId: requestId, images: photos.map { ImportImageWire(data: $0.base64EncodedString()) }, language: language, translate: translate)
    }
}

/// A photo prepared as the server takes it (CONTRACT.md "Recipe import (request)"): upright, its
/// longer side at most 2048 px (`ImportRules.scaledSize`), JPEG at 85 down to 55 until it fits its
/// budget (`ImportRules.photoBudget`), with no metadata (no location, no camera details): ImageIO
/// draws a new image and only the pixels are written. HEIC, PNG, JPEG and whatever else ImageIO
/// reads go in; only JPEG comes out. Android: `prepareImportPhoto`.
enum ImportPhotoPreparer {
    struct Prepared: Sendable {
        var data: Data
        var width: Int
        var height: Int
    }

    static func prepare(_ data: Data, budget: Int) -> Prepared? {
        guard let source = CGImageSourceCreateWithData(data as CFData, [kCGImageSourceShouldCache: false] as CFDictionary),
              let size = pixelSize(source) else { return nil }
        let target = ImportRules.scaledSize(width: size.width, height: size.height)
        let options: [CFString: Any] = [
            kCGImageSourceCreateThumbnailFromImageAlways: true,
            kCGImageSourceCreateThumbnailWithTransform: true,
            kCGImageSourceShouldCacheImmediately: true,
            kCGImageSourceThumbnailMaxPixelSize: max(target.width, target.height),
        ]
        guard let image = CGImageSourceCreateThumbnailAtIndex(source, 0, options as CFDictionary) else { return nil }
        for quality in ImportRules.jpegQualities {
            guard let jpeg = encode(image, quality: quality) else { return nil }
            if jpeg.count <= budget { return Prepared(data: jpeg, width: image.width, height: image.height) }
        }
        // Still over at the lowest quality (a very busy page): half the size, once.
        let half: [CFString: Any] = options.merging([kCGImageSourceThumbnailMaxPixelSize: max(target.width, target.height) / 2]) { $1 }
        guard let smaller = CGImageSourceCreateThumbnailAtIndex(source, 0, half as CFDictionary),
              let jpeg = encode(smaller, quality: ImportRules.jpegQualities.last ?? 55), jpeg.count <= budget else { return nil }
        return Prepared(data: jpeg, width: smaller.width, height: smaller.height)
    }

    /// The image's pixel size as stored (before its orientation is applied).
    private static func pixelSize(_ source: CGImageSource) -> (width: Int, height: Int)? {
        guard let properties = CGImageSourceCopyPropertiesAtIndex(source, 0, nil) as? [CFString: Any],
              let width = properties[kCGImagePropertyPixelWidth] as? Int,
              let height = properties[kCGImagePropertyPixelHeight] as? Int, width > 0, height > 0 else { return nil }
        return (width, height)
    }

    private static func encode(_ image: CGImage, quality: Int) -> Data? {
        let out = NSMutableData()
        guard let destination = CGImageDestinationCreateWithData(out, UTType.jpeg.identifier as CFString, 1, nil) else { return nil }
        CGImageDestinationAddImage(destination, image, [kCGImageDestinationLossyCompressionQuality: Double(quality) / 100] as CFDictionary)
        guard CGImageDestinationFinalize(destination) else { return nil }
        return out as Data
    }
}

/// The phone's own reading of the photos' text (Apple Vision, on the device): every line, top to
/// bottom, photo by photo with a blank line between them. Android: ML Kit text recognition.
enum ImportTextReader {
    static func text(of photos: [Data]) async -> String {
        var pages: [String] = []
        for data in photos {
            try? Task.checkCancellation()
            let found: [String] = await Task.detached(priority: .userInitiated) { ImportTextReader.lines(in: data) }.value
            let page = found.joined(separator: "\n").trimmingCharacters(in: .whitespacesAndNewlines)
            if !page.isEmpty { pages.append(page) }
        }
        return pages.joined(separator: "\n\n")
    }

    private static func lines(in data: Data) -> [String] {
        guard let source = CGImageSourceCreateWithData(data as CFData, nil),
              let image = CGImageSourceCreateImageAtIndex(source, 0, nil) else { return [] }
        let request = VNRecognizeTextRequest()
        request.recognitionLevel = .accurate
        request.usesLanguageCorrection = true
        request.automaticallyDetectsLanguage = true
        let handler = VNImageRequestHandler(cgImage: image, options: [:])
        guard (try? handler.perform([request])) != nil else { return [] }
        // Top to bottom (Vision's y grows upwards), then left to right.
        let observations = (request.results ?? []).sorted { a, b in
            if abs(a.boundingBox.midY - b.boundingBox.midY) > 0.01 { return a.boundingBox.midY > b.boundingBox.midY }
            return a.boundingBox.minX < b.boundingBox.minX
        }
        return observations.compactMap { $0.topCandidates(1).first?.string }
    }
}
