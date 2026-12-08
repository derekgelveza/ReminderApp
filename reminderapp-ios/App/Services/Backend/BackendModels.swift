import Foundation

// Wire types for the Spring backend. Field names match the server's JSON exactly.
// Dates arrive as ISO-8601 strings with whole seconds.

struct TokenResponse: Decodable {
    let accessToken: String
    let expiresIn: Int
    let refreshToken: String
    let tokenType: String
}

struct MessageResponse: Decodable {
    let message: String
}

struct APIErrorBody: Decodable {
    let code: String
    let message: String
    let fields: [String]?
}

struct UserProfile: Decodable {
    let id: String
    let email: String
    let displayName: String
    let aiConsent: Bool
    let aiConsentAt: String?
    let aiGuidesUsedToday: Int
    let aiGuidesDailyLimit: Int
    let createdAt: String?
}

struct TutorialVideoDTO: Decodable {
    let platform: String
    let title: String
    let channel: String?
    let url: String
    let videoId: String?
}

struct TutorialDTO: Decodable {
    let taskId: String
    /// "pending" (the server is generating it), "ready" or "failed"
    let status: String
    /// Set when status is "failed": AI_DAILY_LIMIT, AI_BUSY, AI_UNAVAILABLE, INTERRUPTED, ERROR
    let failureCode: String?
    let taskTitle: String
    let categoryId: String
    /// "in_scope", "high_risk" or "out_of_scope"
    let scope: String
    /// "ai" or "user"
    let source: String
    let summary: String
    let steps: [String]
    let toolsAndSupplies: [String]
    let safetyNotes: [String]
    let videos: [TutorialVideoDTO]
    let disclaimer: String?
    let createdAt: String?
    let updatedAt: String?
}

struct TutorialListDTO: Decodable {
    let tutorials: [TutorialDTO]
}

// MARK: Request bodies

struct SignupBody: Encodable { let email: String; let password: String; let displayName: String }
struct LoginBody: Encodable { let email: String; let password: String }
struct VerifyBody: Encodable { let email: String; let code: String; let password: String }
struct EmailBody: Encodable { let email: String }
struct ResetConfirmBody: Encodable { let email: String; let code: String; let newPassword: String }
struct RefreshBody: Encodable { let refreshToken: String }
struct PasswordBody: Encodable { let password: String }
struct ChangePasswordBody: Encodable { let currentPassword: String; let newPassword: String }
struct ConsentBody: Encodable { let consent: Bool }
struct ReportBody: Encodable { let reason: String }
struct EmptyBody: Encodable {}

struct AIStatusDTO: Decodable {
    let available: Bool
    let queued: Int
}

// MARK: Sync (POST /api/sync)

/// Mirrors TaskItem. Dates are ISO-8601 strings.
struct SyncTaskDTO: Codable {
    let id: UUID
    let title: String
    let categoryId: String
    let dueDate: String
    let reminderOffsetsMinutes: [Int]
    let prepItems: [String]
    let completionMode: String
    let recurrence: String
    let priority: String
    let prepReminderEnabled: Bool
    let alarmEnabled: Bool
    let liveActivityEnabled: Bool
    let completed: Bool
    let createdAt: String?
    let updatedAt: String
}

struct SyncCategoryDTO: Codable {
    let id: String
    let name: String
    let updatedAt: String
}

struct SyncRequestBody: Encodable {
    let cursor: String?
    let tasks: [SyncTaskDTO]
    let deletedTaskIds: [UUID]
    let categories: [SyncCategoryDTO]
    let deletedCategoryIds: [String]
}

struct SyncTutorialState: Decodable {
    let taskId: String
    let status: String
    let updatedAt: String?
}

struct SyncResponseDTO: Decodable {
    let cursor: String
    let tasks: [SyncTaskDTO]
    let deletedTaskIds: [UUID]
    let categories: [SyncCategoryDTO]
    let deletedCategoryIds: [String]
    let tutorials: [SyncTutorialState]
}

struct GenerateTutorialBody: Encodable {
    let title: String
    let categoryId: String
    let prepItems: [String]
    let completionMode: String
    /// true = "Regenerate": the server skips its tutorial library and writes a new guide.
    let fresh: Bool

    init(task: TaskSnapshot, fresh: Bool = false) {
        self.fresh = fresh
        title = String(task.title.trimmingCharacters(in: .whitespacesAndNewlines).prefix(100))
        categoryId = task.categoryID
        prepItems = Array(task.prepItems.prefix(20)).map { String($0.prefix(60)) }
        completionMode = task.completionMode.rawValue
    }
}

struct SaveTutorialBody: Encodable {
    let taskTitle: String
    let categoryId: String
    let summary: String
    let steps: [String]
    let toolsAndSupplies: [String]
    let safetyNotes: [String]
    let videoIds: [String]?
}
