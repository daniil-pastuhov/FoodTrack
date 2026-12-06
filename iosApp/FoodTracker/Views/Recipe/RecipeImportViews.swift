import AVFoundation
import PhotosUI
import SwiftUI
import UIKit

// "Import from photos" (design docs/design/src/pages/import.html; Android RecipeImportScreen.kt):
// the photos to read (review), the camera that takes them, and "Check the result" for a read made
// on this device.

/// The photos of one recipe, in order, the language choice, the privacy sentence and the readers;
/// while our server reads them, its writing screen instead (no Stop: the sparks are reserved).
struct RecipeImportReviewView: View {
    @ObservedObject var pantry: NativePantryViewModel
    @ObservedObject var model: RecipeViewModel
    @ObservedObject private var credits: RecipeCredits

    @State private var reordering = false
    @State private var picking = false
    @Environment(\.dynamicTypeSize) private var dynamicTypeSize

    init(pantry: NativePantryViewModel, model: RecipeViewModel) {
        self.pantry = pantry
        self.model = model
        _credits = ObservedObject(wrappedValue: model.credits)
    }

    private var tray: ImportTray { model.importTray }
    private var cap: Int { model.importCap }
    private var actions: ImportActions { model.importActions }
    private var canRead: Bool { ImportBatch.canRead(count: tray.photos.count, cap: cap) }

    var body: some View {
        Group {
            if let progress = model.importProgress {
                ImportReadingView(
                    title: progress.sending ? L10n.importSending : L10n.importReading,
                    message: L10n.importReadingBody(photos: progress.photos),
                    onStop: nil
                )
            } else {
                form
            }
        }
        .frame(maxWidth: .infinity, maxHeight: .infinity)
        .background(LarderColor.background.ignoresSafeArea())
        .navigationTitle(L10n.importTitle)
        .navigationBarTitleDisplayMode(.inline)
        .shellChromeEffect(hideNav: true)
        .fullScreenCover(isPresented: $model.showsImportCamera) {
            ImportCameraView(model: model)
        }
        .sheet(isPresented: $picking) {
            ImportPhotoPicker(limit: ImportBatch.room(count: tray.photos.count, cap: cap)) { datas in
                Task { await model.addImportPhotos(datas) }
            }
            .ignoresSafeArea()
        }
        .larderSheet(isPresented: $reordering, fitsContent: true) {
            ImportReorderSheet(model: model)
        }
    }

