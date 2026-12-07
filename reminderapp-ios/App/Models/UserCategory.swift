import Foundation
import SwiftData

@Model
final class UserCategory {
    @Attribute(.unique) var id: String
    var name: String

    init(name: String) {
        id = "custom-\(UUID().uuidString)"
        self.name = name
    }

    var definition: CategoryDefinition {
        CategoryDefinition(id: id, name: name, symbolName: "tag.fill", colorHex: "#3988F5", shortDescription: "Your own space", templates: [])
    }
}
