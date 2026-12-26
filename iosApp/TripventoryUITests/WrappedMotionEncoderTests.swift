#if DEBUG
import AVFoundation
import ComposeApp
import UIKit
import XCTest

final class WrappedMotionEncoderTests: XCTestCase {
    private typealias Encoder = WrappedMotionEncoder

    func testInvalidDurationIsPreviewOnly() async {
        for count in [599, 3601] {
            do {
                _ = try await Encoder.probe(count: count)
                XCTFail("Accepted an invalid duration")
            } catch {
                XCTAssertEqual(error as? Encoder.Failure, .previewOnly)
            }
        }
    }

    func testThermalAndLifecycleFailClosed() throws {
        for state: ProcessInfo.ThermalState in [.serious, .critical] {
            XCTAssertThrowsError(try Encoder.Guard().check(thermal: state)) {
                XCTAssertEqual($0 as? Encoder.Failure, .thermal)
            }
        }
        let cases: [(Notification.Name, Encoder.Failure)] = [
            (UIApplication.willResignActiveNotification, .interrupted),
            (UIApplication.didEnterBackgroundNotification, .interrupted),
            (UIApplication.didReceiveMemoryWarningNotification, .memory)
        ]
        for (signal, reason) in cases {
            let center = NotificationCenter()
            let safety = Encoder.Guard(center: center)
            try safety.check(thermal: .fair)
            XCTAssertEqual(safety.peakThermal, .fair)
            center.post(name: signal, object: nil)
            center.post(name: UIApplication.didBecomeActiveNotification, object: nil)
            XCTAssertThrowsError(try safety.check(thermal: .nominal)) {
                XCTAssertEqual($0 as? Encoder.Failure, reason)
            }
        }
    }

    func testBackpressureStallAndCancellation() async throws {
        let safety = Encoder.Guard(center: NotificationCenter())
        var calls = 0
        let waits = try await Encoder.waitForCapacity(safety: safety) {
            calls += 1
            return calls == 3
        }
        XCTAssertEqual(waits, 2)
        XCTAssertEqual(calls, 3)
        do {
            _ = try await Encoder.waitForCapacity(safety: safety, attempts: 2) { false }
            XCTFail("Unbounded writer stall")
        } catch { XCTAssertEqual(error as? Encoder.Failure, .stalled) }
        let task = Task {
            try await Encoder.waitForCapacity(safety: safety) {
                withUnsafeCurrentTask { $0?.cancel() }
                return false
            }
        }
        do {
            _ = try await task.value
            XCTFail("Ignored cancellation")
        } catch { XCTAssertTrue(error is CancellationError) }
    }

    func testScratchBudget() throws {
        let url = FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString)
        try Data([0]).write(to: url)
        defer { try? FileManager.default.removeItem(at: url) }
        XCTAssertEqual(try Encoder.checkedSize(url, count: 600), 1)
        let handle = try FileHandle(forWritingTo: url)
        defer { try? handle.close() }
        try handle.truncate(atOffset: 105_000_000)
        XCTAssertThrowsError(try Encoder.checkedSize(url, count: 600)) {
            XCTAssertEqual($0 as? Encoder.Failure, .disk)
        }
    }

    func testCommonFrameChecksStrideAndDetectsRepetition() throws {
        let source = try XCTUnwrap(IosWrappedMotionFrames.companion.fixture(count: 600))
        XCTAssertFalse(source.render(index: 0, destination: NSMutableData(), bytesPerRow: source.width * 4))
        var pixel: CVPixelBuffer?
        let status = CVPixelBufferCreate(nil, Int(source.width), Int(source.height), kCVPixelFormatType_32BGRA,
                                         [kCVPixelBufferBytesPerRowAlignmentKey as String: 512] as CFDictionary, &pixel)
        XCTAssertEqual(status, kCVReturnSuccess)
        let buffer = try XCTUnwrap(pixel)
        XCTAssertGreaterThan(CVPixelBufferGetBytesPerRow(buffer), Int(source.width) * 4)
        try Encoder.paint(source, index: 511, buffer: buffer)
        try Encoder.verifyBars(buffer, index: 511)
        XCTAssertThrowsError(try Encoder.verifyBars(buffer, index: 512))
    }

    private func scratch() throws -> Set<String> {
        let files = try FileManager.default.contentsOfDirectory(atPath: FileManager.default.temporaryDirectory.path)
        return Set(files.filter { $0.hasPrefix("wrapped-probe-") })
    }

    func testInterruptDuringEncodingRemovesScratch() async throws {
        let before = try scratch()
        let center = NotificationCenter()
        let source = try XCTUnwrap(IosWrappedMotionFrames.companion.fixture(count: 600))
        var lastFrame = 0
        do {
            _ = try await Encoder.run(source, safety: Encoder.Guard(center: center), consumeValidated: { _ in
                XCTFail("Partial file escaped")
            }) { frame in
                lastFrame = frame
                center.post(name: UIApplication.didEnterBackgroundNotification, object: nil)
            }
            XCTFail("Interrupted output was accepted")
        } catch Encoder.Failure.previewOnly {
            XCTAssertEqual(lastFrame, 0)
        } catch {
            XCTAssertEqual(error as? Encoder.Failure, .interrupted)
            XCTAssertEqual(lastFrame, 1)
        }
        XCTAssertEqual(try scratch(), before)
    }

    #if !targetEnvironment(simulator)
    // Physical qualification fails unless every frame decodes at the requested size and cadence.
    func testDeviceRoundTrip() async throws {
        try await roundTrip(count: 600)
    }

    func testDeviceSustainedLoad() async throws {
        try await roundTrip(count: 1800)
        try await roundTrip(count: 3600)
    }

    private func roundTrip(count: Int) async throws {
        let before = try scratch()
        let source = try XCTUnwrap(IosWrappedMotionFrames.companion.fixture(count: Int32(count)))
        let safety = Encoder.Guard()
        var lastFrame = 0
        let start = DispatchTime.now()
        var validated = false
        let measurement = try await Encoder.run(source, safety: safety, consumeValidated: { file in
            let header = try XCTUnwrap(try file.read(upToCount: 8))
            XCTAssertEqual(String(decoding: header.dropFirst(4), as: UTF8.self), "ftyp")
            validated = true
        }) { frame in
            XCTAssertEqual(frame, lastFrame + 1)
            lastFrame = frame
        }
        XCTAssertTrue(validated)
        XCTAssertEqual(lastFrame, count)
        XCTAssertEqual(measurement.frames, count)
        XCTAssertGreaterThan(measurement.bytes, 0)
        XCTAssertEqual(try scratch(), before)
        var usage = rusage()
        XCTAssertEqual(getrusage(RUSAGE_SELF, &usage), 0)
        let elapsed = (DispatchTime.now().uptimeNanoseconds - start.uptimeNanoseconds) / 1_000_000
        let report = XCTAttachment(string: """
            frames=\(count) bytes=\(measurement.bytes) waits=\(measurement.backpressureCount) elapsedMs=\(elapsed)
            runnerPeakRSSBytes=\(usage.ru_maxrss) peakThermal=\(safety.peakThermal.rawValue)
            """)
        report.lifetime = .keepAlways
        add(report)
    }
    #endif
}
#endif