    private var form: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: LarderSpace.s4) {
                if let problem = tray.problem {
                    let words = L10n.importProblem(problem)
                    LarderCallout(
                        problem.failure == .unreadable || problem.failure == .tooLarge ? .warning : .error,
                        title: words.title,
                        message: words.body,
                        actionTitle: problem.canRetry ? L10n.settingsTryAgain : nil,
                        action: problem.canRetry ? { model.retryImport() } : nil,
                        onDismiss: { model.dismissImportProblem() }
                    )
                }
                if credits.showsOffline, model.importTerms != nil {
                    LarderCallout(.info, icon: .wifiOff, message: L10n.importOfflineBody)
                } else if credits.serverPaused, model.importTerms != nil {
                    LarderCallout(.info, message: L10n.recipePausedMessage(credits.balance))
                }
                photos
                if tray.photos.count > 1 {
                    LarderButton(L10n.importReorder, icon: .arrowUpDown, variant: .text) { reordering = true }
                        .padding(.leading, -LarderSpace.s3)
                }
                language
                privacy
                readers
            }
            .padding(.horizontal, LarderSpace.s4)
            .padding(.top, LarderSpace.s2)
            .padding(.bottom, LarderSpace.s8)
            .frame(maxWidth: 640, alignment: .leading)
            .frame(maxWidth: .infinity)
        }
    }

    // MARK: Photos

    private var photos: some View {
        VStack(alignment: .leading, spacing: LarderSpace.s2) {
            SectionHeader(L10n.importPhotos) {
                Text(L10n.importCount(tray.photos.count, of: cap))
                    .larderFont(.bodySm)
                    .foregroundStyle(LarderColor.onSurfaceVariant)
            }
            LazyVGrid(columns: [GridItem(.adaptive(minimum: 96), spacing: LarderSpace.s2)], spacing: LarderSpace.s2) {
                ForEach(Array(tray.photos.enumerated()), id: \.element.id) { index, photo in
                    ImportPhotoTile(
                        model: model, photo: photo, number: index + 1, count: tray.photos.count,
                        unread: tray.problem?.unreadPhotos.contains(index) == true
                    )
                }
                if tray.photos.count < cap {
                    Menu {
                        Button { model.showsImportCamera = true } label: { Label(L10n.importTitle, systemImage: "camera") }
                        Button { picking = true } label: { Label(L10n.importGallery, systemImage: "photo.on.rectangle") }
                    } label: {
                        VStack(spacing: LarderSpace.s1) {
                            LarderIcon(.plus)
                            Text(L10n.importAdd).larderFont(.label).multilineTextAlignment(.center)
                        }
                        .foregroundStyle(LarderColor.primary)
                        .frame(maxWidth: .infinity, minHeight: 128)
                        .background(LarderColor.surface, in: RoundedRectangle(cornerRadius: LarderRadius.md))
                        .overlay {
                            RoundedRectangle(cornerRadius: LarderRadius.md)
                                .strokeBorder(LarderColor.outline, style: StrokeStyle(lineWidth: 1, dash: [4, 4]))
                        }
                    }
                }
            }
        }
    }

    // MARK: Language and privacy

    private func languageName(_ option: ImportLanguage) -> String {
        option == .translate
            ? L10n.importTranslate(L10n.recipeLanguageName(model.config.resolvedLanguage))
            : L10n.importKeepLanguage
    }

    private var language: some View {
        VStack(alignment: .leading, spacing: LarderSpace.s2) {
            Text(L10n.importLanguage)
                .larderFont(.label)
                .foregroundStyle(LarderColor.onSurfaceVariant)
                .accessibilityAddTraits(.isHeader)
            // Two segments don't fit at accessibility sizes: a list of two choices instead.
            if dynamicTypeSize.isAccessibilitySize {
                LarderGroup {
                    ForEach(ImportLanguage.allCases, id: \.self) { option in
                        let selected = (option == .translate) == tray.translate
                        Button { model.setImportTranslate(option == .translate) } label: {
                            HStack(spacing: LarderSpace.s3) {
                                Text(languageName(option))
                                    .larderFont(.body)
                                    .foregroundStyle(LarderColor.onSurface)
                                    .fixedSize(horizontal: false, vertical: true)
                                    .frame(maxWidth: .infinity, alignment: .leading)
                                if selected { LarderIcon(.check).foregroundStyle(LarderColor.primary) }
                            }
                            .padding(.vertical, LarderSpace.s3)
                            .padding(.horizontal, LarderSpace.s4)
                            .contentShape(Rectangle())
                        }
                        .buttonStyle(.plain)
                        .accessibilityAddTraits(selected ? .isSelected : [])
                    }
                }
            } else {
            LarderSegmented(
                selection: Binding(get: { tray.translate ? ImportLanguage.translate : .asInPhotos }, set: { model.setImportTranslate($0 == .translate) }),
                options: ImportLanguage.allCases,
                fill: true
            ) { option in languageName(option) }
            }
        }
    }

    private var privacy: some View {
        HStack(alignment: .top, spacing: LarderSpace.s2) {
            LarderIcon(.shieldCheck, size: .custom(16))
            Text(model.importPrivacyIsServer ? L10n.importPrivacy : L10n.importPrivacyDevice)
                .larderFont(.caption)
                .fixedSize(horizontal: false, vertical: true)
        }
        .foregroundStyle(LarderColor.onSurfaceVariant)
        .accessibilityElement(children: .combine)
    }

    // MARK: Readers

    @ViewBuilder
    private var readers: some View {
        let terms = model.importTerms
        if actions.tooFew, let terms {
            LarderCallout(.info, icon: .ticket, message: L10n.importTooFew(cost: terms.cost, balance: credits.balance ?? 0))
        }
        if let primary = actions.primary {
            Group {
                switch primary {
                case .server:
                    RecipeGoButton(title: L10n.importGo, icon: .sparkles, cost: terms.map { L10n.recipeCost($0.cost) }) { model.importOnServer() }
                        .disabled(!canRead)
                case .device:
                    VStack(spacing: LarderSpace.s2) {
                        RecipeGoButton(title: L10n.importDevice, icon: .smartphone, cost: L10n.recipeCostFree) { model.readImportOnDevice() }
                            .disabled(!canRead)
                        Text(L10n.importDeviceCaption)
                            .larderFont(.caption)
                            .foregroundStyle(LarderColor.onSurfaceVariant)
                            .multilineTextAlignment(.center)
                            .fixedSize(horizontal: false, vertical: true)
                            .frame(maxWidth: .infinity)
                    }
                case .buy:
                    RecipeGoButton(title: L10n.recipeBuy, icon: .ticket) { credits.canBuy ? (model.showsBuySheet = true) : () }
                case .writeOwn:
                    RecipeGoButton(title: L10n.importWriteOwn, icon: .pencil) { model.importWriteOwn() }
                }
            }
        }
        if !actions.secondary.isEmpty {
            RecipeOtherWays { tiles in
                ForEach(actions.secondary, id: \.self) { action in
                    switch action {
                    case .device:
                        RecipeWayRow(L10n.importDeviceFirst, icon: .smartphone, free: L10n.recipeCostFree, supporting: L10n.importDeviceCaption, showsTile: tiles) {
                            model.readImportOnDevice()
                        }
                        .disabled(!canRead)
                    case .buy:
                        RecipeWayRow(L10n.recipeBuy, icon: .ticket, chevron: true, showsTile: tiles) { model.showsBuySheet = true }
                    case .writeOwn:
                        RecipeWayRow(L10n.importWriteOwn, icon: .pencil, free: L10n.recipeCostFree, showsTile: tiles) { model.importWriteOwn() }
                    case .server:
                        RecipeWayRow(L10n.importGo, icon: .sparkles, supporting: terms.map { L10n.recipeCost($0.cost) }, showsTile: tiles) { model.importOnServer() }
                            .disabled(!canRead)
                    }
                }
            }
        }
    }
}

