import SwiftUI
import AVFoundation
import UIKit
import Vision
import CoreImage

/// Vision works in `CGImagePropertyOrientation`, which `UIImage` does not expose directly — a
/// photo taken in any orientation but the default would otherwise be OCR'd sideways.
extension UIImage.Orientation {
    var cgOrientation: CGImagePropertyOrientation {
        switch self {
        case .up: return .up
        case .upMirrored: return .upMirrored
        case .down: return .down
        case .downMirrored: return .downMirrored
        case .left: return .left
        case .leftMirrored: return .leftMirrored
        case .right: return .right
        case .rightMirrored: return .rightMirrored
        @unknown default: return .up
        }
    }
}

public enum IOSCameraMode {
    /// Reads barcodes, and printed dates beside them, so a date caught with the barcode saves
    /// the Scan date step (see `ScannerSheetView.barcodeModeDateFound`).
    case barcode
    case dateOcr
    case photo
    /// Keeps the camera live and queues each scanned product instead of stopping to fill in a
    /// form, for unpacking a whole shop. Uses the same detection path as `barcode`; only what
    /// the sheet does with each result differs. Like `barcode` it also reads printed dates beside
    /// the barcodes, and for a few seconds after each scan as often as `dateOcr`, for that scan's
    /// row (`BatchDateRead`).
    case batch

    /// Photographs a till receipt and reads every product line off it in one pass, filling the
    /// same queue `batch` does.
    ///
    /// Runs no live detection, like `photo`: a receipt has to be read from one stable,
    /// fully-framed still rather than from the stream, which would produce a different partial
    /// reading every frame with no way to tell which was complete. See
    /// `CameraScannerViewController.recognizeReceiptLines`.
    case receipt
}

public struct CameraScannerView: UIViewControllerRepresentable {
    public var mode: IOSCameraMode
    public var onBarcodeFound: (String) -> Void
    public var onDateFound: (Date) -> Void
    public var onControllerReady: ((CameraScannerViewController) -> Void)?
    /// Why the camera shows no picture, or nil once it does (`CameraProblem`).
    public var onProblemChange: ((CameraProblem?) -> Void)?

    public init(
        mode: IOSCameraMode,
        onBarcodeFound: @escaping (String) -> Void,
        onDateFound: @escaping (Date) -> Void,
        onControllerReady: ((CameraScannerViewController) -> Void)? = nil,
        onProblemChange: ((CameraProblem?) -> Void)? = nil
    ) {
        self.mode = mode
        self.onBarcodeFound = onBarcodeFound
        self.onDateFound = onDateFound
        self.onControllerReady = onControllerReady
        self.onProblemChange = onProblemChange
    }

    public func makeUIViewController(context: Context) -> CameraScannerViewController {
        let vc = CameraScannerViewController()
        vc.mode = mode
        vc.onBarcodeFound = onBarcodeFound
        vc.onDateFound = onDateFound
        vc.onProblemChange = onProblemChange
        DispatchQueue.main.async {
            onControllerReady?(vc)
        }
        return vc
    }

    public func updateUIViewController(_ uiViewController: CameraScannerViewController, context: Context) {
        uiViewController.mode = mode
        uiViewController.onProblemChange = onProblemChange
    }
}

/// Why the camera shows no picture while the scanner is on screen, so the sheet can say so
/// instead of leaving the picture black.
public enum CameraProblem: Equatable {
    /// iPadOS cuts the camera off while other apps share the screen (Split View, Slide Over,
    /// Stage Manager, windowed apps) on iPads without multitasking camera access.
    case multitasking
    /// No camera, another app holding it, system pressure, or a session that wouldn't start.
    case unavailable
}

public class CameraScannerViewController: UIViewController, AVCaptureMetadataOutputObjectsDelegate, AVCaptureVideoDataOutputSampleBufferDelegate {
    public var mode: IOSCameraMode = .barcode {
        didSet {
            guard mode != oldValue else { return }
            // Frames the last mode read don't vote in the next one, and a date it accepted
            // must not be held back for 2 s here.
            ocrQueue.async { [weak self] in self?.dateVote.reset() }
            updateCameraFocus()
        }
    }
    public var onBarcodeFound: ((String) -> Void)?
    public var onDateFound: ((Date) -> Void)?

