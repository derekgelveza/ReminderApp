import SwiftUI
import SwiftData

struct AppTabsView: View {
    @Environment(\.scenePhase) private var scenePhase
    @Query(sort: \TaskItem.dueDate) private var tasks: [TaskItem]
    private enum Tab: Hashable { case add, home, settings }

    @State private var selectedTab: Tab = .home
    @State private var editorSession = 0
    @State private var selectedAddDate: Date?

    private var widgetTasks: [WidgetTask] {
        tasks.filter { !$0.isComplete }.map { WidgetTask(id: $0.id, title: $0.title, dueDate: $0.dueDate, priority: $0.priority.rawValue) }
    }

    private var liveTaskSignatures: [String] {
        tasks.map { "\($0.id)|\($0.title)|\($0.dueDate.timeIntervalSince1970)|\($0.isComplete)|\($0.liveActivityEnabled)" }
    }

    var body: some View {
        TabView(selection: $selectedTab) {
            TaskEditorView(initialDueDate: selectedAddDate, resetToken: editorSession, onFinished: { selectedTab = .home })
                .tabItem { Label("Add", systemImage: "plus.circle.fill") }
                .tag(Tab.add)

            TaskListView { date in
                selectedAddDate = date
                selectedTab = .add
            }
                .tabItem { Label("Home", systemImage: "checklist") }
                .tag(Tab.home)

            SettingsView()
                .tabItem { Label("Settings", systemImage: "gearshape.fill") }
                .tag(Tab.settings)
        }
        .tint(AppPalette.blue)
        .toolbarBackground(.visible, for: .tabBar)
        .toolbarBackground(.white, for: .tabBar)
        .onChange(of: selectedTab) { _, tab in
            if tab == .add { editorSession += 1 }
            else { selectedAddDate = nil }
        }
        .onAppear {
            WidgetSnapshotWriter.update(widgetTasks)
            Task { await LiveReminderManager.shared.sync(tasks: tasks) }
        }
        .onChange(of: widgetTasks) { _, updated in WidgetSnapshotWriter.update(updated) }
        .onChange(of: liveTaskSignatures) { _, _ in
            Task { await LiveReminderManager.shared.sync(tasks: tasks) }
        }
        .onChange(of: scenePhase) { _, phase in
            if phase == .active { Task { await LiveReminderManager.shared.sync(tasks: tasks) } }
        }
        .onReceive(NotificationCenter.default.publisher(for: .liveReminderChoiceChanged)) { _ in
            Task { await LiveReminderManager.shared.sync(tasks: tasks) }
        }
    }
}