/// One photo in the review's grid: its number, an X, and a red ring when the server couldn't read it.
private struct ImportPhotoTile: View {
    @ObservedObject var model: RecipeViewModel
    let photo: ImportPhoto
    let number: Int
    let count: Int
    let unread: Bool

    @State private var image: UIImage?

    var body: some View {
        ZStack(alignment: .topLeading) {
            RoundedRectangle(cornerRadius: LarderRadius.md)
                .fill(LarderColor.surfaceContainer)
                .frame(height: 128)
                .overlay {
                    if let image {
                        Image(uiImage: image).resizable().scaledToFill()
                    }
                }
                .clipShape(RoundedRectangle(cornerRadius: LarderRadius.md))
                .overlay {
                    if unread {
                        RoundedRectangle(cornerRadius: LarderRadius.md).strokeBorder(LarderColor.error, lineWidth: 3)
                    }
                }
            Text("\(number)")
                .larderFont(.label)
                .foregroundStyle(LarderColor.onPrimary)
                .frame(minWidth: 24, minHeight: 24)
                .background(LarderColor.primary, in: Circle())
                .padding(LarderSpace.s1)
                .accessibilityHidden(true)
        }
        .overlay(alignment: .topTrailing) {
            Button { model.removeImportPhoto(at: number - 1) } label: {
                LarderIcon(.x, size: .custom(16))
                    .foregroundStyle(Color.white)
                    .frame(width: 28, height: 28)
                    .background(Color.black.opacity(0.6), in: Circle())
                    .frame(width: 44, height: 44)
                    .contentShape(Rectangle())
            }
            .buttonStyle(.plain)
            .accessibilityLabel(L10n.importRemove(number))
        }
        .accessibilityElement(children: .contain)
        .accessibilityLabel(L10n.importPhoto(number, of: count))
        .task(id: photo.id) {
            let data = model.importPhotoData(photo)
            image = await Task.detached(priority: .userInitiated) { data.flatMap(ImportThumbnails.small) }.value
        }
    }
}

