import SwiftUI
import SwiftData

struct TaskEditorView: View {
    @Environment(\.dismiss) private var dismiss
    @Environment(\.modelContext) private var modelContext
    @Query(sort: \UserCategory.name) private var customCategories: [UserCategory]
    @State private var viewModel: TaskEditorViewModel
    @State private var showingDatePicker = false
    @State private var showingNewCategory = false
    @State private var isBusy = false
    @State private var alertMessage: String?
    @State private var dismissAfterAlert = false
    @State private var didLoadExistingTask = false

    let existingTask: TaskItem?
    let initialDueDate: Date?
    let resetToken: Int
    let onFinished: (() -> Void)?

    init(existingTask: TaskItem? = nil, initialDueDate: Date? = nil, resetToken: Int = 0, onFinished: (() -> Void)? = nil) {
        self.existingTask = existingTask
        self.initialDueDate = initialDueDate
        self.resetToken = resetToken
        self.onFinished = onFinished
        _viewModel = State(initialValue: TaskEditorViewModel(initialDueDate: initialDueDate))
    }

    private var availableCategories: [CategoryDefinition] {
        var categories = CategoryCatalog.all + customCategories.map(\.definition)
        if let existingTask, !categories.contains(where: { $0.id == existingTask.categoryID }) {
            categories.append(CategoryCatalog.category(for: existingTask.categoryID))
        }
        return categories
    }

