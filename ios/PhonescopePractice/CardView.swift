import Foundation

/// The photo of a product card, with a deliberate memory leak, for trying Wiresay's leak check.
///
/// The classic mistake: an opened card joins an app-wide list of listeners and never leaves it. The list keeps
/// its 4 MB "photo" alive after the card is closed, so every opened card adds 4 MB that never come back.
/// The page opens a card with `leak` off when the tester's menu says the card frees its memory.
final class CardData {
    /// App-wide "cart changed" listeners: lives as long as the app does
    static var cartListeners: [CardData] = []
    static let photoBytes = 4 * 1024 * 1024

    let photo: UnsafeMutableRawPointer

    init() {
        photo = .allocate(byteCount: Self.photoBytes, alignment: 16)
        // A decoded photo: written through, so the memory is really taken, not just reserved
        for i in stride(from: 0, to: Self.photoBytes, by: 512) {
            photo.storeBytes(of: UInt8(truncatingIfNeeded: i), toByteOffset: i, as: UInt8.self)
        }
    }

    deinit { photo.deallocate() }
}
