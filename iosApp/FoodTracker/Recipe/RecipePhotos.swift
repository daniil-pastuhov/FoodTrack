import Foundation

// The person's own photos on a saved recipe (owner, 2026-12-06: "User should have an option to add
// his local photo to recipe (up to 4)"; design docs/design/src/pages/photos.html). Taken with the
// camera or picked in the system's photo picker, prepared on the phone (`ImportPhotoPreparer`:
// upright, 2048 px at most, a fresh JPEG with no metadata), kept only on this device with the
// saved row (`SavedRecipeRecord.ownPhotos`). Never sent anywhere: not with a report, not in shared
// text, not in the app's backup file. Android: `shared/.../recipe/RecipePhotos.kt`, the same rules
// by hand; checked by iosApp/RecipeConfigCheck/check.sh.

/// A photo taken off a recipe, with where it was, for Undo (`RecipePhotos.restored`). Android:
/// `RemovedPhoto`.
struct RemovedRecipePhoto: Equatable, Sendable {
    let photo: RecipePhoto
    let index: Int
}

enum RecipePhotos {
    /// The most photos one saved recipe keeps. Android: `MAX_RECIPE_PHOTOS`.
    static let maxCount = 4

    /// Each photo's byte budget once prepared: the import's per-photo budget for a cap of four
    /// (Android `importPhotoBudget(4)`: min(4 MiB, 12 MiB / 4) = 3 MiB).
    static var photoBudget: Int { ImportRules.photoBudget(cap: maxCount) }

    /// Which saved rows take photos: every single recipe, whoever wrote it (our server, the phone's
    /// model, the person, an import); not a menu, and not one dish of a menu (it has no row).
    /// Android: `recipePhotosOffered`.
    static func offered(_ saved: SavedRecipe?) -> Bool {
        guard let saved, saved.kind == .recipe else { return false }
        return saved.recipe != nil
    }

    /// How many more photos `count` leaves room for. Android: `recipePhotoRoom`.
    static func room(count: Int) -> Int { max(0, maxCount - count) }

    /// `added` appended in the order given, after the ones there: an id already there is skipped,
    /// and nothing past `maxCount` is kept (the caller drops what wasn't kept). Android:
    /// `withPhotosAdded`.
    static func added(_ photos: [RecipePhoto], _ added: [RecipePhoto]) -> [RecipePhoto] {
        var ids = Set(photos.map(\.id))
        let fresh = added.filter { !$0.data.isEmpty && ids.insert($0.id).inserted }.prefix(room(count: photos.count))
        return photos + fresh
    }

    /// The photos without the one with `id`, and what was removed; nil when it isn't there.
    /// Android: `withoutPhoto`.
    static func removed(_ photos: [RecipePhoto], id: String) -> (photos: [RecipePhoto], removed: RemovedRecipePhoto)? {
        guard let index = photos.firstIndex(where: { $0.id == id }) else { return nil }
        var rest = photos
        let photo = rest.remove(at: index)
        return (rest, RemovedRecipePhoto(photo: photo, index: index))
    }

    /// Undo of `removed`: the photo back where it was (or last, when fewer are there now), unless
    /// it is there already or the recipe is full again. Android: `withPhotoRestored`.
    static func restored(_ photos: [RecipePhoto], _ removed: RemovedRecipePhoto) -> [RecipePhoto] {
        guard !photos.contains(where: { $0.id == removed.photo.id }), photos.count < maxCount else { return photos }
        var list = photos
        list.insert(removed.photo, at: min(max(removed.index, 0), list.count))
        return list
    }

    /// The saved row's thumbnail: the person's first photo, else the picture the row already has
    /// (the dish picture our server made, or an imported recipe's kept page photo; a row never has
    /// both); nil for none (the row keeps its icon). Android: `savedThumbnailOf`.
    static func rowThumbnail(photo: Data?, picture: Data?) -> Data? { photo ?? picture }

    /// The viewer after the photo at `index` was removed, `count` left: the one that took its
    /// place (the last when it was the last); nil when none is left and the viewer closes.
    static func viewerIndex(afterRemoving index: Int, count: Int) -> Int? {
        count > 0 ? min(max(index, 0), count - 1) : nil
    }

    /// The grid's columns: four on a phone, two at accessibility text sizes.
    static func columns(accessibilitySize: Bool) -> Int { accessibilitySize ? 2 : 4 }
}

extension SavedRecipe {
    /// What the Recipes list shows for this row (`RecipePhotos.rowThumbnail`).
    var rowThumbnail: Data? { RecipePhotos.rowThumbnail(photo: photoThumbnail, picture: thumbnail) }
}