    var body: some View {
        NavigationStack {
            ZStack {
                AppPalette.canvas.ignoresSafeArea()
                ScrollView {
                    VStack(alignment: .leading, spacing: 20) {
                        header
                        titleField
                        categoryGrid
                        dueAndReminders
                        attentionOptions
                        prioritySelector
                        prepItemsEditor
                    }
                    .padding(20)
                    .padding(.bottom, 24)
                }
            }
            .safeAreaInset(edge: .bottom) {
                Button(action: save) {
                    HStack(spacing: 10) {
                        if isBusy { ProgressView().tint(.white) }
                        Text(existingTask == nil ? "Create Reminder" : "Save Changes")
                        Image(systemName: "checkmark")
                    }
                    .font(.headline)
                    .frame(maxWidth: .infinity)
                    .padding(16)
                    .foregroundStyle(.white)
                    .background(AppPalette.blue, in: RoundedRectangle(cornerRadius: 18, style: .continuous))
                }
                .buttonStyle(.plain)
                .disabled(!viewModel.isValid || isBusy)
                .padding(.horizontal, 20)
                .padding(.vertical, 10)
                .background(AppPalette.canvas)
            }
            .navigationTitle(existingTask == nil ? "New reminder" : "Edit reminder")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button("Cancel", action: finish)
                }
            }
            .sheet(isPresented: $showingDatePicker) {
                DueDateSheet(date: $viewModel.dueDate)
            }
            .sheet(isPresented: $showingNewCategory) {
                NewCategorySheet(existingNames: availableCategories.map(\.name)) { category in
                    viewModel.categoryID = category.id
                    viewModel.categoryWasChosen = true
                }
            }
            .alert("Heads Up", isPresented: Binding(get: { alertMessage != nil }, set: { if !$0 { alertMessage = nil } })) {
                Button("OK") {
                    alertMessage = nil
                    if dismissAfterAlert { finish() }
                }
            } message: { Text(alertMessage ?? "") }
            .onAppear {
                if !didLoadExistingTask, let existingTask {
                    viewModel.load(existingTask)
                    didLoadExistingTask = true
                }
            }
            .onChange(of: resetToken) { _, _ in
                guard existingTask == nil else { return }
                viewModel = TaskEditorViewModel(initialDueDate: initialDueDate)
                alertMessage = nil
                dismissAfterAlert = false
            }
            .onChange(of: viewModel.title) { _, _ in
                viewModel.inferDetailsIfNeeded()
            }
        }
    }

    private var header: some View {
        HStack(spacing: 14) {
            MascotView(expression: .focus, size: 82, showsCaption: false)
            VStack(alignment: .leading, spacing: 5) {
                Text("Let's get it done")
                    .font(.system(size: 27, weight: .bold, design: .rounded))
                    .foregroundStyle(AppPalette.ink)
                Text("A little planning goes a long way.")
                    .font(.subheadline)
                    .foregroundStyle(AppPalette.muted)
            }
        }
    }

    private var titleField: some View {
        VStack(alignment: .leading, spacing: 9) {
            Text("What needs doing?").font(.headline).foregroundStyle(AppPalette.ink)
            TextField("e.g. Change the oil", text: $viewModel.title)
                .font(.system(size: 20, weight: .semibold, design: .rounded))
                .foregroundStyle(AppPalette.ink)
                .padding(16)
                .background(.white, in: RoundedRectangle(cornerRadius: 17, style: .continuous))
                .submitLabel(.done)
        }
    }

    private var categoryGrid: some View {
        VStack(alignment: .leading, spacing: 11) {
            Text("Category").font(.headline).foregroundStyle(AppPalette.ink)
            LazyVGrid(columns: Array(repeating: GridItem(.flexible(), spacing: 10), count: 3), spacing: 10) {
                ForEach(availableCategories) { category in
                    let selected = viewModel.categoryID == category.id
                    Button {
                        viewModel.categoryID = category.id
                        viewModel.categoryWasChosen = true
                    } label: {
                        VStack(spacing: 7) {
                            Image(systemName: category.symbolName)
                                .font(.system(size: 23, weight: .semibold))
                                .foregroundStyle(Color(hex: category.colorHex))
                            Text(category.name)
                                .font(.caption.weight(.semibold))
                                .foregroundStyle(AppPalette.ink)
                                .lineLimit(1)
                                .minimumScaleFactor(0.8)
                        }
                        .frame(maxWidth: .infinity, minHeight: 70)
                        .background(selected ? AppPalette.blush.opacity(0.26) : .white, in: RoundedRectangle(cornerRadius: 16, style: .continuous))
                        .overlay(RoundedRectangle(cornerRadius: 16, style: .continuous).stroke(selected ? AppPalette.blush : .clear, lineWidth: 2))
                    }
                    .buttonStyle(.plain)
                    .accessibilityAddTraits(selected ? .isSelected : [])
                }

                Button { showingNewCategory = true } label: {
                    VStack(spacing: 7) {
                        Image(systemName: "plus.circle.fill")
                            .font(.system(size: 23, weight: .semibold))
                        Text("Add yours").font(.caption.weight(.semibold))
                    }
                    .foregroundStyle(AppPalette.blush)
                    .frame(maxWidth: .infinity, minHeight: 70)
                    .background(.white, in: RoundedRectangle(cornerRadius: 16, style: .continuous))
                    .overlay(RoundedRectangle(cornerRadius: 16, style: .continuous).stroke(AppPalette.blush, style: StrokeStyle(lineWidth: 1.5, dash: [5, 4])))
                }
                .buttonStyle(.plain)
            }
        }
    }

    private var dueAndReminders: some View {
        SoftCard {
            VStack(alignment: .leading, spacing: 14) {
                Button { showingDatePicker = true } label: {
                    HStack(spacing: 12) {
                        Image(systemName: "calendar")
                            .font(.title3.weight(.semibold))
                            .foregroundStyle(AppPalette.blue)
                            .frame(width: 34)
                        VStack(alignment: .leading, spacing: 4) {
                            Text("When is it due?").font(.headline).foregroundStyle(AppPalette.ink)
                                .lineLimit(1)
                            Text(viewModel.dueDate.formatted(date: .abbreviated, time: .shortened))
                                .font(.subheadline)
                                .foregroundStyle(AppPalette.muted)
                        }
                        Spacer()
                        Image(systemName: "chevron.right").font(.caption.bold()).foregroundStyle(AppPalette.blue)
                    }
                    .contentShape(Rectangle())
                }
                .buttonStyle(.plain)

                if viewModel.dueDate <= .now {
                    Text("Choose a future date and time.")
                        .font(.caption)
                        .foregroundStyle(AppPalette.priorityRed)
                }

                Divider()
                Label("Notification reminders", systemImage: "bell.fill")
                    .font(.subheadline.weight(.semibold))
                    .foregroundStyle(AppPalette.ink)
                ForEach(Array(viewModel.reminderChoices.enumerated()), id: \.element.id) { index, choice in
                    reminderPicker(index < 2 ? (index == 0 ? "First reminder" : "Second reminder") : "Reminder \(index + 1)", choice: choice)
                }
                Button {
                    viewModel.reminderChoices.append(.init(offsetMinutes: -1))
                } label: {
                    Label("Add another reminder", systemImage: "plus.circle.fill")
                        .font(.subheadline.weight(.semibold))
                        .foregroundStyle(AppPalette.blue)
                }
                .buttonStyle(.plain)
                if viewModel.reminderChoices.map(\.offsetMinutes).filter({ $0 >= 0 }).count != Set(viewModel.reminderChoices.map(\.offsetMinutes).filter({ $0 >= 0 })).count {
                    Text("Reminders at the same time send one notification.")
                        .font(.caption)
                        .foregroundStyle(AppPalette.muted)
                }
                Divider()
                Picker("Repeat", selection: $viewModel.recurrence) {
                    ForEach(RecurrenceRule.allCases, id: \.self) { rule in
                        Text(rule.title).tag(rule)
                    }
                }
                .tint(AppPalette.blue)
            }
        }
    }

    private func reminderPicker(_ title: String, choice: TaskEditorViewModel.ReminderChoice) -> some View {
        let selection = Binding<Int>(
            get: { viewModel.reminderChoices.first(where: { $0.id == choice.id })?.offsetMinutes ?? -1 },
            set: { value in
                guard let index = viewModel.reminderChoices.firstIndex(where: { $0.id == choice.id }) else { return }
                viewModel.reminderChoices[index].offsetMinutes = value
            }
        )
        return HStack {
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
            if let index = viewModel.reminderChoices.firstIndex(where: { $0.id == choice.id }), index >= 2 {
                Button { viewModel.reminderChoices.removeAll { $0.id == choice.id } } label: {
                    Image(systemName: "minus.circle.fill").foregroundStyle(AppPalette.muted)
                }
                .accessibilityLabel("Remove \(title)")
            }
        }
    }

    private var prioritySelector: some View {
        VStack(alignment: .leading, spacing: 10) {
            Text("Priority").font(.headline).foregroundStyle(AppPalette.ink)
            HStack(spacing: 10) {
                ForEach(TaskPriority.allCases, id: \.self) { priority in
                    let selected = viewModel.priority == priority
                    Button { viewModel.priority = priority } label: {
                        HStack(spacing: 5) {
                            Image(systemName: "flag.fill")
                                .foregroundStyle(AppPalette.priority(priority))
                            Text(priority.title)
                                .foregroundStyle(AppPalette.ink)
                        }
                        .font(.subheadline.weight(.semibold))
                        .frame(maxWidth: .infinity, minHeight: 43)
                        .background(selected ? AppPalette.priority(priority).opacity(0.18) : .white, in: RoundedRectangle(cornerRadius: 13, style: .continuous))
                        .overlay(RoundedRectangle(cornerRadius: 13, style: .continuous).stroke(selected ? AppPalette.priority(priority) : .clear, lineWidth: 2))
                    }
                    .buttonStyle(.plain)
                    .accessibilityAddTraits(selected ? .isSelected : [])
                }
            }
        }
    }

    private var attentionOptions: some View {
        SoftCard {
            VStack(alignment: .leading, spacing: 12) {
                Label("Stay on top of it", systemImage: "bell.badge.fill")
                    .font(.headline)
                    .foregroundStyle(AppPalette.ink)
                if #available(iOS 26.0, *) {
                    Toggle("Alarm when due", isOn: $viewModel.alarmEnabled)
                        .tint(AppPalette.blush)
                    Text("A real iPhone alarm at the due time. iPhone asks you to allow alarms when you save.")
                        .font(.caption)
                        .foregroundStyle(AppPalette.muted)
                } else {
                    Text("Due-time alarms require iOS 26 or later.")
                        .font(.caption)
                        .foregroundStyle(AppPalette.muted)
                }
                Divider()
                Toggle("Show on Lock Screen", isOn: $viewModel.liveActivityEnabled)
                    .tint(AppPalette.blush)
                Text("When you open Heads Up within four hours of the due time, a Live Activity can stay visible on your Lock Screen. You can remove it anytime.")
                    .font(.caption)
                    .foregroundStyle(AppPalette.muted)
            }
            .foregroundStyle(AppPalette.ink)
        }
    }

    private var prepItemsEditor: some View {
        SoftCard {
            VStack(alignment: .leading, spacing: 10) {
                Text("Prep items (optional)")
                    .font(.headline)
                    .foregroundStyle(AppPalette.ink)
                Toggle("Helpful prep nudge", isOn: $viewModel.prepReminderEnabled)
                    .font(.subheadline)
                    .tint(AppPalette.blush)
                HStack {
                    TextField("Add an item", text: $viewModel.newPrepItem)
                        .foregroundStyle(AppPalette.ink)
                        .submitLabel(.done)
                        .onSubmit { viewModel.addPrepItem() }
                    Button { viewModel.addPrepItem() } label: {
                        Image(systemName: "plus.circle.fill").font(.title2).foregroundStyle(AppPalette.blue)
                    }
                    .disabled(viewModel.newPrepItem.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty)
                }
                ForEach(viewModel.prepItems, id: \.self) { item in
                    HStack {
                        Text(item).font(.subheadline).foregroundStyle(AppPalette.ink)
                        Spacer()
                        Button { viewModel.prepItems.removeAll { $0 == item } } label: {
                            Image(systemName: "xmark.circle.fill").foregroundStyle(AppPalette.muted)
                        }
                        .accessibilityLabel("Remove \(item)")
                    }
                }
            }
        }
    }

    private func save() {
        guard viewModel.isValid, !isBusy else { return }
        isBusy = true
        viewModel.inferDetailsIfNeeded()
        let id = existingTask?.id ?? UUID()
        let snapshot = viewModel.snapshot(id: id)

        Task { @MainActor in
            do {
                let plan = try await ReminderCoordinator.shared.preview(for: snapshot)
                let items = viewModel.prepItems.isEmpty ? plan.prepItems : viewModel.prepItems
                let task: TaskItem
                if let existingTask {
                    viewModel.apply(to: existingTask, prepItems: items)
                    task = existingTask
                } else {
                    task = TaskItem(
                        id: id, title: snapshot.title, categoryID: snapshot.categoryID,
                        dueDate: snapshot.dueDate, reminderOffsetsMinutes: snapshot.reminderOffsetsMinutes,
                        prepItems: items,
                        completionMode: snapshot.completionMode, recurrence: viewModel.recurrence,
                        prepReminderEnabled: snapshot.prepReminderEnabled, priority: viewModel.priority,
                        alarmEnabled: snapshot.alarmEnabled, liveActivityEnabled: snapshot.liveActivityEnabled
                    )
                    modelContext.insert(task)
                }
                do { try modelContext.save() }
                catch { modelContext.rollback(); throw error }

                UserDefaults.standard.removeObject(forKey: "liveReminderDeclined-\(id.uuidString)")

                let result = await ReminderCoordinator.shared.schedule(plan: plan)
                isBusy = false
                switch result {
                case .scheduled, .disabledInApp: finish()
                case .permissionDenied:
                    dismissAfterAlert = true
                    alertMessage = "Saved, but notifications are off in iPhone Settings. Enable them there to receive your reminders."
                case .failed(let message):
                    dismissAfterAlert = true
                    alertMessage = "Saved, but scheduling failed: \(message)"
                }
            } catch {
                isBusy = false
                alertMessage = "Couldn’t create this reminder: \(error.localizedDescription)"
            }
        }
    }

    private func finish() {
        if let onFinished { onFinished() }
        else { dismiss() }
    }
}

