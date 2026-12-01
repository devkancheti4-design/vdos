// vdos: talk to your DOS. The app listens (on-device speech), shows the DOS, and starts the brain (Model L + All Nets, Java) and the
// teacher (Claude through the Claude CLI, Python). Everything runs on this Mac; only the teacher's questions go to Claude.
import AppKit
import ApplicationServices
import AVFoundation
import Contacts
import Speech
import SwiftUI
import UserNotifications

@main
struct VDOSApp: App {
    @NSApplicationDelegateAdaptor(AppDelegate.self) var delegate
    @StateObject private var model = AppModel.shared
    var body: some Scene {
        WindowGroup("vdos") {
            RootView()
                .environmentObject(model)
                .frame(minWidth: 1020, minHeight: 680)
                .task { await model.start() }
        }
        .windowStyle(.hiddenTitleBar)
        .handlesExternalEvents(matching: [])                     // a vdos:// link goes to the delegate, not to a new window
    }
}

final class AppDelegate: NSObject, NSApplicationDelegate {
    func applicationWillTerminate(_ notification: Notification) { AppModel.shared.stopChildren() }
    func applicationShouldTerminateAfterLastWindowClosed(_ sender: NSApplication) -> Bool { true }
    /// "Send with vdos" in Finder's right-click menu opens vdos://files?p=/path&p=/path: the mic opens beside them
    func application(_ application: NSApplication, open urls: [URL]) {
        for u in urls where u.scheme == "vdos" && u.host == "files" {
            let paths = URLComponents(url: u, resolvingAgainstBaseURL: false)?.queryItems?.filter { $0.name == "p" }.compactMap { $0.value } ?? []
            Task { @MainActor in AppModel.shared.badge.openFiles(paths.filter { FileManager.default.fileExists(atPath: $0) }) }
        }
    }
}

struct Entry: Identifiable {
    enum State { case thinking, offer, ran, answered, failed, reply }
    let id = UUID()
    var said: String
    var who = "", tier = "", kind = "", command = "", argv = "", output = "", answer = "", note = "", stageText = "", ask = ""
    var offerID: String? = nil
    var replyID: String? = nil, replyName = ""                 // a WhatsApp reply waiting for "reply or no reply"
    var choices: [String] = []                                   // files Model L listed: say or tap a number
    var steps: [String] = []                                     // each step's building block or mac.py function (the simple view's forms)
    let at = Date()
    var state: State = .thinking
    var needsClick = false, auto = false, askingTeacher = false, replying = false
}

/// tells the app when vdos has finished saying something, so it can listen for the answer to its question
final class SpeechDone: NSObject, AVSpeechSynthesizerDelegate {
    var onDone: (AVSpeechUtterance) -> Void = { _ in }
    func speechSynthesizer(_ synthesizer: AVSpeechSynthesizer, didFinish utterance: AVSpeechUtterance) { DispatchQueue.main.async { self.onDone(utterance) } }
}

/// a door that opens once, from any thread
final class Once: @unchecked Sendable {
    private var done = false
    private let lock = NSLock()
    func take() -> Bool { lock.lock(); defer { lock.unlock() }; if done { return false }; done = true; return true }
}

/// one thing macOS lets vdos do (or not): on, off, ask (macOS asks the first time it is needed), idle (that app is not running)
struct Perm: Identifiable {
    let id, label, state, pane: String
}

struct CommandInfo: Identifiable {
    var id: String { name }
    let name, argv, risk, stage, lead, by: String
    let lessons, streak, graduate: Int
}

