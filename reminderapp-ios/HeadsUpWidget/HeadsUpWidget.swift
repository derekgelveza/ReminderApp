import SwiftUI
import WidgetKit

private struct WidgetTask: Codable {
    let id: UUID
    let title: String
    let dueDate: Date
    let priority: String
}

private struct UpcomingEntry: TimelineEntry {
    let date: Date
    let next: WidgetTask?
    let remainingCount: Int
}

private struct UpcomingProvider: TimelineProvider {
    func placeholder(in context: Context) -> UpcomingEntry {
        UpcomingEntry(date: .now, next: WidgetTask(id: UUID(), title: "Change the oil", dueDate: .now.addingTimeInterval(7_200), priority: "high"), remainingCount: 3)
    }

    func getSnapshot(in context: Context, completion: @escaping (UpcomingEntry) -> Void) {
        completion(context.isPreview ? placeholder(in: context) : entry(at: .now))
    }

    func getTimeline(in context: Context, completion: @escaping (Timeline<UpcomingEntry>) -> Void) {
        let now = Date.now
        let tasks = loadTasks()
        let dates = [now] + tasks.filter { $0.dueDate > now }.prefix(20).map(\.dueDate)
        let entries = dates.map { date in
            return UpcomingEntry(date: date, next: tasks.first, remainingCount: tasks.count)
        }
        completion(Timeline(entries: entries, policy: .after(now.addingTimeInterval(3_600))))
    }

    private func entry(at date: Date) -> UpcomingEntry {
        let tasks = loadTasks().sorted { $0.dueDate < $1.dueDate }
        return UpcomingEntry(date: date, next: tasks.first, remainingCount: tasks.count)
    }

    private func loadTasks() -> [WidgetTask] {
        guard let data = UserDefaults(suiteName: "group.cse310.ReminderApp")?.data(forKey: "upcomingWidgetTasks"),
              let tasks = try? JSONDecoder().decode([WidgetTask].self, from: data) else { return [] }
        return tasks
    }
}

private struct UpcomingWidgetView: View {
    @Environment(\.widgetFamily) private var family
    let entry: UpcomingEntry

    var body: some View {
        Group {
            switch family {
            case .accessoryInline:
                if let next = entry.next {
                    Label("\(next.title) · \(next.dueDate.formatted(date: .abbreviated, time: .shortened))", systemImage: "bell.fill")
                } else {
                    Label("All caught up", systemImage: "checkmark.circle.fill")
                }
            case .accessoryCircular:
                VStack(spacing: 1) {
                    Image(systemName: entry.remainingCount == 0 ? "checkmark" : "bell.fill")
                        .font(.headline)
                    Text(entry.remainingCount == 0 ? "Done" : "\(entry.remainingCount) left")
                        .font(.system(size: 10, weight: .bold))
                }
            case .systemMedium:
                HStack(spacing: 18) {
                    VStack(alignment: .leading, spacing: 8) {
                        Label("HEADS UP", systemImage: "bell.fill")
                            .font(.system(size: 12, weight: .bold, design: .rounded))
                            .foregroundStyle(Color(red: 1, green: 0.71, blue: 0.77))
                        Text(entry.next?.title ?? "All caught up!")
                            .font(.system(size: 23, weight: .bold, design: .rounded))
                            .lineLimit(2)
                        if let next = entry.next {
                            Text(next.dueDate <= entry.date ? "Overdue" : next.dueDate.formatted(date: .abbreviated, time: .shortened))
                                .font(.subheadline.weight(.medium))
                        } else {
                            Text("Enjoy your clear list")
                                .font(.subheadline.weight(.medium))
                        }
                    }
                    Spacer(minLength: 0)
                    VStack(spacing: 3) {
                        Image(systemName: entry.remainingCount == 0 ? "checkmark.circle.fill" : "checklist")
                            .font(.system(size: 27, weight: .semibold))
                        Text("\(entry.remainingCount) left")
                            .font(.caption.weight(.bold))
                    }
                    .frame(width: 78, height: 78)
                    .background(.white.opacity(0.16), in: RoundedRectangle(cornerRadius: 20))
                }
                .foregroundStyle(.white)
                .padding(18)
            default:
                VStack(alignment: .leading, spacing: 3) {
                    Label("HEADS UP", systemImage: "bell.fill")
                        .font(.system(size: 10, weight: .bold, design: .rounded))
                        .widgetAccentable()
                    if let next = entry.next {
                        Text(next.title)
                            .font(.system(size: 15, weight: .bold, design: .rounded))
                            .lineLimit(1)
                        Text(next.dueDate <= entry.date ? "Overdue" : next.dueDate.formatted(date: .abbreviated, time: .shortened))
                            .font(.system(size: 11, weight: .medium))
                            .lineLimit(1)
                    } else {
                        Text("All caught up!")
                            .font(.system(size: 15, weight: .bold, design: .rounded))
                        Text("Your list is clear")
                            .font(.system(size: 11))
                    }
                }
                .frame(maxWidth: .infinity, alignment: .leading)
            }
        }
        .containerBackground(for: .widget) { Color(red: 0.22, green: 0.53, blue: 0.96) }
    }
}

