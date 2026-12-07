import Foundation
import SwiftUI
import AlarmKit

@available(iOS 26.0, *)
private struct ReminderAlarmMetadata: AlarmMetadata {}

@MainActor
enum DueAlarmManager {
    static func schedule(id: UUID, title: String, dueDate: Date) async throws {
        guard #available(iOS 26.0, *), dueDate > .now else { return }
        let manager = AlarmManager.shared
        let authorization = try await manager.requestAuthorization()
        guard authorization == .authorized else { throw DueAlarmError.permissionDenied }

        let alert: AlarmPresentation.Alert
        if #available(iOS 26.1, *) {
            alert = AlarmPresentation.Alert(title: LocalizedStringResource(stringLiteral: title))
        } else {
            let stop = AlarmButton(text: "Stop", textColor: .white, systemImageName: "stop.fill")
            alert = AlarmPresentation.Alert(title: LocalizedStringResource(stringLiteral: title), stopButton: stop)
        }
        let attributes = AlarmAttributes<ReminderAlarmMetadata>(
            presentation: AlarmPresentation(alert: alert),
            tintColor: Color(red: 0.22, green: 0.53, blue: 0.96)
        )
        let configuration = AlarmManager.AlarmConfiguration(
            schedule: .fixed(dueDate), attributes: attributes
        )
        _ = try await manager.schedule(id: id, configuration: configuration)
    }

    static func cancel(id: UUID) {
        guard #available(iOS 26.0, *) else { return }
        try? AlarmManager.shared.cancel(id: id)
    }
}

enum DueAlarmError: LocalizedError {
    case permissionDenied
    var errorDescription: String? {
        "Alarm permission is off. Allow alarms for Heads Up in iPhone Settings, then save this reminder again."
    }
}
