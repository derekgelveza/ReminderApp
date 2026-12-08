import Foundation
import Observation

@Observable
final class TaskDetailViewModel {
    var guide: HowToGuide?
    var videos: [RecommendedVideo] = []
    var smartPlan: SmartReminderPlan?
    var isLoading = false
    var errorMessage: String?
    /// True when the guide came from the server: shows Regenerate and Report.
    var isServerGuide = false
    var isRegenerating = false
    private let aiService: AIStepsService
    private let videoService: VideoRecommendationService
    private let smartReminderService: SmartReminderService

    // Live services use the phone's saved tutorial or the server, and fall back to the built-in mock guide offline.
    init(aiService: AIStepsService = LiveAIStepsService(), videoService: VideoRecommendationService = LiveVideoRecommendationService(), smartReminderService: SmartReminderService = MockSmartReminderService()) { self.aiService = aiService; self.videoService = videoService; self.smartReminderService = smartReminderService }

    func load(for task: TaskItem) async {
        isLoading = true; errorMessage = nil
        do {
            let snapshot = TaskSnapshot(task: task)
            async let guideTask = aiService.generateGuide(for: snapshot)
            async let videoTask = videoService.recommendations(for: snapshot)
            async let planTask = smartReminderService.makePlan(for: snapshot)
            guide = try await guideTask
            videos = try await videoTask
            smartPlan = try await planTask
        } catch { errorMessage = error.localizedDescription }
        isServerGuide = TutorialRepository.shared.hasServerGuide(for: task.id)
        isLoading = false
    }

    /// Replaces the guide with a newly generated one. Returns a message to show if it couldn't.
    func regenerate(for task: TaskItem) async -> String? {
        isRegenerating = true
        defer { isRegenerating = false }
        do {
            guard let saved = try await TutorialRepository.shared.regenerate(for: TaskSnapshot(task: task)) else {
                return "A new guide couldn't be made right now. Try again in a few minutes."
            }
            guide = saved.guide
            if !saved.videos.isEmpty { videos = saved.videos }
            return nil
        } catch {
            return error.localizedDescription
        }
    }

    /// Sends a report about this guide for review. Returns the message to show.
    func report(for task: TaskItem, reason: String) async -> String {
        do {
            try await BackendAPIClient.shared.reportTutorial(taskID: task.id, reason: String(reason.prefix(500)))
            return "Thanks. We'll review this guide."
        } catch {
            return error.localizedDescription
        }
    }
}