@MainActor
final class AppModel: ObservableObject {
    static let shared = AppModel()
    @Published var entries: [Entry] = []
    @Published var commands: [CommandInfo] = []
    @Published var brainUp = false
    @Published var teacherMode = "starting"
    @Published var teacherNote = ""
    @Published var teacherSignedIn: Bool? = nil
    @Published var claudeRecent = 0
    @Published var recentCount = 0
    @Published var seedCheck = ""
    @Published var tauNote = ""
    @Published var speakReplies = true
    @Published var version = 0
    @Published var perms: [Perm] = []
    private var refreshes = 0
    let listener = Listener()
    let badge = FinderBadge()                                   // the mic beside a Finder selection
    let hud = WakeHUD()                                         // "Listening…" at the top of the screen after "hey dos"
    var badgeRoute: ((String) -> Void)? = nil                   // what the mic heard goes to the badge, not the window
    private var children: [Process] = []
    private var token = ""
    private let base = URL(string: "http://127.0.0.1:8996")!
    private let synth = AVSpeechSynthesizer()
    private let speechDone = SpeechDone()
    private var knownReplies = Set<String>()
    private var listenAfter: AVSpeechUtterance? = nil         // open the mic when this question has been said
    private var answeringUntil = Date.distantPast              // the mic opened by itself: only answers to the question count
    private var replyTextFor: (id: UUID, until: Date)? = nil   // vdos asked "What should I reply to …?"
    static let yesOffer: Set<String> = ["yes", "yeah", "yep", "run it", "do it", "go ahead", "sure", "ok", "okay", "yes please", "send it", "yes send it", "send",
                                        "call", "call him", "call her", "yes call", "yes call him", "yes call her", "haan", "han", "avunu", "correct", "right"]
    static let noReply: Set<String> = ["no", "nope", "no reply", "don't reply", "dont reply", "do not reply", "ignore", "ignore it", "leave it", "skip", "skip it", "not now", "later", "no thanks"]
    static let yesReply: Set<String> = ["yes", "yeah", "yep", "reply", "yes reply", "reply to it", "reply to him", "reply to her", "ok reply", "okay reply"]
    private let state = URL(fileURLWithPath: NSHomeDirectory()).appendingPathComponent(".vdos")

    var teacherLabel: String {
        switch teacherMode {
        case "claude-cli": return teacherSignedIn == false ? "Claude CLI: sign in needed" : "Claude (CLI)"
        case "stand-in": return "Stand-in teacher"
        case "offline": return "Teacher offline"
        default: return "Teacher starting…"
        }
    }

    func start() async {
        listener.onFinal = { [weak self] text in Task { @MainActor in self?.heard(text) } }
        badge.start(model: self)
        synth.delegate = speechDone
        speechDone.onDone = { [weak self] u in Task { @MainActor in self?.spoke(u) } }
        listener.ask()
        listener.busy = { [weak self] in self?.synth.isSpeaking ?? false }   // vdos's own voice never wakes it
        listener.onWake = { [weak self] in guard let self else { return }; self.synth.stopSpeaking(at: .immediate); self.hud.show(listener: self.listener) }
        listener.onDone = { [weak self] in DispatchQueue.main.asyncAfter(deadline: .now() + 1.5) { self?.hud.hide() } }
        token = (try? String(contentsOf: state.appendingPathComponent("token"), encoding: .utf8))?.trimmingCharacters(in: .whitespacesAndNewlines) ?? ""
        if !(await ping()) { await launchChildren() }
        for _ in 0..<240 { if await ping() { break }; try? await Task.sleep(nanoseconds: 500_000_000) }
        brainUp = await ping()
        listener.resumeWake(after: 1)                           // "hey dos" from any app (on this Mac only; the ear button turns it off)
        Task { await checkPermissions(apps: true) }            // never in the way of the brain: a check that hangs only hangs itself
        while true {
            await refresh(); refreshes += 1
            listener.testFileIfAny()                            // a test sound for "hey dos" (no mic), if one was put there
            if refreshes % 15 == 0 { Task { await checkPermissions(apps: false) } }
            try? await Task.sleep(nanoseconds: 2_000_000_000)
        }
    }

    private func config() -> [String: String] {
        guard let u = Bundle.main.url(forResource: "config", withExtension: "json"), let d = try? Data(contentsOf: u),
              let o = try? JSONSerialization.jsonObject(with: d) as? [String: String] else { return [:] }
        return o
    }

