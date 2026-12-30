#if DEBUG
import AVFoundation
import ComposeApp
import Foundation

/// A single-use job. All calls into Compose and AVFoundation run on one worker.
final class MotionMovie {
    enum Failure: LocalizedError {
        case unsupported, storage, stalled, invalid, cancelled, expired, hot
        var errorDescription: String? {
            switch self {
            case .unsupported: return "Urządzenie nie obsługuje wybranego formatu 4K."
            case .storage: return "Potrzeba 512 MB wolnego miejsca. Zwolnij miejsce i spróbuj ponownie."
            case .stalled: return "Koder wideo przestał odpowiadać."
            case .invalid: return "Film nie przeszedł kontroli jakości."
            case .cancelled: return "Anulowano eksport."
            case .expired: return "iOS zakończył pracę w tle. Spróbuj ponownie z otwartą aplikacją."
            case .hot: return "Poczekaj, aż telefon ostygnie, i spróbuj ponownie."
            }
        }
    }

    private let publication = MotionPublicationFence<Failure>()

    @discardableResult
    func cancel(_ reason: Failure = .cancelled) -> Bool {
        publication.cancel(reason)
    }

    private func checkThermal() throws {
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

    private static func settings(_ width: Int, _ height: Int) -> [String: Any] {
        [
            AVVideoCodecKey: AVVideoCodecType.h264,
            AVVideoWidthKey: width, AVVideoHeightKey: height,
            AVVideoColorPropertiesKey: [
                AVVideoColorPrimariesKey: AVVideoColorPrimaries_ITU_R_709_2,
                AVVideoTransferFunctionKey: AVVideoTransferFunction_ITU_R_709_2,
                AVVideoYCbCrMatrixKey: AVVideoYCbCrMatrix_ITU_R_709_2
            ],
            AVVideoCompressionPropertiesKey: [
                AVVideoAverageBitRateKey: 40_000_000, AVVideoExpectedSourceFrameRateKey: 60,
                AVVideoAllowFrameReorderingKey: false, AVVideoMaxKeyFrameIntervalKey: 60,
                AVVideoProfileLevelKey: AVVideoProfileLevelH264HighAutoLevel
            ] as [String: Any]
        ]
    }

    static func supports(story: Bool) -> Bool {
        let url = FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString + ".mp4")
        defer { try? FileManager.default.removeItem(at: url) }
        guard let writer = try? AVAssetWriter(outputURL: url, fileType: .mp4) else { return false }
        let options = settings(2160, story ? 3840 : 2700)
        return writer.canApply(outputSettings: options, forMediaType: .video)
            && writer.canAdd(AVAssetWriterInput(mediaType: .video, outputSettings: options))
    }

    func render(story: Bool, to file: URL, progress: (Double) -> Void) throws -> Double {
        try check()
        let capacity = try file.deletingLastPathComponent().resourceValues(forKeys: [.volumeAvailableCapacityKey])
        guard (capacity.volumeAvailableCapacity ?? 0) >= 512 * 1024 * 1024 else { throw Failure.storage }
        let source = IosMotionFrames(story: story)
        let w = Int(source.width), h = Int(source.height)
        let writer = try AVAssetWriter(outputURL: file, fileType: .mp4)
        var verified = false
        defer {
            if writer.status == .writing { writer.cancelWriting() }
            if !verified { try? FileManager.default.removeItem(at: file) }
        }
        let options = Self.settings(w, h)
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
            if n % 10 == 0 { progress(0.85 * Double(n + 1) / Double(source.count)) }
        }
        writer.endSession(atSourceTime: CMTime(value: Int64(source.count), timescale: source.fps))
        input.markAsFinished()
        let done = DispatchSemaphore(value: 0)
        writer.finishWriting { done.signal() }
        try wait { done.wait(timeout: .now()) == .success }
        guard writer.status == .completed else { throw Failure.invalid }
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

    private func validate(_ url: URL, source: IosMotionFrames, progress: (Double) -> Void) throws -> Double {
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
                if n == 0 || n == 157 || n == source.count - 1 {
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
#endif