enum ImportThumbnails {
    /// A small decoded copy for a tile, made off the main actor.
    static func small(_ data: Data) -> UIImage? {
        let options = [kCGImageSourceShouldCache: false] as CFDictionary
        guard let source = CGImageSourceCreateWithData(data as CFData, options) else { return nil }
        let thumb = [
            kCGImageSourceCreateThumbnailFromImageAlways: true,
            kCGImageSourceCreateThumbnailWithTransform: true,
            kCGImageSourceThumbnailMaxPixelSize: 360,
        ] as CFDictionary
        return CGImageSourceCreateThumbnailAtIndex(source, 0, thumb).map { UIImage(cgImage: $0) }
    }
}

/// Reorder: Move up / Move down per photo, each move announced (no drag needed).
private struct ImportReorderSheet: View {
    @ObservedObject var model: RecipeViewModel

    var body: some View {
        LarderSheet(L10n.importReorderTitle) {
            Text(L10n.importReorderNote)
                .larderFont(.bodySm)
                .foregroundStyle(LarderColor.onSurfaceVariant)
                .fixedSize(horizontal: false, vertical: true)
            LarderGroup {
                ForEach(Array(model.importTray.photos.enumerated()), id: \.element.id) { index, photo in
                    HStack(spacing: LarderSpace.s3) {
                        ImportReorderThumb(model: model, photo: photo)
                        Text(L10n.importPhoto(index + 1, of: model.importTray.photos.count))
                            .larderFont(.body)
                            .foregroundStyle(LarderColor.onSurface)
                            .frame(maxWidth: .infinity, alignment: .leading)
                        LarderIconButton(.chevronDown, label: L10n.importMoveUp(index + 1), color: LarderColor.primary) { move(index, up: true) }
                            .rotationEffect(.degrees(180))
                            .disabled(index == 0)
                            .opacity(index == 0 ? 0.38 : 1)
                        LarderIconButton(.chevronDown, label: L10n.importMoveDown(index + 1), color: LarderColor.primary) { move(index, up: false) }
                            .disabled(index == model.importTray.photos.count - 1)
                            .opacity(index == model.importTray.photos.count - 1 ? 0.38 : 1)
                    }
                    .padding(.vertical, LarderSpace.s2)
                    .padding(.horizontal, LarderSpace.s4)
                }
            }
        }
    }

    private func move(_ index: Int, up: Bool) {
        withAnimation(.easeInOut(duration: 0.2)) {
            if let said = model.moveImportPhoto(at: index, up: up) {
                UIAccessibility.post(notification: .announcement, argument: said)
            }
        }
    }
}

private struct ImportReorderThumb: View {
    @ObservedObject var model: RecipeViewModel
    let photo: ImportPhoto
    @State private var image: UIImage?

    var body: some View {
        RoundedRectangle(cornerRadius: LarderRadius.sm)
            .fill(LarderColor.surfaceContainer)
            .overlay { if let image { Image(uiImage: image).resizable().scaledToFill() } }
            .frame(width: 44, height: 44)
            .clipShape(RoundedRectangle(cornerRadius: LarderRadius.sm))
            .accessibilityHidden(true)
            .task(id: photo.id) {
                let data = model.importPhotoData(photo)
                image = await Task.detached(priority: .userInitiated) { data.flatMap(ImportThumbnails.small) }.value
            }
    }
}

/// The spinner, a title, a line and (for the phone's read) Stop.
struct ImportReadingView: View {
    let title: String
    let message: String
    var onStop: (() -> Void)?