    private func launchChildren() async {
        let c = config()
        guard let java = c["java"], let cls = c["cls"], let modell = c["modell"], let embed = c["embed"], let book = c["book"],
              let root = c["root"], let teacher = c["teacher"] else { return }
        try? FileManager.default.createDirectory(at: state, withIntermediateDirectories: true)
        let brain = Process()
        brain.executableURL = URL(fileURLWithPath: java)
        brain.arguments = ["-Xmx2g", "-cp", cls, "ai.modell.eyes.Brain", "--modell", modell, "--embed", embed, "--book", book, "--root", root]
            + (c["contacts"].map { ["--contacts", $0] } ?? [])
        brain.standardOutput = logHandle("brain.log"); brain.standardError = brain.standardOutput
        try? brain.run(); children.append(brain)
        let tokenFile = state.appendingPathComponent("token")
        for _ in 0..<120 where !FileManager.default.fileExists(atPath: tokenFile.path) { try? await Task.sleep(nanoseconds: 250_000_000) }
        token = (try? String(contentsOf: tokenFile, encoding: .utf8))?.trimmingCharacters(in: .whitespacesAndNewlines) ?? ""
        let t = Process()
        t.executableURL = URL(fileURLWithPath: "/usr/bin/python3")
        t.arguments = [teacher]
        t.standardOutput = logHandle("teacher.log"); t.standardError = t.standardOutput
        try? t.run(); children.append(t)
        if let py = c["mappy"], let serve = c["mapserve"], FileManager.default.fileExists(atPath: serve) {   // the 3-D map of the Mac (mac.py)
            let m = Process()
            m.executableURL = URL(fileURLWithPath: py)
            m.arguments = [serve, "--port", "8987"]
            m.standardOutput = logHandle("macmap.log"); m.standardError = m.standardOutput
            try? m.run(); children.append(m)
        }
    }

    private func logHandle(_ name: String) -> FileHandle? {
        let u = state.appendingPathComponent(name)
        FileManager.default.createFile(atPath: u.path, contents: nil)
        return try? FileHandle(forWritingTo: u)
    }

    func stopChildren() { for p in children where p.isRunning { p.terminate() } }

    // what was said: a yes or no for the offer on screen, "wrong" for something that ran by itself, otherwise a new request
    func heard(_ text: String) {
        if let route = badgeRoute { badgeRoute = nil; route(text); return }
        let t = text.lowercased().trimmingCharacters(in: .whitespacesAndNewlines).trimmingCharacters(in: .punctuationCharacters)
        let byItself = Date() < answeringUntil && !listener.lastWasWake; answeringUntil = .distantPast   // "hey dos …" is a new request, not an answer
        if let e = entries.last(where: { $0.state == .offer }), !e.choices.isEmpty, let n = Self.ordinal(t), n >= 1, n <= e.choices.count {
            pick(e.id, n); return                                  // "two", "the second one": that file, and it goes
        }
        if let r = pendingReply() {                            // a reply is waiting: "no reply", "reply", then the words
            if let a = replyTextFor, a.id == r.id, a.until > Date() { answerReply(r.id, text: text); return }
            if Self.noReply.contains(t) { answerReply(r.id, text: nil); return }
            if Self.yesReply.contains(t) { askReplyText(r.id); return }
            if byItself && !t.hasPrefix("reply") && !t.hasPrefix("respond") {
                if let i = entries.firstIndex(where: { $0.id == r.id }) { entries[i].note = "I heard “\(text)”. Say “no reply”, “reply”, or “reply” and your words." ; version += 1 }
                return
            }
        }
        if let e = entries.last(where: { $0.state == .offer }) {
            if Self.yesOffer.contains(t) {
                if e.needsClick { say("That one needs a click.") } else { confirm(e.id, true) }
                return
            }
            if ["no", "nope", "not that", "wrong", "no thanks", "cancel", "don't", "do not", "stop"].contains(t) { confirm(e.id, false); return }
            if byItself {                                      // the mic opened by itself for "yes or no": nothing else is taken as a request
                if let i = entries.firstIndex(where: { $0.id == e.id }) { entries[i].note = "I heard “\(text)”. Say yes or no, or click Run."; version += 1 }
                return
            }
        }
        if let e = entries.last, e.auto, e.state == .ran, ["wrong", "that's wrong", "not that", "no"].contains(t) { wrong(e.id); return }
        send(text)
    }

    func send(_ text: String) {
        let e = Entry(said: text)
        entries.append(e); version += 1
        Task { apply(await post("/hear", ["text": text]), to: e.id) }
    }

