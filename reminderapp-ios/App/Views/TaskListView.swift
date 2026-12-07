import SwiftUI
import SwiftData

struct TaskListView: View {
    @Environment(\.modelContext) private var modelContext
    @Query(sort: \TaskItem.dueDate) private var tasks: [TaskItem]
    @Query(sort: \UserCategory.name) private var customCategories: [UserCategory]
    @State private var selectedCategoryID: String?
    @State private var errorMessage: String?
    @State private var pendingCompletionIDs: Set<UUID> = []
    @State private var leavingTaskIDs: Set<UUID> = []
    @State private var completionJobs: [UUID: Task<Void, Never>] = [:]
    @State private var isCelebrating = false
    @State private var celebrationPulse = false
    @State private var celebrationJob: Task<Void, Never>?

    let onAdd: (Date?) -> Void

    private var visibleTasks: [TaskItem] {
        tasks.filter {
            !$0.isComplete && !leavingTaskIDs.contains($0.id) &&
            (selectedCategoryID == nil || $0.categoryID == selectedCategoryID)
        }
    }

    var body: some View {
        NavigationStack {
            ZStack {
                AppPalette.canvas.ignoresSafeArea()
                ScrollView {
                    VStack(alignment: .leading, spacing: 22) {
                        header
                        quickAdd
                        categoryStrip
                        HomeCalendarView(tasks: tasks) { onAdd($0) }
                        if visibleTasks.isEmpty { emptyState }
                        else {
                            ForEach(TaskPriority.allCases, id: \.self) { priority in
                                taskSection(priority, tasks: visibleTasks.filter { $0.priority == priority })
                            }
                        }
                    }
                    .padding(.horizontal, 20)
                    .padding(.bottom, 30)
                }
            }
            .overlay {
                if isCelebrating {
                    MascotView(expression: .completed, size: 190, showsCaption: false)
                    .scaleEffect(celebrationPulse ? 1.12 : 0.88)
                    .frame(maxWidth: .infinity, maxHeight: .infinity)
                    .transition(.opacity.combined(with: .scale(scale: 0.75)))
                    .allowsHitTesting(false)
                }
            }
            .toolbar(.hidden, for: .navigationBar)
            .alert("Heads Up", isPresented: Binding(get: { errorMessage != nil }, set: { if !$0 { errorMessage = nil } })) {
                Button("OK") { errorMessage = nil }
            } message: { Text(errorMessage ?? "") }
        }
    }

    private var header: some View {
        HStack(alignment: .top, spacing: 8) {
            VStack(alignment: .leading, spacing: 6) {
                Text(greeting).font(.subheadline.weight(.semibold)).foregroundStyle(AppPalette.blue)
                Text("Heads up,\nfuture you.")
                    .font(.system(size: 34, weight: .bold, design: .rounded))
                    .foregroundStyle(AppPalette.ink)
                    .lineSpacing(-3)
            }
            Spacer(minLength: 0)
            MascotView(expression: !tasks.isEmpty && visibleTasks.isEmpty && selectedCategoryID == nil ? .completed : .welcome, size: 102, showsCaption: false)
                .frame(width: 102, height: 105)
        }
        .padding(.top, 18)
    }

    private var quickAdd: some View {
        Button { onAdd(nil) } label: {
            HStack(spacing: 14) {
                Image(systemName: "plus")
                    .font(.title3.weight(.bold))
                    .foregroundStyle(AppPalette.ink)
                    .frame(width: 48, height: 48)
                    .background(AppPalette.blush, in: Circle())
                VStack(alignment: .leading, spacing: 3) {
                    Text("What needs doing?").font(.headline).foregroundStyle(.white)
                    Text("A task and a date—that’s all.").font(.subheadline).foregroundStyle(.white.opacity(0.85))
                }
                Spacer()
                Image(systemName: "arrow.up.right").foregroundStyle(AppPalette.blush)
            }
            .padding(16)
            .background(AppPalette.blue, in: RoundedRectangle(cornerRadius: 24, style: .continuous))
        }
        .buttonStyle(.plain)
    }

    private var categoryStrip: some View {
        VStack(alignment: .leading, spacing: 12) {
            SectionTitle("Your spaces")
            ScrollView(.horizontal, showsIndicators: false) {
                HStack(spacing: 10) {
                    categoryChip(nil, title: "All", symbol: "square.grid.2x2.fill", color: AppPalette.blue)
                    ForEach(CategoryCatalog.all + customCategories.map(\.definition)) { category in
                        categoryChip(category.id, title: category.name, symbol: category.symbolName, color: Color(hex: category.colorHex))
                    }
                }
            }
        }
    }

