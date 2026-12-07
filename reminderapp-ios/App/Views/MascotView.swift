import SwiftUI

enum MascotExpression: String {
    case welcome, focus, completed, relaxed, reminder

    var assetName: String {
        switch self {
        case .welcome: "ElephantWelcome"
        case .focus: "ElephantFocus"
        case .completed: "ElephantCompleted"
        case .relaxed: "ElephantRelaxed"
        case .reminder: "ElephantReminder"
        }
    }

    var message: String {
        switch self {
        case .welcome: "Ready when you are!"
        case .focus: "Let's make a plan."
        case .completed: "Look at you go!"
        case .relaxed: "Enjoy the breathing room."
        case .reminder: "A little heads up!"
        }
    }
}

struct MascotView: View {
    let expression: MascotExpression
    var size: CGFloat = 100
    var showsCaption = true

    var body: some View {
        VStack(spacing: 3) {
            Image(expression.assetName)
                .resizable()
                .scaledToFit()
                .frame(width: size, height: size)
                .accessibilityHidden(true)

            if showsCaption {
                Text(expression.message)
                    .font(.caption.weight(.semibold))
                    .foregroundStyle(AppPalette.ink)
                    .lineLimit(1)
                    .minimumScaleFactor(0.75)
            }
        }
        .accessibilityElement(children: .ignore)
        .accessibilityLabel("Elephant helper, \(expression.message)")
    }
}
