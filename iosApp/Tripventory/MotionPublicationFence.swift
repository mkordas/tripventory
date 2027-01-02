#if DEBUG
import Foundation

/// A verified local file can replace the prior result only once. The short,
/// same-directory publication and cancellation use the same lock, so they have
/// one unambiguous order; no rendering, decoding or scheduler calls run here.
final class MotionPublicationFence<Failure: Error> {
    private let lock = NSLock()
    private var stopped: Failure?
    private var published = false

    @discardableResult
    func cancel(_ reason: Failure) -> Bool {
        lock.lock()
        defer { lock.unlock() }
        guard !published else { return false }
        if stopped == nil { stopped = reason }
        return true
    }

    func check(_ validate: () throws -> Void) throws {
        lock.lock()
        defer { lock.unlock() }
        if let reason = stopped { throw reason }
        try validate()
    }

    func publish(alreadyPublished: Failure, validate: () throws -> Void, operation: () throws -> Void) throws {
        lock.lock()
        defer { lock.unlock() }
        if let reason = stopped { throw reason }
        guard !published else { throw alreadyPublished }
        try validate()
        try operation()
        published = true
    }
}
#endif