    private let captureSession = AVCaptureSession()
    private var previewLayer: AVCaptureVideoPreviewLayer?
    private let videoOutput = AVCaptureVideoDataOutput()
    private let metadataOutput = AVCaptureMetadataOutput()
    private let photoOutput = AVCapturePhotoOutput()
    private var videoDevice: AVCaptureDevice?

    public var onProblemChange: ((CameraProblem?) -> Void)?
    private var problem: CameraProblem? {
        didSet {
            guard problem != oldValue else { return }
            // Never during the SwiftUI update that may have set it (viewDidLoad runs in one).
            let problem = problem
            DispatchQueue.main.async { [weak self] in self?.onProblemChange?(problem) }
        }
    }
    /// Starts and stops of every scanner's session, in the order they were asked for: the
    /// sheet swaps its layout on iPad (Split View, a resized window) by building a new scanner,
    /// and the old one's stop must not land after the new one's start.
    private static let sessionQueue = DispatchQueue(label: "CameraScannerViewController.session")
    private var isSessionConfigured = false
    /// Between viewWillAppear and viewWillDisappear; main thread only.
    private var isOnScreen = false
    /// A runtime error other than a media-services reset is retried once per appearance.
    private var retriedAfterRuntimeError = false

    /// Keeps the preview, the frames handed to Vision and captured photos upright however the
    /// device is held. Without it they come out 90° off whenever the device isn't in the
    /// camera's native orientation: on iPad held in landscape (the usual way), the preview is
    /// sideways and date OCR reads rotated text.
    private var rotationCoordinator: AVCaptureDevice.RotationCoordinator?
    private var rotationObservations: [NSKeyValueObservation] = []

    public var hasTorch: Bool { videoDevice?.hasTorch ?? false }

    public func setTorchEnabled(_ enabled: Bool) {
        guard let device = videoDevice, device.hasTorch else { return }
        do {
            try device.lockForConfiguration()
            device.torchMode = enabled ? .on : .off
            device.unlockForConfiguration()
        } catch {
            print("Failed to toggle torch: \(error.localizedDescription)")
        }
    }

    /// Until when Batch mode also reads printed dates (`BatchDateRead`'s window after a scan).
    /// Set on the main thread, read on the OCR queue, hence the lock.
    public var readsBatchDatesUntil: Date? {
        get { batchDateLock.withLock { batchDatesUntil } }
        set { batchDateLock.withLock { batchDatesUntil = newValue } }
    }
    /// Barcode mode's held scan already has a date (`BatchDateRead.pausesSingleScanDates`), so
    /// no text is read until it is let go. Same threading as `readsBatchDatesUntil`.
    public var pausesAutomaticDates: Bool {
        get { batchDateLock.withLock { pausedAutomaticDates } }
        set { batchDateLock.withLock { pausedAutomaticDates = newValue } }
    }
    private let batchDateLock = NSLock()
    private var batchDatesUntil: Date?
    private var pausedAutomaticDates = false
    /// Frames for text reading arrive here one at a time, and each read finishes before the next
    /// frame is taken (late frames are dropped), so two reads never run at once.
    private let ocrQueue = DispatchQueue(label: "ocrQueue")

    /// The confirmation a date read gets: Date mode plays it here, Batch mode only once the date
    /// has landed on a row, since most reads there are ignored.
    public static func confirmDateRead() {
        AudioServicesPlaySystemSound(SystemSoundID(1519)) // subtle haptic
    }

    /// The vibration a barcode scan gets, played by the sheet only for a scan it takes (a lookup,
    /// a queued row, a shopping list): never for one it ignores while a result is held.
    public static func confirmBarcodeRead() {
        AudioServicesPlaySystemSound(SystemSoundID(kSystemSoundID_Vibrate))
    }