    var body: some View {
        VStack(spacing: LarderSpace.s3) {
            LarderSpinner()
            Text(title)
                .larderFont(.title)
                .foregroundStyle(LarderColor.onSurface)
                .padding(.top, LarderSpace.s2)
                .accessibilityAddTraits(.isHeader)
            Text(message)
                .larderFont(.body)
                .foregroundStyle(LarderColor.onSurfaceVariant)
                .frame(maxWidth: 320)
                .fixedSize(horizontal: false, vertical: true)
            if let onStop {
                LarderButton(L10n.recipeStop, variant: .outline, action: onStop)
                    .padding(.top, LarderSpace.s2)
            }
        }
        .multilineTextAlignment(.center)
        .padding(.vertical, LarderSpace.s8)
        .padding(.horizontal, LarderSpace.s6)
        .frame(maxWidth: .infinity, maxHeight: .infinity)
        .accessibilityElement(children: .contain)
    }
}

// MARK: - Check the result

/// The phone's read: reading (Stop), then the recipe to check (Save / Edit / our server), or why
/// it couldn't (no text, a language the phone doesn't read) with the ways on.
struct RecipeImportCheckView: View {
    @ObservedObject var pantry: NativePantryViewModel
    @ObservedObject var model: RecipeViewModel

    var body: some View {
        Group {
            switch model.importTray.device {
            case .reading?, nil:
                ImportReadingView(title: L10n.importReadingDevice, message: L10n.importReadingDeviceBody) { model.stopImportRead() }
            case .ready(let recipe, _)?:
                RecipeDocument(
                    recipe: recipe,
                    foot: AnyView(readyActions),
                    header: AnyView(LarderCallout(.info, icon: .smartphone, message: L10n.importCheckNote))
                )
            case .failed(let text)?:
                failed(title: L10n.importDeviceFailedTitle, body: L10n.importDeviceFailedBody, hasText: !text.isEmpty)
            case .language(let code, let text)?:
                let name = L10n.importLanguageName(code)
                failed(title: L10n.importDeviceLanguage(name), body: L10n.importDeviceLanguageBody(name), hasText: !text.isEmpty)
            }
        }
        .frame(maxWidth: .infinity, maxHeight: .infinity)
        .background(LarderColor.background.ignoresSafeArea())
        .navigationTitle(L10n.recipeResultTitle)
        .navigationBarTitleDisplayMode(.inline)
        .shellChromeEffect(hideNav: true)
    }

    private var readyActions: some View {
        VStack(spacing: LarderSpace.s3) {
            RecipeGoButton(title: L10n.ownRecipeSave, icon: .check) { model.saveImportRead() }
            LarderButton(L10n.ownRecipeEdit, icon: .pencil, variant: .outline, fullWidth: true) { model.importToOwnRecipe() }
            if model.importCheckOffers.server, let terms = model.importTerms {
                RecipeOtherWays { tiles in
                    RecipeWayRow(L10n.importOnServer, icon: .sparkles, supporting: L10n.recipeCost(terms.cost), showsTile: tiles) {
                        model.importCheckToServer()
                    }
                }
            }
        }
        .padding(.top, LarderSpace.s6)
    }

    private func failed(title: String, body: String, hasText: Bool) -> some View {
        ScrollView {
            VStack(alignment: .leading, spacing: LarderSpace.s4) {
                LarderCallout(.warning, title: title, message: body)
                if model.importCheckOffers.server, let terms = model.importTerms {
                    RecipeGoButton(title: L10n.importServerAction, icon: .sparkles, cost: L10n.recipeCost(terms.cost)) { model.importCheckToServer() }
                }
                RecipeOtherWays { tiles in
                    if hasText {
                        RecipeWayRow(L10n.importFromText, icon: .pencil, free: L10n.recipeCostFree, supporting: L10n.importFromTextBody, showsTile: tiles) {
                            model.importToOwnRecipe()
                        }
                    }
                    RecipeWayRow(L10n.importWriteOwn, icon: .pencil, free: L10n.recipeCostFree, showsTile: tiles) { model.importWriteOwn() }
                }
            }
            .padding(.horizontal, LarderSpace.s4)
            .padding(.top, LarderSpace.s4)
            .padding(.bottom, LarderSpace.s8)
            .frame(maxWidth: 640, alignment: .leading)
            .frame(maxWidth: .infinity)
        }
    }
}

