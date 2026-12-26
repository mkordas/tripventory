#if DEBUG
import AVFoundation
import ComposeApp
import UIKit

/// Local qualification only. No account data, caller-controlled path or published artifact.
enum WrappedMotionEncoder {
    enum Failure: Error, Equatable {
        case previewOnly, busy, interrupted, memory, thermal, disk, stalled, writer, frame, invalidMovie, cleanup
    }

    struct Measurement {
        let frames: Int
        let bytes: Int
        let backpressureCount: Int
    }

    private static let exclusive = DispatchSemaphore(value: 1)
    private static let poolLimit = 3
    private static let bitRate = 40_000_000

    // A warning stays latched even if the app returns to the foreground before the next checkpoint.
    final class Guard {
        private let lock = NSLock()
        private var stopped: Failure?
        private var warmest = ProcessInfo.ThermalState.nominal

        var peakThermal: ProcessInfo.ThermalState {
            lock.lock()
            defer { lock.unlock() }
            return warmest
        }
        private var observers = [NSObjectProtocol]()
        private let center: NotificationCenter

        init(center: NotificationCenter = .default) {
            self.center = center
            let signals: [(Notification.Name, Failure)] = [
                (UIApplication.willResignActiveNotification, .interrupted),
                (UIApplication.didEnterBackgroundNotification, .interrupted),
                (UIApplication.didReceiveMemoryWarningNotification, .memory)
            ]
            for (name, reason) in signals {
                observers.append(center.addObserver(forName: name, object: nil, queue: nil) { [weak self] _ in
                    self?.stop(reason)
                })
            }
        }

        deinit { observers.forEach { center.removeObserver($0) } }

        private func stop(_ reason: Failure) {
            lock.lock()
            defer { lock.unlock() }
            stopped = stopped ?? reason
        }

        func check(thermal: ProcessInfo.ThermalState = ProcessInfo.processInfo.thermalState) throws {
            try Task.checkCancellation()
            lock.lock()
            defer { lock.unlock() }
            if let reason = stopped { throw reason }
            if thermal.rawValue > warmest.rawValue { warmest = thermal }
            guard thermal == .nominal || thermal == .fair else { throw Failure.thermal }
        }
    }

    /// The caller can only request synthetic 9:16 frames. Device support requires a complete round trip.
    static func probe(count: Int, progress: (Int) -> Void = { _ in }) async throws -> Measurement {
        guard let source = IosWrappedMotionFrames.companion.fixture(count: Int32(clamping: count)),
              source.width == 2160, source.height == 3840, source.fps == 60 else { throw Failure.previewOnly }
        let safety = Guard()
        guard await MainActor.run(body: { UIApplication.shared.applicationState == .active }) else {
            throw Failure.interrupted
        }
        return try await run(source, safety: safety, progress: progress)
    }

    // The XCTest runner is separate from the foreground app. It supplies its own notification source.
    static func run(
        _ source: IosWrappedMotionFrames, safety: Guard,
        consumeValidated: (FileHandle) throws -> Void = { _ in },
        progress: (Int) -> Void
    ) async throws -> Measurement {
        try safety.check()
        guard acquire() else { throw Failure.busy }
        defer { release() }
        let directory = FileManager.default.temporaryDirectory
            .appendingPathComponent("wrapped-probe-\(UUID().uuidString)", isDirectory: true)
        do {
            try FileManager.default.createDirectory(at: directory, withIntermediateDirectories: false)
        } catch { throw Failure.disk }
        let url = directory.appendingPathComponent("probe.mp4")
        let result: Result<Measurement, Error>
        do {
            let waits = try await encode(source, url: url, safety: safety, progress: progress)
            try safety.check()
            let bytes = try checkedSize(url, count: Int(source.frames))
            try verify(url, source: source, safety: safety)
            try safety.check()
            // A read-only, scoped handoff. No path escapes and no whole-video ByteArray is needed.
            let video = try FileHandle(forReadingFrom: url)
            defer { try? video.close() }
            try consumeValidated(video)
            result = .success(Measurement(frames: Int(source.frames), bytes: bytes, backpressureCount: waits))
        } catch {
            result = .failure(error)
        }
        do { try FileManager.default.removeItem(at: directory) } catch { throw Failure.cleanup }
        try safety.check()
        return try result.get()
    }

    private static func acquire() -> Bool { exclusive.wait(timeout: .now()) == .success }
    private static func release() { exclusive.signal() }

    // Reject oversized scratch even if the system encoder exceeds the requested average rate.
    static func checkedSize(_ url: URL, count: Int) throws -> Int {
        let limit = count * bitRate / (60 * 8) * 2 + 4 * 1024 * 1024
        guard let attributes = try? FileManager.default.attributesOfItem(atPath: url.path),
              let size = attributes[.size] as? NSNumber, size.intValue <= limit else { throw Failure.disk }
        return size.intValue
    }