    /** a number for a list of files: "2", "two", "the second one", "send number 2" (speech often writes "to" for two and "for" for four) */
    static func ordinal(_ t: String) -> Int? {
        var x = " " + t.lowercased() + " "
        for w in [" send ", " pick ", " choose ", " the ", " number ", " file ", " please "] { x = x.replacingOccurrences(of: w, with: " ") }
        x = x.replacingOccurrences(of: " one ", with: x.trimmingCharacters(in: .whitespaces) == "one" ? " one " : " ").trimmingCharacters(in: .whitespaces)
        if let n = Int(x) { return n }
        let words = ["one": 1, "first": 1, "1st": 1, "two": 2, "second": 2, "2nd": 2, "to": 2, "too": 2, "three": 3, "third": 3, "3rd": 3,
                     "four": 4, "fourth": 4, "for": 4, "4th": 4, "five": 5, "fifth": 5, "5th": 5]
        return words[x]
    }

    func pick(_ id: UUID, _ n: Int) {
        guard let i = entries.firstIndex(where: { $0.id == id }), let offer = entries[i].offerID else { return }
        entries[i].state = .thinking; entries[i].note = "Sending file \(n)…"; entries[i].choices = []; version += 1
        Task { apply(await post("/pick", ["id": offer, "n": n]), to: id) }
    }

    func confirm(_ id: UUID, _ yes: Bool) {
        guard let i = entries.firstIndex(where: { $0.id == id }), let offer = entries[i].offerID else { return }
        if !yes { entries[i].note = "Not \(entries[i].command): asking the teacher…"; entries[i].askingTeacher = true }
        entries[i].state = .thinking; version += 1
        Task { apply(await post("/confirm", ["id": offer, "yes": yes]), to: id) }
    }

    func wrong(_ id: UUID) {
        guard let i = entries.firstIndex(where: { $0.id == id }), let offer = entries[i].offerID else { return }
        entries[i].note = "That was wrong: asking the teacher…"; entries[i].state = .thinking; entries[i].auto = false; entries[i].askingTeacher = true
        version += 1
        Task { apply(await post("/wrong", ["id": offer]), to: id) }
    }

    private func apply(_ r: [String: Any], to id: UUID) {
        guard let i = entries.firstIndex(where: { $0.id == id }) else { return }
        var e = entries[i]
        let kind = r["kind"] as? String ?? ""
        if let w = r["who"] as? String { e.who = w }
        if let t = r["tier"] as? String { e.tier = t }
        if let n = r["note"] as? String { e.note = n } else if e.askingTeacher { e.note = "" }
        e.askingTeacher = false
        if let o = r["id"] as? String { e.offerID = o }
        if let out = r["output"] as? String {
            e.output = out; e.state = .ran
            if let ran = r["ran"] as? String { e.argv = ran }
            let st = r["stage"] as? String ?? "", sk = r["streak"] as? Int ?? 0, gr = r["graduate"] as? Int ?? 5
            e.stageText = r["stage"] == nil ? "" : st == "allnet" ? "Learned. Its All Nets have it perfect now (\(sk) right in a row): next time it runs by itself."
                : "Learned. Its All Nets: \(min(sk, gr)) of \(gr) right in a row."
            e.auto = r["auto"] as? Bool ?? false
            let ok = (r["exit"] as? Int ?? 0) == 0
            if !ok { say(String(out.split(separator: "\n").first ?? "It did not work.").components(separatedBy: ". ").first ?? "It did not work.") }
            else if !out.hasPrefix("Calling") && !out.contains("\nCalling") && !out.contains(" Calling ") { say("Done.") }   // stay quiet on a call that is starting
        } else if kind == "command" || kind == "recipe" {
            e.kind = kind; e.command = r["command"] as? String ?? ""; e.argv = r["argv"] as? String ?? ""
            e.needsClick = r["needsClick"] as? Bool ?? false; e.state = .offer; e.output = ""; e.answer = ""; e.ask = r["ask"] as? String ?? ""
            e.choices = r["choices"] as? [String] ?? []
            e.steps = r["steps"] as? [String] ?? []
            let u: AVSpeechUtterance?
            switch e.who {
            case "Claude", "Stand-in teacher": u = say(kind == "recipe" ? "I have a new command for that: \(e.command). Add it?" : (e.ask.isEmpty ? "I think you want \(e.command)." : e.ask))
            default: u = say(e.ask.isEmpty ? "\(e.command)?" : e.ask)
            }
            if !e.needsClick && kind != "recipe" && (NSApp.isActive || Date().timeIntervalSince(listener.lastWake) < 40) { listenAfter = u }   // then listen once for yes or no (also after "hey dos" from another app)
        } else if kind == "answer" {
            e.answer = r["text"] as? String ?? ""; e.state = .answered; e.argv = ""; say(e.answer)
        } else if kind == "taught" {
            e.state = .answered
        } else {
            e.answer = r["text"] as? String ?? (r["error"] as? String ?? "Something went wrong."); e.state = .failed; e.argv = ""
        }
        entries[i] = e; version += 1
    }

