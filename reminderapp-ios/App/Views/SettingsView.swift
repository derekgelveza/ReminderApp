import SwiftUI
import SwiftData
import UserNotifications
import ActivityKit

struct SettingsView: View {
    @Environment(\.scenePhase) private var scenePhase
    @Query(sort: \TaskItem.dueDate) private var tasks: [TaskItem]
    @AppStorage("defaultFirstReminderMinutes") private var defaultFirstMinutes = 1_440
    @AppStorage("defaultSecondReminderMinutes") private var defaultSecondMinutes = 0
    @AppStorage("defaultPrepReminderEnabled") private var defaultPrepNudge = true
    @AppStorage("notificationsEnabled") private var notificationsEnabled = true
    @State private var notificationStatus = "Checking…"
    @State private var liveActivityStatus = "Checking…"
    @State private var settingsMessage: String?

    var body: some View {
        NavigationStack {
            ZStack {
                AppPalette.canvas.ignoresSafeArea()
                ScrollView {
                    VStack(alignment: .leading, spacing: 22) {
                        HStack(spacing: 14) {
                            MascotView(expression: .relaxed, size: 78, showsCaption: false)
                            VStack(alignment: .leading, spacing: 4) {
                                Text("Make it yours")
                                    .font(.title2.bold())
                                    .foregroundStyle(AppPalette.ink)
                                Text("Set up the nudges that work for you.")
                                    .font(.subheadline)
                                    .foregroundStyle(AppPalette.muted)
                            }
                        }

                        SoftCard {
                            VStack(alignment: .leading, spacing: 18) {
                                Text("Reminders & notifications")
                                    .font(.headline)
                                    .foregroundStyle(AppPalette.ink)
                                Toggle("Notifications", isOn: $notificationsEnabled)
                                    .tint(AppPalette.blue)
                                Text(notificationStatus)
                                    .font(.caption)
                                    .foregroundStyle(AppPalette.muted)
                                Text("Lock Screen cards: \(liveActivityStatus)")
                                    .font(.caption)
                                    .foregroundStyle(AppPalette.muted)
                                Button("Open iPhone Settings") {
                                    guard let url = URL(string: UIApplication.openSettingsURLString) else { return }
                                    UIApplication.shared.open(url)
                                }
                                .font(.subheadline.weight(.semibold))
                                .foregroundStyle(AppPalette.blue)

                                Divider()
                                Text("Defaults for new reminders")
                                    .font(.subheadline.weight(.semibold))
                                    .foregroundStyle(AppPalette.ink)
                                reminderPicker("First reminder", selection: $defaultFirstMinutes)
                                reminderPicker("Second reminder", selection: $defaultSecondMinutes)
                                Toggle("Helpful prep nudge", isOn: $defaultPrepNudge)
                                    .tint(AppPalette.blue)

                                Divider()
                                Text("Account")
                                    .font(.headline)
                                    .foregroundStyle(AppPalette.ink)
                                Text("Sign in and sync are coming soon. Your reminders are saved on this device for now.")
                                    .font(.subheadline)
                                    .foregroundStyle(AppPalette.muted)
                                Label("Login coming soon", systemImage: "person.crop.circle")
                                    .font(.subheadline.weight(.semibold))
                                    .foregroundStyle(AppPalette.blue)
                            }
                            .foregroundStyle(AppPalette.ink)
                        }
                    }
                    .padding(20)
                }
            }
            .navigationTitle("Settings")
            .alert("Heads Up", isPresented: Binding(get: { settingsMessage != nil }, set: { if !$0 { settingsMessage = nil } })) {
                Button("OK") { settingsMessage = nil }
            } message: { Text(settingsMessage ?? "") }
        }
        .task { await refreshNotificationStatus() }
        .onChange(of: scenePhase) { _, phase in
            if phase == .active { Task { await refreshNotificationStatus() } }
        }
        .onAppear {
            let defaults = UserDefaults.standard
            if defaults.object(forKey: "defaultFirstReminderMinutes") == nil,
               let old = defaults.object(forKey: "defaultReminderLeadDays") as? Int {
                defaultFirstMinutes = ReminderTiming.closestChoice(to: old * 1_440)
            }
            if defaults.object(forKey: "defaultSecondReminderMinutes") == nil,
               let old = defaults.object(forKey: "defaultSecondReminderLeadDays") as? Int {
                defaultSecondMinutes = ReminderTiming.closestChoice(to: old * 1_440)
            }
        }
        .onChange(of: notificationsEnabled) { _, enabled in
            Task { @MainActor in await updateNotifications(enabled: enabled) }
        }
    }

    private func reminderPicker(_ title: String, selection: Binding<Int>) -> some View {
        HStack {
            Text(title).font(.subheadline).foregroundStyle(AppPalette.ink)
            Spacer()
            Picker(title, selection: selection) {
                ForEach(ReminderTiming.allCases, id: \.rawValue) { timing in
                    Text(timing.title).tag(timing.rawValue)
                }
            }
            .labelsHidden()
            .pickerStyle(.menu)
            .tint(AppPalette.blue)
        }
    }

    private func updateNotifications(enabled: Bool) async {
        if enabled {
            guard await NotificationManager.shared.requestAuthorizationIfNeeded() else {
                notificationsEnabled = false
                settingsMessage = "Allow notifications in iPhone Settings, then turn this switch on again."
                await refreshNotificationStatus()
                return
            }
            var failedCount = 0
            for task in tasks where !task.isComplete {
                let result = await ReminderCoordinator.shared.schedule(for: TaskSnapshot(task: task))
                if case .failed = result { failedCount += 1 }
            }
            if failedCount > 0 {
                settingsMessage = "Some reminders could not be scheduled. Try editing and saving those tasks again."
            }
        } else {
            for task in tasks { NotificationManager.shared.cancel(for: task) }
        }
        await refreshNotificationStatus()
    }

    private func refreshNotificationStatus() async {
        liveActivityStatus = ActivityAuthorizationInfo().areActivitiesEnabled ? "Allowed" : "Off in iPhone Settings"
        guard notificationsEnabled else {
            notificationStatus = "Paused in the app"
            return
        }
        let status = await UNUserNotificationCenter.current().notificationSettings().authorizationStatus
        switch status {
        case .authorized, .provisional, .ephemeral: notificationStatus = "Notifications are on"
        case .denied: notificationStatus = "Blocked in iPhone Settings"
        case .notDetermined: notificationStatus = "Permission will be requested when you create a reminder"
        @unknown default: notificationStatus = "Notification status unavailable"
        }
    }
}