    /// Barcodes in view, for `handleCodes`; main thread only, like the metadata delegate.
    private var sightings = BarcodeSightings()
    /// The frames voting for a printed date (`DateReadVote`). Touched only on the OCR queue,
    /// like `lastTextReadAt`.
    private var dateVote = DateReadVote()
    private var lastTextReadAt: Date = .distantPast
    /// For the dot-matrix clean-up pass; OCR queue only.
    private lazy var ciContext = CIContext(options: [.cacheIntermediates: false])

    /// The aiming frame drawn over the picture, in this view's coordinates; set by the sheet.
    /// Dates are read only inside it, with a margin (`DateReadRegion`), never the whole picture,
    /// so text beside it can't become the date; the camera focuses on its middle.
    public var aimRect: CGRect? {
        didSet {
            guard aimRect != oldValue else { return }
            updateReadRegions()
        }
    }
    /// Where text is read, as Vision regions of the frames the video output delivers: the aim
    /// frame with Date mode's margin and with Barcode and Batch's. Worked out on the main thread,
    /// read on the OCR queue; same lock.
    private struct ReadRegions {
        var date: CGRect?
        var barcode: CGRect?
    }
    private var readRegionsStore = ReadRegions()
    private var readRegions: ReadRegions {
        get { batchDateLock.withLock { readRegionsStore } }
        set { batchDateLock.withLock { readRegionsStore = newValue } }
    }
    /// The video output's rotation, from `applyRotation`; main thread.
    private var captureRotationAngle: CGFloat = 0
    /// The aim frame's middle in the sensor's own space, where focus and exposure points live.
    private var aimSensorCenter: CGPoint?
    private var photoCaptureCompletion: ((URL?) -> Void)?
    private var isPhotoOutputConfigured = false

    public func capturePhoto(completion: @escaping (URL?) -> Void) {
        guard isPhotoOutputConfigured else {
            print("capturePhoto called but AVCapturePhotoOutput was never added to the session")
            completion(nil)
            return
        }
        photoCaptureCompletion = completion
        let settings = AVCapturePhotoSettings()
        photoOutput.capturePhoto(with: settings, delegate: self)
    }

    public override func viewDidLoad() {
        super.viewDidLoad()
        view.backgroundColor = .black
        setupCamera()
        // Also from viewWillAppear, for a scanner shown again after it disappeared; starting
        // here too keeps the camera from depending on SwiftUI forwarding the first appearance.
        isOnScreen = true
        startSession()
    }

    public override func viewWillAppear(_ animated: Bool) {
        super.viewWillAppear(animated)
        isOnScreen = true
        retriedAfterRuntimeError = false
        startSession()
    }

    public override func viewDidLayoutSubviews() {
        super.viewDidLayoutSubviews()
        previewLayer?.frame = view.bounds
        updateReadRegions()
    }

