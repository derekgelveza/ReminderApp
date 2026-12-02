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

struct GenerateTutorialBody: Encodable {
    let title: String
    let categoryId: String
    let prepItems: [String]
    let completionMode: String

    init(task: TaskSnapshot) {
        title = String(task.title.prefix(100))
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
