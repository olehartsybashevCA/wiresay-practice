import Foundation
import UserNotifications

// What the shop's page asks the phone for besides requests: analytics events and an order notification.

/// Mixpanel events with a made-up project token: Mixpanel drops them, Wiresay's Analytics tab reads them.
enum Analytics {
    private static let deviceId: String = {
        if let id = UserDefaults.standard.string(forKey: "device_id") { return id }
        let id = UUID().uuidString
        UserDefaults.standard.set(id, forKey: "device_id")
        return id
    }()

    static func track(_ event: String, _ props: [String: Any] = [:]) {
        var all: [String: Any] = [
            "token": "demo-project-token",
            "distinct_id": deviceId,
            "time": Int(Date().timeIntervalSince1970 * 1000),
            "$os": "iOS",
            "app_version": appVersion,
        ]
        all.merge(props) { _, new in new }
        guard let json = try? JSONSerialization.data(withJSONObject: [["event": event, "properties": all]]) else { return }
        let data = json.base64EncodedString()
            .addingPercentEncoding(withAllowedCharacters: .alphanumerics) ?? ""
        var request = URLRequest(url: URL(string: "https://api.mixpanel.com/track")!)
        request.httpMethod = "POST"
        request.setValue("application/x-www-form-urlencoded", forHTTPHeaderField: "Content-Type")
        request.httpBody = Data("data=\(data)".utf8)
        URLSession.shared.dataTask(with: request) { _, _, error in
            if let error { log.warning("Analytics event \(event, privacy: .public) not sent: \(error.localizedDescription, privacy: .public)") }
        }.resume()
    }
}

/// A local notification when an order is on the way, once per launch.
enum OrderNotification {
    private static var sent = false

    static func ask() {
        UNUserNotificationCenter.current().requestAuthorization(options: [.alert, .sound, .badge]) { _, _ in }
    }

    static func onTheWay(_ id: Int) {
        guard !sent else { return }
        sent = true
        let content = UNMutableNotificationContent()
        content.title = "Order #\(id) is on the way"
        content.body = "The courier will arrive today"
        let request = UNNotificationRequest(identifier: "order-\(id)", content: content,
                                            trigger: UNTimeIntervalNotificationTrigger(timeInterval: 1, repeats: false))
        UNUserNotificationCenter.current().add(request)
    }
}
