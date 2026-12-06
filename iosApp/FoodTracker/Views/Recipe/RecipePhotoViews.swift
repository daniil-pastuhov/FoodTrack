import AVFoundation
import ImageIO
import SwiftUI
import UIKit

// "Your photos" on a saved recipe (owner, 2026-12-06; design docs/design/src/pages/photos.html;
// Android RecipePhotosUi.kt): the section at the end of the recipe, the Add sheet, the one-shot
// camera and the full-screen viewer. Rules in Recipe/RecipePhotos.swift; the bytes live with the
// saved row (`SavedRecipeRecord.ownPhotos`) and are never sent anywhere. No "made by AI" caption:
// these are the person's own.

/// Debug demo launches: what the photos section opens once it appears (`-demoPhotoViewer <n>`,
/// `-demoPhotoSheet YES`).
struct RecipePhotoDemo: Equatable {
    var viewer: Int?
    var sheet = false
}

/// Where the Add sheet's choice leads, once the sheet has closed.
private enum RecipePhotoSource {
    case camera, gallery
}

/// The viewer opened at a photo.
private struct RecipePhotoViewerRequest: Identifiable {
    let index: Int
    var id: Int { index }
}

/// "Your photos": the header, then either the empty line and "Add a photo", or the grid of square
/// tiles (four a row, two at accessibility sizes) with one more "Add a photo" tile while there is
/// room; the full line at four; always the quiet note that they stay on this device.
struct RecipePhotosSection: View {
    @ObservedObject var model: RecipeViewModel
    /// The saved recipe's id.
    let id: String

    @Environment(\.showSnackbar) private var showSnackbar
    @Environment(\.dynamicTypeSize) private var dynamicTypeSize
    @State private var choosing = false
    @State private var afterSheet: RecipePhotoSource?
    @State private var shooting = false
    @State private var galleryAfterCamera = false
    @State private var picking = false
    @State private var viewing: RecipePhotoViewerRequest?

    private var photos: [RecipePhoto] { model.recipePhotos[id] ?? [] }
    private var loaded: Bool { model.recipePhotos[id] != nil }
    private var adding: Bool { model.addingPhotosTo == id }
    private var room: Int { RecipePhotos.room(count: photos.count) }

    var body: some View {
        VStack(alignment: .leading, spacing: LarderSpace.s3) {
            SectionHeader(L10n.recipePhotosHeader)
            if loaded {
                if photos.isEmpty && !adding {
                    Text(L10n.recipePhotosEmpty(RecipePhotos.maxCount))
                        .larderFont(.body)
                        .foregroundStyle(LarderColor.onSurfaceVariant)
                        .fixedSize(horizontal: false, vertical: true)
                    LarderButton(L10n.recipePhotosAdd, icon: .camera, variant: .outline) { choosing = true }
                } else {
                    grid
                    if room == 0 {
                        Text(L10n.recipePhotosFull(RecipePhotos.maxCount))
                            .larderFont(.bodySm)
                            .foregroundStyle(LarderColor.onSurfaceVariant)
                            .fixedSize(horizontal: false, vertical: true)
                    }
                }
            }
            HStack(alignment: .top, spacing: LarderSpace.s2) {
                LarderIcon(.smartphone, size: .custom(16))
                Text(L10n.recipePhotosNote)
                    .larderFont(.caption)
                    .fixedSize(horizontal: false, vertical: true)
            }
            .foregroundStyle(LarderColor.onSurfaceVariant)
            .accessibilityElement(children: .combine)
        }
        .padding(.top, LarderSpace.s6)
        // Read again whenever the photos were let go from memory.
        .task(id: loaded) { await model.loadRecipePhotos(id: id) }
        .onAppear(perform: openDemo)
        .larderSheet(isPresented: $choosing, fitsContent: true, onDismiss: {
            switch afterSheet {
            case .camera?: shooting = true
            case .gallery?: picking = true
            case nil: break
            }
            afterSheet = nil
        }) {
            RecipePhotoAddSheet(room: room) { source in
                afterSheet = source
                choosing = false
            }
        }
        .fullScreenCover(isPresented: $shooting, onDismiss: {
            if galleryAfterCamera { picking = true }
            galleryAfterCamera = false
        }) {
            RecipePhotoCameraView(onShot: { add([$0]) }, onGallery: {
                galleryAfterCamera = true
                shooting = false
            })
        }
        .sheet(isPresented: $picking) {
            ImportPhotoPicker(limit: room) { datas in add(datas) }
                .ignoresSafeArea()
        }
        .fullScreenCover(item: $viewing) { request in
            RecipePhotoViewer(model: model, id: id, start: request.index, rootSnackbar: showSnackbar)
        }
    }

