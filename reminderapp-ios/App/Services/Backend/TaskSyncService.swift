import Foundation
import SwiftData

/// Keeps this phone's reminders, custom categories and tutorials in step with the server.
///
/// - The phone stays the place the user works: everything is saved locally first and works
///   offline. The server copy is the backup and what other devices restore from.
/// - Change detection needs no hooks in the editors: after each sync the service remembers a
///   fingerprint of every task it sent or received. A task whose fingerprint differs has
///   been edited; a remembered task that no longer exists was deleted on this phone.
/// - Conflicts: last edit wins per task (the server compares edit times); deletions win over
///   older edits.
/// - The sample reminders seeded on first launch are never uploaded unless the user edits them.
/// - When the server reports a tutorial as ready, this phone downloads it into SavedTutorial.
///   While any of this phone's tutorials are still generating, it checks again every few seconds.
final class TaskSyncService {
    static let shared = TaskSyncService()

    private let api: BackendAPIClient
    private var container: ModelContainer?
    private var isSyncing = false
    private var rerunRequested = false
    private var debounceTask: Task<Void, Never>?
    private var pendingPolls = 0
    /// Tasks whose tutorial the server is still generating; polled until they finish.
    private var generatingTutorials: Set<UUID> = []
    private(set) var lastSyncedAt: Date?
    private(set) var lastError: String?

    private static let batchSize = 200
    private static let maxPendingPolls = 60
    private let iso = ISO8601DateFormatter()

    init(api: BackendAPIClient = .shared) {
        self.api = api
    }

    func configure(container: ModelContainer) {
        self.container = container
    }

    // MARK: Entry points

    /// Call after anything may have changed. Waits a moment so a burst of edits becomes one sync.
    func syncSoon(delay: Double = 1.5) {
        debounceTask?.cancel()
        debounceTask = Task {
            try? await Task.sleep(nanoseconds: UInt64(delay * 1_000_000_000))
            if Task.isCancelled { return }
            await self.syncNow()
        }
    }

    func syncNow() async {
        guard api.isConfigured, api.isSignedIn, let container else { return }
        if isSyncing { rerunRequested = true; return }
        isSyncing = true
        defer { isSyncing = false }
        repeat {
            rerunRequested = false
            do {
                try await runSync(context: container.mainContext)
                lastSyncedAt = .now
                lastError = nil
            } catch BackendError.signedOut {
                lastError = nil
                return
            } catch {
                lastError = error.localizedDescription
                return
            }
        } while rerunRequested
    }

    /// Forget sync state for the signed-in account. With `removeLocalData`, also removes this
    /// account's reminders, categories and tutorials from the phone.
    func resetAfterSignOut(removeLocalData: Bool) {
        let defaults = UserDefaults.standard
        if let user = defaults.string(forKey: Keys.userID) {
            if removeLocalData, let context = container?.mainContext {
                let known = Set(fingerprints(user: user).keys)
                for task in (try? context.fetch(FetchDescriptor<TaskItem>())) ?? [] where known.contains(task.id.uuidString) {
                    NotificationManager.shared.cancel(for: task)
                    context.delete(task)
                }
                let knownCategories = Set(categoryFingerprints(user: user).keys)
                for category in (try? context.fetch(FetchDescriptor<UserCategory>())) ?? [] where knownCategories.contains(category.id) {
                    context.delete(category)
                }
                for tutorial in (try? context.fetch(FetchDescriptor<SavedTutorial>())) ?? [] {
                    context.delete(tutorial)
                }
                try? context.save()
            }
            for key in [Keys.cursor(user), Keys.fingerprints(user), Keys.categoryFingerprints(user)] {
                defaults.removeObject(forKey: key)
            }
        }
        defaults.removeObject(forKey: Keys.userID)
        pendingPolls = 0
        generatingTutorials = []
    }

    /// Call right after a successful sign-in so the first sync restores this account's data.
    func didSignIn() async {
        if let me = try? await api.me() {
            UserDefaults.standard.set(me.id, forKey: Keys.userID)
        }
        await syncNow()
    }

    // MARK: Seeds

    /// Remember the sample reminders so they are not uploaded unless the user changes them.
    static func rememberSeeds(_ tasks: [TaskItem]) {
        var seeds: [String: String] = [:]
        for task in tasks { seeds[task.id.uuidString] = fingerprint(task) }
        UserDefaults.standard.set(seeds, forKey: Keys.seeds)
    }

    // MARK: The sync itself