// MARK: - Gallery

/// The system photo picker, images only, at most `limit`; the chosen photos' bytes in order.
struct ImportPhotoPicker: UIViewControllerRepresentable {
    let limit: Int
    let onPick: ([Data]) -> Void
    @Environment(\.dismiss) private var dismiss

    func makeUIViewController(context: Context) -> PHPickerViewController {
        var configuration = PHPickerConfiguration()
        configuration.filter = .images
        configuration.selectionLimit = max(1, limit)
        configuration.selection = .ordered
        let picker = PHPickerViewController(configuration: configuration)
        picker.delegate = context.coordinator
        return picker
    }

    func updateUIViewController(_ controller: PHPickerViewController, context: Context) {}

    func makeCoordinator() -> Coordinator { Coordinator(self) }

    final class Coordinator: NSObject, PHPickerViewControllerDelegate {
        let parent: ImportPhotoPicker
        init(_ parent: ImportPhotoPicker) { self.parent = parent }

        func picker(_ picker: PHPickerViewController, didFinishPicking results: [PHPickerResult]) {
            parent.dismiss()
            let providers = results.map(\.itemProvider)
            let onPick = parent.onPick
            Task {
                var datas: [Data] = []
                for provider in providers {
                    if let data = await Self.data(of: provider) { datas.append(data) }
                }
                await MainActor.run { onPick(datas) }
            }
        }

        private static func data(of provider: NSItemProvider) async -> Data? {
            guard provider.hasItemConformingToTypeIdentifier(UTType.image.identifier) else { return nil }
            return await withCheckedContinuation { continuation in
                provider.loadDataRepresentation(forTypeIdentifier: UTType.image.identifier) { data, _ in
                    continuation.resume(returning: data)
                }
            }
        }
    }
}

// MARK: - Camera

/// Several shots in a row: the numbered tray along the bottom, the gallery, the shutter and
/// Next (n). Asked in context; when refused, the gallery still works and Settings is a tap away.
struct ImportCameraView: View {
    @ObservedObject var model: RecipeViewModel
    @StateObject private var camera = ImportCamera()
    @State private var access = AVCaptureDevice.authorizationStatus(for: .video)
    @State private var picking = false
    @State private var busy = false

    private var count: Int { model.importTray.photos.count }
    private var cap: Int { model.importCap }
    private var full: Bool { count >= cap }

    var body: some View {
        ZStack {
            CameraStage(camera: camera, access: $access) {
                CameraOffPanel(message: L10n.importCameraOffBody, galleryTitle: L10n.importChooseGallery, galleryDisabled: full) { picking = true }
            }
            VStack {
                HStack {
                    Button { close() } label: {
                        LarderIcon(.x).foregroundStyle(Color.white).frame(width: 44, height: 44)
                    }
                    .accessibilityLabel(L10n.dismissButton)
                    Spacer()
                }
                .padding(.horizontal, LarderSpace.s2)
                if access == .authorized {
                    Text(full ? L10n.importFull(cap) : count == 0 ? L10n.importCameraEmpty(cap) : L10n.importCameraHint)
                        .larderFont(.bodySm)
                        .foregroundStyle(Color.white)
                        .multilineTextAlignment(.center)
                        .padding(.horizontal, LarderSpace.s3)
                        .padding(.vertical, LarderSpace.s2)
                        .background(Color.black.opacity(0.55), in: Capsule())
                        .padding(.horizontal, LarderSpace.s4)
                }
                Spacer()
                tray
                controls
            }
        }
        .sheet(isPresented: $picking) {
            ImportPhotoPicker(limit: ImportBatch.room(count: count, cap: cap)) { datas in
                Task { await model.addImportPhotos(datas) }
            }
            .ignoresSafeArea()
        }
        .statusBarHidden()
    }

