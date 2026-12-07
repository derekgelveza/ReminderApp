import Foundation
import Observation

@Observable
final class TaskEditorViewModel {
    struct ReminderChoice: Identifiable {
        let id = UUID()
        var offsetMinutes: Int
    }
    var title = ""
    var categoryID = CategoryCatalog.general.id
    var dueDate: Date
    var reminderChoices: [ReminderChoice]
    var prepItems: [String] = []
    var completionMode: CompletionMode = .diy
    var recurrence: RecurrenceRule = .never
    var prepReminderEnabled: Bool
    var priority: TaskPriority = .medium
    var alarmEnabled = false
    var liveActivityEnabled = false
    var newPrepItem = ""
    var categoryWasChosen = false
    var modeWasChosen = false

    init(initialDueDate: Date? = nil) {
        if let initialDueDate {
            let morning = Calendar.current.date(bySettingHour: 9, minute: 0, second: 0, of: initialDueDate) ?? initialDueDate
            dueDate = Calendar.current.isDateInToday(initialDueDate)
                ? max(morning, Date.now.addingTimeInterval(15 * 60))
                : morning
        } else {
            dueDate = Calendar.current.date(byAdding: .day, value: 7, to: .now) ?? .now
        }
        let first = UserDefaults.standard.object(forKey: "defaultFirstReminderMinutes") as? Int
            ?? (UserDefaults.standard.object(forKey: "defaultReminderLeadDays") as? Int ?? 3) * 1_440
        let second = UserDefaults.standard.object(forKey: "defaultSecondReminderMinutes") as? Int
            ?? (UserDefaults.standard.object(forKey: "defaultSecondReminderLeadDays") as? Int ?? 0) * 1_440
        reminderChoices = [ReminderChoice(offsetMinutes: ReminderTiming.closestChoice(to: first)), ReminderChoice(offsetMinutes: ReminderTiming.closestChoice(to: second))]
        prepReminderEnabled = UserDefaults.standard.object(forKey: "defaultPrepReminderEnabled") as? Bool ?? true
    }

    var isValid: Bool { !title.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty && dueDate > .now }

    func addPrepItem() {
        let item = newPrepItem.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !item.isEmpty else { return }
        guard !prepItems.contains(where: { $0.localizedCaseInsensitiveCompare(item) == .orderedSame }) else {
            newPrepItem = ""
            return
        }
        prepItems.append(item)
        newPrepItem = ""
    }

    func load(_ task: TaskItem) {
        title = task.title
        categoryID = task.categoryID
        categoryWasChosen = true
        dueDate = task.dueDate
        reminderChoices = task.reminderOffsetsMinutes.map { ReminderChoice(offsetMinutes: ReminderTiming.closestChoice(to: $0)) }
        while reminderChoices.count < 2 { reminderChoices.append(ReminderChoice(offsetMinutes: -1)) }
        prepItems = task.prepItems
        completionMode = task.completionMode
        modeWasChosen = true
        recurrence = task.recurrence
        prepReminderEnabled = task.shouldSendPrepReminder
        priority = task.priority
        alarmEnabled = task.alarmEnabled
        liveActivityEnabled = task.liveActivityEnabled
    }

    func inferDetailsIfNeeded() {
        if !categoryWasChosen { categoryID = CategoryCatalog.suggestedCategoryID(for: title) }
        if !modeWasChosen {
            let value = title.lowercased()
            if value.contains("book ") || value.contains("schedule ") || value.contains("appointment") {
                completionMode = .professional
            }
        }
    }

    func apply(to task: TaskItem, prepItems: [String]) {
        task.title = title.trimmingCharacters(in: .whitespacesAndNewlines)
        task.categoryID = categoryID
        task.dueDate = dueDate
        task.reminderOffsetsMinutes = reminderChoices.map(\.offsetMinutes)
        task.prepItems = prepItems
        task.completionMode = completionMode
        task.recurrence = recurrence
        task.prepReminderEnabled = prepReminderEnabled
        task.priority = priority
        task.alarmEnabled = alarmEnabled
        task.liveActivityEnabled = liveActivityEnabled
    }

    func snapshot(id: UUID) -> TaskSnapshot {
        TaskSnapshot(
            id: id,
            title: title.trimmingCharacters(in: .whitespacesAndNewlines),
            categoryID: categoryID,
            dueDate: dueDate,
            prepItems: prepItems,
            completionMode: completionMode,
            reminderOffsetsMinutes: reminderChoices.map(\.offsetMinutes),
            prepReminderEnabled: prepReminderEnabled,
            alarmEnabled: alarmEnabled,
            liveActivityEnabled: liveActivityEnabled
        )
    }
}
