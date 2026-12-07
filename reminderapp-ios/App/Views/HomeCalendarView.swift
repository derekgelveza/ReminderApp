import SwiftUI
import SwiftData

struct HomeCalendarView: View {
    @Query(sort: \UserCategory.name) private var customCategories: [UserCategory]
    let tasks: [TaskItem]
    let onSelectDate: (Date) -> Void

    @State private var displayedMonth = Date.now
    private let calendar = Calendar.current
    private let columns = Array(repeating: GridItem(.flexible(), spacing: 4), count: 7)

    private var monthStart: Date {
        calendar.date(from: calendar.dateComponents([.year, .month], from: displayedMonth)) ?? displayedMonth
    }

    private var days: [Date?] {
        guard let range = calendar.range(of: .day, in: .month, for: monthStart) else { return [] }
        let weekday = calendar.component(.weekday, from: monthStart)
        let leading = (weekday - calendar.firstWeekday + 7) % 7
        let dates: [Date?] = range.compactMap { day in
            calendar.date(byAdding: .day, value: day - 1, to: monthStart)
        }
        let trailing = (7 - (leading + dates.count) % 7) % 7
        return Array(repeating: nil, count: leading) + dates + Array(repeating: nil, count: trailing)
    }

    private var weekdayLabels: [String] {
        let symbols = calendar.veryShortStandaloneWeekdaySymbols
        return (0..<7).map { symbols[(calendar.firstWeekday - 1 + $0) % 7] }
    }

    var body: some View {
        VStack(spacing: 14) {
            HStack {
                VStack(alignment: .leading, spacing: 3) {
                    Text("Your calendar")
                        .font(.system(size: 21, weight: .bold, design: .rounded))
                        .foregroundStyle(AppPalette.ink)
                    Text("Tap a day to add a reminder")
                        .font(.caption)
                        .foregroundStyle(AppPalette.muted)
                }
                Spacer(minLength: 4)
                Button { moveMonth(-1) } label: { Image(systemName: "chevron.left") }
                    .accessibilityLabel("Previous month")
                Text(monthStart, format: .dateTime.month(.abbreviated).year())
                    .font(.caption.weight(.bold))
                    .foregroundStyle(AppPalette.ink)
                    .frame(minWidth: 72)
                Button { moveMonth(1) } label: { Image(systemName: "chevron.right") }
                    .accessibilityLabel("Next month")
            }
            .buttonStyle(.plain)
            .foregroundStyle(AppPalette.blue)

            LazyVGrid(columns: columns, spacing: 5) {
                ForEach(weekdayLabels.indices, id: \.self) { index in
                    Text(weekdayLabels[index])
                        .font(.caption2.weight(.bold))
                        .foregroundStyle(AppPalette.muted)
                        .frame(maxWidth: .infinity)
                }
                ForEach(days.indices, id: \.self) { index in
                    if let date = days[index] {
                        dayButton(date)
                    } else {
                        Color.clear.frame(height: 78)
                    }
                }
            }
        }
        .padding(14)
        .background(.white, in: RoundedRectangle(cornerRadius: 24, style: .continuous))
        .shadow(color: AppPalette.ink.opacity(0.07), radius: 16, y: 8)
    }

    private func dayButton(_ date: Date) -> some View {
        let isToday = calendar.isDateInToday(date)
        let dayTasks = tasks.filter { !$0.isComplete && calendar.isDate($0.dueDate, inSameDayAs: date) }
        return Button { onSelectDate(date) } label: {
            VStack(alignment: .leading, spacing: 5) {
                Text(date, format: .dateTime.day())
                    .font(.caption.weight(isToday ? .bold : .medium))
                    .foregroundStyle(AppPalette.ink)
                    .frame(maxWidth: .infinity, alignment: .leading)
                if let task = dayTasks.first {
                    let category = CategoryCatalog.category(for: task.categoryID, customCategories: customCategories)
                    HStack(spacing: 2) {
                        RoundedRectangle(cornerRadius: 2)
                            .fill(Color(hex: category.colorHex))
                            .frame(width: 3)
                        Text(task.title)
                            .font(.system(size: 8, weight: .semibold))
                            .foregroundStyle(AppPalette.ink)
                            .lineLimit(2)
                            .minimumScaleFactor(0.85)
                    }
                    .frame(height: 28)
                    .frame(maxWidth: .infinity, alignment: .leading)
                    .padding(.horizontal, 3)
                    .background(Color(hex: category.colorHex).opacity(0.18), in: RoundedRectangle(cornerRadius: 5))
                    if dayTasks.count > 1 {
                        Text("+\(dayTasks.count - 1) more")
                            .font(.system(size: 8, weight: .semibold))
                            .foregroundStyle(AppPalette.muted)
                            .lineLimit(1)
                    }
                }
                Spacer(minLength: 0)
            }
            .padding(5)
            .frame(maxWidth: .infinity, minHeight: 78, maxHeight: 78, alignment: .topLeading)
            .background(isToday ? AppPalette.blush.opacity(0.28) : AppPalette.canvas, in: RoundedRectangle(cornerRadius: 10))
            .overlay(RoundedRectangle(cornerRadius: 10).stroke(isToday ? AppPalette.blush : AppPalette.lavender.opacity(0.28), lineWidth: isToday ? 1.5 : 0.75))
        }
        .buttonStyle(.plain)
        .accessibilityLabel("\(date.formatted(date: .complete, time: .omitted)), \(dayTasks.isEmpty ? "no reminders" : dayTasks.map(\.title).joined(separator: ", "))")
        .accessibilityHint("Add a reminder for this day")
    }

    private func moveMonth(_ amount: Int) {
        guard let next = calendar.date(byAdding: .month, value: amount, to: monthStart) else { return }
        withAnimation(.easeInOut(duration: 0.2)) { displayedMonth = next }
    }
}
