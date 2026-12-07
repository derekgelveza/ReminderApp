import ActivityKit
import Foundation

@MainActor
final class LiveReminderManager {
    static let shared = LiveReminderManager()
    private let window: TimeInterval = 4 * 3_600
    private init() {}

    func sync(tasks: [TaskItem]) async {
        let now = Date.now
        let eligible = tasks.filter {
            !$0.isComplete && $0.liveActivityEnabled &&
            !UserDefaults.standard.bool(forKey: "liveReminderDeclined-\($0.id.uuidString)") &&
            $0.dueDate <= now.addingTimeInterval(window) &&
            $0.dueDate > now.addingTimeInterval(-window)
        }
        let byID = Dictionary(uniqueKeysWithValues: eligible.map { ($0.id.uuidString, $0) })

        for activity in Activity<ReminderActivityAttributes>.activities {
            guard let task = byID[activity.attributes.taskID] else {
                await activity.end(nil, dismissalPolicy: .immediate)
                continue
            }
            let state = contentState(for: task)
            if activity.content.state != state {
                await activity.update(ActivityContent(state: state, staleDate: task.dueDate.addingTimeInterval(window)))
            }
        }

        guard ActivityAuthorizationInfo().areActivitiesEnabled else { return }
        let activeIDs = Set(Activity<ReminderActivityAttributes>.activities.map(\.attributes.taskID))
        for task in eligible where !activeIDs.contains(task.id.uuidString) {
            do {
                let attributes = ReminderActivityAttributes(taskID: task.id.uuidString)
                let content = ActivityContent(state: contentState(for: task), staleDate: task.dueDate.addingTimeInterval(window))
                _ = try Activity.request(attributes: attributes, content: content, pushType: nil)
            } catch {
                NSLog("Could not start reminder Live Activity: %@", error.localizedDescription)
            }
        }
    }

    private func contentState(for task: TaskItem) -> ReminderActivityAttributes.ContentState {
        ReminderActivityAttributes.ContentState(
            title: task.title,
            dueDate: task.dueDate,
            categoryColorHex: CategoryCatalog.category(for: task.categoryID).colorHex
        )
    }
}
