import SwiftUI

/// An order followed live over a WebSocket: wss://practice.wiresay.com/live (its code is in server/src/live.js).
///
/// The server sends an update every 3 seconds until the order is delivered, about a minute. The screen keeps
/// the connection open, sends a ping every 10 seconds and can send a note to the courier.
///
/// Five bugs are left in on purpose, for Wiresay's checks on a live connection. They are marked below and
/// listed in the README.
@MainActor
final class LiveOrder: NSObject, ObservableObject, URLSessionWebSocketDelegate {
    enum State { case connecting, live, lost(String), delivered }

    static let url = URL(string: "wss://practice.wiresay.com/live")!
    static let order = "1042"
    static let retry: TimeInterval = 2
    static let pingEvery: TimeInterval = 10
    static let noteAnswer: TimeInterval = 2

    @Published var state: State = .connecting
    @Published var lines: [String] = []

    private lazy var session = URLSession(configuration: .default, delegate: self, delegateQueue: .main)
    private var task: URLSessionWebSocketTask?
    private var pings: Timer?
    private var delivered = false
    private var left = false
    private var noteWaiting: String?

    func start() {
        left = false
        connect()
    }

    func again() {
        lines = []
        delivered = false
        connect()
    }

    func leave() {
        left = true
        pings?.invalidate()
        task?.cancel(with: .normalClosure, reason: nil)
        task = nil
    }

    private func connect() {
        guard !left else { return }
        pings?.invalidate()
        task?.cancel(with: .normalClosure, reason: nil)
        state = .connecting
        let mine = session.webSocketTask(with: Self.url)
        task = mine
        mine.resume()
        listen(mine)
    }

    private func listen(_ mine: URLSessionWebSocketTask) {
        mine.receive { [weak self] result in
            Task { @MainActor in
                guard let self, self.task === mine else { return }
                if case .success(let message) = result {
                    if case .string(let text) = message { self.heard(text) }
                    self.listen(mine)
                }
                // A failure is reported once, by urlSession(_:task:didCompleteWithError:) or didCloseWith
            }
        }
    }

    nonisolated func urlSession(_ session: URLSession, webSocketTask: URLSessionWebSocketTask, didOpenWithProtocol protocol: String?) {
        Task { @MainActor in
            guard self.task === webSocketTask else { return }
            log.info("Live order: connected")
            self.state = .live
            // bug left in on purpose: after a reconnect the app asks for everything again ("after": 0)
            // instead of the number of the last update it has, so the earlier updates show twice
            self.say(["type": "hello", "order": Self.order, "after": 0])
            self.pings = Timer.scheduledTimer(withTimeInterval: Self.pingEvery, repeats: true) { [weak self] _ in
                // bug left in on purpose: nobody checks that a pong came back, so a silent server still reads "Live"
                Task { @MainActor in self?.say(["type": "ping"]) }
            }
        }
    }

    nonisolated func urlSession(_ session: URLSession, webSocketTask: URLSessionWebSocketTask,
                                didCloseWith closeCode: URLSessionWebSocketTask.CloseCode, reason: Data?) {
        Task { @MainActor in
            guard self.task === webSocketTask else { return }
            self.task = nil
            self.closed(closeCode.rawValue)
        }
    }

    nonisolated func urlSession(_ session: URLSession, task: URLSessionTask, didCompleteWithError error: Error?) {
        Task { @MainActor in
            guard self.task === task else { return }
            self.task = nil
            let status = (task.response as? HTTPURLResponse)?.statusCode ?? 0
            log.warning("Live order: no connection, \(status > 0 && status != 101 ? "HTTP \(status)" : String(describing: error), privacy: .public)")
            self.pings?.invalidate()
            self.state = .lost(status >= 400 ? "The server refused (\(status)). Trying again…" : "Connection lost. Connecting again…")
            self.later(Self.retry) { self.connect() }
        }
    }