    private func setupCamera() {
        captureSession.beginConfiguration()
        captureSession.sessionPreset = .high

        // Any camera rather than none where there is no back one (an iPad app on a Mac).
        guard let videoDevice = AVCaptureDevice.default(.builtInWideAngleCamera, for: .video, position: .back)
                ?? AVCaptureDevice.default(for: .video),
              let videoInput = try? AVCaptureDeviceInput(device: videoDevice) else {
            captureSession.commitConfiguration()
            problem = .unavailable
            return
        }

        if captureSession.canAddInput(videoInput) {
            captureSession.addInput(videoInput)
        }
        self.videoDevice = videoDevice

        // 1. Metadata Output for Barcodes
        if captureSession.canAddOutput(metadataOutput) {
            captureSession.addOutput(metadataOutput)
            metadataOutput.setMetadataObjectsDelegate(self, queue: DispatchQueue.main)
            metadataOutput.metadataObjectTypes = [
                .ean13, .ean8, .upce, .code128, .qr, .dataMatrix
            ]
        }

        // 2. Video Output for Live Vision OCR
        if captureSession.canAddOutput(videoOutput) {
            videoOutput.setSampleBufferDelegate(self, queue: ocrQueue)
            captureSession.addOutput(videoOutput)
        }

        // 3. Photo Output for manual "Photo" mode captures
        if captureSession.canAddOutput(photoOutput) {
            captureSession.addOutput(photoOutput)
            isPhotoOutputConfigured = true
        } else {
            print("AVCaptureSession.canAddOutput(photoOutput) returned false — photo capture will be unavailable")
        }

        // Every frame that can't be read in time is dropped (the default, said here because the
        // date reads rely on it: one read at a time, never a backlog).
        videoOutput.alwaysDiscardsLateVideoFrames = true

        // On iPad the app can run in Split View, Slide Over or a Stage Manager window, where the
        // camera is otherwise cut off (the session is interrupted and the preview goes black).
        if captureSession.isMultitaskingCameraAccessSupported {
            captureSession.isMultitaskingCameraAccessEnabled = true
        }

        captureSession.commitConfiguration()

        let preview = AVCaptureVideoPreviewLayer(session: captureSession)
        preview.videoGravity = .resizeAspectFill
        preview.frame = view.bounds
        view.layer.addSublayer(preview)
        self.previewLayer = preview

        let coordinator = AVCaptureDevice.RotationCoordinator(device: videoDevice, previewLayer: preview)
        rotationCoordinator = coordinator
        applyRotation(from: coordinator)
        rotationObservations = [
            coordinator.observe(\.videoRotationAngleForHorizonLevelPreview) { [weak self] coordinator, _ in
                DispatchQueue.main.async { self?.applyRotation(from: coordinator) }
            },
            coordinator.observe(\.videoRotationAngleForHorizonLevelCapture) { [weak self] coordinator, _ in
                DispatchQueue.main.async { self?.applyRotation(from: coordinator) }
            },
        ]

        let center = NotificationCenter.default
        center.addObserver(self, selector: #selector(sessionWasInterrupted(_:)),
                           name: AVCaptureSession.wasInterruptedNotification, object: captureSession)
        center.addObserver(self, selector: #selector(sessionInterruptionEnded(_:)),
                           name: AVCaptureSession.interruptionEndedNotification, object: captureSession)
        center.addObserver(self, selector: #selector(sessionDidStartRunning(_:)),
                           name: AVCaptureSession.didStartRunningNotification, object: captureSession)
        center.addObserver(self, selector: #selector(sessionRuntimeError(_:)),
                           name: AVCaptureSession.runtimeErrorNotification, object: captureSession)

        isSessionConfigured = true
    }

    /// Starts the session off the main thread. A session that is interrupted (another app on
    /// screen, the camera in use) reports itself through `sessionWasInterrupted` and resumes by
    /// itself when that ends; one that simply didn't start is reported here.
    private func startSession() {
        guard isSessionConfigured else { return }
        Self.sessionQueue.async { [weak self] in
            guard let self else { return }
            let session = self.captureSession
            if !session.isRunning { session.startRunning() }
            let running = session.isRunning
            let interrupted = session.isInterrupted
            DispatchQueue.main.async { [weak self] in
                guard let self, self.isOnScreen, !running, !interrupted, self.problem == nil else { return }
                self.problem = .unavailable
            }
        }
    }

    private func stopSession() {
        guard isSessionConfigured else { return }
        Self.sessionQueue.async { [weak self] in
            guard let session = self?.captureSession, session.isRunning else { return }
            session.stopRunning()
        }
    }

    // MARK: - Session notifications (posted on any thread)

    @objc nonisolated private func sessionWasInterrupted(_ notification: Notification) {
        let raw = (notification.userInfo?[AVCaptureSessionInterruptionReasonKey] as? NSNumber)?.intValue
        let reason = raw.flatMap(AVCaptureSession.InterruptionReason.init(rawValue:))
        DispatchQueue.main.async { [weak self] in
            switch reason {
            case .videoDeviceNotAvailableInBackground:
                // Nothing on screen to explain; it resumes when the app comes back.
                break
            case .videoDeviceNotAvailableWithMultipleForegroundApps:
                self?.problem = .multitasking
            default:
                self?.problem = .unavailable
            }
        }
    }

    @objc nonisolated private func sessionInterruptionEnded(_ notification: Notification) {
        DispatchQueue.main.async { [weak self] in self?.problem = nil }
    }