    private func categoryChip(_ id: String?, title: String, symbol: String, color: Color) -> some View {
        Button { selectedCategoryID = id } label: {
            VStack(spacing: 7) {
                Image(systemName: symbol)
                    .font(.headline.weight(.bold))
                    .foregroundStyle(color)
                    .frame(width: 54, height: 54)
                    .background(color.opacity(0.15), in: RoundedRectangle(cornerRadius: 15, style: .continuous))
                    .overlay(RoundedRectangle(cornerRadius: 15, style: .continuous).stroke(selectedCategoryID == id ? color : .clear, lineWidth: 2))
                Text(title).font(.caption.weight(.semibold)).foregroundStyle(AppPalette.ink)
            }
            .frame(width: 62)
        }
        .buttonStyle(.plain)
    }

    @ViewBuilder private func taskSection(_ priority: TaskPriority, tasks: [TaskItem]) -> some View {
        if !tasks.isEmpty {
            VStack(alignment: .leading, spacing: 12) {
                HStack(spacing: 8) {
                    Circle().fill(AppPalette.priority(priority)).frame(width: 9, height: 9)
                    SectionTitle("\(priority.title) priority")
                }
                LazyVStack(spacing: 12) {
                    ForEach(tasks) { task in
                        taskCard(task)
                            .transition(.opacity.combined(with: .move(edge: .top)))
                    }
                }
            }
        }
    }

    private var emptyState: some View {
        let allDone = tasks.contains(where: { $0.isComplete }) && selectedCategoryID == nil
        return SoftCard {
            HStack(spacing: 14) {
                MascotView(expression: allDone ? .completed : .relaxed, size: 72, showsCaption: false)
                    .frame(width: 72, height: 72)
                VStack(alignment: .leading, spacing: 5) {
                    Text(allDone ? "All caught up!" : "A clear slate!")
                        .font(.headline)
                        .foregroundStyle(AppPalette.ink)
                    Text(selectedCategoryID == nil ? "Add one small thing. I’ll help you plan the rest." : "Nothing in this space right now.")
                        .font(.subheadline)
                        .foregroundStyle(AppPalette.muted)
                }
            }
        }
    }

    private func taskCard(_ task: TaskItem) -> some View {
        let isPending = pendingCompletionIDs.contains(task.id)
        return VStack(alignment: .trailing, spacing: 8) {
            SoftCard {
                HStack(spacing: 12) {
                    Button { complete(task) } label: {
                        ZStack {
                            Circle()
                                .strokeBorder(isPending ? AppPalette.success : AppPalette.blue, lineWidth: 2.5)
                                .background(Circle().fill(isPending ? AppPalette.success : .clear))
                                .frame(width: 27, height: 27)
                            if isPending {
                                Image(systemName: "checkmark")
                                    .font(.system(size: 14, weight: .bold))
                                    .foregroundStyle(.white)
                                    .transition(.scale(scale: 0.2).combined(with: .opacity))
                            }
                        }
                        .frame(width: 44, height: 44)
                    }
                    .buttonStyle(.plain)
                    .disabled(isPending)
                    .accessibilityLabel(isPending ? "Completed \(task.title), undo available" : "Complete \(task.title)")

                    NavigationLink { TaskDetailView(task: task) } label: {
                        HStack(spacing: 12) {
                            CategoryArtView(category: CategoryCatalog.category(for: task.categoryID, customCategories: customCategories), size: 44)
                            VStack(alignment: .leading, spacing: 4) {
                                Text(task.title)
                                    .font(.headline)
                                    .foregroundStyle(isPending ? AppPalette.muted : AppPalette.ink)
                                    .strikethrough(isPending)
                                    .multilineTextAlignment(.leading)
                                HStack(spacing: 5) {
                                    Text(dueLabel(for: task))
                                        .foregroundStyle(task.dueDate < .now ? AppPalette.ink : AppPalette.muted)
                                    if task.recurrence != .never {
                                        Image(systemName: "repeat").foregroundStyle(AppPalette.muted)
                                    }
                                }
                                .font(.caption.weight(.semibold))
                            }
                            Spacer(minLength: 0)
                            Image(systemName: "chevron.right")
                                .font(.caption.weight(.bold))
                                .foregroundStyle(AppPalette.muted)
                        }
                    }
                    .buttonStyle(.plain)
                    .disabled(isPending)
                }
            }

            if isPending {
                Button { undo(task.id) } label: {
                    Label("Undo", systemImage: "arrow.uturn.backward")
                        .font(.subheadline.weight(.bold))
                        .foregroundStyle(AppPalette.blue)
                        .padding(.horizontal, 14)
                        .padding(.vertical, 8)
                        .background(AppPalette.blue.opacity(0.10), in: Capsule())
                }
                .buttonStyle(.plain)
                .accessibilityHint("Restores the task before completion is saved")
                .transition(.opacity.combined(with: .move(edge: .top)))
            }
        }
        .contextMenu {
            if !isPending {
                Button("Complete", systemImage: "checkmark.circle") { complete(task) }
                Button("Move one day later", systemImage: "clock.arrow.circlepath") { moveOneDayLater(task) }
                Button("Delete", systemImage: "trash", role: .destructive) { delete(task) }
            }
        }
    }

