import SwiftUI

/// Settings › Account. Signing in is handled entirely by the server; the phone only keeps
/// the refresh token in the Keychain. Signing in turns on backup and sync of reminders.
struct AccountSectionView: View {
    @State private var profile: UserProfile?
    @State private var signedIn = BackendAPIClient.shared.isSignedIn
    @State private var showingAuth = false
    @State private var showingSignOut = false
    @State private var showingDelete = false
    @State private var deletePassword = ""
    @State private var busy = false
    @State private var message: String?
    @State private var aiConsent = false

    private let api = BackendAPIClient.shared

    var body: some View {
        VStack(alignment: .leading, spacing: 12) {
            Text("Account")
                .font(.headline)
                .foregroundStyle(AppPalette.ink)

            if !api.isConfigured {
                Text("Sign in isn't set up in this build yet. Your reminders are saved on this device.")
                    .font(.subheadline)
                    .foregroundStyle(AppPalette.muted)
            } else if signedIn {
                signedInContent
            } else {
                Text("Sign in to back up your reminders and get AI how-to guides. Everything still works on this device without an account.")
                    .font(.subheadline)
                    .foregroundStyle(AppPalette.muted)
                Button { showingAuth = true } label: {
                    Label("Sign in or create account", systemImage: "person.crop.circle")
                        .font(.subheadline.weight(.semibold))
                }
                .foregroundStyle(AppPalette.blue)
            }
        }
        .sheet(isPresented: $showingAuth) {
            AuthSheet { signedIn = true; Task { await loadProfile() } }
        }
        .confirmationDialog("Sign out?", isPresented: $showingSignOut, titleVisibility: .visible) {
            Button("Sign out and keep reminders on this iPhone") { Task { await signOut(removeLocalData: false) } }
            Button("Sign out and remove them from this iPhone", role: .destructive) { Task { await signOut(removeLocalData: true) } }
            Button("Cancel", role: .cancel) {}
        } message: {
            Text("Your reminders stay backed up in your account either way.")
        }
        .alert("Delete account?", isPresented: $showingDelete) {
            SecureField("Password", text: $deletePassword)
            Button("Delete permanently", role: .destructive) { Task { await deleteAccount() } }
            Button("Cancel", role: .cancel) { deletePassword = "" }
        } message: {
            Text("This permanently deletes your account, backed-up reminders and tutorials from our server. Reminders on this iPhone stay here.")
        }
        .alert("Heads Up", isPresented: Binding(get: { message != nil }, set: { if !$0 { message = nil } })) {
            Button("OK") { message = nil }
        } message: { Text(message ?? "") }
        .task { if signedIn { await loadProfile() } }
        .onReceive(NotificationCenter.default.publisher(for: BackendAPIClient.sessionEnded)) { _ in
            signedIn = api.isSignedIn
            if !signedIn { profile = nil }
        }
    }

    @ViewBuilder private var signedInContent: some View {
        if let profile {
            Label(profile.email, systemImage: "person.crop.circle.fill")
                .font(.subheadline.weight(.semibold))
                .foregroundStyle(AppPalette.ink)
        }
        Text(syncStatus)
            .font(.caption)
            .foregroundStyle(AppPalette.muted)
        Button("Sync now") { Task { await TaskSyncService.shared.syncNow() } }
            .font(.subheadline.weight(.semibold))
            .foregroundStyle(AppPalette.blue)
            .disabled(busy)

        Divider()
        Toggle("AI how-to guides", isOn: Binding(get: { aiConsent }, set: { newValue in Task { await setConsent(newValue) } }))
            .tint(AppPalette.blue)
            .disabled(busy)
        Text("When on, a task's title, category and prep items are sent to our server to write a how-to guide, and the title may be used to search the web for instructions and videos. Guides are generated on our own server, not by an outside AI company.")
            .font(.caption)
            .foregroundStyle(AppPalette.muted)
        if let profile, profile.aiConsent {
            Text("\(profile.aiGuidesUsedToday) of \(profile.aiGuidesDailyLimit) new guides used today")
                .font(.caption)
                .foregroundStyle(AppPalette.muted)
        }

        Divider()
        Button("Sign out") { showingSignOut = true }
            .font(.subheadline.weight(.semibold))
            .foregroundStyle(AppPalette.blue)
        Button("Delete account", role: .destructive) { showingDelete = true }
            .font(.subheadline.weight(.semibold))
    }

