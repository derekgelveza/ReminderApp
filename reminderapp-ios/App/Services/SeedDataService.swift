import Foundation
import SwiftData

enum SeedDataService {
    static func seedIfNeeded(in context: ModelContext) {
        guard (try? context.fetchCount(FetchDescriptor<TaskItem>())) == 0 else { return }
        let calendar = Calendar.current
        let oil = CategoryCatalog.cars.templates[0]
        let air = CategoryCatalog.cars.templates[1]
        let seeds = [
            TaskItem(title: oil.title, categoryID: oil.categoryID, dueDate: calendar.date(byAdding: .day, value: 14, to: .now)!, reminderOffsetsMinutes: [10_080, 0], prepItems: oil.prepItems, completionMode: .diy),
            TaskItem(title: air.title, categoryID: air.categoryID, dueDate: calendar.date(byAdding: .day, value: 30, to: .now)!, reminderOffsetsMinutes: [2_880, 0], prepItems: air.prepItems, completionMode: .diy),
            TaskItem(title: "Schedule a vet visit", categoryID: CategoryCatalog.personal.id, dueDate: calendar.date(byAdding: .day, value: 21, to: .now)!, reminderOffsetsMinutes: [10_080, 0], prepItems: ["Pet records"], completionMode: .professional)
        ]
        for seed in seeds { context.insert(seed) }
        try? context.save()
        // Sample reminders aren't uploaded to the user's account unless they edit them.
        TaskSyncService.rememberSeeds(seeds)
    }
}
