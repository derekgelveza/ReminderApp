import Foundation
import UserNotifications
import SwiftData

final class NotificationManager: NSObject, UNUserNotificationCenterDelegate {
    static let shared = NotificationManager()
    private let center = UNUserNotificationCenter.current()
    private override init() { super.init() }

    func configureDelegate() {
        center.delegate = self
        let show = UNNotificationAction(identifier: "SHOW_LIVE_REMINDER", title: "Show on Lock Screen", options: [.foreground])
        let decline = UNNotificationAction(identifier: "DECLINE_LIVE_REMINDER", title: "Not now", options: [])
        center.setNotificationCategories([
            UNNotificationCategory(identifier: "LIVE_REMINDER_INVITE", actions: [show, decline], intentIdentifiers: [], options: [])
        ])
    }

    func requestAuthorizationIfNeeded() async -> Bool {
        do {
            let settings = await center.notificationSettings()
            switch settings.authorizationStatus {
            case .authorized, .provisional, .ephemeral: return true
            case .denied: return false
            case .notDetermined: return try await center.requestAuthorization(options: [.alert, .sound, .badge])
            @unknown default: return false
            }
        } catch { return false }
    }

    func schedule(plan: SmartReminderPlan) async throws -> ReminderScheduleResult {
        let baseID = plan.taskID.uuidString
        cancel(id: plan.taskID)
        var usesSystemAlarm = false
        if plan.alarmEnabled {
            if #available(iOS 26.0, *) {
                try await DueAlarmManager.schedule(id: plan.taskID, title: plan.taskTitle, dueDate: plan.dueDate)
                usesSystemAlarm = true
            }
        }
        guard UserDefaults.standard.object(forKey: "notificationsEnabled") as? Bool ?? true else { return .disabledInApp }
        guard await requestAuthorizationIfNeeded() else { return .permissionDenied }
        do {
            for offset in Set(plan.reminderOffsetsMinutes) where offset >= 0 {
                if offset == 0 && plan.alarmEnabled { continue }
                guard let date = ReminderTiming.fireDate(for: offset, before: plan.dueDate) else { continue }
                try await addNotification(id: "reminder-\(baseID)-\(offset)", title: offset == 0 ? plan.taskTitle : "Heads up", body: offset == 0 ? "It’s time for this task." : plan.message, date: date)
            }
            if plan.alarmEnabled && !usesSystemAlarm {
                try await addNotification(
                    id: "alarm-fallback-\(baseID)", title: plan.taskTitle,
                    body: "It’s time for this task.", date: plan.dueDate,
                    isTimeSensitive: true
                )
            }
            if let prepLeadDays = plan.prepLeadDays, let prepMessage = plan.prepMessage {
                let prepDate = Calendar.current.date(byAdding: .day, value: -prepLeadDays, to: plan.dueDate) ?? plan.dueDate
                try await addNotification(id: "prep-\(baseID)", title: "A little prep for \(plan.taskTitle)", body: prepMessage, date: prepDate)
            }
            if plan.liveActivityEnabled, plan.dueDate.timeIntervalSinceNow > 8 * 3_600 {
                let invitation = plan.dueDate.addingTimeInterval(-8 * 3_600)
                try await addNotification(
                    id: "live-invite-\(baseID)", title: "Keep this in view",
                    body: "Open Heads Up to show \(plan.taskTitle) on your Lock Screen until it’s due.",
                    date: invitation, categoryIdentifier: "LIVE_REMINDER_INVITE", taskID: baseID
                )
            }
        } catch {
            cancel(id: plan.taskID)
            throw error
        }
        return .scheduled
    }

    func cancel(for task: TaskItem) { cancel(id: task.id) }
    func cancel(id: UUID) {
        let baseID = id.uuidString
        let ids = [baseID, "due-\(baseID)", "first-\(baseID)", "second-\(baseID)", "prep-\(baseID)", "live-invite-\(baseID)", "alarm-fallback-\(baseID)"]
            + (ReminderTiming.allCases.map(\.rawValue) + [4_320]).map { "reminder-\(baseID)-\($0)" }
        center.removePendingNotificationRequests(withIdentifiers: ids)
        DueAlarmManager.cancel(id: id)
    }

    private func addNotification(id: String, title: String, body: String, date: Date, categoryIdentifier: String? = nil, taskID: String? = nil, isTimeSensitive: Bool = false) async throws {
        guard date > .now else { return }
        let components = Calendar.current.dateComponents([.year, .month, .day, .hour, .minute], from: date)
        let content = UNMutableNotificationContent()
        content.title = title
        content.body = body
        content.sound = .default
        if isTimeSensitive { content.interruptionLevel = .timeSensitive }
        if let categoryIdentifier { content.categoryIdentifier = categoryIdentifier }
        if let taskID { content.userInfo = ["taskID": taskID] }
        let request = UNNotificationRequest(identifier: id, content: content, trigger: UNCalendarNotificationTrigger(dateMatching: components, repeats: false))
        try await center.add(request)
    }

    func userNotificationCenter(_ center: UNUserNotificationCenter, willPresent notification: UNNotification) async -> UNNotificationPresentationOptions { [.banner, .sound] }

    func userNotificationCenter(_ center: UNUserNotificationCenter, didReceive response: UNNotificationResponse) async {
        guard let taskID = response.notification.request.content.userInfo["taskID"] as? String else { return }
        if response.actionIdentifier == "DECLINE_LIVE_REMINDER" {
            UserDefaults.standard.set(true, forKey: "liveReminderDeclined-\(taskID)")
        } else if response.actionIdentifier == "SHOW_LIVE_REMINDER" {
            UserDefaults.standard.removeObject(forKey: "liveReminderDeclined-\(taskID)")
        }
        NotificationCenter.default.post(name: .liveReminderChoiceChanged, object: nil)
    }
}