private struct DueDateSheet: View {
    @Environment(\.dismiss) private var dismiss
    @Binding var date: Date

    var body: some View {
        NavigationStack {
            ScrollView {
                VStack(alignment: .leading, spacing: 14) {
                    DatePicker("Date", selection: $date, displayedComponents: .date)
                        .datePickerStyle(.graphical)
                    Text("Time").font(.headline).foregroundStyle(AppPalette.ink)
                    DatePicker("Time", selection: $date, displayedComponents: .hourAndMinute)
                        .datePickerStyle(.wheel)
                        .labelsHidden()
                        .frame(height: 180)
                        .clipped()
                }
                .padding(20)
            }
            .navigationTitle("Due date and time")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar { ToolbarItem(placement: .confirmationAction) { Button("Done") { dismiss() } } }
        }
        .tint(AppPalette.blue)
        .presentationDetents([.large])
    }
}

private struct NewCategorySheet: View {
    @Environment(\.dismiss) private var dismiss
    @Environment(\.modelContext) private var modelContext
    @State private var name = ""
    @State private var errorMessage: String?
    @State private var isCreating = false

    let existingNames: [String]
    let onCreate: (UserCategory) -> Void

    var body: some View {
        NavigationStack {
            Form {
                TextField("Category name", text: $name)
                    .textInputAutocapitalization(.words)
                    .submitLabel(.done)
                    .onSubmit(create)
                if let errorMessage {
                    Text(errorMessage).font(.caption).foregroundStyle(AppPalette.priorityRed)
                }
            }
            .scrollContentBackground(.hidden)
            .background(AppPalette.canvas)
            .navigationTitle("New category")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) { Button("Cancel") { dismiss() } }
                ToolbarItem(placement: .confirmationAction) { Button("Add", action: create).disabled(name.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty || isCreating) }
            }
        }
        .tint(AppPalette.blue)
        .presentationDetents([.medium])
    }

    private func create() {
        guard !isCreating else { return }
        let trimmed = name.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmed.isEmpty else { return }
        guard !existingNames.contains(where: { $0.localizedCaseInsensitiveCompare(trimmed) == .orderedSame }) else {
            errorMessage = "That category already exists."
            return
        }
        let category = UserCategory(name: trimmed)
        isCreating = true
        modelContext.insert(category)
        do {
            try modelContext.save()
            onCreate(category)
            dismiss()
        } catch {
            isCreating = false
            modelContext.rollback()
            errorMessage = "Couldn’t save this category: \(error.localizedDescription)"
        }
    }
}
