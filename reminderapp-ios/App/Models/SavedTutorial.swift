import Foundation
import SwiftData

/// This phone's copy of the server tutorial for one of its tasks. The server keeps the
/// whole tutorial library; the phone keeps only the tutorials for tasks it has, so they
/// open instantly and work offline. Removed when its task is deleted or on sign-out.
@Model
final class SavedTutorial {
    @Attribute(.unique) var taskID: UUID
    /// "ready", "pending" or "failed"
    var status: String
    var failureCode: String?
    var summary: String
    var steps: [String]
    var toolsAndSupplies: [String]
    var safetyNotes: [String]
    var videoTitles: [String]
    var videoURLs: [String]
    var disclaimer: String?
    /// The server's updatedAt for this tutorial; a different value means there's a newer copy.
    var serverUpdatedAt: String
    var savedAt: Date

    init(taskID: UUID) {
        self.taskID = taskID
        status = "pending"
        summary = ""
        steps = []
        toolsAndSupplies = []
        safetyNotes = []
        videoTitles = []
        videoURLs = []
        serverUpdatedAt = ""
        savedAt = .now
    }

    func update(from dto: TutorialDTO) {
        status = dto.status
        failureCode = dto.failureCode
        summary = dto.summary
        steps = dto.steps
        toolsAndSupplies = dto.toolsAndSupplies
        safetyNotes = dto.safetyNotes
        let safe = dto.videos.filter { SavedTutorial.isAllowedVideoURL($0.url) }
        videoTitles = safe.map(\.title)
        videoURLs = safe.map(\.url)
        disclaimer = dto.disclaimer
        serverUpdatedAt = dto.updatedAt ?? ""
        savedAt = .now
    }

    var guide: HowToGuide {
        var notes = safetyNotes
        if let disclaimer { notes.append(disclaimer) }
        return HowToGuide(summary: summary, steps: steps, toolsAndSupplies: toolsAndSupplies, safetyNotes: notes)
    }

    var videos: [RecommendedVideo] {
        zip(videoTitles, videoURLs).compactMap { title, raw in
            guard let url = URL(string: raw) else { return nil }
            return RecommendedVideo(platform: .youtube, title: title, url: url)
        }
    }

    /// Only https YouTube links are ever stored or shown.
    static func isAllowedVideoURL(_ raw: String) -> Bool {
        guard let url = URL(string: raw), url.scheme == "https", let host = url.host?.lowercased() else { return false }
        return ["www.youtube.com", "youtube.com", "m.youtube.com", "youtu.be"].contains(host)
    }
}