    private var grid: some View {
        let columns = Array(
            repeating: GridItem(.flexible(), spacing: LarderSpace.s2),
            count: RecipePhotos.columns(accessibilitySize: dynamicTypeSize.isAccessibilitySize)
        )
        return LazyVGrid(columns: columns, alignment: .leading, spacing: LarderSpace.s2) {
            ForEach(Array(photos.enumerated()), id: \.element.id) { index, photo in
                Button { viewing = RecipePhotoViewerRequest(index: index) } label: {
                    RecipePhotoTile(photo: photo)
                }
                .buttonStyle(.plain)
                .accessibilityLabel(L10n.recipePhotoDescription(index + 1, of: photos.count))
            }
            if room > 0 || adding {
                addTile
            }
        }
    }

    private var addTile: some View {
        Button { choosing = true } label: {
            Color.clear
                .aspectRatio(1, contentMode: .fit)
                .overlay {
                    if adding {
                        LarderSpinner()
                    } else {
                        VStack(spacing: LarderSpace.s1) {
                            LarderIcon(.plus)
                            Text(L10n.recipePhotosAdd)
                                .larderFont(.caption)
                                .multilineTextAlignment(.center)
                                .minimumScaleFactor(0.8)
                        }
                        .padding(LarderSpace.s1)
                    }
                }
                .foregroundStyle(LarderColor.primary)
                .background(LarderColor.surface, in: RoundedRectangle(cornerRadius: LarderRadius.md))
                .overlay {
                    RoundedRectangle(cornerRadius: LarderRadius.md)
                        .strokeBorder(LarderColor.outline, style: StrokeStyle(lineWidth: 1, dash: [4, 4]))
                }
                .contentShape(RoundedRectangle(cornerRadius: LarderRadius.md))
        }
        .buttonStyle(.plain)
        .disabled(adding)
        .accessibilityElement(children: .ignore)
        .accessibilityLabel(adding ? L10n.recipePhotosAdding : L10n.recipePhotosAdd)
        .accessibilityAddTraits(.isButton)
    }

    private func add(_ datas: [Data]) {
        guard !datas.isEmpty else { return }
        let model = model, id = id, showSnackbar = showSnackbar
        Task {
            let failed = await model.addRecipePhotos(datas, to: id)
            if failed > 0 { showSnackbar(L10n.recipePhotosFailed) }
        }
    }

    private func openDemo() {
        guard let demo = model.photoDemo else { return }
        model.photoDemo = nil
        if demo.sheet { choosing = true }
        if let index = demo.viewer, photos.indices.contains(index) { viewing = RecipePhotoViewerRequest(index: index) }
    }
}

/// One photo in the grid: centre-cropped to a square, rounded corners, decoded small off the main
/// actor (at most 1024 px, sharp enough for the two-column grid at large text); a plain surface of
/// the same size until then.
private struct RecipePhotoTile: View {
    let photo: RecipePhoto
    @State private var image: UIImage?

    var body: some View {
        Color.clear
            .aspectRatio(1, contentMode: .fit)
            .background(LarderColor.surfaceContainer)
            .overlay {
                if let image {
                    Image(uiImage: image).resizable().scaledToFill()
                }
            }
            .clipShape(RoundedRectangle(cornerRadius: LarderRadius.md))
            .contentShape(RoundedRectangle(cornerRadius: LarderRadius.md))
            .task(id: photo.id) {
                let data = photo.data
                image = await Task.detached(priority: .userInitiated) { Self.decode(data) }.value
            }
    }

