import SwiftUI
import WebKit

struct ShopView: UIViewRepresentable {
    let phone: Phone
    func makeUIView(context: Context) -> WKWebView { phone.web }
    func updateUIView(_ view: WKWebView, context: Context) {}
}

/// The iPhone around the shop's page. Every request is an ordinary URLSession one, so it follows the phone's proxy and
/// Wiresay sees it; what a page cannot do (the log, a crash, memory that is never freed, a notification) happens here.
/// The page calls `webkit.messageHandlers.phone.postMessage({name, args})`, with the names of Android's MainActivity.
final class Phone: NSObject, ObservableObject, WKScriptMessageHandler, WKNavigationDelegate {
    @Published var screen: Screen?
    let web: WKWebView
    private var ready = false
    /// A link that came before the page was ready for it
    private var waiting: URL?
    /// The photo of the product card that is open
    private var photo: CardData?
    /// The password is being typed: the screen is covered while the app is not in front, so that the list of open apps
    /// shows nothing of it. An iPhone cannot forbid a screenshot, as Android does
    private var hidden = false
    private let cover: UIView = {
        let view = UIVisualEffectView(effect: UIBlurEffect(style: .systemThickMaterial))
        view.autoresizingMask = [.flexibleWidth, .flexibleHeight]
        return view
    }()

    private let session: URLSession = {
        let config = URLSessionConfiguration.ephemeral
        config.timeoutIntervalForRequest = 15
        config.requestCachePolicy = .reloadIgnoringLocalCacheData
        return URLSession(configuration: config)
    }()

    override init() {
        let config = WKWebViewConfiguration()
        web = WKWebView(frame: .zero, configuration: config)
        super.init()
        config.userContentController.add(self, name: "phone")
        web.navigationDelegate = self
        let centre = NotificationCenter.default
        centre.addObserver(forName: UIApplication.willResignActiveNotification, object: nil, queue: .main) { [weak self] _ in
            guard let self, self.hidden else { return }
            self.cover.frame = self.web.bounds
            self.web.addSubview(self.cover)
        }
        centre.addObserver(forName: UIApplication.didBecomeActiveNotification, object: nil, queue: .main) { [weak self] _ in self?.cover.removeFromSuperview() }
        web.isOpaque = false
        web.backgroundColor = UIColor { $0.userInterfaceStyle == .dark ? UIColor(red: 0.086, green: 0.078, blue: 0.071, alpha: 1) : UIColor(red: 0.984, green: 0.976, blue: 0.965, alpha: 1) }
        web.scrollView.bounces = false
        web.scrollView.contentInsetAdjustmentBehavior = .never
        if let page = Bundle.main.url(forResource: "shop", withExtension: "html") {
            web.loadFileURL(page, allowingReadAccessTo: page.deletingLastPathComponent())
        } else {
            log.fault("The shop's page is not in the app")
        }
    }

    /// A deep link: wiresay-practice://orders, wiresay-practice://product/481
    func open(_ url: URL) {
        guard ready else { waiting = url; return }
        call("again", ["link": url.absoluteString])
    }

    func userContentController(_ controller: WKUserContentController, didReceive message: WKScriptMessage) {
        guard let body = message.body as? [String: Any], let name = body["name"] as? String else { return }
        let args = body["args"] as? [Any] ?? []
        switch name {
        case "ready": boot()
        case "send":
            guard args.count >= 6, let id = args[0] as? Int, let method = args[1] as? String, let url = args[2] as? String else { return }
            send(id, method, url, headers: args[3] as? String ?? "{}", body: args[4] as? String ?? "", binary: args[5] as? Bool ?? false)
        case "track":
            let props = (args.count > 1 ? args[1] as? String : nil).flatMap { try? JSONSerialization.jsonObject(with: Data($0.utf8)) as? [String: Any] }
            Analytics.track(args.first as? String ?? "", props ?? [:])
        case "log":
            let text = args.count > 1 ? args[1] as? String ?? "" : ""
            if args.first as? String == "w" { log.warning("\(text, privacy: .public)") } else { log.error("\(text, privacy: .public)") }
        case "crash":
            log.fault("Demo crash: button pressed on purpose")
            fatalError("Demo crash: button pressed on purpose")
        case "card": card(leak: args.first as? Bool ?? true)
        case "live": screen = .live
        case "where": screen = .location
        case "set":
            if let key = args.first as? String, ["card_fixed"].contains(key) { UserDefaults.standard.set(args.count > 1 ? args[1] as? Bool ?? false : false, forKey: key) }
        case "notify": OrderNotification.onTheWay(args.first as? Int ?? 0)
        case "secure": hidden = args.first as? Bool ?? false
        default: log.error("The page asked for \(name, privacy: .public), and an iPhone has no such thing")
        }
    }

