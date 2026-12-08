import Foundation

/// Gets the tutorial for a task, in this order:
/// 1. This phone's saved copy (SavedTutorial): instant and offline.
/// 2. The server: requests one if needed. The server answers at once, from its tutorial
///    library or with "pending" while its GPU generates a new one, then this waits for it
///    (usually 15–40 seconds) and saves it on the phone.
/// 3. Signed out, AI guides off, offline or failed: the built-in offline guide (MockAIStepsService)
///    so the screen always has something useful.
///
/// The guide and video services share one fetch per task, so a detail screen makes one request.
final class TutorialRepository {
    static let shared = TutorialRepository()

    private let api: BackendAPIClient
    private let sync: TaskSyncService
    private var inFlight: [UUID: Task<SavedTutorial?, Never>] = [:]

    private static let pollInterval: UInt64 = 2_000_000_000
    private static let maxWaitPolls = 45 // ~90 seconds

    init(api: BackendAPIClient = .shared, sync: TaskSyncService = .shared) {
        self.api = api
        self.sync = sync
    }

    /// The ready tutorial for the task, or nil if none can be had right now.
    func tutorial(for task: TaskSnapshot) async -> SavedTutorial? {
        if let local = sync.localTutorial(taskID: task.id), local.status == "ready" { return local }
        if let running = inFlight[task.id] { return await running.value }
        let work = Task<SavedTutorial?, Never> { await self.fetch(task) }
        inFlight[task.id] = work
        defer { inFlight[task.id] = nil }
        return await work.value
    }

    /// Whether the guide on screen for this task came from the server (not the offline guide).
    func hasServerGuide(for taskID: UUID) -> Bool {
        api.isSignedIn && sync.localTutorial(taskID: taskID)?.status == "ready"
    }

    /// Ask the server for a brand-new guide (the "Regenerate" button). Throws so the screen can say why.
    func regenerate(for task: TaskSnapshot) async throws -> SavedTutorial? {
        let started = try await api.generateTutorial(for: task, fresh: true)
        sync.save(started, taskID: task.id)
        return await waitUntilDone(task.id, current: started)
    }

    private func fetch(_ task: TaskSnapshot) async -> SavedTutorial? {
        guard api.isConfigured, api.isSignedIn else { return nil }
        do {
            var current = try await api.tutorial(taskID: task.id)
            let title = task.title.trimmingCharacters(in: .whitespacesAndNewlines)
            if current == nil || current?.status == "failed" || current?.taskTitle != String(title.prefix(100)) {
                current = try await api.generateTutorial(for: task)
            }
            guard let started = current else { return nil }
            sync.save(started, taskID: task.id)
            return await waitUntilDone(task.id, current: started)
        } catch {
            return nil
        }
    }

    private func waitUntilDone(_ taskID: UUID, current: TutorialDTO) async -> SavedTutorial? {
        var latest = current
        var polls = 0
        while latest.status == "pending" && polls < Self.maxWaitPolls {
            try? await Task.sleep(nanoseconds: Self.pollInterval)
            polls += 1
            guard let next = try? await api.tutorial(taskID: taskID) else { continue }
            latest = next
        }
        sync.save(latest, taskID: taskID)
        let saved = sync.localTutorial(taskID: taskID)
        return saved?.status == "ready" ? saved : nil
    }
}

/// Replaces MockAIStepsService on the detail screen; uses it as the offline fallback.
struct LiveAIStepsService: AIStepsService {
    var repository: TutorialRepository = .shared
    var fallback: AIStepsService = MockAIStepsService()

    func generateGuide(for task: TaskSnapshot) async throws -> HowToGuide {
        if let saved = await repository.tutorial(for: task) { return saved.guide }
        return try await fallback.generateGuide(for: task)
    }
}

/// Replaces MockVideoRecommendationService on the detail screen; uses it as the offline fallback.
struct LiveVideoRecommendationService: VideoRecommendationService {
    var repository: TutorialRepository = .shared
    var fallback: VideoRecommendationService = MockVideoRecommendationService()

    func recommendations(for task: TaskSnapshot) async throws -> [RecommendedVideo] {
        if let saved = await repository.tutorial(for: task), !saved.videos.isEmpty { return saved.videos }
        return try await fallback.recommendations(for: task)
    }
}