struct HeadsUpWidget: Widget {
    let kind = "HeadsUpUpcoming"

    var body: some WidgetConfiguration {
        StaticConfiguration(kind: kind, provider: UpcomingProvider()) { entry in
            UpcomingWidgetView(entry: entry)
        }
        .configurationDisplayName("Upcoming reminder")
        .description("See your next Heads Up task on the Lock Screen or Home Screen.")
        .supportedFamilies([.accessoryRectangular, .accessoryCircular, .accessoryInline, .systemMedium])
    }
}

struct ReminderLiveWidget: Widget {
    var body: some WidgetConfiguration {
        ActivityConfiguration(for: ReminderActivityAttributes.self) { context in
            HStack(spacing: 14) {
                Image(systemName: "bell.badge.fill")
                    .font(.title2)
                    .foregroundStyle(Color(red: 1, green: 0.71, blue: 0.77))
                    .frame(width: 42, height: 42)
                    .background(.white.opacity(0.14), in: RoundedRectangle(cornerRadius: 12))
                VStack(alignment: .leading, spacing: 5) {
                    Text("COMING UP")
                        .font(.caption2.bold())
                        .foregroundStyle(Color(red: 1, green: 0.71, blue: 0.77))
                    Text(context.state.title)
                        .font(.headline)
                        .lineLimit(2)
                    Text(context.state.dueDate <= .now ? "Due now" : context.state.dueDate.formatted(date: .abbreviated, time: .shortened))
                        .font(.caption)
                }
                Spacer(minLength: 0)
            }
            .foregroundStyle(.white)
            .padding(16)
            .activityBackgroundTint(Color(red: 0.125, green: 0.17, blue: 0.31))
            .activitySystemActionForegroundColor(.white)
        } dynamicIsland: { context in
            DynamicIsland {
                DynamicIslandExpandedRegion(.leading) {
                    Label("Heads Up", systemImage: "bell.fill")
                        .foregroundStyle(.pink)
                }
                DynamicIslandExpandedRegion(.bottom) {
                    VStack(alignment: .leading, spacing: 4) {
                        Text(context.state.title).font(.headline).lineLimit(2)
                        Text(context.state.dueDate, style: .relative).font(.caption)
                    }
                    .frame(maxWidth: .infinity, alignment: .leading)
                }
            } compactLeading: {
                Image(systemName: "bell.fill").foregroundStyle(.pink)
            } compactTrailing: {
                Text(context.state.dueDate, style: .relative).font(.caption2)
            } minimal: {
                Image(systemName: "bell.fill").foregroundStyle(.pink)
            }
        }
    }
}

@main
struct HeadsUpWidgets: WidgetBundle {
    var body: some Widget {
        HeadsUpWidget()
        ReminderLiveWidget()
    }
}