    nonisolated private static func decode(_ data: Data) -> UIImage? {
        guard let source = CGImageSourceCreateWithData(data as CFData, [kCGImageSourceShouldCache: false] as CFDictionary),
              let image = RecipePictureDecoder.thumbnail(source, maxPixel: 1024) else { return nil }
        return UIImage(cgImage: image)
    }
}

// MARK: Add

/// "Add a photo": Take a photo or Choose from the gallery, and how many more fit. Choosing closes it.
private struct RecipePhotoAddSheet: View {
    let room: Int
    let onChoose: (RecipePhotoSource) -> Void

    var body: some View {
        LarderSheet(L10n.recipePhotosAdd) {
            Text(L10n.recipePhotosRoom(room))
                .larderFont(.bodySm)
                .foregroundStyle(LarderColor.onSurfaceVariant)
                .fixedSize(horizontal: false, vertical: true)
            LarderGroup {
                RecipeWayRow(L10n.recipePhotosTake, icon: .camera) { onChoose(.camera) }
                RecipeWayRow(L10n.importGallery, icon: .image) { onChoose(.gallery) }
            }
        }
    }
}

// MARK: Camera

/// One shot, then it closes and the photo is added. Access is asked in context as it opens; when
/// refused, the gallery still works and Settings is a tap away (`CameraStage`, `CameraOffPanel`,
/// shared with the import's camera).
struct RecipePhotoCameraView: View {
    let onShot: (Data) -> Void
    /// Closes the camera and opens the photo picker.
    let onGallery: () -> Void

    @StateObject private var camera = ImportCamera()
    @State private var access = AVCaptureDevice.authorizationStatus(for: .video)
    @State private var busy = false
    @Environment(\.dismiss) private var dismiss

    var body: some View {
        ZStack {
            CameraStage(camera: camera, access: $access) {
                CameraOffPanel(message: L10n.recipePhotoCameraOffBody, galleryTitle: L10n.importGallery, onGallery: onGallery)
            }
            VStack {
                HStack {
                    Button { dismiss() } label: {
                        LarderIcon(.x).foregroundStyle(Color.white).frame(width: 44, height: 44)
                    }
                    .accessibilityLabel(L10n.dismissButton)
                    Spacer()
                }
                .padding(.horizontal, LarderSpace.s2)
                Spacer()
                if access == .authorized {
                    Button { shoot() } label: {
                        Circle()
                            .strokeBorder(Color.white, lineWidth: 4)
                            .background(Circle().fill(Color.white.opacity(busy ? 0.4 : 0.9)).padding(6))
                            .frame(width: 76, height: 76)
                    }
                    .disabled(busy)
                    .accessibilityLabel(L10n.recipePhotoShutter)
                    .padding(.bottom, LarderSpace.s6)
                }
            }
        }
        .statusBarHidden()
    }

    private func shoot() {
        busy = true
        Task {
            if let data = await camera.capture() {
                onShot(data)
                dismiss()
            } else {
                busy = false
            }
        }
    }
}

// MARK: Viewer

/// Full screen on black: the photos paged sideways, scaled to fit; Close, "2 of 3" and Remove at
/// the top, previous and next at the bottom (hidden at the ends) so swiping is never the only way.
/// Remove is at once, no confirmation: the next photo shows (or the viewer closes when none is
/// left) and "Photo removed" offers Undo. Reduced motion: the buttons change page without moving.
private struct RecipePhotoViewer: View {
    @ObservedObject var model: RecipeViewModel
    let id: String
    /// The shell's snackbar, for "Photo removed" once the viewer has closed.
    let rootSnackbar: ShowSnackbarAction

    @State private var index: Int
    @State private var snackbar: LarderSnackbarContent?
    @Environment(\.dismiss) private var dismiss
    @Environment(\.accessibilityReduceMotion) private var reduceMotion

    init(model: RecipeViewModel, id: String, start: Int, rootSnackbar: ShowSnackbarAction) {
        self.model = model
        self.id = id
        self.rootSnackbar = rootSnackbar
        _index = State(initialValue: start)
    }