    @objc nonisolated private func sessionDidStartRunning(_ notification: Notification) {
        DispatchQueue.main.async { [weak self] in
            self?.problem = nil
            // The layer's conversions into the sensor's space hold only once frames flow.
            self?.updateReadRegions()
            self?.updateCameraFocus()
        }
    }

    /// A session stopped by an error stays stopped (and the preview black) until started again.
    @objc nonisolated private func sessionRuntimeError(_ notification: Notification) {
        let code = (notification.userInfo?[AVCaptureSessionErrorKey] as? NSError)?.code
        let mediaServicesReset = code == AVError.Code.mediaServicesWereReset.rawValue
        DispatchQueue.main.async { [weak self] in
            guard let self, self.isOnScreen else { return }
            if mediaServicesReset || !self.retriedAfterRuntimeError {
                if !mediaServicesReset { self.retriedAfterRuntimeError = true }
                self.startSession()
            } else {
                self.problem = .unavailable
            }
        }
    }

    /// The preview follows the interface. Photos follow the preview too, so they come out the
    /// way they were framed: following the horizon instead would let a receipt shot flat on a
    /// table (where the horizon is ambiguous) be saved sideways on a portrait-locked iPhone.
    /// The live date-OCR frames follow the horizon, so the text is upright for Vision however
    /// the device is turned; they are re-read many times a second, so an ambiguous moment costs
    /// nothing. Barcode detection doesn't care about orientation.
    private func applyRotation(from coordinator: AVCaptureDevice.RotationCoordinator) {
        let previewAngle = coordinator.videoRotationAngleForHorizonLevelPreview
        if let connection = previewLayer?.connection, connection.isVideoRotationAngleSupported(previewAngle) {
            connection.videoRotationAngle = previewAngle
        }
        if let connection = photoOutput.connection(with: .video), connection.isVideoRotationAngleSupported(previewAngle) {
            connection.videoRotationAngle = previewAngle
        }
        let captureAngle = coordinator.videoRotationAngleForHorizonLevelCapture
        if let connection = videoOutput.connection(with: .video), connection.isVideoRotationAngleSupported(captureAngle) {
            connection.videoRotationAngle = captureAngle
            captureRotationAngle = captureAngle
        }
        updateReadRegions()
    }

    // MARK: - Where dates are read, and focus

    /// Works out the regions text is read in (`ReadRegions`) from the aim frame and the preview,
    /// and points focus and exposure at the aim frame when its middle moves. Main thread.
    private func updateReadRegions() {
        guard let preview = previewLayer, preview.bounds.width > 0, preview.bounds.height > 0 else { return }
        let angle = captureRotationAngle
        var regions = ReadRegions()
        var center: CGPoint?
        if let aimRect, aimRect.width > 0, aimRect.height > 0 {
            let inLayer = view.layer.convert(aimRect, to: preview)
            let region = { (margin: CGFloat) in
                DateReadRegion.visionRegion(
                    sensorRect: preview.metadataOutputRectConverted(
                        fromLayerRect: DateReadRegion.withMargin(inLayer, in: preview.bounds, margin: margin)),
                    rotationAngle: angle)
            }
            regions = ReadRegions(date: region(DateReadRegion.dateMargin), barcode: region(DateReadRegion.barcodeMargin))
            let sensorRect = preview.metadataOutputRectConverted(fromLayerRect: inLayer)
            center = CGPoint(x: sensorRect.midX, y: sensorRect.midY)
        }
        readRegions = regions
        let moved: Bool = {
            guard let center else { return false }
            guard let old = aimSensorCenter else { return true }
            return hypot(center.x - old.x, center.y - old.y) > 0.02
        }()
        if moved {
            aimSensorCenter = center
            updateCameraFocus()
        }
    }