    private func runSync(context: ModelContext) async throws {
        let user = try await userID()
        var taskPrints = fingerprints(user: user)
        var categoryPrints = categoryFingerprints(user: user)
        let seeds = UserDefaults.standard.dictionary(forKey: Keys.seeds) as? [String: String] ?? [:]
        var cursor = UserDefaults.standard.string(forKey: Keys.cursor(user))

        let localTasks = try context.fetch(FetchDescriptor<TaskItem>())
        let localCategories = try context.fetch(FetchDescriptor<UserCategory>())

        // What changed on this phone since the last sync.
        var changedTasks: [(id: String, print: String, dto: SyncTaskDTO)] = []
        for task in localTasks {
            let id = task.id.uuidString
            let print = Self.fingerprint(task)
            if taskPrints[id] == print { continue }
            if taskPrints[id] == nil, seeds[id] == print { continue } // untouched sample reminder
            guard let dto = dto(for: task) else { continue } // nothing the server can store (blank title)
            changedTasks.append((id, print, dto))
        }
        let localIDs = Set(localTasks.map { $0.id.uuidString })
        let deletedTaskIDs = taskPrints.keys.filter { !localIDs.contains($0) }.compactMap(UUID.init(uuidString:))

        var changedCategories: [(id: String, print: String, dto: SyncCategoryDTO)] = []
        for category in localCategories where category.id.hasPrefix("custom-") {
            let print = category.name
            if categoryPrints[category.id] == print { continue }
            changedCategories.append((category.id, print, SyncCategoryDTO(id: category.id, name: String(category.name.prefix(50)), updatedAt: iso.string(from: .now))))
        }
        let localCategoryIDs = Set(localCategories.map(\.id))
        let deletedCategoryIDs = categoryPrints.keys.filter { !localCategoryIDs.contains($0) }

        // Send in batches; the first batch also carries deletions and categories.
        var batches: [[(id: String, print: String, dto: SyncTaskDTO)]] = stride(from: 0, to: changedTasks.count, by: Self.batchSize)
            .map { Array(changedTasks[$0..<min($0 + Self.batchSize, changedTasks.count)]) }
        if batches.isEmpty { batches = [[]] }

        for (index, batch) in batches.enumerated() {
            let first = index == 0
            let body = SyncRequestBody(
                cursor: cursor,
                tasks: batch.map(\.dto),
                deletedTaskIds: first ? Array(deletedTaskIDs.prefix(300)) : [],
                categories: first ? changedCategories.map(\.dto) : [],
                deletedCategoryIds: first ? Array(deletedCategoryIDs.prefix(100)) : [])
            let response = try await api.sync(body)

            // Record what the server now has from this phone (unless edited again meanwhile).
            let current = Dictionary((try? context.fetch(FetchDescriptor<TaskItem>()))?.map { ($0.id.uuidString, Self.fingerprint($0)) } ?? [], uniquingKeysWith: { a, _ in a })
            for sent in batch where current[sent.id] == sent.print { taskPrints[sent.id] = sent.print }
            if first {
                for id in deletedTaskIDs.prefix(300) { taskPrints[id.uuidString] = nil }
                for sent in changedCategories { categoryPrints[sent.id] = sent.print }
                for id in deletedCategoryIDs.prefix(100) { categoryPrints[id] = nil }
            }

            // Apply what changed on the server (other devices, or this phone's edits that lost a conflict).
            applyCategories(response, context: context, prints: &categoryPrints)
            await applyTasks(response, context: context, prints: &taskPrints)
            try await applyTutorials(response, context: context)

            try context.save()
            cursor = response.cursor
            save(user: user, cursor: cursor, taskPrints: taskPrints, categoryPrints: categoryPrints)
        }

        // A tutorial is still generating on the GPU: ask for its state directly, then look again shortly.
        let stillLocal = Set(((try? context.fetch(FetchDescriptor<TaskItem>())) ?? []).map(\.id))
        generatingTutorials = generatingTutorials.intersection(stillLocal)
        for taskID in generatingTutorials {
            if let dto = try? await api.tutorial(taskID: taskID), dto.status != "pending" {
                store(dto, taskID: taskID, context: context)
                generatingTutorials.remove(taskID)
            }
        }
        try? context.save()
        if !generatingTutorials.isEmpty, pendingPolls < Self.maxPendingPolls {
            pendingPolls += 1
            syncSoon(delay: 3)
        } else {
            pendingPolls = 0
        }
    }

    private func applyCategories(_ response: SyncResponseDTO, context: ModelContext, prints: inout [String: String]) {
        let existing = (try? context.fetch(FetchDescriptor<UserCategory>())) ?? []
        for dto in response.categories {
            if let local = existing.first(where: { $0.id == dto.id }) {
                if local.name != dto.name { local.name = dto.name }
            } else {
                let category = UserCategory(name: dto.name)
                category.id = dto.id
                context.insert(category)
            }
            prints[dto.id] = dto.name
        }
        for id in response.deletedCategoryIds {
            if let local = existing.first(where: { $0.id == id }) { context.delete(local) }
            prints[id] = nil
        }
    }