    @discardableResult func say(_ s: String) -> AVSpeechUtterance? {
        guard speakReplies, !s.isEmpty else { return nil }
        let u = AVSpeechUtterance(string: s)
        u.voice = AVSpeechSynthesisVoice(language: "en-US")
        u.rate = 0.52
        synth.stopSpeaking(at: .immediate)
        synth.speak(u)
        return u
    }

    // ---- replies: someone vdos messaged answered on WhatsApp. Show it here, say it, ask "reply or no reply?", and listen for the answer.
    private func pendingReply() -> Entry? {
        guard let i = entries.lastIndex(where: { $0.state == .reply }) else { return nil }
        return entries[(i + 1)...].contains(where: { $0.state == .offer }) ? nil : entries[i]
    }

    private func announce(_ e: Entry) {
        let u = say("\(e.replyName) replied: \(e.answer). Reply or no reply?")
        if NSApp.isActive { listenAfter = u }
        else { NSApp.requestUserAttention(.informationalRequest); notify(title: "\(e.replyName) replied", body: e.answer) }
    }

    private func spoke(_ u: AVSpeechUtterance) {
        guard let l = listenAfter, l === u else { return }
        listenAfter = nil
        if !listener.listening && listener.allowed { answeringUntil = Date().addingTimeInterval(20); listener.start() }
    }

    private func notify(title: String, body: String) {
        UNUserNotificationCenter.current().requestAuthorization(options: [.alert, .sound]) { ok, _ in
            guard ok else { return }
            let n = UNMutableNotificationContent(); n.title = title; n.body = body; n.sound = .default
            UNUserNotificationCenter.current().add(UNNotificationRequest(identifier: UUID().uuidString, content: n, trigger: nil))
        }
    }

    func startReply(_ id: UUID) {
        guard let i = entries.firstIndex(where: { $0.id == id }) else { return }
        entries[i].replying = true; entries[i].note = ""; replyTextFor = (id, Date().addingTimeInterval(120)); version += 1
    }

    func cancelReply(_ id: UUID) {
        guard let i = entries.firstIndex(where: { $0.id == id }) else { return }
        entries[i].replying = false; replyTextFor = nil; version += 1
    }

    private func askReplyText(_ id: UUID) {
        guard let i = entries.firstIndex(where: { $0.id == id }) else { return }
        let q = "What should I reply to \(entries[i].replyName)?"
        entries[i].replying = true; entries[i].note = q; replyTextFor = (id, Date().addingTimeInterval(60)); version += 1
        listenAfter = say(q)
    }

    /// text nil = no reply; otherwise send it to them on WhatsApp (the same way as any message: Send is pressed if that is turned on)
    func answerReply(_ id: UUID, text: String?) {
        guard let i = entries.firstIndex(where: { $0.id == id }), let rid = entries[i].replyID, entries[i].state == .reply else { return }
        let words = text?.trimmingCharacters(in: .whitespacesAndNewlines) ?? ""
        if text != nil && words.isEmpty { return }
        entries[i].state = .thinking; entries[i].replying = false; entries[i].note = ""; replyTextFor = nil; version += 1
        Task {
            let r = await post("/reply", text == nil ? ["id": rid, "dismiss": true] : ["id": rid, "text": words])
            guard let j = entries.firstIndex(where: { $0.id == id }) else { return }
            if let out = r["output"] as? String {
                entries[j].argv = r["ran"] as? String ?? "vdos:whatsapp-reply"; entries[j].output = out
                entries[j].note = "You replied: “\(words)”"
                say(out.hasPrefix("Sent") ? "Sent." : "It is open in WhatsApp. Press Enter there to send it.")
            } else {
                entries[j].note = r["text"] as? String ?? "Done."
                say(text == nil ? "OK." : entries[j].note)
            }
            entries[j].state = .answered; version += 1
        }
    }