    /// Focus and exposure on the aim frame's middle; in Date mode focus kept to the near range (a
    /// date is read from a hand's length) and a modest zoom where the lens can't focus at 10 cm
    /// (`DateReadRegion.closeUpZoom`). Barcode and Batch keep the full focus range and no zoom,
    /// so codes read from as far as before.
    private func updateCameraFocus() {
        guard let device = videoDevice else { return }
        let point = aimSensorCenter ?? CGPoint(x: 0.5, y: 0.5)
        let closeUp = mode == .dateOcr
        Self.sessionQueue.async {
            do {
                try device.lockForConfiguration()
            } catch {
                return
            }
            defer { device.unlockForConfiguration() }
            // The point first: setting a focus mode is what applies it.
            if device.isFocusPointOfInterestSupported { device.focusPointOfInterest = point }
            if device.isFocusModeSupported(.continuousAutoFocus) { device.focusMode = .continuousAutoFocus }
            if device.isExposurePointOfInterestSupported { device.exposurePointOfInterest = point }
            if device.isExposureModeSupported(.continuousAutoExposure) { device.exposureMode = .continuousAutoExposure }
            if device.isAutoFocusRangeRestrictionSupported {
                device.autoFocusRangeRestriction = closeUp ? .near : .none
            }
            var zoom: CGFloat = closeUp
                ? DateReadRegion.closeUpZoom(minimumFocusDistance: device.minimumFocusDistance,
                                             maximum: device.maxAvailableVideoZoomFactor)
                : 1
            zoom = min(max(zoom, device.minAvailableVideoZoomFactor), device.maxAvailableVideoZoomFactor)
            if abs(device.videoZoomFactor - zoom) > 0.01 {
                device.ramp(toVideoZoomFactor: zoom, withRate: 4)
            }
        }
    }

    // MARK: - Barcode Delegate
    public func metadataOutput(_ output: AVCaptureMetadataOutput, didOutput metadataObjects: [AVMetadataObject], from connection: AVCaptureConnection) {
        // Nothing for a scanner that is going or gone: no result, and so no vibration.
        guard isOnScreen else { return }
        handleCodes(metadataObjects.compactMap { ($0 as? AVMetadataMachineReadableCodeObject)?.stringValue })
    }

    /// The codes in one frame. A code is handed on once, when it comes into view, and not again
    /// while it stays there (`BarcodeSightings`): the sheet's result and its one vibration are
    /// for that moment, and two codes on one pack (an EAN beside a QR or DataMatrix) no longer
    /// take turns frame after frame.
    func handleCodes(_ codes: [String]) {
        guard mode == .barcode || mode == .batch else { return }
        if let code = sightings.sighted(codes, at: Date()) {
            onBarcodeFound?(code)
        }
    }

    // MARK: - Video Data Delegate for Apple Vision Text OCR
    public func captureOutput(_ output: AVCaptureOutput, didOutput sampleBuffer: CMSampleBuffer, from connection: AVCaptureConnection) {
        // Barcode and Batch read dates beside barcodes all the time, but leave
        // `idleTextReadInterval` between the end of one read and the start of the next, except in
        // Batch for a few seconds after a scan (or a tap on a row's date), where they read every
        // frame as Date mode does. These frames come on their own queue, so barcodes (the
        // metadata output, on the main queue) never wait for them.
        let readMode = mode
        let started = Date()
        switch readMode {
        case .dateOcr:
            break
        case .barcode, .batch:
            if readMode == .barcode, pausesAutomaticDates { return }
            let windowOpen = readMode == .batch && (readsBatchDatesUntil.map { started < $0 } ?? false)
            guard windowOpen || started.timeIntervalSince(lastTextReadAt) >= BatchDateRead.idleTextReadInterval else { return }
        case .photo, .receipt:
            return
        }
        defer { lastTextReadAt = Date() }

        guard let pixelBuffer = CMSampleBufferGetImageBuffer(sampleBuffer) else { return }

        // Only the aim frame and its margin are read: Date mode's narrow margin, or the wider one
        // the reads beside a barcode need. The whole frame only before the layout is known.
        let regions = readRegions
        let candidates = readDates(in: pixelBuffer, region: readMode == .dateOcr ? regions.date : regions.barcode)

        guard let accepted = dateVote.add(candidates, at: ProcessInfo.processInfo.systemUptime),
              let date = accepted.day.date else { return }
        DispatchQueue.main.async { [weak self] in
            // A read that outlived its mode belongs to none of the next one's results.
            guard let self, self.mode == readMode else { return }
            // Outside Date mode most reads go on nothing, so the sheet confirms only the ones
            // that land.
            if readMode == .dateOcr { Self.confirmDateRead() }
            self.onDateFound?(date)
        }
    }