    private var photos: [RecipePhoto] { model.recipePhotos[id] ?? [] }

    var body: some View {
        let photos = photos
        let shown = min(max(index, 0), max(photos.count - 1, 0))
        ZStack {
            Color.black.ignoresSafeArea()
            TabView(selection: $index) {
                ForEach(Array(photos.enumerated()), id: \.element.id) { number, photo in
                    RecipePhotoPage(photo: photo, label: L10n.recipePhotoDescription(number + 1, of: photos.count))
                        .tag(number)
                }
            }
            .tabViewStyle(.page(indexDisplayMode: .never))
            VStack(spacing: 0) {
                HStack(spacing: LarderSpace.s2) {
                    viewerButton(.x, label: L10n.dismissButton) { close() }
                    Spacer()
                    if !photos.isEmpty {
                        viewerButton(.trash2, label: L10n.recipePhotoRemove) { remove(at: shown) }
                    }
                }
                .overlay {
                    if !photos.isEmpty {
                        Text(L10n.recipePhotoCount(shown + 1, of: photos.count))
                            .larderFont(.titleSm)
                            .foregroundStyle(Color.white)
                            .monospacedDigit()
                            .accessibilityAddTraits(.isHeader)
                    }
                }
                .padding(.horizontal, LarderSpace.s2)
                .background(Color.black.opacity(0.4))
                Spacer()
                LarderSnackbarHost(content: $snackbar)
                    .padding(.bottom, LarderSpace.s2)
                HStack {
                    pageButton(.chevronLeft, label: L10n.recipePhotoPrevious, shown: shown > 0) { go(to: shown - 1) }
                    Spacer()
                    pageButton(.chevronRight, label: L10n.recipePhotoNext, shown: shown < photos.count - 1) { go(to: shown + 1) }
                }
                .padding(.horizontal, LarderSpace.s4)
                .padding(.bottom, LarderSpace.s4)
            }
        }
        .statusBarHidden()
        .onChange(of: photos.isEmpty) { _, empty in
            // Gone from under the viewer (the row deleted): nothing left to show.
            if empty { dismiss() }
        }
    }