    private var syncStatus: String {
        let sync = TaskSyncService.shared
        if let error = sync.lastError { return "Backup paused: \(error)" }
        if let date = sync.lastSyncedAt { return "Backed up \(date.formatted(.relative(presentation: .named)))" }
        return "Backup turns on automatically while you're signed in."
    }

    private func loadProfile() async {
        do {
            let me = try await api.me()
            profile = me
            aiConsent = me.aiConsent
        } catch BackendError.signedOut {
            signedIn = false
        } catch {
            // Offline: keep what we have.
        }
    }

    private func setConsent(_ on: Bool) async {
        busy = true
        defer { busy = false }
        do {
            let me = try await api.setAIConsent(on)
            profile = me
            aiConsent = me.aiConsent
            if on { TaskSyncService.shared.syncSoon(delay: 0.2) }
        } catch {
            message = error.localizedDescription
        }
    }

    private func signOut(removeLocalData: Bool) async {
        TaskSyncService.shared.resetAfterSignOut(removeLocalData: removeLocalData)
        await api.logout()
        signedIn = false
        profile = nil
    }

    private func deleteAccount() async {
        busy = true
        defer { busy = false; deletePassword = "" }
        do {
            try await api.deleteAccount(password: deletePassword)
            TaskSyncService.shared.resetAfterSignOut(removeLocalData: false)
            signedIn = false
            profile = nil
            message = "Your account has been deleted."
        } catch {
            message = error.localizedDescription
        }
    }
}

/// Sign in, create an account, verify the emailed code, or reset a password.
private struct AuthSheet: View {
    enum Mode { case signIn, signUp, verify, forgot, reset }

    let onSignedIn: () -> Void
    @Environment(\.dismiss) private var dismiss
    @State private var mode: Mode = .signIn
    @State private var email = ""
    @State private var password = ""
    @State private var displayName = ""
    @State private var code = ""
    @State private var busy = false
    @State private var error: String?
    @State private var info: String?

    private let api = BackendAPIClient.shared

    var body: some View {
        NavigationStack {
            Form {
                Section {
                    switch mode {
                    case .signIn:
                        TextField("Email", text: $email).textContentType(.username).keyboardType(.emailAddress).textInputAutocapitalization(.never).autocorrectionDisabled()
                        SecureField("Password", text: $password).textContentType(.password)
                    case .signUp:
                        TextField("Name", text: $displayName).textContentType(.name)
                        TextField("Email", text: $email).textContentType(.username).keyboardType(.emailAddress).textInputAutocapitalization(.never).autocorrectionDisabled()
                        SecureField("Password (10 to 72 characters)", text: $password).textContentType(.newPassword)
                    case .verify:
                        Text("We emailed a 6-digit code to \(email).").font(.subheadline)
                        TextField("Code", text: $code).keyboardType(.numberPad).textContentType(.oneTimeCode)
                        if password.isEmpty { SecureField("Password", text: $password).textContentType(.password) }
                    case .forgot:
                        TextField("Email", text: $email).textContentType(.username).keyboardType(.emailAddress).textInputAutocapitalization(.never).autocorrectionDisabled()
                    case .reset:
                        Text("We emailed a 6-digit code to \(email).").font(.subheadline)
                        TextField("Code", text: $code).keyboardType(.numberPad).textContentType(.oneTimeCode)
                        SecureField("New password (10 to 72 characters)", text: $password).textContentType(.newPassword)
                    }
                }
                if let info { Section { Text(info).font(.footnote).foregroundStyle(AppPalette.muted) } }
                if let error { Section { Text(error).font(.footnote).foregroundStyle(AppPalette.priorityRed) } }
                Section {
                    Button(primaryTitle) { Task { await submit() } }
                        .disabled(busy || !canSubmit)
                    switch mode {
                    case .signIn:
                        Button("Create an account") { switchTo(.signUp) }
                        Button("Forgot password?") { switchTo(.forgot) }
                    case .signUp:
                        Button("I already have an account") { switchTo(.signIn) }
                    case .verify:
                        Button("Send a new code") { Task { await resend() } }
                    case .forgot, .reset:
                        Button("Back to sign in") { switchTo(.signIn) }
                    }
                }
            }
            .navigationTitle(title)
            .navigationBarTitleDisplayMode(.inline)
            .toolbar { ToolbarItem(placement: .cancellationAction) { Button("Cancel") { dismiss() } } }
        }
    }

