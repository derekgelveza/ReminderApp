import Foundation
import SwiftData

@Model
final class TaskItem {
    @Attribute(.unique) var id: UUID
    var title: String
    var categoryID: String
    var dueDate: Date
    var reminderLeadDays: Int
    // Optional so existing stores retain their original lead reminder and due-day nudge.
    var secondReminderLeadDaysRaw: Int?
    // Optional for migration from the original day-based reminders.
    var reminderOffsetsMinutesRaw: [Int]?
    var prepItems: [String]
    // Optional so stores created before completion mode was added can migrate in place.
    var completionModeRaw: String?
    var recurrenceRaw: String?
    var prepReminderEnabled: Bool?
    // Optional to migrate reminders saved before priorities were introduced.
    var priorityRaw: String?
    // Optional fields preserve existing SwiftData stores.
    var alarmEnabledRaw: Bool?
    var liveActivityEnabledRaw: Bool?
    var isComplete: Bool
    var createdAt: Date

    init(id: UUID = UUID(), title: String, categoryID: String, dueDate: Date, reminderLeadDays: Int = 0, secondReminderLeadDays: Int = 0, reminderOffsetsMinutes: [Int]? = nil, prepItems: [String] = [], completionMode: CompletionMode = .diy, recurrence: RecurrenceRule = .never, prepReminderEnabled: Bool = true, priority: TaskPriority = .medium, alarmEnabled: Bool = false, liveActivityEnabled: Bool = false, isComplete: Bool = false, createdAt: Date = .now) {
        self.id = id
        self.title = title
        self.categoryID = categoryID
        self.dueDate = dueDate
        self.reminderLeadDays = reminderLeadDays
        self.secondReminderLeadDaysRaw = secondReminderLeadDays
        self.reminderOffsetsMinutesRaw = reminderOffsetsMinutes
        self.prepItems = prepItems
        self.completionModeRaw = completionMode.rawValue
        self.recurrenceRaw = recurrence.rawValue
        self.prepReminderEnabled = prepReminderEnabled
        self.priorityRaw = priority.rawValue
        self.alarmEnabledRaw = alarmEnabled
        self.liveActivityEnabledRaw = liveActivityEnabled
        self.isComplete = isComplete
        self.createdAt = createdAt
    }

    var completionMode: CompletionMode {
        get { completionModeRaw.flatMap(CompletionMode.init(rawValue:)) ?? .diy }
        set { completionModeRaw = newValue.rawValue }
    }

    var recurrence: RecurrenceRule {
        get { recurrenceRaw.flatMap(RecurrenceRule.init(rawValue:)) ?? .never }
        set { recurrenceRaw = newValue.rawValue }
    }

    var shouldSendPrepReminder: Bool { prepReminderEnabled ?? true }

    var secondReminderLeadDays: Int {
        get { secondReminderLeadDaysRaw ?? 0 }
        set { secondReminderLeadDaysRaw = newValue }
    }

    var reminderOffsetsMinutes: [Int] {
        get { reminderOffsetsMinutesRaw ?? [reminderLeadDays * 1_440, secondReminderLeadDays * 1_440] }
        set { reminderOffsetsMinutesRaw = newValue }
    }

    var priority: TaskPriority {
        get { priorityRaw.flatMap(TaskPriority.init(rawValue:)) ?? .medium }
        set { priorityRaw = newValue.rawValue }
    }

    var alarmEnabled: Bool {
        get { alarmEnabledRaw ?? false }
        set { alarmEnabledRaw = newValue }
    }

    var liveActivityEnabled: Bool {
        get { liveActivityEnabledRaw ?? false }
        set { liveActivityEnabledRaw = newValue }
    }
}

enum TaskPriority: String, CaseIterable, Sendable {
    case high, medium, low

    var title: String { rawValue.capitalized }
}

enum ReminderTiming: Int, CaseIterable, Sendable {
    case none = -1, atTime = 0, minutes5 = 5, minutes10 = 10, minutes15 = 15
    case minutes30 = 30, hour1 = 60, hours2 = 120, day1 = 1_440
    case days2 = 2_880, week1 = 10_080