    private func applyTasks(_ response: SyncResponseDTO, context: ModelContext, prints: inout [String: String]) async {
        let existing = (try? context.fetch(FetchDescriptor<TaskItem>())) ?? []
        var byID: [String: TaskItem] = [:]
        for task in existing { byID[task.id.uuidString] = task }

        for dto in response.tasks {
            let id = dto.id.uuidString
            if let local = byID[id] {
                // Changed on this phone and not yet accepted by the server (edited mid-request):
                // keep the local edit; it goes up on the next sync.
                if let known = prints[id], known != Self.fingerprint(local) { continue }
                apply(dto, to: local)
                prints[id] = Self.fingerprint(local)
                await reschedule(local)
            } else {
                guard let due = iso.date(from: dto.dueDate) else { continue }
                let task = TaskItem(id: dto.id, title: dto.title, categoryID: dto.categoryId, dueDate: due,
                                    reminderOffsetsMinutes: dto.reminderOffsetsMinutes, prepItems: dto.prepItems,
                                    completionMode: CompletionMode(rawValue: dto.completionMode) ?? .diy,
                                    recurrence: RecurrenceRule(rawValue: dto.recurrence) ?? .never,
                                    prepReminderEnabled: dto.prepReminderEnabled,
                                    priority: TaskPriority(rawValue: dto.priority) ?? .medium,
                                    alarmEnabled: dto.alarmEnabled, liveActivityEnabled: dto.liveActivityEnabled,
                                    isComplete: dto.completed,
                                    createdAt: dto.createdAt.flatMap { iso.date(from: $0) } ?? .now)
                context.insert(task)
                prints[id] = Self.fingerprint(task)
                await reschedule(task)
            }
        }
        for id in response.deletedTaskIds {
            if let local = byID[id.uuidString] {
                NotificationManager.shared.cancel(for: local)
                context.delete(local)
            }
            removeSavedTutorial(taskID: id, context: context)
            prints[id.uuidString] = nil
        }
    }

    /// Downloads tutorials the server says are ready and this phone doesn't have yet, and
    /// notes the ones still being generated.
    private func applyTutorials(_ response: SyncResponseDTO, context: ModelContext) async throws {
        let localTaskIDs = Set(((try? context.fetch(FetchDescriptor<TaskItem>())) ?? []).map(\.id))
        for state in response.tutorials {
            guard let taskID = UUID(uuidString: state.taskId), localTaskIDs.contains(taskID) else { continue }
            switch state.status {
            case "pending":
                generatingTutorials.insert(taskID)
            case "ready", "failed":
                generatingTutorials.remove(taskID)
                let saved = savedTutorial(taskID: taskID, context: context)
                if saved?.serverUpdatedAt == state.updatedAt, saved?.status == state.status { continue }
                if let dto = try await api.tutorial(taskID: taskID) { store(dto, taskID: taskID, context: context) }
            default:
                continue
            }
        }
    }

    /// Saves or updates this phone's copy of a tutorial.
    func store(_ dto: TutorialDTO, taskID: UUID, context: ModelContext) {
        if let saved = savedTutorial(taskID: taskID, context: context) {
            saved.update(from: dto)
        } else {
            let record = SavedTutorial(taskID: taskID)
            record.update(from: dto)
            context.insert(record)
        }
    }

    /// The phone's saved tutorial for a task, if any.
    func localTutorial(taskID: UUID) -> SavedTutorial? {
        guard let context = container?.mainContext else { return nil }
        return savedTutorial(taskID: taskID, context: context)
    }

    /// Saves a tutorial fetched outside a sync (e.g. while the detail screen waits for it).
    func save(_ dto: TutorialDTO, taskID: UUID) {
        guard let context = container?.mainContext else { return }
        store(dto, taskID: taskID, context: context)
        try? context.save()
        if dto.status == "pending" {
            generatingTutorials.insert(taskID)
        } else {
            generatingTutorials.remove(taskID)
        }
    }

    // MARK: Helpers

    private func apply(_ dto: SyncTaskDTO, to task: TaskItem) {
        task.title = dto.title
        task.categoryID = dto.categoryId
        if let due = iso.date(from: dto.dueDate) { task.dueDate = due }
        task.reminderOffsetsMinutes = dto.reminderOffsetsMinutes
        task.prepItems = dto.prepItems
        task.completionMode = CompletionMode(rawValue: dto.completionMode) ?? .diy
        task.recurrence = RecurrenceRule(rawValue: dto.recurrence) ?? .never
        task.priority = TaskPriority(rawValue: dto.priority) ?? .medium
        task.prepReminderEnabled = dto.prepReminderEnabled
        task.alarmEnabled = dto.alarmEnabled
        task.liveActivityEnabled = dto.liveActivityEnabled
        task.isComplete = dto.completed
    }

