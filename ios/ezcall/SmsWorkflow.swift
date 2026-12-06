import CryptoKit
import Foundation

enum SMSAlertTone: String, CaseIterable {
    case system, softChime, doubleChime
    case brightPing = "bright-ping"
    case digitalChime = "digital-chime"
    case echoChime = "echo-chime"
    case glassTap = "glass-tap"
    case pluck
    case softPop = "soft-pop"
    case retroBlip = "retro-blip"
    case bell
    case lowBell = "low-bell"
    case shimmer
    case melodicChime = "melodic-chime"
    case sparkle
    case digitalPulse = "digital-pulse"

    static let preference = "ezcall.smsAlertTone"

    static func selected(in defaults: UserDefaults = .standard) -> Self {
        defaults.string(forKey: preference).flatMap(Self.init(rawValue:)) ?? .system
    }

    var title: String {
        switch self {
        case .system: "System Default"
        case .softChime: "Soft Chime"
        case .doubleChime: "Double Chime"
        case .brightPing: "Bright Ping"
        case .digitalChime: "Digital Chime"
        case .echoChime: "Echo Chime"
        case .glassTap: "Glass Tap"
        case .pluck: "Pluck"
        case .softPop: "Soft Pop"
        case .retroBlip: "Retro Blip"
        case .bell: "Bell"
        case .lowBell: "Low Bell"
        case .shimmer: "Shimmer"
        case .melodicChime: "Melodic Chime"
        case .sparkle: "Sparkle"
        case .digitalPulse: "Digital Pulse"
        }
    }

    var fileName: String? {
        switch self {
        case .system: nil
        case .softChime: "sms-soft-chime.wav"
        case .doubleChime: "sms-double-chime.wav"
        default: "sms-\(rawValue).wav"
        }
    }
}

struct SMSLocal: Codable, Equatable, Sendable {
    var overrides: [String: Bool] = [:]
    var pending: Set<String> = []
    var deleted: Set<String> = []
    var muted: Set<String> = []
    var blocked: Set<String> = []
    var mirrorRead = false
    var pinned: Set<String>? = nil

    func isMuted(_ address: String) -> Bool { matchesThread(address, in: muted) }
    func isBlocked(_ address: String) -> Bool { matchesThread(address, in: blocked) }
    func isPinned(_ address: String) -> Bool { matchesThread(address, in: pinned ?? []) }

    private func matchesThread(_ address: String, in keys: Set<String>) -> Bool {
        let key = smsThreadKey(address)
        return keys.contains(key) || keys.contains { smsThreadKey($0) == key }
    }

    mutating func normalizeThreadSettings() {
        muted = Set(muted.map(smsThreadKey))
        blocked = Set(blocked.map(smsThreadKey))
        if let pinned { self.pinned = Set(pinned.map(smsThreadKey)) }
    }

    mutating func togglePin(_ address: String) {
        var addresses = pinned ?? []
        if addresses.remove(address) == nil { addresses.insert(address) }
        pinned = addresses.isEmpty ? nil : addresses
    }

    func unread(_ sms: RelaySMS) -> Bool {
        if let read = overrides[sms.id] { return !read }
        return sms.direction == "in" && sms.read == false
    }

    mutating func delete(_ ids: Set<String>) {
        deleted.formUnion(ids)
        pending.subtract(ids)
        for id in ids { overrides.removeValue(forKey: id) }
    }
}

struct SMSReadRequest: Encodable {
    struct Item: Encodable { let id: String; let row: Int64 }
    let type = "sms_read"
    let id: String
    let read: Bool
    let items: [Item]
}

struct SMSDeleteRequest: Encodable {
    struct Item: Encodable { let id: String; let row: Int64? }
    let type = "sms_delete"
    let id: String
    let items: [Item]
}

struct SMSReadResult: Decodable { let id: String; let applied: [String] }
struct SMSUnreadBatch: Decodable { let rows: [Int64] }

struct SMSTombstones: Sendable {
    struct Batch: Decodable { let ids: [String] }
    private(set) var ids: Set<String> = []
    private var count = 0

    mutating func add(_ batch: [String]) -> Bool {
        guard (1...100).contains(batch.count), count + batch.count <= 5_000,
              batch.allSatisfy({ $0.utf8.count == 64 && $0.utf8.allSatisfy { (48...57).contains($0) || (97...102).contains($0) } })
        else { return false }
        ids.formUnion(batch)
        count += batch.count
        return true
    }
}

struct ScheduledSMS: Decodable, Identifiable {
    let id: String
    let at: Int64
    let address: String
    let state: String

    var date: Date { Date(timeIntervalSince1970: Double(at) / 1_000) }
}

struct SMSScheduleRequest: Encodable {
    enum Action: String, Encodable { case create = "sms_schedule", list = "sms_schedule_list", cancel = "sms_cancel" }
    let type: Action
    var id = UUID().uuidString.lowercased()
    var address: String?
    var body: String?
    var at: Int64?
    var sim: Int?
    var schedule: String?

