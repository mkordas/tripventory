#if DEBUG
import AVKit
import BackgroundTasks
import Photos
import SwiftUI

@MainActor
final class MoviePreviewModel: ObservableObject {
    static let shared = MoviePreviewModel()
    @Published private(set) var progress = 0.0
    @Published private(set) var message = "Przykładowa podróż · 10 sekund"
    @Published private(set) var busy = false
    @Published private(set) var saving = false
    @Published private(set) var movie: URL?
    @Published private(set) var formats: [Bool] = []
    private let folder = FileManager.default.temporaryDirectory.appendingPathComponent("WrappedPreview", isDirectory: true)
    private var active: MotionMovie?
    private var continued: BGTask?
    private var background = UIBackgroundTaskIdentifier.invalid
    private var pendingID: String?
    private var systemProgress: Progress?

    private init() {
        let files = FileManager.default
        do {
            try files.createDirectory(at: folder, withIntermediateDirectories: true)
            let result = folder.appendingPathComponent("Wrapped.mp4")
            if files.fileExists(atPath: result.path) { movie = result }
            let pending = folder.appendingPathComponent("pending.mp4")
            if files.fileExists(atPath: pending.path) { try files.removeItem(at: pending) }
        } catch { message = error.localizedDescription }
    }

    func probe() {
        DispatchQueue.global(qos: .userInitiated).async {
            let supported = [true, false].filter { MotionMovie.supports(story: $0) }
            DispatchQueue.main.async {
                self.formats = supported
                if supported.isEmpty { self.message = "Na tym urządzeniu eksport 4K jest niedostępny." }
            }
        }
    }

    // A continuation belongs to exactly one export. Register the UUID before
    // submitting, and never let a delayed callback attach to the next job.
    #if compiler(>=6.2)
    @available(iOS 26.0, *)
    private func submitBackgroundWork(_ job: MotionMovie, story: Bool) -> Bool {
        let identifier = (Bundle.main.bundleIdentifier ?? "io.tripventory") + ".motion." + UUID().uuidString
        let registered = BGTaskScheduler.shared.register(forTaskWithIdentifier: identifier, using: .main) { task in
            DispatchQueue.main.async {
                guard let continuation = task as? BGContinuedProcessingTask,
                      task.identifier == identifier,
                      self.active === job, self.pendingID == identifier else {
                    task.setTaskCompleted(success: false)
                    return
                }
                continuation.expirationHandler = {
                    // A completed atomic publication won the race: the normal
                    // completion path owns the scheduler's success result.
                    if job.cancel(.expired) {
                        DispatchQueue.main.async {
                            if self.active === job { self.finishContinuation(success: false) }
                        }
                    }
                }
                continuation.progress.totalUnitCount = 1000
                self.systemProgress = continuation.progress
                self.continued = continuation
                self.run(job, story: story)
            }
        }
        guard registered else { return false }
        let request = BGContinuedProcessingTaskRequest(identifier: identifier, title: "Tripventory",
                                                      subtitle: "Eksport filmu 4K")
        request.strategy = .fail
        pendingID = identifier
        do {
            try BGTaskScheduler.shared.submit(request)
            return true
        } catch {
            pendingID = nil
            return false
        }
    }
    #endif

