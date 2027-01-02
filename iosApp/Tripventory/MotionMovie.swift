import AVFoundation
import ComposeApp
import Foundation
import Photos
import UIKit

/// A single-use job. All calls into Compose and AVFoundation run on one worker.
final class MotionMovie {
    enum Failure: LocalizedError {
        case unsupported, storage, stalled, invalid, cancelled, expired, hot
        var errorDescription: String? {
            switch self {
            case .unsupported: return "Urządzenie nie obsługuje wybranego formatu 4K."
            case .storage: return "Potrzeba 1 GB wolnego miejsca. Zwolnij miejsce i spróbuj ponownie."
            case .stalled: return "Koder wideo przestał odpowiadać."
            case .invalid: return "Film nie przeszedł kontroli jakości."
            case .cancelled: return "Anulowano eksport."
            case .expired: return "iOS zakończył pracę w tle. Spróbuj ponownie z otwartą aplikacją."
            case .hot: return "Poczekaj, aż telefon ostygnie, i spróbuj ponownie."
            }
        }
    }

    private let publication = MotionPublicationFence<Failure>()
    private let active: () -> Bool

    init(active: @escaping () -> Bool = { true }) { self.active = active }

    @discardableResult
    func cancel(_ reason: Failure = .cancelled) -> Bool {
        publication.cancel(reason)
    }

    private func checkThermal() throws {
        guard active() else { throw Failure.cancelled }
        if ProcessInfo.processInfo.thermalState == .critical { throw Failure.hot }
    }

    func check() throws {
        try publication.check(checkThermal)
    }

    /// The caller invokes this only after the writer and full decode validation
    /// return successfully. Cancel/expiry either precedes publication or loses to
    /// an already committed verified file, never the gap between check and move.
    func publishVerified(_ operation: () throws -> Void) throws {
        try publication.publish(alreadyPublished: .invalid, validate: checkThermal, operation: operation)
    }

    private func wait(until ready: () -> Bool) throws {
        let deadline = DispatchTime.now() + .seconds(30)
        while !ready() {
            try check()
            guard DispatchTime.now() < deadline else { throw Failure.stalled }
            Thread.sleep(forTimeInterval: 0.005)
        }
        try check()
    }

    private static func settings(_ width: Int, _ height: Int, _ fps: Int = 60) -> [String: Any] {
        [
            AVVideoCodecKey: AVVideoCodecType.h264,
            AVVideoWidthKey: width, AVVideoHeightKey: height,
            AVVideoColorPropertiesKey: [
                AVVideoColorPrimariesKey: AVVideoColorPrimaries_ITU_R_709_2,
                AVVideoTransferFunctionKey: AVVideoTransferFunction_ITU_R_709_2,
                AVVideoYCbCrMatrixKey: AVVideoYCbCrMatrix_ITU_R_709_2
            ],
            AVVideoCompressionPropertiesKey: [
                AVVideoAverageBitRateKey: width == 2160 ? 40_000_000 : min(40_000_000, max(8_000_000, width * height * fps / 12)), AVVideoExpectedSourceFrameRateKey: fps,
                AVVideoAllowFrameReorderingKey: false, AVVideoMaxKeyFrameIntervalKey: fps,
                AVVideoProfileLevelKey: AVVideoProfileLevelH264HighAutoLevel
            ] as [String: Any]
        ]
    }

    static func supports(story: Bool) -> Bool {
        supportsVideo(width: 2160, height: story ? 3840 : 2700, fps: 60)
    }

    /// Match the closed profiles in MotionOutputProfile; reject arbitrary native inputs
    /// before touching AVFoundation or computing byte counts.
    private static func validProfile(width: Int, height: Int, fps: Int) -> Bool {
        guard fps == 30 || fps == 60 else { return false }
        if width == 2160 && height == 2700 { return fps == 60 }
        return [1080, 1440, 2160].contains(width) && height == width / 9 * 16
    }