    private var tray: some View {
        ScrollView(.horizontal, showsIndicators: false) {
            HStack(spacing: LarderSpace.s2) {
                ForEach(Array(model.importTray.photos.enumerated()), id: \.element.id) { index, photo in
                    ImportReorderThumb(model: model, photo: photo)
                        .overlay(alignment: .topLeading) {
                            Text("\(index + 1)")
                                .font(.caption2.bold())
                                .foregroundStyle(LarderColor.onPrimary)
                                .frame(minWidth: 18, minHeight: 18)
                                .background(LarderColor.primary, in: Circle())
                                .offset(x: -4, y: -4)
                        }
                        .accessibilityElement()
                        .accessibilityLabel(L10n.importPhoto(index + 1, of: count))
                }
            }
            .padding(.horizontal, LarderSpace.s4)
            .padding(.vertical, LarderSpace.s1)
        }
        .frame(height: count > 0 ? 56 : 0)
    }

    private var controls: some View {
        HStack {
            Button { picking = true } label: {
                VStack(spacing: 2) {
                    LarderIcon(.image)
                    Text(L10n.importGallery).larderFont(.caption)
                }
                .foregroundStyle(Color.white)
                .frame(minWidth: 72, minHeight: 56)
            }
            .disabled(full)
            .opacity(full ? 0.38 : 1)
            Spacer()
            Button { shoot() } label: {
                Circle()
                    .strokeBorder(Color.white, lineWidth: 4)
                    .background(Circle().fill(Color.white.opacity(busy ? 0.4 : 0.9)).padding(6))
                    .frame(width: 76, height: 76)
            }
            .disabled(full || busy || access != .authorized)
            .opacity(full || access != .authorized ? 0.38 : 1)
            .accessibilityLabel(L10n.importTake(count + 1))
            Spacer()
            Button { close() } label: {
                Text(L10n.importNext(count))
                    .larderFont(.label)
                    .foregroundStyle(count > 0 ? LarderColor.onPrimary : Color.white.opacity(0.5))
                    .padding(.horizontal, LarderSpace.s4)
                    .frame(minWidth: 72, minHeight: 44)
                    .background(count > 0 ? LarderColor.primary : Color.white.opacity(0.15), in: Capsule())
            }
            .disabled(count == 0)
        }
        .padding(.horizontal, LarderSpace.s6)
        .padding(.bottom, LarderSpace.s6)
        .padding(.top, LarderSpace.s2)
    }

    private func shoot() {
        busy = true
        Task {
            if let data = await camera.capture() {
                let added = await model.addImportPhotos([data])
                if added > 0 {
                    UIAccessibility.post(notification: .announcement, argument: L10n.importTaken(model.importTray.photos.count, of: cap))
                }
            }
            busy = false
        }
    }

    /// Back to the review; with nothing taken, back out of the import too.
    private func close() {
        model.showsImportCamera = false
        if model.importTray.photos.isEmpty, model.importProgress == nil, model.path.last == .importReview {
            model.path.removeLast()
        }
    }
}

/// The camera's stage, shared by the import's camera and "Your photos"' one-shot camera
/// (`RecipePhotoCameraView`): black, the live preview once access is given, `off` when it is
/// refused. Access is asked in context as the camera opens (no explanation first), read again when
/// the app comes back, a refusal rules the rating prompt out, and the session stops when it goes.
struct CameraStage<Off: View>: View {
    @ObservedObject var camera: ImportCamera
    @Binding var access: AVAuthorizationStatus
    @ViewBuilder let off: () -> Off
    @Environment(\.scenePhase) private var scenePhase