    var title: String {
        switch self {
        case .none: "None"
        case .atTime: "At time of event"
        case .minutes5: "5 minutes before"
        case .minutes10: "10 minutes before"
        case .minutes15: "15 minutes before"
        case .minutes30: "30 minutes before"
        case .hour1: "1 hour before"
        case .hours2: "2 hours before"
        case .day1: "1 day before"
        case .days2: "2 days before"
        case .week1: "1 week before"
        }
    }

    static func fireDate(for offset: Int, before dueDate: Date) -> Date? {
        guard offset >= 0 else { return nil }
        if offset >= 1_440 && offset.isMultiple(of: 1_440) {
            return Calendar.current.date(byAdding: .day, value: -(offset / 1_440), to: dueDate)
        }
        return Calendar.current.date(byAdding: .minute, value: -offset, to: dueDate)
    }

    static func closestChoice(to offset: Int) -> Int {
        guard offset >= 0 else { return -1 }
        return allCases.filter { $0.rawValue >= 0 }
            .min { abs($0.rawValue - offset) < abs($1.rawValue - offset) }?.rawValue ?? 0
    }
}

enum RecurrenceRule: String, CaseIterable, Sendable {
    case never, daily, weekly, monthly, yearly

    var title: String {
        switch self {
        case .never: "Does not repeat"
        case .daily: "Every day"
        case .weekly: "Every week"
        case .monthly: "Every month"
        case .yearly: "Every year"
        }
    }

    func nextDate(after date: Date, now: Date = .now) -> Date? {
        guard self != .never else { return nil }
        let component: Calendar.Component
        switch self {
        case .never: return nil
        case .daily: component = .day
        case .weekly: component = .weekOfYear
        case .monthly: component = .month
        case .yearly: component = .year
        }
        var result = date
        repeat {
            guard let next = Calendar.current.date(byAdding: component, value: 1, to: result) else { return nil }
            result = next
        } while result <= now
        return result
    }
}

enum CompletionMode: String, CaseIterable, Codable, Sendable {
    case diy
    case professional

    var title: String { self == .diy ? "I'll do it" : "I'd like help" }
    var subtitle: String { self == .diy ? "Give me a prep checklist" : "Help me plan or book it" }
    var symbolName: String { self == .diy ? "wrench.and.screwdriver.fill" : "person.crop.circle.badge.checkmark" }
}

/// Immutable data passed across async service boundaries instead of the SwiftData model itself.
struct TaskSnapshot: Sendable {
    let id: UUID
    let title: String
    let categoryID: String
    let dueDate: Date
    let prepItems: [String]
    let completionMode: CompletionMode
    let reminderLeadDays: Int
    let secondReminderLeadDays: Int
    let reminderOffsetsMinutes: [Int]
    let prepReminderEnabled: Bool
    let alarmEnabled: Bool
    let liveActivityEnabled: Bool

    init(task: TaskItem) {
        id = task.id
        title = task.title
        categoryID = task.categoryID
        dueDate = task.dueDate
        prepItems = task.prepItems
        completionMode = task.completionMode
        reminderLeadDays = task.reminderLeadDays
        secondReminderLeadDays = task.secondReminderLeadDays
        reminderOffsetsMinutes = task.reminderOffsetsMinutes
        prepReminderEnabled = task.shouldSendPrepReminder
        alarmEnabled = task.alarmEnabled
        liveActivityEnabled = task.liveActivityEnabled
    }

    init(id: UUID = UUID(), title: String, categoryID: String, dueDate: Date, prepItems: [String], completionMode: CompletionMode, reminderOffsetsMinutes: [Int], prepReminderEnabled: Bool, alarmEnabled: Bool, liveActivityEnabled: Bool) {
        self.id = id
        self.title = title
        self.categoryID = categoryID
        self.dueDate = dueDate
        self.prepItems = prepItems
        self.completionMode = completionMode
        self.reminderLeadDays = max(0, (reminderOffsetsMinutes.first ?? 0) / 1_440)
        self.secondReminderLeadDays = max(0, (reminderOffsetsMinutes.dropFirst().first ?? 0) / 1_440)
        self.reminderOffsetsMinutes = reminderOffsetsMinutes
        self.prepReminderEnabled = prepReminderEnabled
        self.alarmEnabled = alarmEnabled
        self.liveActivityEnabled = liveActivityEnabled
    }
}