    private func closed(_ code: Int) {
        log.warning("Live order: closed \(code)")
        pings?.invalidate()
        if code == 1000 || delivered {
            state = .delivered
        } else if code == 1011 {
            // bug left in on purpose: the server broke and said so, and the app does nothing:
            // the screen still reads "Live" and no update will ever come
        } else {
            // bug left in on purpose: 1008 means "sign in again", and the app knocks every 2 seconds for ever
            state = .lost("Connection lost. Connecting again…")
            later(Self.retry) { self.connect() }
        }
    }

    private func heard(_ text: String) {
        guard let m = try? JSONSerialization.jsonObject(with: Data(text.utf8)) as? [String: Any] else {
            log.error("Live order: unreadable message \(text, privacy: .public)")
            return
        }
        switch m["type"] as? String {
        case "update":
            let eta = m["eta"] as? Int ?? 0
            let said = m["text"] as? String ?? ""
            lines.append(eta > 0 ? "\(eta) min · \(said)" : said)
            if m["status"] as? String == "DELIVERED" { delivered = true }
        case "note_saved":
            noteWaiting = nil
            lines.append("✓ The courier got your note")
        case "error":
            lines.append("Server: \(m["message"] as? String ?? "")")
        default:
            break  // welcome, pong
        }
    }

    func sendNote() {
        let id = String(UUID().uuidString.prefix(8)).lowercased()
        noteWaiting = id
        lines.append("→ Note: Leave it at the door")
        say(["type": "note", "id": id, "text": "Leave it at the door"])
        // bug left in on purpose: no answer in 2 seconds and the note is sent again, as a new one,
        // so on a slow network the courier gets it twice
        later(Self.noteAnswer) {
            if self.noteWaiting == id { self.say(["type": "note", "id": id + "-2", "text": "Leave it at the door"]) }
        }
    }

    private func say(_ message: [String: Any]) {
        guard let task, let data = try? JSONSerialization.data(withJSONObject: message, options: [.sortedKeys]),
              let text = String(data: data, encoding: .utf8) else { return }
        task.send(.string(text)) { error in
            if let error { log.warning("Live order: not sent, \(String(describing: error), privacy: .public)") }
        }
    }

    private func later(_ seconds: TimeInterval, _ what: @escaping @MainActor () -> Void) {
        DispatchQueue.main.asyncAfter(deadline: .now() + seconds) { [weak self] in
            Task { @MainActor in
                guard let self, !self.left else { return }
                what()
            }
        }
    }
}

struct LiveView: View {
    @StateObject private var order = LiveOrder()

    var body: some View {
        VStack(alignment: .leading, spacing: 12) {
            Text("Order \(LiveOrder.order), live").font(.title2.bold())
            Text(text).font(.subheadline).foregroundStyle(color)
            HStack {
                Button("Send a note to the courier", action: order.sendNote).buttonStyle(.bordered)
                Button("Follow again", action: order.again).buttonStyle(.bordered)
            }
            ScrollViewReader { proxy in
                ScrollView {
                    LazyVStack(alignment: .leading, spacing: 6) {
                        ForEach(Array(order.lines.enumerated()), id: \.offset) { i, line in
                            Text(line).foregroundStyle(.secondary).id(i)
                        }
                    }
                    .frame(maxWidth: .infinity, alignment: .leading)
                }
                .onChange(of: order.lines.count) { _, count in
                    proxy.scrollTo(count - 1, anchor: .bottom)
                }
            }
        }
        .padding(24)
        .frame(maxWidth: .infinity, alignment: .leading)
        .onAppear(perform: order.start)
        .onDisappear(perform: order.leave)
    }

    private var text: String {
        switch order.state {
        case .connecting: return "Connecting…"
        case .live: return "● Live"
        case .lost(let why): return why
        case .delivered: return "Delivered"
        }
    }

    private var color: Color {
        switch order.state {
        case .connecting, .delivered: return .secondary
        case .live: return .green
        case .lost: return .orange
        }
    }
}
