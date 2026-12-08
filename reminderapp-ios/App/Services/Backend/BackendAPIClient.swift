import Foundation

enum BackendError: LocalizedError, Equatable {
    case notConfigured
    case signedOut
    case consentRequired
    case server(status: Int, code: String, message: String)
    case invalidResponse

    var errorDescription: String? {
        switch self {
        case .notConfigured: "The server address isn't set up yet."
        case .signedOut: "Sign in to use this feature."
        case .consentRequired: "Turn on AI guides to use this feature."
        case .server(_, _, let message): message
        case .invalidResponse: "Something went wrong. Try again."
        }
    }
}

/// Talks to the Spring backend.
///
/// - Base URL comes from the `APIBaseURL` Info.plist key and must be https.
/// - Access token lives in memory only; the refresh token lives in the Keychain.
/// - On a 401, refreshes once (one refresh at a time, shared by concurrent calls), then retries.
/// - Uses an ephemeral session: no cookies, no URL cache on disk.
final class BackendAPIClient {
    static let shared = BackendAPIClient()

    private let session: URLSession
    private let baseURL: URL?
    private var accessToken: String?
    private var refreshTask: Task<Void, Error>?

    init(baseURL: URL? = BackendAPIClient.configuredBaseURL()) {
        let config = URLSessionConfiguration.ephemeral
        // AI guide generation on the self-hosted GPU can take up to ~90 s.
        config.timeoutIntervalForRequest = 100
        config.httpCookieStorage = nil
        config.urlCache = nil
        config.requestCachePolicy = .reloadIgnoringLocalCacheData
        session = URLSession(configuration: config)
        self.baseURL = baseURL
    }

    static func configuredBaseURL() -> URL? {
        guard let raw = Bundle.main.object(forInfoDictionaryKey: "APIBaseURL") as? String,
              let url = URL(string: raw), url.scheme == "https" else { return nil }
        return url
    }

    var isConfigured: Bool { baseURL != nil }
    var isSignedIn: Bool { KeychainTokenStore.refreshToken() != nil }

    // MARK: Auth

    func signup(email: String, password: String, displayName: String) async throws {
        let _: MessageResponse = try await send("POST", "/auth/signup", body: SignupBody(email: email, password: password, displayName: displayName), auth: false)
    }

    func resendVerification(email: String) async throws {
        let _: MessageResponse = try await send("POST", "/auth/resend-verification", body: EmailBody(email: email), auth: false)
    }

    /// Verifying also signs the user in. The password must be the one chosen at signup.
    func verify(email: String, code: String, password: String) async throws {
        let tokens: TokenResponse = try await send("POST", "/auth/verify", body: VerifyBody(email: email, code: code, password: password), auth: false)
        store(tokens)
    }

    func login(email: String, password: String) async throws {
        let tokens: TokenResponse = try await send("POST", "/auth/login", body: LoginBody(email: email, password: password), auth: false)
        store(tokens)
    }

    func requestPasswordReset(email: String) async throws {
        let _: MessageResponse = try await send("POST", "/auth/password-reset/request", body: EmailBody(email: email), auth: false)
    }

    func confirmPasswordReset(email: String, code: String, newPassword: String) async throws {
        let _: MessageResponse = try await send("POST", "/auth/password-reset/confirm", body: ResetConfirmBody(email: email, code: code, newPassword: newPassword), auth: false)
    }

    /// Fires when the session ends (sign-out, expired refresh token, deletion).
    static let sessionEnded = Notification.Name("BackendSessionEnded")

    func logout() async {
        if let refresh = KeychainTokenStore.refreshToken() {
            try? await sendNoContent("POST", "/auth/logout", body: RefreshBody(refreshToken: refresh), auth: false)
        }
        clearSession()
    }

    // MARK: Account

    func me() async throws -> UserProfile {
        try await send("GET", "/users/me", body: Optional<EmptyBody>.none)
    }

    @discardableResult
    func setAIConsent(_ consent: Bool) async throws -> UserProfile {
        try await send("PUT", "/users/me/ai-consent", body: ConsentBody(consent: consent))
    }

    func changePassword(current: String, new: String) async throws {
        try await sendNoContent("POST", "/users/me/password", body: ChangePasswordBody(currentPassword: current, newPassword: new))
        clearSession()
    }

    func logoutEverywhere() async throws {
        try await sendNoContent("POST", "/users/me/logout-all", body: EmptyBody())
        clearSession()
    }

    /// Permanently deletes the account and all server data (App Store 5.1.1(v)).
    func deleteAccount(password: String) async throws {
        try await sendNoContent("DELETE", "/users/me", body: PasswordBody(password: password))
        clearSession()
    }

    // MARK: Tutorials

    func tutorials() async throws -> [TutorialDTO] {
        let list: TutorialListDTO = try await send("GET", "/api/tutorials", body: Optional<EmptyBody>.none)
        return list.tutorials
    }