    func refresh() async {
        guard let s = await get("/state") else { brainUp = false; return }
        brainUp = true
        commands = (s["commands"] as? [[String: Any]] ?? []).map {
            CommandInfo(name: $0["name"] as? String ?? "", argv: $0["argv"] as? String ?? "", risk: $0["risk"] as? String ?? "safe",
                        stage: $0["stage"] as? String ?? "modell", lead: $0["lead"] as? String ?? "Model L", by: $0["by"] as? String ?? "book",
                        lessons: $0["lessons"] as? Int ?? 0, streak: $0["streak"] as? Int ?? 0, graduate: $0["graduate"] as? Int ?? 5)
        }
        for r in s["replies"] as? [[String: Any]] ?? [] {
            guard let rid = r["id"] as? String else { continue }
            let st = r["state"] as? String ?? "new"
            if knownReplies.insert(rid).inserted {
                guard st == "new" else { continue }
                var e = Entry(said: "")
                e.replyName = r["name"] as? String ?? "Someone"; e.said = "\(e.replyName) replied"
                e.who = "WhatsApp"; e.answer = r["text"] as? String ?? ""; e.replyID = rid; e.state = .reply
                entries.append(e); version += 1
                announce(e)
            } else if st != "new", let i = entries.firstIndex(where: { $0.replyID == rid && $0.state == .reply }) {
                entries[i].state = .answered; entries[i].replying = false; entries[i].note = st == "replied" ? "Replied." : "No reply."
                if replyTextFor?.id == entries[i].id { replyTextFor = nil }
                version += 1
            }
        }
        claudeRecent = s["claude_recent"] as? Int ?? 0; recentCount = s["recent"] as? Int ?? 0
        seedCheck = s["seed_check"] as? String ?? ""; tauNote = s["tau_note"] as? String ?? ""
        if let t = s["teacher"] as? [String: Any] {
            teacherMode = t["mode"] as? String ?? "offline"
            teacherSignedIn = t["signed_in"] as? Bool
            let err = t["last_error"] as? String ?? ""
            teacherNote = teacherSignedIn == false ? "The Claude CLI is not signed in. In Terminal run: claude auth login" : (err.isEmpty ? "" : err)
        }
    }

    // ---- what macOS lets vdos do: shown in the sidebar (a missing one opens its System Settings page) and kept in ~/.vdos/permissions.json
    nonisolated static func automation(_ bundle: String) -> String {
        if NSRunningApplication.runningApplications(withBundleIdentifier: bundle).isEmpty { return "idle" }   // asking about a closed app can hang
        let t = NSAppleEventDescriptor(bundleIdentifier: bundle)
        switch AEDeterminePermissionToAutomateTarget(t.aeDesc, AEEventClass(typeWildCard), AEEventID(typeWildCard), false) {   // never asks
        case 0: return "on"
        case -1743: return "off"
        case -1744: return "ask"
        default: return "idle"
        }
    }

    /// the same, but gives up after 2 s ("idle") so a slow answer from macOS never holds vdos up
    nonisolated static func automationSoon(_ bundle: String) async -> String {
        await withCheckedContinuation { (c: CheckedContinuation<String, Never>) in
            let once = Once()
            DispatchQueue.global(qos: .utility).async { let r = automation(bundle); if once.take() { c.resume(returning: r) } }
            DispatchQueue.global(qos: .utility).asyncAfter(deadline: .now() + 2) { if once.take() { c.resume(returning: "idle") } }
        }
    }

    private var checking = false
    private var lastApps: [String: String] = [:]

