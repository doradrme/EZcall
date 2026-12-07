import Foundation

struct RelaySIMRoutes: Decodable {
    static let alwaysAskPreference = "ezcall.alwaysAskCallSIM"

    struct Line: Decodable, Identifiable {
        let id: Int
        let label: String
        let calls: Bool
    }

    let lines: [Line]
    let call_default: Int?
    let sms_default: Int?
    let configured: Int?
    let call_selection_required: Bool?

    func available(calls: Bool) -> [Line] { lines.filter { !calls || $0.calls } }

    func defaultLine(calls: Bool) -> Int? {
        let choices = available(calls: calls)
        let preferred = configured.flatMap { id in choices.contains { $0.id == id } ? id : nil }
        return preferred ?? (calls ? call_default : sms_default) ?? (lines.count == 1 ? choices.first?.id : nil)
    }

    var canUseCallDefault: Bool {
        if let call_selection_required { return !call_selection_required }
        // Legacy Sender can silently choose its only mapped account on a dual-SIM phone.
        return defaultLine(calls: true) != nil || lines.count < 2 || available(calls: true).isEmpty
    }

    func requiresCallChoice(alwaysAsk: Bool) -> Bool {
        let choices = available(calls: true)
        return !choices.isEmpty && (!canUseCallDefault || (alwaysAsk && choices.count > 1))
    }
}

enum DialLink {
    static func number(from url: URL) -> String? {
        value(from: url, scheme: "tel").flatMap(number(from:))
    }

    static func messageRecipient(from url: URL) -> String? {
        guard let value = value(from: url, scheme: "im") else { return nil }
        if let number = number(from: value) { return number }
        let email = #"\A[A-Za-z0-9_+%-]+(?:\.[A-Za-z0-9_+%-]+)*@[A-Za-z0-9-]+(?:\.[A-Za-z0-9-]+)+\z"#
        return value.range(of: email, options: .regularExpression) == nil ? nil : value
    }

    private static func value(from url: URL, scheme: String) -> String? {
        guard url.scheme?.lowercased() == scheme, url.absoluteString.utf8.count <= 256 else { return nil }
        return url.absoluteString.dropFirst(scheme.count + 1).removingPercentEncoding
    }

    static func number(from value: String) -> String? {
        var result = ""
        for character in value {
            if character == "+", result.isEmpty {
                result.append(character)
            } else if character.unicodeScalars.count == 1,
                      character.unicodeScalars.allSatisfy(CharacterSet.decimalDigits.contains),
                      let digit = character.wholeNumberValue {
                result.append(String(digit))
            } else if !" -().".contains(character) {
                return nil
            }
        }
        let count = result.first == "+" ? result.count - 1 : result.count
        return (1...32).contains(count) ? result : nil
    }

    static func addressKey(_ address: String) -> String {
        number(from: address) ?? address.lowercased()
    }

    static func threadAddress(for address: String, among threads: [String]) -> String {
        if threads.contains(address) { return address }
        let key = addressKey(address)
        return threads.first { addressKey($0) == key } ?? address
    }
}