    /// Returns nil when no tutorial has been saved for the task yet.
    func tutorial(taskID: UUID) async throws -> TutorialDTO? {
        do {
            let dto: TutorialDTO = try await send("GET", "/api/tutorials/\(taskID.uuidString)", body: Optional<EmptyBody>.none)
            return dto
        } catch BackendError.server(let status, _, _) where status == 404 {
            return nil
        }
    }

    /// Starts (or re-starts) a tutorial. Returns at once: status "ready" if the server's
    /// tutorial library already had it, otherwise "pending" while the GPU generates it.
    func generateTutorial(for task: TaskSnapshot, fresh: Bool = false) async throws -> TutorialDTO {
        do {
            return try await send("POST", "/api/tutorials/\(task.id.uuidString)/generate", body: GenerateTutorialBody(task: task, fresh: fresh))
        } catch BackendError.server(_, let code, _) where code == "AI_CONSENT_REQUIRED" {
            throw BackendError.consentRequired
        }
    }

    func aiStatus() async throws -> AIStatusDTO {
        try await send("GET", "/api/ai/status", body: Optional<EmptyBody>.none)
    }

    // MARK: Sync

    func sync(_ body: SyncRequestBody) async throws -> SyncResponseDTO {
        try await send("POST", "/api/sync", body: body)
    }

    func saveTutorial(taskID: UUID, _ body: SaveTutorialBody) async throws -> TutorialDTO {
        try await send("PUT", "/api/tutorials/\(taskID.uuidString)", body: body)
    }

    func deleteTutorial(taskID: UUID) async throws {
        try await sendNoContent("DELETE", "/api/tutorials/\(taskID.uuidString)", body: Optional<EmptyBody>.none)
    }

    func reportTutorial(taskID: UUID, reason: String) async throws {
        try await sendNoContent("POST", "/api/tutorials/\(taskID.uuidString)/report", body: ReportBody(reason: reason))
    }

    // MARK: Plumbing

    private func store(_ tokens: TokenResponse) {
        accessToken = tokens.accessToken
        KeychainTokenStore.saveRefreshToken(tokens.refreshToken)
    }

    private func clearSession() {
        accessToken = nil
        KeychainTokenStore.clear()
        NotificationCenter.default.post(name: BackendAPIClient.sessionEnded, object: nil)
    }

    private func refreshSession() async throws {
        if let running = refreshTask {
            return try await running.value
        }
        let task = Task<Void, Error> {
            guard let refresh = KeychainTokenStore.refreshToken() else { throw BackendError.signedOut }
            do {
                let tokens: TokenResponse = try await self.perform("POST", "/auth/refresh", body: RefreshBody(refreshToken: refresh), token: nil)
                self.store(tokens)
            } catch BackendError.server(let status, _, _) where status == 401 {
                self.clearSession()
                throw BackendError.signedOut
            }
        }
        refreshTask = task
        defer { refreshTask = nil }
        try await task.value
    }

    private func send<B: Encodable, T: Decodable>(_ method: String, _ path: String, body: B?, auth: Bool = true) async throws -> T {
        guard auth else { return try await perform(method, path, body: body, token: nil) }
        if accessToken == nil { try await refreshSession() }
        do {
            return try await perform(method, path, body: body, token: accessToken)
        } catch BackendError.server(let status, _, _) where status == 401 {
            try await refreshSession()
            return try await perform(method, path, body: body, token: accessToken)
        }
    }

    private func sendNoContent<B: Encodable>(_ method: String, _ path: String, body: B?, auth: Bool = true) async throws {
        let _: EmptyResponse = try await send(method, path, body: body, auth: auth)
    }

    private struct EmptyResponse: Decodable {}

    private func perform<B: Encodable, T: Decodable>(_ method: String, _ path: String, body: B?, token: String?) async throws -> T {
        guard let baseURL, let url = URL(string: path, relativeTo: baseURL) else { throw BackendError.notConfigured }
        var request = URLRequest(url: url)
        request.httpMethod = method
        request.setValue("application/json", forHTTPHeaderField: "Accept")
        if let token { request.setValue("Bearer \(token)", forHTTPHeaderField: "Authorization") }
        if let body {
            request.setValue("application/json", forHTTPHeaderField: "Content-Type")
            request.httpBody = try JSONEncoder().encode(body)
        }
        let (data, response) = try await session.data(for: request)
        guard let http = response as? HTTPURLResponse else { throw BackendError.invalidResponse }
        guard (200..<300).contains(http.statusCode) else {
            let error = try? JSONDecoder().decode(APIErrorBody.self, from: data)
            throw BackendError.server(status: http.statusCode, code: error?.code ?? "HTTP_\(http.statusCode)",
                                      message: error?.message ?? "Something went wrong. Try again.")
        }
        if T.self == EmptyResponse.self, let empty = EmptyResponse() as? T { return empty }
        do {
            return try JSONDecoder().decode(T.self, from: data)
        } catch {
            throw BackendError.invalidResponse
        }
    }
}
