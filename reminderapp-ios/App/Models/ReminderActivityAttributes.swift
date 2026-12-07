import ActivityKit
import Foundation

struct ReminderActivityAttributes: ActivityAttributes {
    struct ContentState: Codable, Hashable {
        var title: String
        var dueDate: Date
        var categoryColorHex: String
    }

    let taskID: String
}
