import SwiftUI

@main
struct PanelPilotApp: App {
    @State private var store = PanelPilotStore()

    var body: some Scene {
        WindowGroup {
            ContentView()
                .environment(store)
                .preferredColorScheme(.dark)
        }
    }
}
