import Foundation
import WidgetKit

struct WidgetTask: Codable, Equatable {
    let id: UUID
    let title: String
    let dueDate: Date
    let priority: String
}

enum WidgetSnapshotWriter {
    static let suiteName = "group.cse310.ReminderApp"
    static let key = "upcomingWidgetTasks"

    static func update(_ tasks: [WidgetTask]) {
        guard let defaults = UserDefaults(suiteName: suiteName),
              let data = try? JSONEncoder().encode(tasks.sorted { $0.dueDate < $1.dueDate }) else { return }
        defaults.set(data, forKey: key)
        WidgetCenter.shared.reloadTimelines(ofKind: "HeadsUpUpcoming")
    }
}