    private static func encode(
        _ source: IosWrappedMotionFrames, url: URL, safety: Guard, progress: (Int) -> Void
    ) async throws -> Int {
        let writer = try AVAssetWriter(outputURL: url, fileType: .mp4)
        let settings: [String: Any] = [
            AVVideoCodecKey: AVVideoCodecType.h264,
            AVVideoWidthKey: Int(source.width), AVVideoHeightKey: Int(source.height),
            AVVideoCompressionPropertiesKey: [
                AVVideoAverageBitRateKey: bitRate, AVVideoExpectedSourceFrameRateKey: Int(source.fps),
                AVVideoAllowFrameReorderingKey: false, AVVideoProfileLevelKey: AVVideoProfileLevelH264HighAutoLevel
            ] as [String: Any],
            AVVideoColorPropertiesKey: [
                AVVideoColorPrimariesKey: AVVideoColorPrimaries_ITU_R_709_2,
                AVVideoTransferFunctionKey: AVVideoTransferFunction_ITU_R_709_2,
                AVVideoYCbCrMatrixKey: AVVideoYCbCrMatrix_ITU_R_709_2
            ]
        ]
        guard writer.canApply(outputSettings: settings, forMediaType: .video) else { throw Failure.previewOnly }
        let input = AVAssetWriterInput(mediaType: .video, outputSettings: settings)
        input.expectsMediaDataInRealTime = false
        input.mediaTimeScale = source.fps
        guard writer.canAdd(input) else { throw Failure.previewOnly }
        let adapter = AVAssetWriterInputPixelBufferAdaptor(assetWriterInput: input, sourcePixelBufferAttributes: [
            kCVPixelBufferPixelFormatTypeKey as String: kCVPixelFormatType_32BGRA,
            kCVPixelBufferWidthKey as String: Int(source.width), kCVPixelBufferHeightKey as String: Int(source.height),
            kCVPixelBufferIOSurfacePropertiesKey as String: [:] as [String: Any]
        ])
        writer.add(input)
        guard writer.startWriting() else { throw Failure.previewOnly }
        defer { if writer.status == .writing { writer.cancelWriting() } }
        writer.startSession(atSourceTime: .zero)
        guard let pool = adapter.pixelBufferPool else { throw Failure.previewOnly }
        let attributes = [kCVPixelBufferPoolAllocationThresholdKey as String: poolLimit] as CFDictionary
        var waits = 0
        for index in 0..<Int(source.frames) {
            if index > 0 && index % 60 == 0 { _ = try checkedSize(url, count: Int(source.frames)) }
            waits += try await waitForCapacity(safety: safety) {
                guard writer.status == .writing else { throw Failure.writer }
                guard input.isReadyForMoreMediaData else { return false }
                return try autoreleasepool {
                    var pixel: CVPixelBuffer?
                    let status = CVPixelBufferPoolCreatePixelBufferWithAuxAttributes(nil, pool, attributes, &pixel)
                    if status == kCVReturnWouldExceedAllocationThreshold { return false }
                    guard status == kCVReturnSuccess, let buffer = pixel else { throw Failure.memory }
                    try paint(source, index: index, buffer: buffer)
                    try safety.check()
                    let time = CMTime(value: Int64(index), timescale: source.fps)
                    guard adapter.append(buffer, withPresentationTime: time) else { throw Failure.writer }
                    return true
                }
            }
            progress(index + 1)
        }
        try safety.check()
        writer.endSession(atSourceTime: CMTime(value: Int64(source.frames), timescale: source.fps))
        input.markAsFinished()
        beginFinishing(writer)
        waits += try await waitForCapacity(safety: safety) {
            if writer.status == .writing { return false }
            guard writer.status == .completed else { throw Failure.writer }
            return true
        }
        return waits
    }

    private static func beginFinishing(_ writer: AVAssetWriter) { writer.finishWriting {} }

    /// One outstanding frame at most. Bound a wedged writer/pool without spinning or skipping a PTS.
    static func waitForCapacity(safety: Guard, attempts: Int = 1500, tryOnce: () throws -> Bool) async throws -> Int {
        for attempt in 0..<attempts {
            try safety.check()
            if try tryOnce() { return attempt }
            try await Task.sleep(nanoseconds: 10_000_000)
        }
        throw Failure.stalled
    }