    /// The page is drawn and wants to know who it runs on. `-action <name>` at launch does what a tap would: for checks
    /// and for recording videos, with the same names as Android's `-e action`
    private func boot() {
        ready = true
        let args = ProcessInfo.processInfo.arguments
        var info: [String: Any] = [
            "platform": "ios",
            "lang": String((Bundle.main.preferredLocalizations.first ?? "en").prefix(2)),
            "rtl": UIApplication.shared.userInterfaceLayoutDirection == .rightToLeft,
            "version": appVersion,
            "slowStart": false,
            "cardFixed": UserDefaults.standard.bool(forKey: "card_fixed"),
            // A page's letters do not follow the phone's text size by themselves
            "fontScale": Double(UIFontMetrics.default.scaledValue(for: 16) / 16),
        ]
        if let i = args.firstIndex(of: "-action"), i + 1 < args.count { info["action"] = args[i + 1] }
        if let waiting { info["link"] = waiting.absoluteString }
        waiting = nil
        call("boot", info)
    }

    /// The page hears answered(id, status, text, ms); no answer at all is status 0 and a word for why
    private func send(_ id: Int, _ method: String, _ url: String, headers: String, body: String, binary: Bool) {
        guard let address = URL(string: url) else { return answered(id, 0, "offline", 0) }
        var request = URLRequest(url: address)
        request.httpMethod = method
        request.setValue("WiresayPractice/\(appVersion) (iOS \(UIDevice.current.systemVersion))", forHTTPHeaderField: "User-Agent")
        request.setValue(UUID().uuidString, forHTTPHeaderField: "X-Request-Id")
        if let all = try? JSONSerialization.jsonObject(with: Data(headers.utf8)) as? [String: String] {
            for (name, value) in all {
                request.setValue(value, forHTTPHeaderField: name)
                // Three bugs left in on purpose: the token is kept as plain text in the settings and in a file that
                // Files and a cable can read, and it is written to the log
                if name.caseInsensitiveCompare("Authorization") == .orderedSame {
                    let token = value.replacingOccurrences(of: "Bearer ", with: "")
                    UserDefaults.standard.set(token, forKey: "access_token")
                    if let folder = FileManager.default.urls(for: .documentDirectory, in: .userDomainMask).first {
                        try? Data("{\"access_token\": \"\(token)\"}".utf8).write(to: folder.appendingPathComponent("session.json"))
                    }
                    log.notice("Authorization: \(value, privacy: .public)")
                }
            }
        }
        if !body.isEmpty { request.httpBody = Data(body.utf8) }
        let began = Date()
        session.dataTask(with: request) { data, response, error in
            let ms = Int(Date().timeIntervalSince(began) * 1000)
            if let error {
                log.error("\(method, privacy: .public) \(url, privacy: .public) failed: \(error.localizedDescription, privacy: .public)")
                let why: String
                switch (error as? URLError)?.code {
                case .timedOut: why = "timeout"
                case .cannotFindHost, .dnsLookupFailed: why = "host"
                case .secureConnectionFailed, .serverCertificateUntrusted, .serverCertificateHasUnknownRoot,
                     .serverCertificateNotYetValid, .serverCertificateHasBadDate, .clientCertificateRejected: why = "certificate"
                default: why = "offline"
                }
                DispatchQueue.main.async { self.answered(id, 0, why, ms) }
                return
            }
            let status = (response as? HTTPURLResponse)?.statusCode ?? 0
            log.debug("\(method, privacy: .public) \(url, privacy: .public) → \(status)")
            let text = binary ? (data ?? Data()).base64EncodedString() : String(decoding: data ?? Data(), as: UTF8.self)
            DispatchQueue.main.async { self.answered(id, status, text, ms) }
        }.resume()
    }

    private func answered(_ id: Int, _ status: Int, _ text: String, _ ms: Int) {
        let quoted = (try? JSONEncoder().encode(text)).map { String(decoding: $0, as: UTF8.self) } ?? "\"\""
        web.evaluateJavaScript("answered(\(id),\(status),\(quoted),\(ms))")
    }

    private func call(_ function: String, _ info: [String: Any]) {
        guard let data = try? JSONSerialization.data(withJSONObject: info) else { return }
        web.evaluateJavaScript("\(function)(\(String(decoding: data, as: UTF8.self)))")
    }

    /// A product card is opened and its photo is decoded: 4 MB. With `leak` it also joins the app-wide list and stays
    /// there after the card is closed; without it only the photo of the last card is kept
    private func card(leak: Bool) {
        let taken = CardData()
        photo = taken
        if leak { CardData.cartListeners.append(taken) }  // the bug: nothing ever takes it out again
        log.info("Product card opened, leak=\(leak), photos kept=\(CardData.cartListeners.count)")
    }
}