    private func viewerButton(_ icon: LarderIconName, label: String, action: @escaping () -> Void) -> some View {
        Button(action: action) {
            LarderIcon(icon)
                .foregroundStyle(Color.white)
                .frame(width: 48, height: 48)
                .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .accessibilityLabel(label)
    }

    @ViewBuilder
    private func pageButton(_ icon: LarderIconName, label: String, shown: Bool, action: @escaping () -> Void) -> some View {
        Button(action: action) {
            LarderIcon(icon)
                .foregroundStyle(Color.white)
                .frame(width: 48, height: 48)
                .background(Color.black.opacity(0.55), in: Circle())
                .overlay(Circle().strokeBorder(Color.white.opacity(0.35), lineWidth: 1))
                .frame(width: 56, height: 56)
                .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .accessibilityLabel(label)
        .opacity(shown ? 1 : 0)
        .disabled(!shown)
        .accessibilityHidden(!shown)
    }

    private func go(to page: Int) {
        guard photos.indices.contains(page) else { return }
        if reduceMotion {
            var transaction = Transaction()
            transaction.disablesAnimations = true
            withTransaction(transaction) { index = page }
        } else {
            withAnimation(.easeInOut(duration: 0.25)) { index = page }
        }
    }

    private func remove(at shown: Int) {
        guard photos.indices.contains(shown),
              let removed = model.removeRecipePhoto(photos[shown].id, from: id) else { return }
        let model = model, id = id
        let left = model.recipePhotos[id]?.count ?? 0
        if let next = RecipePhotos.viewerIndex(afterRemoving: removed.index, count: left) {
            index = next
            snackbar = LarderSnackbarContent(message: L10n.recipePhotoRemoved, actionTitle: L10n.undoAction) {
                model.restoreRecipePhoto(removed, to: id)
                index = removed.index
            }
        } else {
            dismiss()
            rootSnackbar(L10n.recipePhotoRemoved) { model.restoreRecipePhoto(removed, to: id) }
        }
    }

    /// Closing while "Photo removed" still shows hands its Undo to the shell's snackbar.
    private func close() {
        if let content = snackbar, let title = content.actionTitle, let action = content.action {
            rootSnackbar(content.message, actionTitle: title, action: action)
        }
        dismiss()
    }
}

/// One page of the viewer: the photo scaled to fit, decoded off the main actor.
private struct RecipePhotoPage: View {
    let photo: RecipePhoto
    let label: String
    @State private var image: UIImage?

    var body: some View {
        ZStack {
            if let image {
                Image(uiImage: image).resizable().scaledToFit()
            } else {
                ProgressView().tint(.white)
            }
        }
        .frame(maxWidth: .infinity, maxHeight: .infinity)
        .accessibilityElement(children: .ignore)
        .accessibilityLabel(label)
        .accessibilityAddTraits(.isImage)
        .task(id: photo.id) {
            let data = photo.data
            image = await Task.detached(priority: .userInitiated) { UIImage(data: data)?.preparingForDisplay() }.value
        }
    }
}

#if DEBUG
/// Stand-in photos for demo launches (`-demoRecipePhotos`): a bowl on a table in a few shapes
/// (portrait, landscape, square), so the grid's crop and the viewer's fit both show. Drawn here;
/// nothing is read from the photo library.
enum RecipePhotoSample {
    static func make(seed: Int) -> Data? {
        let shapes: [(Int, Int)] = [(1200, 1600), (1600, 1200), (1400, 1400), (1200, 1600)]
        let (width, height) = shapes[abs(seed) % shapes.count]
        guard let context = CGContext(
            data: nil, width: width, height: height, bitsPerComponent: 8, bytesPerRow: 0,
            space: CGColorSpaceCreateDeviceRGB(), bitmapInfo: CGImageAlphaInfo.noneSkipLast.rawValue
        ) else { return nil }
        let tables: [(CGFloat, CGFloat, CGFloat)] = [(0.32, 0.45, 0.55), (0.62, 0.48, 0.36), (0.85, 0.82, 0.76), (0.28, 0.30, 0.34)]
        let foods: [(CGFloat, CGFloat, CGFloat)] = [(0.90, 0.55, 0.20), (0.45, 0.65, 0.30), (0.80, 0.25, 0.22), (0.95, 0.80, 0.40)]
        let table = tables[abs(seed) % tables.count], food = foods[abs(seed) % foods.count]
        let w = CGFloat(width), h = CGFloat(height), s = min(w, h)
        context.setFillColor(red: table.0, green: table.1, blue: table.2, alpha: 1)
        context.fill(CGRect(x: 0, y: 0, width: w, height: h))
        // A cloth stripe, then the bowl off centre, as a real photo would be.
        context.setFillColor(red: 0.95, green: 0.93, blue: 0.88, alpha: 0.6)
        context.fill(CGRect(x: 0, y: h * 0.12, width: w, height: h * 0.1))
        let cx = w * 0.52, cy = h * 0.46
        context.setFillColor(red: 0.97, green: 0.97, blue: 0.95, alpha: 1)
        context.fillEllipse(in: CGRect(x: cx - s * 0.36, y: cy - s * 0.36, width: s * 0.72, height: s * 0.72))
        context.setFillColor(red: food.0, green: food.1, blue: food.2, alpha: 1)
        context.fillEllipse(in: CGRect(x: cx - s * 0.27, y: cy - s * 0.27, width: s * 0.54, height: s * 0.54))
        for i in 0..<9 {
            let angle = CGFloat(i * 40 + seed * 13) * .pi / 180
            let r = s * 0.05
            context.setFillColor(red: 0.25 + 0.05 * CGFloat(i % 3), green: 0.55, blue: 0.25, alpha: 1)
            context.fillEllipse(in: CGRect(x: cx + cos(angle) * s * 0.16 - r, y: cy + sin(angle) * s * 0.16 - r, width: r * 2, height: r * 1.4))
        }
        guard let image = context.makeImage() else { return nil }
        return RecipePictureThumbnail.jpeg(image, quality: 0.85)
    }
}
#endif