    static func supportsVideo(width: Int, height: Int, fps: Int) -> Bool {
        guard validProfile(width: width, height: height, fps: fps) else { return false }
        let url = FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString + ".mp4")
        defer { try? FileManager.default.removeItem(at: url) }
        guard let writer = try? AVAssetWriter(outputURL: url, fileType: .mp4) else { return false }
        let options = settings(width, height, fps)
        return writer.canApply(outputSettings: options, forMediaType: .video)
            && writer.canAdd(AVAssetWriterInput(mediaType: .video, outputSettings: options))
    }

    func render(story: Bool, to file: URL, progress: (Double) -> Void) throws -> Double {
        try render(source: IosMotionFrames(story: story), to: file, progress: progress)
    }

    func render(source: IosMovieFrameSource, to file: URL, progress: (Double) -> Void) throws -> Double {
        try check()
        let capacity = try file.deletingLastPathComponent().resourceValues(forKeys: [.volumeAvailableCapacityKey])
        guard (capacity.volumeAvailableCapacity ?? 0) >= 1024 * 1024 * 1024 else { throw Failure.storage }
        let w = Int(source.width), h = Int(source.height), fps = Int(source.fps), count = Int(source.count)
        let maxSeconds = Int(source.durationLimitSeconds)
        let permittedDuration = maxSeconds == 60 || (maxSeconds == 90 && w == 1080 && h == 1920)
        guard Self.validProfile(width: w, height: h, fps: fps), permittedDuration, count > 0, count <= fps * maxSeconds else {
            throw Failure.unsupported
        }
        let writer = try AVAssetWriter(outputURL: file, fileType: .mp4)
        var verified = false
        defer {
            if writer.status == .writing { writer.cancelWriting() }
            if !verified { try? FileManager.default.removeItem(at: file) }
        }
        let options = Self.settings(w, h, Int(source.fps))
        guard writer.canApply(outputSettings: options, forMediaType: .video) else { throw Failure.unsupported }
        let input = AVAssetWriterInput(mediaType: .video, outputSettings: options)
        input.expectsMediaDataInRealTime = false
        input.mediaTimeScale = source.fps
        let adaptor = AVAssetWriterInputPixelBufferAdaptor(assetWriterInput: input, sourcePixelBufferAttributes: [
            kCVPixelBufferPixelFormatTypeKey as String: kCVPixelFormatType_32BGRA,
            kCVPixelBufferWidthKey as String: w, kCVPixelBufferHeightKey as String: h,
            kCVPixelBufferIOSurfacePropertiesKey as String: [:] as [String: Any]
        ])
        guard writer.canAdd(input) else { throw Failure.unsupported }
        writer.add(input)
        guard writer.startWriting() else { throw Failure.unsupported }
        writer.startSession(atSourceTime: .zero)
        guard let pool = adaptor.pixelBufferPool else { throw Failure.unsupported }
        let limits = [kCVPixelBufferPoolAllocationThresholdKey as String: 6] as CFDictionary
        for n in 0..<source.count {
            try autoreleasepool {
                var pixel: CVPixelBuffer?
                var status = kCVReturnWouldExceedAllocationThreshold
                try wait {
                    if writer.status != .writing { return true }
                    guard input.isReadyForMoreMediaData else { return false }
                    status = CVPixelBufferPoolCreatePixelBufferWithAuxAttributes(nil, pool, limits, &pixel)
                    return status != kCVReturnWouldExceedAllocationThreshold
                }
                guard writer.status == .writing, status == kCVReturnSuccess, let buffer = pixel else {
                    throw Failure.invalid
                }
                let bytes = try source.frame(index: n)
                try Self.copy(bytes, to: buffer, width: w, height: h)
                try check()
                let time = CMTime(value: Int64(n), timescale: source.fps)
                guard adaptor.append(buffer, withPresentationTime: time) else { throw Failure.invalid }
            }
            if n % 10 == 0 {
                let currentSize = try file.resourceValues(forKeys: [.fileSizeKey]).fileSize ?? 0
                guard currentSize <= 480 * 1024 * 1024 else { throw Failure.storage }
                progress(0.85 * Double(n + 1) / Double(source.count))
            }
        }
        writer.endSession(atSourceTime: CMTime(value: Int64(source.count), timescale: source.fps))
        input.markAsFinished()
        let done = DispatchSemaphore(value: 0)
        writer.finishWriting { done.signal() }
        try wait { done.wait(timeout: .now()) == .success }
        guard writer.status == .completed else { throw Failure.invalid }
        let size = try file.resourceValues(forKeys: [.fileSizeKey]).fileSize ?? 0
        guard size > 0 && size <= 480 * 1024 * 1024 else { throw Failure.storage }
        let score = try validate(file, source: source, progress: progress)
        try check()
        verified = true
        return score
    }

    private static func copy(_ bytes: Data, to pixel: CVPixelBuffer, width: Int, height: Int) throws {
        let row = width * 4, stride = CVPixelBufferGetBytesPerRow(pixel)
        guard bytes.count == row * height, stride >= row, CVPixelBufferGetHeight(pixel) == height,
              CVPixelBufferLockBaseAddress(pixel, []) == kCVReturnSuccess else { throw Failure.invalid }
        defer { CVPixelBufferUnlockBaseAddress(pixel, []) }
        guard let destination = CVPixelBufferGetBaseAddress(pixel) else { throw Failure.invalid }
        bytes.withUnsafeBytes { (raw: UnsafeRawBufferPointer) in
            let start = raw.baseAddress!
            if stride == row {
                memcpy(destination, start, bytes.count)
            } else {
                for y in 0..<height { memcpy(destination + y * stride, start + y * row, row) }
            }
        }
    }

    private func validate(_ url: URL, source: IosMovieFrameSource, progress: (Double) -> Void) throws -> Double {
        let asset = AVURLAsset(url: url)
        guard asset.tracks.count == 1, let track = asset.tracks.first, track.mediaType == .video,
              let format = track.formatDescriptions.first,
              CMFormatDescriptionGetMediaSubType(format as! CMFormatDescription) == kCMVideoCodecType_H264,
              CMTimeCompare(asset.duration, CMTime(value: Int64(source.count), timescale: source.fps)) == 0
        else { throw Failure.invalid }
        let reader = try AVAssetReader(asset: asset)
        defer { if reader.status == .reading { reader.cancelReading() } }
        let output = AVAssetReaderTrackOutput(track: track, outputSettings: [
            kCVPixelBufferPixelFormatTypeKey as String: kCVPixelFormatType_32BGRA
        ])
        output.alwaysCopiesSampleData = false
        guard reader.canAdd(output) else { throw Failure.invalid }
        reader.add(output)
        guard reader.startReading() else { throw Failure.invalid }
        var minimum = Double.infinity
        for n in 0..<source.count {
            try check()
            try autoreleasepool {
                guard let sample = output.copyNextSampleBuffer(),
                      CMTimeCompare(CMSampleBufferGetPresentationTimeStamp(sample),
                                    CMTime(value: Int64(n), timescale: source.fps)) == 0,
                      let pixel = CMSampleBufferGetImageBuffer(sample),
                      CVPixelBufferGetWidth(pixel) == Int(source.width),
                      CVPixelBufferGetHeight(pixel) == Int(source.height),
                      CVPixelBufferGetPixelFormatType(pixel) == kCVPixelFormatType_32BGRA
                else { throw Failure.invalid }
                if n == 0 || n == 157 || n == source.count / 2 || n == source.count - 1 {
                    let reference = try source.frame(index: n)
                    let quality = try psnr(pixel, reference: reference)
                    guard quality >= 30 else { throw Failure.invalid }
                    minimum = min(minimum, quality)
                }
            }
            if n % 20 == 0 { progress(0.85 + 0.15 * Double(n + 1) / Double(source.count)) }
        }
        guard output.copyNextSampleBuffer() == nil, reader.status == .completed else { throw Failure.invalid }
        return minimum
    }

    private func psnr(_ pixel: CVPixelBuffer, reference: Data) throws -> Double {
        let width = CVPixelBufferGetWidth(pixel), height = CVPixelBufferGetHeight(pixel)
        let stride = CVPixelBufferGetBytesPerRow(pixel)
        guard reference.count == width * height * 4, stride >= width * 4,
              CVPixelBufferLockBaseAddress(pixel, .readOnly) == kCVReturnSuccess else { throw Failure.invalid }
        defer { CVPixelBufferUnlockBaseAddress(pixel, .readOnly) }
        guard let base = CVPixelBufferGetBaseAddress(pixel) else { throw Failure.invalid }
        let actual = base.assumingMemoryBound(to: UInt8.self)
        var error: Int64 = 0
        try reference.withUnsafeBytes { (bytes: UnsafeRawBufferPointer) in
            let expected = bytes.baseAddress!.assumingMemoryBound(to: UInt8.self)
            for y in 0..<height {
                if y % 64 == 0 { try check() }
                for x in 0..<width {
                    for channel in 0..<3 {
                        let difference = Int64(actual[y * stride + x * 4 + channel])
                            - Int64(expected[(y * width + x) * 4 + channel])
                        error += difference * difference
                    }
                }
            }
        }
        return 10 * log10(65025.0 * Double(width * height * 3) / Double(error))
    }
}

