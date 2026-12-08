import Foundation

protocol VideoRecommendationService {
    func recommendations(for task: TaskSnapshot) async throws -> [RecommendedVideo]
}

struct MockVideoRecommendationService: VideoRecommendationService {
    func recommendations(for task: TaskSnapshot) async throws -> [RecommendedVideo] {
        let query = task.title.addingPercentEncoding(withAllowedCharacters: .urlQueryAllowed) ?? task.title
        // YouTube only: TikTok and Instagram search pages often hit a login wall, which App Review treats as broken (2.1).
        guard let url = URL(string: "https://www.youtube.com/results?search_query=\(query)") else { return [] }
        return [RecommendedVideo(platform: .youtube, title: "YouTube tutorials for \(task.title)", url: url)]
    }
}