    func start(story: Bool) {
        guard !busy, !saving, formats.contains(story) else { return }
        let job = MotionMovie()
        active = job
        busy = true
        progress = 0
        message = "Przygotowuję film…"
        #if compiler(>=6.2)
        if #available(iOS 26.0, *), submitBackgroundWork(job, story: story) {
            return
        }
        #endif
        background = UIApplication.shared.beginBackgroundTask(withName: "Wrapped movie") {
            job.cancel(.expired)
            // UIKit runs expiration on the main thread and requires synchronous release.
            MainActor.assumeIsolated {
                if self.active === job { self.endBackgroundTime() }
            }
        }
        run(job, story: story)
    }

    private func finishContinuation(success: Bool) {
        guard let task = continued else { return }
        continued = nil
        systemProgress = nil
        task.expirationHandler = nil
        task.setTaskCompleted(success: success)
    }

    private func endBackgroundTime() {
        if background != .invalid {
            UIApplication.shared.endBackgroundTask(background)
            background = .invalid
        }
    }

    func cancel() {
        active?.cancel()
        if let identifier = pendingID {
            pendingID = nil
            BGTaskScheduler.shared.cancel(taskRequestWithIdentifier: identifier)
            active = nil
            busy = false
            message = MotionMovie.Failure.cancelled.localizedDescription
        }
    }

    private func run(_ job: MotionMovie, story: Bool) {
        guard active === job else { return }
        pendingID = nil
        let pending = folder.appendingPathComponent("pending.mp4")
        let start = Date()
        message = "Tworzę film…"
        DispatchQueue.global(qos: .userInitiated).async {
            let result = Result {
                try job.render(story: story, to: pending) { value in
                    DispatchQueue.main.async {
                        guard self.active === job else { return }
                        self.progress = value
                        self.systemProgress?.completedUnitCount = Int64(value * 1000)
                        if value >= 0.85 { self.message = "Sprawdzam jakość…" }
                    }
                }
            }
            DispatchQueue.main.async {
                guard self.active === job else { return }
                let files = FileManager.default
                var success = false
                defer {
                    if !success { try? files.removeItem(at: pending) }
                    self.finishContinuation(success: success)
                    self.endBackgroundTime()
                    self.active = nil
                    self.busy = false
                }
                do {
                    let score = try result.get()
                    let url = self.folder.appendingPathComponent("Wrapped.mp4")
                    try job.publishVerified {
                        if files.fileExists(atPath: url.path) {
                            _ = try files.replaceItemAt(url, withItemAt: pending)
                        } else {
                            try files.moveItem(at: pending, to: url)
                        }
                    }
                    self.movie = url
                    self.message = String(format: "600 klatek · %.1f s · %.1f dB", -start.timeIntervalSinceNow, score)
                    self.progress = 1
                    self.systemProgress?.completedUnitCount = 1000
                    success = true
                } catch { self.message = error.localizedDescription }
            }
        }
    }

    func save() {
        guard let file = movie, !busy, !saving else { return }
        saving = true
        Task {
            defer { saving = false }
            guard await PHPhotoLibrary.requestAuthorization(for: .addOnly) == .authorized else {
                message = "Brak dostępu do Zdjęć. Nadal możesz udostępnić film."
                return
            }
            do {
                try await PHPhotoLibrary.shared().performChanges {
                    PHAssetCreationRequest.forAsset().addResource(with: .video, fileURL: file, options: nil)
                }
                message = "Zapisano w Zdjęciach."
            } catch { message = error.localizedDescription }
        }
    }
}

@MainActor
struct MoviePreview: View {
    @ObservedObject private var model = MoviePreviewModel.shared
    @State private var story = true
    @State private var sharing = false
    @State private var player: AVPlayer?

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 22) {
                Label("TRIPVENTORY", systemImage: "globe.europe.africa.fill")
                    .font(.headline).foregroundColor(.orange)
                Text("Wrapped").font(.largeTitle.bold())
                Text("4K  ·  60 FPS  ·  MP4").font(.subheadline.monospaced()).foregroundColor(.secondary)
                if let player = player {
                    VideoPlayer(player: player).frame(height: 320)
                }
                Text(model.message).font(.body.monospacedDigit()).accessibilityIdentifier("movie-status")
                if model.busy {
                    HStack {
                        ProgressView(value: model.progress).tint(.orange)
                        Text(model.progress, format: .percent.precision(.fractionLength(0)))
                            .monospacedDigit()
                    }
                    Button("Anuluj eksport") { model.cancel() }.accessibilityIdentifier("movie-cancel")
                } else {
                    if !model.formats.isEmpty {
                        Picker("Format", selection: $story) {
                            ForEach(model.formats, id: \.self) { value in
                                Text(value ? "9:16" : "4:5").tag(value)
                            }
                        }.pickerStyle(.segmented)
                        Button {
                            player?.pause()
                            player = nil
                            model.start(story: story)
                        } label: {
                            Label("Eksportuj film", systemImage: "film").frame(maxWidth: .infinity)
                        }
                        .buttonStyle(.borderedProminent).accessibilityIdentifier("movie-start")
                    }
                    if let movie = model.movie {
                        VStack(spacing: 12) {
                            Button {
                                player = AVPlayer(url: movie)
                                player?.play()
                            } label: {
                                Label("Odtwórz", systemImage: "play.fill").frame(maxWidth: .infinity)
                            }
                            Button { model.save() } label: {
                                Label("Zapisz w Zdjęciach", systemImage: "photo").frame(maxWidth: .infinity)
                            }
                            Button { sharing = true } label: {
                                Label("Udostępnij", systemImage: "square.and.arrow.up").frame(maxWidth: .infinity)
                            }
                        }.buttonStyle(.bordered)
                        .sheet(isPresented: $sharing) { MovieShare(url: movie) }
                    }
                }
            }
            .disabled(model.saving)
            .padding(24)
        }
        .background(Color(red: 0.04, green: 0.08, blue: 0.15).ignoresSafeArea())
        .preferredColorScheme(.dark)
        .onAppear { model.probe() }
        .onChange(of: model.formats) { formats in story = formats.first ?? true }
    }
}

private struct MovieShare: UIViewControllerRepresentable {
    let url: URL
    func makeUIViewController(context: Context) -> UIActivityViewController {
        UIActivityViewController(activityItems: [url], applicationActivities: nil)
    }
    func updateUIViewController(_ controller: UIActivityViewController, context: Context) {}
}
#endif
