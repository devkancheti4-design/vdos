// vdos-contacts: a name per line in, the Mac Contacts' best matches out as JSON ([{"name": ..., "phones": [...]}], at most 3). Local only.
import Contacts
import Foundation

setvbuf(stdout, nil, _IOLBF, 0)
let store = CNContactStore()
let gate = DispatchSemaphore(value: 0)
var allowed = false
store.requestAccess(for: .contacts) { ok, _ in allowed = ok; gate.signal() }
gate.wait()
let keys = [CNContactGivenNameKey, CNContactFamilyNameKey, CNContactNicknameKey, CNContactPhoneNumbersKey] as [CNKeyDescriptor]
while let line = readLine() {
    let name = line.trimmingCharacters(in: .whitespaces)
    var found: [[String: Any]] = []
    if allowed, !name.isEmpty, let cs = try? store.unifiedContacts(matching: CNContact.predicateForContacts(matchingName: name), keysToFetch: keys) {
        for c in cs.prefix(3) where !c.phoneNumbers.isEmpty {
            found.append(["name": "\(c.givenName) \(c.familyName)".trimmingCharacters(in: .whitespaces), "phones": c.phoneNumbers.map { $0.value.stringValue }])
        }
    }
    let data = (try? JSONSerialization.data(withJSONObject: found)) ?? Data("[]".utf8)
    print(String(decoding: data, as: UTF8.self))
}