    private var title: String {
        switch mode {
        case .signIn: "Sign in"
        case .signUp: "Create account"
        case .verify: "Verify email"
        case .forgot, .reset: "Reset password"
        }
    }

    private var primaryTitle: String {
        switch mode {
        case .signIn: "Sign in"
        case .signUp: "Create account"
        case .verify: "Verify and sign in"
        case .forgot: "Email me a code"
        case .reset: "Set new password"
        }
    }

    private var canSubmit: Bool {
        let hasEmail = email.contains("@")
        switch mode {
        case .signIn: return hasEmail && !password.isEmpty
        case .signUp: return hasEmail && validNewPassword && !displayName.trimmingCharacters(in: .whitespaces).isEmpty
        case .verify: return code.count == 6 && !password.isEmpty
        case .forgot: return hasEmail
        case .reset: return code.count == 6 && validNewPassword
        }
    }

    /// Matches the server: at least 10 characters, at most 72 bytes (bcrypt's limit).
    private var validNewPassword: Bool { password.count >= 10 && password.utf8.count <= 72 }

    private func switchTo(_ next: Mode) {
        error = nil
        info = nil
        code = ""
        if next != .verify { password = "" }
        mode = next
    }

    private func submit() async {
        busy = true
        error = nil
        defer { busy = false }
        let address = email.trimmingCharacters(in: .whitespacesAndNewlines)
        do {
            switch mode {
            case .signIn:
                do {
                    try await api.login(email: address, password: password)
                    await finishSignIn()
                } catch BackendError.server(_, let code, _) where code == "EMAIL_NOT_VERIFIED" {
                    try? await api.resendVerification(email: address)
                    info = "Verify your email to finish signing in."
                    mode = .verify
                }
            case .signUp:
                try await api.signup(email: address, password: password, displayName: displayName.trimmingCharacters(in: .whitespaces))
                info = "If that email can receive a code, it's on its way."
                mode = .verify
            case .verify:
                try await api.verify(email: address, code: code, password: password)
                await finishSignIn()
            case .forgot:
                try await api.requestPasswordReset(email: address)
                info = "If that email has an account, a code is on its way."
                mode = .reset
            case .reset:
                try await api.confirmPasswordReset(email: address, code: code, newPassword: password)
                info = "Password updated. Sign in with your new password."
                password = ""
                code = ""
                mode = .signIn
            }
        } catch {
            self.error = error.localizedDescription
        }
    }

    private func resend() async {
        do {
            try await api.resendVerification(email: email.trimmingCharacters(in: .whitespacesAndNewlines))
            info = "If that email can receive a code, a new one is on its way."
        } catch {
            self.error = error.localizedDescription
        }
    }

    private func finishSignIn() async {
        await TaskSyncService.shared.didSignIn()
        onSignedIn()
        dismiss()
    }
}