    private func dueLabel(for task: TaskItem) -> String {
        if task.dueDate < Calendar.current.startOfDay(for: .now) {
            return "Overdue · \(task.dueDate.formatted(.dateTime.month(.abbreviated).day()))"
        }
        if Calendar.current.isDateInToday(task.dueDate) {
            return "Today · \(task.dueDate.formatted(.dateTime.hour().minute()))"
        }
        return task.dueDate.formatted(.dateTime.weekday(.wide).month(.abbreviated).day())
    }

    private func complete(_ task: TaskItem) {
        let id = task.id
        guard !pendingCompletionIDs.contains(id) else { return }
        showCelebration()
        withAnimation(.spring(response: 0.4, dampingFraction: 0.55)) {
            _ = pendingCompletionIDs.insert(id)
        }
        completionJobs[id] = Task { @MainActor in
            do { try await Task.sleep(for: .seconds(2.8)) }
            catch { return }
            guard pendingCompletionIDs.contains(id) else { return }

            withAnimation(.easeInOut(duration: 0.42)) {
                _ = leavingTaskIDs.insert(id)
            }
            do { try await Task.sleep(for: .seconds(0.42)) }
            catch { return }

            do {
                let result = try await ReminderCoordinator.shared.complete(task, in: modelContext)
                showScheduleIssue(result)
            } catch {
                errorMessage = "Couldn’t complete this reminder: \(error.localizedDescription)"
            }
            withAnimation(.easeInOut(duration: 0.3)) {
                pendingCompletionIDs.remove(id)
                leavingTaskIDs.remove(id)
            }
            completionJobs[id] = nil
        }
    }

    private func undo(_ id: UUID) {
        completionJobs[id]?.cancel()
        completionJobs[id] = nil
        withAnimation(.spring(response: 0.35, dampingFraction: 0.75)) {
            pendingCompletionIDs.remove(id)
            leavingTaskIDs.remove(id)
        }
        if pendingCompletionIDs.isEmpty { hideCelebration() }
    }

    private func showCelebration() {
        celebrationJob?.cancel()
        celebrationPulse = false
        withAnimation(.easeIn(duration: 0.25)) { isCelebrating = true }
        withAnimation(.easeInOut(duration: 0.36).repeatCount(2, autoreverses: true)) {
            celebrationPulse = true
        }
        celebrationJob = Task { @MainActor in
            do { try await Task.sleep(for: .seconds(2.1)) }
            catch { return }
            hideCelebration()
        }
    }

    private func hideCelebration() {
        celebrationJob?.cancel()
        celebrationJob = nil
        withAnimation(.easeOut(duration: 0.35)) { isCelebrating = false }
        celebrationPulse = false
    }

    private func delete(_ task: TaskItem) {
        NotificationManager.shared.cancel(for: task)
        modelContext.delete(task)
        do { try modelContext.save() }
        catch { errorMessage = "Couldn’t delete the reminder: \(error.localizedDescription)" }
    }

    private func moveOneDayLater(_ task: TaskItem) {
        Task {
            do { showScheduleIssue(try await ReminderCoordinator.shared.moveOneDayLater(task, in: modelContext)) }
            catch { errorMessage = "Couldn’t move this reminder: \(error.localizedDescription)" }
        }
    }

    private func showScheduleIssue(_ result: ReminderScheduleResult?) {
        switch result {
        case .permissionDenied:
            errorMessage = "This task was updated, but notifications are off. Allow them in Settings to get future reminders."
        case .failed(let message):
            errorMessage = "This task was updated, but its notification could not be scheduled: \(message)"
        case .scheduled, .disabledInApp, .none: break
        }
    }

    private var greeting: String {
        let hour = Calendar.current.component(.hour, from: .now)
        return hour < 12 ? "GOOD MORNING" : hour < 18 ? "GOOD AFTERNOON" : "GOOD EVENING"
    }
}