    private func reschedule(_ task: TaskItem) async {
        if task.isComplete {
            NotificationManager.shared.cancel(for: task)
        } else {
            _ = await ReminderCoordinator.shared.schedule(for: TaskSnapshot(task: task))
        }
    }

    private static let builtInCategories: Set<String> = ["cars", "house", "yard", "personal", "general", "health", "pets", "work", "finance"]

    /// The server copy of a task, cleaned so one odd field can't make the server reject the whole batch.
    private func dto(for task: TaskItem) -> SyncTaskDTO? {
        let title = task.title.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !title.isEmpty else { return nil }
        let category = Self.builtInCategories.contains(task.categoryID)
            || (task.categoryID.hasPrefix("custom-") && UUID(uuidString: String(task.categoryID.dropFirst(7))) != nil)
            ? task.categoryID : "general"
        let prep = task.prepItems.map { $0.trimmingCharacters(in: .whitespacesAndNewlines) }.filter { !$0.isEmpty }
        return SyncTaskDTO(id: task.id, title: String(title.prefix(200)), categoryId: category,
                    dueDate: iso.string(from: task.dueDate),
                    reminderOffsetsMinutes: Array(task.reminderOffsetsMinutes.map { min(max($0, -1), 525_600) }.prefix(10)),
                    prepItems: Array(prep.prefix(30)).map { String($0.prefix(100)) },
                    completionMode: task.completionMode.rawValue, recurrence: task.recurrence.rawValue,
                    priority: task.priority.rawValue, prepReminderEnabled: task.shouldSendPrepReminder,
                    alarmEnabled: task.alarmEnabled, liveActivityEnabled: task.liveActivityEnabled,
                    completed: task.isComplete, createdAt: iso.string(from: task.createdAt),
                    updatedAt: iso.string(from: .now))
    }

    /// Every synced field, so any edit changes the fingerprint.
    static func fingerprint(_ task: TaskItem) -> String {
        [task.title, task.categoryID, String(Int(task.dueDate.timeIntervalSince1970)),
         task.reminderOffsetsMinutes.map(String.init).joined(separator: ","),
         task.prepItems.joined(separator: "\u{1F}"), task.completionMode.rawValue, task.recurrence.rawValue,
         task.priority.rawValue, String(task.shouldSendPrepReminder), String(task.alarmEnabled),
         String(task.liveActivityEnabled), String(task.isComplete)].joined(separator: "|")
    }

    private func savedTutorial(taskID: UUID, context: ModelContext) -> SavedTutorial? {
        let descriptor = FetchDescriptor<SavedTutorial>(predicate: #Predicate { $0.taskID == taskID })
        return try? context.fetch(descriptor).first
    }

    private func removeSavedTutorial(taskID: UUID, context: ModelContext) {
        if let saved = savedTutorial(taskID: taskID, context: context) { context.delete(saved) }
    }

    private func userID() async throws -> String {
        if let cached = UserDefaults.standard.string(forKey: Keys.userID) { return cached }
        let me = try await api.me()
        UserDefaults.standard.set(me.id, forKey: Keys.userID)
        return me.id
    }

    private func fingerprints(user: String) -> [String: String] {
        UserDefaults.standard.dictionary(forKey: Keys.fingerprints(user)) as? [String: String] ?? [:]
    }

    private func categoryFingerprints(user: String) -> [String: String] {
        UserDefaults.standard.dictionary(forKey: Keys.categoryFingerprints(user)) as? [String: String] ?? [:]
    }

    private func save(user: String, cursor: String?, taskPrints: [String: String], categoryPrints: [String: String]) {
        let defaults = UserDefaults.standard
        defaults.set(cursor, forKey: Keys.cursor(user))
        defaults.set(taskPrints, forKey: Keys.fingerprints(user))
        defaults.set(categoryPrints, forKey: Keys.categoryFingerprints(user))
    }

    private enum Keys {
        static let userID = "sync.userID"
        static let seeds = "sync.seedFingerprints"
        static func cursor(_ user: String) -> String { "sync.cursor.\(user)" }
        static func fingerprints(_ user: String) -> String { "sync.taskFingerprints.\(user)" }
        static func categoryFingerprints(_ user: String) -> String { "sync.categoryFingerprints.\(user)" }
    }
}
