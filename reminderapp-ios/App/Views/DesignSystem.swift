import SwiftUI

extension Color {
    init(hex: String) {
        let value = hex.replacingOccurrences(of: "#", with: "")
        let number = UInt64(value, radix: 16) ?? 0
        self.init(.sRGB, red: Double((number >> 16) & 0xFF) / 255, green: Double((number >> 8) & 0xFF) / 255, blue: Double(number & 0xFF) / 255, opacity: 1)
    }
}

enum AppPalette {
    static let blue = Color(hex: "#3988F5")
    static let lavender = Color(hex: "#AAB8E8")
    static let blush = Color(hex: "#FFB6C5")
    static let success = Color(hex: "#42C995")
    static let yellow = Color(hex: "#FFD166")
    static let ink = Color(hex: "#202B50")
    static let canvas = Color(hex: "#F7F8FC")
    static let muted = ink.opacity(0.65)
    static let priorityRed = Color(hex: "#E5484D")
    static let priorityOrange = Color(hex: "#F59E0B")

    static func priority(_ priority: TaskPriority) -> Color {
        switch priority {
        case .high: priorityRed
        case .medium: priorityOrange
        case .low: yellow
        }
    }
}

struct CategoryArtView: View {
    let category: CategoryDefinition
    var size: CGFloat = 48

    var body: some View {
        ZStack {
            RoundedRectangle(cornerRadius: size * 0.28, style: .continuous)
                .fill(Color(hex: category.colorHex).opacity(0.15))
            Image(systemName: category.symbolName)
                .font(.system(size: size * 0.42, weight: .bold))
                .foregroundStyle(Color(hex: category.colorHex))
        }
        .frame(width: size, height: size)
    }
}

struct SectionTitle: View {
    let title: String
    let action: (() -> Void)?
    let actionTitle: String?

    init(_ title: String, actionTitle: String? = nil, action: (() -> Void)? = nil) {
        self.title = title
        self.actionTitle = actionTitle
        self.action = action
    }

    var body: some View {
        HStack(alignment: .firstTextBaseline) {
            Text(title).font(.system(size: 22, weight: .bold, design: .rounded)).foregroundStyle(AppPalette.ink)
            Spacer()
            if let action, let actionTitle { Button(actionTitle, action: action).font(.subheadline.weight(.semibold)).foregroundStyle(AppPalette.blue) }
        }
    }
}

struct SoftCard<Content: View>: View {
    let content: Content
    init(@ViewBuilder content: () -> Content) { self.content = content() }
    var body: some View {
        content
            .padding(18)
            .background(.white, in: RoundedRectangle(cornerRadius: 24, style: .continuous))
            .shadow(color: AppPalette.ink.opacity(0.07), radius: 16, y: 8)
    }
}