extension Notification.Name {
    static let liveReminderChoiceChanged = Notification.Name("liveReminderChoiceChanged")
}

final class ReminderCoordinator {
    static let shared = ReminderCoordinator()
    private let smartReminderService: SmartReminderService

    init(smartReminderService: SmartReminderService = MockSmartReminderService()) {
        self.smartReminderService = smartReminderService
    }

    func preview(for snapshot: TaskSnapshot) async throws -> SmartReminderPlan {
        try await smartReminderService.makePlan(for: snapshot)
    }

    func schedule(for snapshot: TaskSnapshot) async -> ReminderScheduleResult {
        do {
            let plan = try await smartReminderService.makePlan(for: snapshot)
            return try await NotificationManager.shared.schedule(plan: plan)
        } catch {
            return .failed(error.localizedDescription)
        }
    }

    func schedule(plan: SmartReminderPlan) async -> ReminderScheduleResult {
        do { return try await NotificationManager.shared.schedule(plan: plan) }
        catch { return .failed(error.localizedDescription) }
    }

    func complete(_ task: TaskItem, in context: ModelContext) async throws -> ReminderScheduleResult? {
        if let nextDate = task.recurrence.nextDate(after: task.dueDate) {
            task.dueDate = nextDate
            task.isComplete = false
            UserDefaults.standard.removeObject(forKey: "liveReminderDeclined-\(task.id.uuidString)")
            try context.save()
            return await schedule(for: TaskSnapshot(task: task))
        }
        task.isComplete = true
        try context.save()
        NotificationManager.shared.cancel(for: task)
        return nil
    }

    func moveOneDayLater(_ task: TaskItem, in context: ModelContext) async throws -> ReminderScheduleResult {
        let startingDate = max(task.dueDate, .now)
        guard let newDate = Calendar.current.date(byAdding: .day, value: 1, to: startingDate) else { return .failed("Couldn’t calculate a new due date.") }
        task.dueDate = newDate
        try context.save()
        return await schedule(for: TaskSnapshot(task: task))
    }
}

enum ReminderScheduleResult {
    case scheduled, permissionDenied, disabledInApp, failed(String)
}