    /// apps: also ask about controlling Chrome, System Events and Spotify (at start and after opening System Settings; not every 30 s)
    func checkPermissions(apps askApps: Bool) async {
        if checking { return }
        checking = true; defer { checking = false }
        let mic: String = { switch AVCaptureDevice.authorizationStatus(for: .audio) { case .authorized: return "on"; case .notDetermined: return "ask"; default: return "off" } }()
        let speech: String = { switch SFSpeechRecognizer.authorizationStatus() { case .authorized: return "on"; case .notDetermined: return "ask"; default: return "off" } }()
        let contacts: String = { switch CNContactStore.authorizationStatus(for: .contacts) { case .authorized: return "on"; case .notDetermined: return "ask"; default: return "off" } }()
        let keys = AXIsProcessTrusted() ? "on" : "off"
        let ns = await UNUserNotificationCenter.current().notificationSettings()
        let notify: String = { switch ns.authorizationStatus { case .authorized, .provisional, .ephemeral: return "on"; case .notDetermined: return "ask"; default: return "off" } }()
        if askApps {
            async let chrome = AppModel.automationSoon("com.google.Chrome")
            async let sysev = AppModel.automationSoon("com.apple.systemevents")
            async let spotify = AppModel.automationSoon("com.spotify.client")
            lastApps = ["chrome": await chrome, "sysev": await sysev, "spotify": await spotify]
        }
        let apps = lastApps
        perms = [
            Perm(id: "mic", label: "Microphone", state: mic, pane: "Privacy_Microphone"),
            Perm(id: "speech", label: "Speech", state: speech, pane: "Privacy_SpeechRecognition"),
            Perm(id: "keys", label: "Press keys", state: keys, pane: "Privacy_Accessibility"),
            Perm(id: "chrome", label: "Chrome", state: apps["chrome"] ?? "idle", pane: "Privacy_Automation"),
            Perm(id: "sysev", label: "System Events", state: apps["sysev"] ?? "idle", pane: "Privacy_Automation"),
            Perm(id: "spotify", label: "Spotify", state: apps["spotify"] ?? "idle", pane: "Privacy_Automation"),
            Perm(id: "contacts", label: "Contacts", state: contacts, pane: "Privacy_Contacts"),
            Perm(id: "notify", label: "Notifications", state: notify, pane: "notifications"),
        ]
        var d: [String: String] = ["checked": Date().ISO8601Format()]
        for p in perms { d[p.id] = p.state }
        if let data = try? JSONSerialization.data(withJSONObject: d, options: [.sortedKeys, .prettyPrinted]) {
            try? data.write(to: state.appendingPathComponent("permissions.json"))
        }
    }

    func openSettings(_ p: Perm) {
        let s = p.pane == "notifications" ? "x-apple.systempreferences:com.apple.Notifications-Settings.extension"
            : "x-apple.systempreferences:com.apple.preference.security?\(p.pane)"
        if let u = URL(string: s) { NSWorkspace.shared.open(u) }
        Task { try? await Task.sleep(nanoseconds: 8_000_000_000); await checkPermissions(apps: true) }
    }

    func api(_ path: String, _ body: [String: Any]) async -> [String: Any] { await post(path, body) }

    /// the badge hands over something that needs the window (a list to pick from, or a click)
    func showInWindow(_ said: String, _ r: [String: Any]) {
        let e = Entry(said: said)
        entries.append(e); version += 1
        apply(r, to: e.id)
        NSApp.activate(ignoringOtherApps: true)
    }

    private func ping() async -> Bool { token.isEmpty ? false : (await get("/state")) != nil }

    private func get(_ path: String) async -> [String: Any]? {
        var q = URLRequest(url: base.appendingPathComponent(path)); q.timeoutInterval = 4
        q.setValue(token, forHTTPHeaderField: "X-VDOS-Token")
        guard let (d, resp) = try? await URLSession.shared.data(for: q), (resp as? HTTPURLResponse)?.statusCode == 200 else { return nil }
        return try? JSONSerialization.jsonObject(with: d) as? [String: Any]
    }

    private func post(_ path: String, _ body: [String: Any]) async -> [String: Any] {
        var q = URLRequest(url: base.appendingPathComponent(path)); q.httpMethod = "POST"; q.timeoutInterval = 200
        q.setValue("application/json", forHTTPHeaderField: "Content-Type"); q.setValue(token, forHTTPHeaderField: "X-VDOS-Token")
        q.httpBody = try? JSONSerialization.data(withJSONObject: body)
        guard let (d, _) = try? await URLSession.shared.data(for: q),
              let o = try? JSONSerialization.jsonObject(with: d) as? [String: Any] else { return ["kind": "cant", "text": "The brain is not answering."] }
        return o
    }
}