    /// One frame's dates (`DateOcrParser.parseCandidates`) in `region` (a Vision region, nil for
    /// the whole frame). When the plain read finds none worth a vote, the region is read again
    /// cleaned up for dot-matrix print (`DateImageCleanup`): dark print, then light.
    private func readDates(in pixelBuffer: CVPixelBuffer, region: CGRect?) -> [DateOcrResult] {
        let year = Calendar(identifier: .gregorian).component(.year, from: Date())
        let worthAVote = { (found: [DateOcrResult]) in found.contains { $0.confidence >= DateOcrParser.minConfidence } }
        let plain = Self.recognizeText(VNImageRequestHandler(cvPixelBuffer: pixelBuffer, options: [:]), region: region)
        let candidates = DateOcrParser.parseCandidates(Self.lines(of: plain), referenceYear: year)
        guard !worthAVote(candidates) else { return candidates }

        // Vision's regions and Core Image share an origin at the bottom left, and the frames
        // already come upright (the connection's rotation), so the region crops as it is.
        var image = CIImage(cvPixelBuffer: pixelBuffer)
        let extent = image.extent
        if let region {
            image = image.cropped(to: CGRect(
                x: extent.minX + region.minX * extent.width, y: extent.minY + region.minY * extent.height,
                width: region.width * extent.width, height: region.height * extent.height).integral)
        }
        image = image.transformed(by: CGAffineTransform(translationX: -image.extent.minX, y: -image.extent.minY))
        guard image.extent.width >= 8, image.extent.height >= 8 else { return candidates }
        let textHeight = DateImageCleanup.textHeight(observations: plain, regionHeight: image.extent.height)
        for cleaned in DateImageCleanup.cleaned(image, textHeight: textHeight, context: ciContext) {
            guard let cgImage = ciContext.createCGImage(cleaned, from: cleaned.extent) else { continue }
            let observations = Self.recognizeText(VNImageRequestHandler(cgImage: cgImage, options: [:]), region: nil)
            let found = DateOcrParser.parseCandidates(Self.lines(of: observations), referenceYear: year)
            if worthAVote(found) { return found }
        }
        return candidates
    }

    /// Accurate recognition without language correction, which would "correct" a date's digits
    /// and codes towards words.
    private static func recognizeText(_ handler: VNImageRequestHandler, region: CGRect?) -> [VNRecognizedTextObservation] {
        let request = VNRecognizeTextRequest()
        request.recognitionLevel = .accurate
        request.usesLanguageCorrection = false
        if let region {
            request.regionOfInterest = region
            // A sixteenth of the region: text smaller than that in the aim frame is not a date
            // anyone aimed at. Given against the whole frame, so it stays that small whichever
            // Vision measures against (on the Mac, the accurate level ignores it altogether).
            request.minimumTextHeight = Float(region.height / 16)
        }
        try? handler.perform([request])
        return request.results ?? []
    }

    private static func lines(of observations: [VNRecognizedTextObservation]) -> [String] {
        observations.compactMap { $0.topCandidates(1).first?.string }
    }