    static func create(address: String, body: String, date: Date, sim: Int?, now: Date = .now) -> Self? {
        guard let address = smsDestination(address), !body.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty,
              body.utf8.count <= 1_024, (5...2_592_000).contains(date.timeIntervalSince(now)) else { return nil }
        let at = Int64(date.timeIntervalSince1970 * 1_000)
        // The Sender deduplicates retries of the same request ID, including after a reconnect.
        guard let input = try? JSONEncoder().encode([address, body, String(at), sim.map(String.init) ?? ""]) else { return nil }
        let b = Array(SHA256.hash(data: input).prefix(16))
        let id = UUID(uuid: (b[0], b[1], b[2], b[3], b[4], b[5], b[6], b[7],
                             b[8], b[9], b[10], b[11], b[12], b[13], b[14], b[15]))
        return Self(type: .create, id: id.uuidString.lowercased(), address: address, body: body, at: at, sim: sim)
    }
}

struct SMSScheduleResult: Decodable {
    let ok: Bool
    let items: [ScheduledSMS]?
}

struct SMSPosition: Comparable {
    let date: Int64
    let row: Int64

    init?(_ value: String) {
        let parts = value.split(separator: ":", omittingEmptySubsequences: false)
        guard value.utf8.count <= 39, parts.count == 2, let date = Int64(parts[0]), date >= 0,
              let row = Int64(parts[1]), row >= 0 else { return nil }
        self.date = date
        self.row = row
    }

    init(date: Int64, row: Int64) { self.date = date; self.row = row }

    static func < (left: Self, right: Self) -> Bool {
        (left.date, left.row) < (right.date, right.row)
    }
}

private func smsNumberKey(_ value: String, digits: ClosedRange<Int>) -> String? {
    let source = value.trimmingCharacters(in: .whitespacesAndNewlines)
    var destination = ""
    for character in source {
        if let digit = character.wholeNumberValue, (0...9).contains(digit) {
            destination.append(String(digit))
        } else if character == "+", destination.isEmpty {
            destination.append(character)
        } else if !character.isWhitespace && !"-().".contains(character) {
            return nil
        }
    }
    let count = destination.count - (destination.hasPrefix("+") ? 1 : 0)
    return digits.contains(count) ? destination : nil
}

func smsDestination(_ value: String) -> String? {
    smsNumberKey(value, digits: 7...15)
}

func smsThreadKey(_ address: String) -> String {
    let value = address.trimmingCharacters(in: .whitespacesAndNewlines)
    if let number = smsNumberKey(value, digits: 1...32) {
        return number.hasPrefix("00") && number.count > 4 ? "+" + number.dropFirst(2) : number
    }
    return value.lowercased()
}

enum SMSCode {
    // Keep these patterns in sync with Android Receiver's smsCode.
    private static let keyword = try! NSRegularExpression(
        pattern: #"(?<![\p{L}\p{M}])(?:code|passcode|otp|pin|verification|کد(?:[‌ ]?(?:ورود|تأیید|تایید))?|رمز(?:[‌ ]?عبور)?|تحقق)(?![\p{L}\p{M}])"#,
        options: .caseInsensitive)
    private static let digits = try! NSRegularExpression(pattern: #"(?<![\p{L}\p{M}\p{Nd}])([\p{Nd}]{4,8})(?![\p{L}\p{M}\p{Nd}])"#)

    static func extract(_ text: String) -> String? {
        guard SMSReaction.parse(text) == nil else { return nil }
        if let last = RelayPasscode.originLine(in: text) {
            return RelayPasscode.originBound(last)?.code
        }
        let bounds = NSRange(text.startIndex..., in: text)
        guard keyword.firstMatch(in: text, range: bounds) != nil else { return nil }
        let codes = Set(digits.matches(in: text, range: bounds).compactMap { match -> String? in
            guard let range = Range(match.range(at: 1), in: text),
                  text[..<range.lowerBound].last(where: { !$0.isWhitespace }).map({ $0 != "+" && !$0.isCurrency }) != false
            else { return nil }
            return text[range].compactMap { $0.wholeNumberValue }.map(String.init).joined()
        })
        return codes.count == 1 ? codes.first : nil
    }
}

private extension Character {
    var isCurrency: Bool { unicodeScalars.contains { $0.properties.generalCategory == .currencySymbol } }
}

enum SMSReaction: String, CaseIterable {
    case love = "Loved", like = "Liked", dislike = "Disliked"
    case laugh = "Laughed at", emphasize = "Emphasized", question = "Questioned"

    var label: String {
        switch self {
        case .love: return "Love"
        case .like: return "Like"
        case .dislike: return "Dislike"
        case .laugh: return "Laugh"
        case .emphasize: return "Emphasize"
        case .question: return "Question"
        }
    }

    var emoji: String {
        switch self {
        case .love: return "❤️"
        case .like: return "👍"
        case .dislike: return "👎"
        case .laugh: return "😂"
        case .emphasize: return "‼️"
        case .question: return "❓"
        }
    }

    func message(quoting body: String) -> String { "\(rawValue) “\(body)”" }

    static func parse(_ body: String) -> (SMSReaction, String)? {
        for reaction in allCases {
            let prefix = reaction.rawValue + " “"
            if body.hasPrefix(prefix), body.hasSuffix("”"), body.count > prefix.count + 1 {
                return (reaction, String(body.dropFirst(prefix.count).dropLast()))
            }
        }
        return nil
    }
}