    static func paint(_ source: IosWrappedMotionFrames, index: Int, buffer: CVPixelBuffer) throws {
        guard CVPixelBufferGetPixelFormatType(buffer) == kCVPixelFormatType_32BGRA,
              CVPixelBufferGetWidth(buffer) == Int(source.width), CVPixelBufferGetHeight(buffer) == Int(source.height),
              CVPixelBufferLockBaseAddress(buffer, []) == kCVReturnSuccess else { throw Failure.frame }
        defer { CVPixelBufferUnlockBaseAddress(buffer, []) }
        guard let address = CVPixelBufferGetBaseAddress(buffer) else { throw Failure.frame }
        let destination = NSMutableData(bytesNoCopy: address, length: CVPixelBufferGetDataSize(buffer), freeWhenDone: false)
        guard source.render(index: Int32(index), destination: destination,
                            bytesPerRow: Int32(CVPixelBufferGetBytesPerRow(buffer))) else { throw Failure.frame }
    }
}

extension WrappedMotionEncoder {
    // Decode the entire stream separately. A settings dictionary or nominal FPS cannot attest to cadence.
    private static func verify(_ url: URL, source: IosWrappedMotionFrames, safety: Guard) throws {
        let asset = AVURLAsset(url: url, options: [AVURLAssetPreferPreciseDurationAndTimingKey: true])
        let end = CMTime(value: Int64(source.frames), timescale: source.fps)
        guard asset.tracks.count == 1, let track = asset.tracks.first, track.mediaType == .video,
              track.preferredTransform == .identity, track.formatDescriptions.count == 1,
              let format = track.formatDescriptions.first, asset.duration == end,
              track.timeRange.start == .zero, track.timeRange.duration == end else { throw Failure.invalidMovie }
        // AVAssetTrack.formatDescriptions is documented as an array of CMFormatDescription.
        let description = format as! CMFormatDescription
        let dimensions = CMVideoFormatDescriptionGetDimensions(description)
        guard CMFormatDescriptionGetMediaSubType(description) == kCMVideoCodecType_H264,
              dimensions.width == source.width, dimensions.height == source.height else { throw Failure.invalidMovie }
        let reader = try AVAssetReader(asset: asset)
        let output = AVAssetReaderTrackOutput(track: track, outputSettings: [
            kCVPixelBufferPixelFormatTypeKey as String: kCVPixelFormatType_32BGRA
        ])
        output.alwaysCopiesSampleData = false
        guard reader.canAdd(output) else { throw Failure.invalidMovie }
        reader.add(output)
        guard reader.startReading() else { throw Failure.invalidMovie }
        defer { if reader.status == .reading { reader.cancelReading() } }
        for index in 0..<Int(source.frames) {
            try safety.check()
            try autoreleasepool {
                guard let sample = output.copyNextSampleBuffer(),
                      CMSampleBufferGetPresentationTimeStamp(sample) == CMTime(value: Int64(index), timescale: source.fps),
                      CMSampleBufferGetDuration(sample) == CMTime(value: 1, timescale: source.fps),
                      let image = CMSampleBufferGetImageBuffer(sample),
                      CVPixelBufferGetWidth(image) == Int(source.width),
                      CVPixelBufferGetHeight(image) == Int(source.height) else { throw Failure.invalidMovie }
                try verifyBars(image, index: index)
            }
        }
        guard output.copyNextSampleBuffer() == nil, reader.status == .completed else { throw Failure.invalidMovie }
    }

    static func verifyBars(_ image: CVPixelBuffer, index: Int) throws {
        guard CVPixelBufferGetPixelFormatType(image) == kCVPixelFormatType_32BGRA,
              CVPixelBufferLockBaseAddress(image, .readOnly) == kCVReturnSuccess else { throw Failure.invalidMovie }
        defer { CVPixelBufferUnlockBaseAddress(image, .readOnly) }
        guard let address = CVPixelBufferGetBaseAddress(image) else { throw Failure.invalidMovie }
        let width = CVPixelBufferGetWidth(image), height = CVPixelBufferGetHeight(image)
        let row = CVPixelBufferGetBytesPerRow(image)
        func check(_ x: Int, _ y: Int, red: Int, green: Int, blue: Int) throws {
            let p = address.advanced(by: row * y + x * 4).assumingMemoryBound(to: UInt8.self)
            // Allow quantization and transfer conversion in the interiors, not channel swaps or flips.
            guard abs(Int(p[0]) - blue) <= 24, abs(Int(p[1]) - green) <= 24,
                  abs(Int(p[2]) - red) <= 24 else { throw Failure.invalidMovie }
        }
        try check(width / 2, height / 8, red: 220, green: 52, blue: 36)
        try check(width / 2, height * 7 / 8, red: 24, green: 68, blue: 216)
        for bit in 0..<12 {
            let value = (index >> bit) & 1 == 1 ? 255 : 0
            try check((2 * bit + 1) * width / 24, height / 2, red: value, green: value, blue: value)
        }
    }
}
#endif
