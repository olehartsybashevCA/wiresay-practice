import SwiftUI

@main
struct PhonescopePracticeApp: App {
    init() {
        log.info("Started, iOS \(UIDevice.current.systemVersion, privacy: .public)")
        OrderNotification.ask()
    }

    var body: some Scene {
        WindowGroup { ContentView() }
    }
}

/// The screens that are not the shop's page: an order followed live, and where the phone thinks it is.
enum Screen: String, Identifiable {
    case live, location
    var id: String { rawValue }
}

/// The shop is one page, app/shop.html, the same as on Android. `Phone` is the iPhone around it.
struct ContentView: View {
    @StateObject private var phone = Phone()

    var body: some View {
        ShopView(phone: phone)
            .ignoresSafeArea()
            .onOpenURL { phone.open($0) }
            .sheet(item: $phone.screen) { screen in
                NavigationStack {
                    Group {
                        switch screen {
                        case .live: LiveView()
                        case .location: LocationView()
                        }
                    }
                    .toolbar {
                        ToolbarItem(placement: .cancellationAction) { Button("Back") { phone.screen = nil } }
                    }
                }
            }
    }
}