/// The real Compose app registers this native host before creating its root.
final class NativeMotionHost: NSObject, IosMotionNativeHost {
    static let shared = NativeMotionHost()
    private var preparedRoot: String?

    func supports(story: Bool) -> Bool { MotionMovie.supports(story: story) }

    func supportsVideo(width: Int32, height: Int32, fps: Int32) -> Bool {
        MotionMovie.supportsVideo(width: Int(width), height: Int(height), fps: Int(fps))
    }

    func privateRoot() -> String? {
        if let root = preparedRoot { return root }
        do {
            var url = try FileManager.default.url(for: .applicationSupportDirectory, in: .userDomainMask,
                                                  appropriateFor: nil, create: true)
                .appendingPathComponent("motion-native", isDirectory: true)
            try FileManager.default.createDirectory(at: url, withIntermediateDirectories: true,
                                                     attributes: [.posixPermissions: 0o700,
                                                                  .protectionKey: FileProtectionType.completeUntilFirstUserAuthentication])
            var values = URLResourceValues()
            values.isExcludedFromBackup = true
            try url.setResourceValues(values)
            // Any uncommitted native scratch from a previous app process is inaccessible.
            for name in ["render", "delivery"] {
                let child = url.appendingPathComponent(name)
                if FileManager.default.fileExists(atPath: child.path) { try FileManager.default.removeItem(at: child) }
            }
            preparedRoot = url.path
            return url.path
        } catch { return nil }
    }

