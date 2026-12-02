import Foundation

/// Fetches the saved tutorial for a task, generating one with the AI only when the user
/// is signed in and has opted in to AI guides. Shared by the guide and video services so
/// one detail-screen load makes one request, not two.
final class TutorialRepository {
    static let shared = TutorialRepository()

    private let api: BackendAPIClient
    private var inFlight: [UUID: Task<TutorialDTO, Error>] = [:]

    init(api: BackendAPIClient = .shared) {
        self.api = api
    }

    func tutorial(for task: TaskSnapshot, generateIfMissing: Bool) async throws -> TutorialDTO {
        if let running = inFlight[task.id] { return try await running.value }
        let work = Task<TutorialDTO, Error> {
            guard self.api.isConfigured else { throw BackendError.notConfigured }
            guard self.api.isSignedIn else { throw BackendError.signedOut }
            if let saved = try await self.api.tutorial(taskID: task.id) { return saved }
            guard generateIfMissing else { throw BackendError.server(status: 404, code: "NOT_FOUND", message: "No guide yet.") }
            return try await self.api.generateTutorial(for: task)
        }
        inFlight[task.id] = work
        defer { inFlight[task.id] = nil }
        return try await work.value
    }

    /// Forces a fresh AI guide (e.g. from a "Regenerate" button).
    func regenerate(for task: TaskSnapshot) async throws -> TutorialDTO {
        try await api.generateTutorial(for: task)
    }
}

/// Drop-in replacement for MockAIStepsService.
struct LiveAIStepsService: AIStepsService {
    var repository: TutorialRepository = .shared
    /// Set to false if the UI adds an explicit "Generate guide" button (recommended; saves quota).
    var generateIfMissing = true

    func generateGuide(for task: TaskSnapshot) async throws -> HowToGuide {
        let dto = try await repository.tutorial(for: task, generateIfMissing: generateIfMissing)
        var safety = dto.safetyNotes
        if let disclaimer = dto.disclaimer { safety.append(disclaimer) }
        return HowToGuide(summary: dto.summary, steps: dto.steps, toolsAndSupplies: dto.toolsAndSupplies, safetyNotes: safety)
    }
}

/// Drop-in replacement for MockVideoRecommendationService. Only YouTube https links are accepted.
struct LiveVideoRecommendationService: VideoRecommendationService {
    var repository: TutorialRepository = .shared
    var generateIfMissing = true

    func recommendations(for task: TaskSnapshot) async throws -> [RecommendedVideo] {
        let dto = try await repository.tutorial(for: task, generateIfMissing: generateIfMissing)
        return dto.videos.compactMap { video in
            guard let url = URL(string: video.url), url.scheme == "https",
                  let host = url.host?.lowercased(),
                  ["www.youtube.com", "youtube.com", "m.youtube.com", "youtu.be"].contains(host) else { return nil }
            return RecommendedVideo(platform: .youtube, title: video.title, url: url)
        }
    }
}