    var body: some View {
        ZStack {
            Color.black.ignoresSafeArea()
            switch access {
            case .authorized:
                ImportCameraPreview(session: camera.session).ignoresSafeArea()
            case .notDetermined:
                EmptyView()
            default:
                off()
            }
        }
        .task {
            if access == .notDetermined {
                _ = await AVCaptureDevice.requestAccess(for: .video)
                access = AVCaptureDevice.authorizationStatus(for: .video)
            }
            if access == .authorized { camera.start() }
        }
        .onChange(of: access, initial: true) { _, value in
            if value == .denied || value == .restricted { ReviewPrompter.shared.problemShown() }
        }
        .onChange(of: scenePhase) { _, phase in
            if phase == .active { access = AVCaptureDevice.authorizationStatus(for: .video) }
        }
        .onDisappear { camera.stop() }
    }
}

/// "The camera is off": what still works (the gallery) and the Settings app a tap away.
struct CameraOffPanel: View {
    let message: String
    let galleryTitle: String
    var galleryDisabled = false
    let onGallery: () -> Void

    var body: some View {
        VStack(spacing: LarderSpace.s3) {
            LarderIcon(.cameraOff, size: .custom(40))
            Text(L10n.cameraOffTitle).larderFont(.title)
            Text(message).larderFont(.body).multilineTextAlignment(.center)
            LarderButton(L10n.cameraOffOpenSettings, variant: .outline) {
                if let url = URL(string: UIApplication.openSettingsURLString) { UIApplication.shared.open(url) }
            }
            LarderButton(galleryTitle, action: onGallery)
                .disabled(galleryDisabled)
        }
        .foregroundStyle(Color.white)
        .padding(LarderSpace.s6)
    }
}

/// The capture session and one photo output; started off the main thread.
@MainActor
final class ImportCamera: NSObject, ObservableObject {
    nonisolated let session = AVCaptureSession()
    private let output = AVCapturePhotoOutput()
    private var configured = false
    private var pending: CheckedContinuation<Data?, Never>?
    private let queue = DispatchQueue(label: "import.camera")

    func start() {
        let session = session
        let output = output
        let configure = !configured
        configured = true
        queue.async {
            if configure {
                session.beginConfiguration()
                session.sessionPreset = .photo
                if let device = AVCaptureDevice.default(.builtInWideAngleCamera, for: .video, position: .back),
                   let input = try? AVCaptureDeviceInput(device: device), session.canAddInput(input) {
                    session.addInput(input)
                }
                if session.canAddOutput(output) { session.addOutput(output) }
                session.commitConfiguration()
            }
            if !session.isRunning { session.startRunning() }
        }
    }

    func stop() {
        let session = session
        queue.async { if session.isRunning { session.stopRunning() } }
    }

    func capture() async -> Data? {
        guard session.isRunning, pending == nil, !output.connections.isEmpty else { return nil }
        return await withCheckedContinuation { continuation in
            pending = continuation
            output.capturePhoto(with: AVCapturePhotoSettings(), delegate: self)
        }
    }

    fileprivate func finish(_ data: Data?) {
        pending?.resume(returning: data)
        pending = nil
    }
}

extension ImportCamera: AVCapturePhotoCaptureDelegate {
    nonisolated func photoOutput(_ output: AVCapturePhotoOutput, didFinishProcessingPhoto photo: AVCapturePhoto, error: Error?) {
        let data = error == nil ? photo.fileDataRepresentation() : nil
        Task { @MainActor in self.finish(data) }
    }
}

struct ImportCameraPreview: UIViewRepresentable {
    let session: AVCaptureSession

    final class PreviewView: UIView {
        override class var layerClass: AnyClass { AVCaptureVideoPreviewLayer.self }
        var previewLayer: AVCaptureVideoPreviewLayer { layer as! AVCaptureVideoPreviewLayer }
    }

    func makeUIView(context: Context) -> PreviewView {
        let view = PreviewView()
        view.previewLayer.session = session
        view.previewLayer.videoGravity = .resizeAspectFill
        return view
    }

    func updateUIView(_ view: PreviewView, context: Context) {}
}