    /// Synchronous worker method. Background expiry/cancellation fence the writer;
    /// only the shared lifecycle subsequently publishes the validated MP4 and poster.
    func render(source: IosMovieFrameSource, path: String, observer: IosMotionRenderObserver) -> String? {
        let movie = MotionMovie(active: { observer.isActive() })
        var background = UIBackgroundTaskIdentifier.invalid
        DispatchQueue.main.sync {
            background = UIApplication.shared.beginBackgroundTask(withName: "Tripventory local video") {
                movie.cancel(.expired)
                if background != .invalid {
                    UIApplication.shared.endBackgroundTask(background)
                    background = .invalid
                }
            }
        }
        defer {
            DispatchQueue.main.sync {
                if background != .invalid { UIApplication.shared.endBackgroundTask(background) }
            }
        }
        do {
            _ = try movie.render(source: source, to: URL(fileURLWithPath: path)) { fraction in
                observer.progress(percent: Int32(max(0, min(100, Int(fraction * 100)))))
            }
            try movie.check()
            return nil
        } catch {
            try? FileManager.default.removeItem(atPath: path)
            return "LOCAL_NATIVE_RENDER_FAILED"
        }
    }

    func requestSavePermission(observer: IosMotionDeliveryObserver) {
        PHPhotoLibrary.requestAuthorization(for: .addOnly) { status in
            DispatchQueue.main.async {
                observer.finished(success: status == .authorized || status == .limited)
            }
        }
    }

    func deliver(path: String, share: Bool, observer: IosMotionDeliveryObserver) {
        precondition(Thread.isMainThread)
        let url = URL(fileURLWithPath: path)
        // The activity completion and failed-presentation check can race; only the
        // main queue owns this one-shot callback and its scratch-file cleanup.
        var completed = false
        let complete: (Bool) -> Void = { success in
            guard !completed else { return }
            completed = true
            try? FileManager.default.removeItem(at: url.deletingLastPathComponent())
            observer.finished(success: success)
        }
        if share {
            guard let window = UIApplication.shared.connectedScenes.compactMap({ $0 as? UIWindowScene })
                .filter({ $0.activationState == .foregroundActive }).flatMap(\.windows).first(where: \.isKeyWindow),
                  var presenter = window.rootViewController else { complete(false); return }
            while let next = presenter.presentedViewController { presenter = next }
            guard presenter.viewIfLoaded?.window === window, !presenter.isBeingDismissed,
                  !presenter.isBeingPresented else { complete(false); return }
            let sheet = UIActivityViewController(activityItems: [url], applicationActivities: nil)
            sheet.popoverPresentationController?.sourceView = presenter.view
            sheet.popoverPresentationController?.sourceRect = CGRect(x: presenter.view.bounds.midX,
                                                                       y: presenter.view.bounds.midY, width: 1, height: 1)
            sheet.completionWithItemsHandler = { _, finished, _, error in
                if Thread.isMainThread { complete(finished && error == nil) }
                else { DispatchQueue.main.async { complete(finished && error == nil) } }
            }
            presenter.present(sheet, animated: true)
            // UIKit may refuse presentation during a scene transition without calling
            // the activity callback. Do not retain an orphan or leave the export busy.
            DispatchQueue.main.asyncAfter(deadline: .now() + 1) {
                if sheet.presentingViewController == nil { complete(false) }
            }
        } else {
            guard PHPhotoLibrary.authorizationStatus(for: .addOnly) == .authorized ||
                  PHPhotoLibrary.authorizationStatus(for: .addOnly) == .limited else { complete(false); return }
            PHPhotoLibrary.shared().performChanges({
                PHAssetChangeRequest.creationRequestForAssetFromVideo(atFileURL: url)
            }) { success, _ in DispatchQueue.main.async { complete(success) } }
        }
    }
}
