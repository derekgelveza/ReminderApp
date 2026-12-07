# Heads Up Lock Screen widget

The `HeadsUpWidget` target is embedded in `ReminderApp`. It shows the earliest unfinished task, its due time (or Overdue), and the number of unfinished tasks. The app writes a small task snapshot to a shared App Group and asks WidgetKit to reload when reminders change. The widget does not read the SwiftData database directly.

## Signing on a device

1. In Xcode, select the `ReminderApp` project and set your Apple Development Team for **both** `ReminderApp` and `HeadsUpWidget` targets.
2. Under Signing & Capabilities, confirm **App Groups** is enabled for both targets and register/select `group.cse310.ReminderApp`. The matching entitlement files are already in the project. If your team needs different bundle identifiers or group name, change the bundle IDs, both entitlement files, `WidgetSnapshotWriter.suiteName`, and the suite string in `HeadsUpWidget.swift` together.
3. Build and run the app once. Long press the iPhone Lock Screen, tap Customize, select the widget area, and add **Heads Up – Upcoming reminder**. The rectangular widget shows the most detail; circular and inline variants are also available. A medium Home Screen layout is available for Xcode previews and the Home Screen widget gallery.

Widget updates follow WidgetKit's timeline budget; they are not guaranteed to appear at the exact second a task becomes due. Local notifications remain responsible for alerts.

## Due-time alarms and Live Activities

In a reminder, **Alarm when due** asks for AlarmKit permission when saved. Apple supports this feature on iOS 26 or later. On older iOS versions, a previously saved alarm choice falls back to a time-sensitive due-time notification; that alert does not override Silent mode. The app sets `NSAlarmKitUsageDescription` in `AppInfo.plist`. Alarms are canceled or rescheduled when a task is edited, moved, completed, or deleted.

**Show on Lock Screen** is a per-task choice. If the task is more than four hours away, Heads Up sends a notification four hours before it is due with **Show on Lock Screen** and **Not now** actions. Choosing Show opens the app and starts a Live Activity. Choosing Not now suppresses it for that occurrence. If the task is already within four hours when the user saves it or opens the app, the Live Activity starts then. The app also checks again whenever it comes to the foreground. The app target sets `NSSupportsLiveActivities` to `YES`, and the widget extension contains the Lock Screen and Dynamic Island layouts.

A Live Activity cannot be made permanent or immune to dismissal. iOS may end it, and the user can remove it. Starting one at a future moment while the app is closed requires ActivityKit push-to-start notifications from a server through APNs. The current local-only implementation uses the invitation notification to bring the user into the app; it does not claim to start a Live Activity in the background.