    /// Reads the text off a photographed till receipt, in reading order.
    ///
    /// A one-shot pass over a captured still rather than the live `captureOutput` path above:
    /// that one re-reads a small date stamp until it sees the same answer twice, which suits a
    /// few characters. A receipt is thirty lines that must all be read from a single
    /// fully-framed image.
    ///
    /// Runs entirely on-device; no image, and no part of one, leaves the phone. Parsing the
    /// lines into products is `ReceiptParser`'s job, which mirrors the same rules on Android.
    public static func recognizeReceiptLines(at url: URL, completion: @escaping ([String]) -> Void) {
        DispatchQueue.global(qos: .userInitiated).async {
            guard let data = try? Data(contentsOf: url), let image = UIImage(data: data),
                  let cgImage = image.cgImage else {
                DispatchQueue.main.async { completion([]) }
                return
            }

            let request = VNRecognizeTextRequest()
            request.recognitionLevel = .accurate
            // A receipt's own language, not the phone's — it is printed by the shop.
            request.recognitionLanguages = ["en-US", "nb-NO", "ru-RU", "es-ES", "de-DE", "fr-FR", "sv-SE", "da-DK"]
            request.usesLanguageCorrection = false

            let handler = VNImageRequestHandler(cgImage: cgImage, orientation: image.imageOrientation.cgOrientation, options: [:])
            try? handler.perform([request])

            let observations = request.results ?? []
            // Vision returns observations in no particular order, so sort top-to-bottom: the
            // parser's one-line lookahead for weighed goods depends on reading order.
            let lines = observations
                .sorted { $0.boundingBox.origin.y > $1.boundingBox.origin.y }
                .compactMap { $0.topCandidates(1).first?.string }

            DispatchQueue.main.async { completion(lines) }
        }
    }

    public override func viewWillDisappear(_ animated: Bool) {
        super.viewWillDisappear(animated)
        isOnScreen = false
        sightings.forget()
        stopSession()
    }
}

// MARK: - Photo Capture Delegate
extension CameraScannerViewController: AVCapturePhotoCaptureDelegate {
    public func photoOutput(_ output: AVCapturePhotoOutput, didFinishProcessingPhoto photo: AVCapturePhoto, error: Error?) {
        defer { photoCaptureCompletion = nil }

        if let error = error {
            print("Photo capture failed: \(error.localizedDescription)")
            photoCaptureCompletion?(nil)
            return
        }

        guard let data = photo.fileDataRepresentation() else {
            print("Photo capture produced no file data representation")
            photoCaptureCompletion?(nil)
            return
        }

        guard let thumbnailData = Self.thumbnailJPEGData(from: data) else {
            print("Failed to decode/resize captured photo data (\(data.count) bytes)")
            photoCaptureCompletion?(nil)
            return
        }

        do {
            photoCaptureCompletion?(try ProductPhotoStore.save(jpegData: thumbnailData))
        } catch {
            print("Failed to write captured photo to disk: \(error.localizedDescription)")
            photoCaptureCompletion?(nil)
        }
    }

    /// Downscales the full-resolution capture (several MB as HEIC/JPEG straight off the sensor)
    /// to a thumbnail suitable for a 96x96 preview and a 54x54 list row, decoded off the main
    /// thread here rather than re-decoding the full image on every SwiftUI re-render.
    private static func thumbnailJPEGData(from data: Data, maxDimension: CGFloat = 600) -> Data? {
        guard let image = UIImage(data: data) else { return nil }

        let scale = min(1, maxDimension / max(image.size.width, image.size.height))
        let targetSize = CGSize(width: image.size.width * scale, height: image.size.height * scale)

        let renderer = UIGraphicsImageRenderer(size: targetSize)
        let thumbnail = renderer.image { _ in
            image.draw(in: CGRect(origin: .zero, size: targetSize))
        }

        return thumbnail.jpegData(compressionQuality: 0.7)
    }
}

// MARK: - BarcodeSightings
/// Which barcodes the camera has in view, so each is reported once as it comes into view and not
/// again while it stays there, whatever else is in view with it. A code counts as new again only
/// after `goneAfter` out of view: a pack taken away and brought back (the next of the same
/// product in Batch), not a code that drops out for a few frames. Checked by
/// iosApp/BarcodeSightingsCheck/check.sh.
struct BarcodeSightings {
    static let goneAfter: TimeInterval = 1.0
    private var lastSeen: [String: Date] = [:]

    /// Notes every code in this frame and returns the first one that has just come into view.
    mutating func sighted(_ codes: [String], at now: Date) -> String? {
        lastSeen = lastSeen.filter { now.timeIntervalSince($0.value) < Self.goneAfter }
        let new = codes.first { lastSeen[$0] == nil }
        for code in codes { lastSeen[code] = now }
        return new
    }

    mutating func forget() {
        lastSeen = [:]
    }
}
// MARK: - End BarcodeSightings
