// Listening: say "hey dos" (from any app), or tap the orb / press Option-Space, then talk and stop talking. Speech becomes text on this
// Mac only (requiresOnDeviceRecognition). While vdos waits for "hey dos" it looks at the words only for that phrase: nothing before it is
// kept, shown or sent anywhere, and if this Mac cannot recognise speech on the device, vdos does not wait for the phrase at all.
// The microphone stays on while vdos waits; each recognition run is replaced without a gap, and the last 1.5 s of sound is given to the
// next run, so a "hey dos" said just as one run ends is not lost.
import AppKit
import AVFoundation
import Speech
import SwiftUI

/// the mic's sound, read on the audio thread: the run it goes to now, and the last ~1.5 s of it
final class Feed: @unchecked Sendable {
    private let lock = NSLock()
    private var request: SFSpeechAudioBufferRecognitionRequest?
    private var ring: [AVAudioPCMBuffer] = []
    private var frames: AVAudioFrameCount = 0
    var keep: AVAudioFrameCount = 72_000
    func set(_ r: SFSpeechAudioBufferRecognitionRequest?, replay: Bool) {
        lock.lock(); defer { lock.unlock() }
        request = r
        if replay, let r { for b in ring { r.append(b) } }
    }
    func push(_ b: AVAudioPCMBuffer) {
        lock.lock(); defer { lock.unlock() }
        request?.append(b)
        guard let c = Feed.copy(b) else { return }
        ring.append(c); frames += c.frameLength
        while frames > keep, let f = ring.first { frames -= f.frameLength; ring.removeFirst() }
    }
    func clearRing() { lock.lock(); ring = []; frames = 0; lock.unlock() }
    static func copy(_ b: AVAudioPCMBuffer) -> AVAudioPCMBuffer? {
        guard let c = AVAudioPCMBuffer(pcmFormat: b.format, frameCapacity: b.frameLength) else { return nil }
        c.frameLength = b.frameLength
        let n = Int(b.frameLength), chans = b.format.isInterleaved ? 1 : Int(b.format.channelCount), per = b.format.isInterleaved ? Int(b.format.channelCount) : 1
        if let s = b.floatChannelData, let d = c.floatChannelData { for ch in 0..<chans { d[ch].update(from: s[ch], count: n * per) }; return c }
        if let s = b.int16ChannelData, let d = c.int16ChannelData { for ch in 0..<chans { d[ch].update(from: s[ch], count: n * per) }; return c }
        return nil
    }
}

@MainActor
final class Listener: ObservableObject {
    @Published var listening = false                            // taking a request now
    @Published var waiting = false                              // waiting for "hey dos"
    @Published var partial = ""
    @Published var level: CGFloat = 0
    @Published var allowed = true
    @Published var wakeOn: Bool = UserDefaults.standard.object(forKey: "vdos.wakeOn") as? Bool ?? true {
        didSet { UserDefaults.standard.set(wakeOn, forKey: "vdos.wakeOn"); if wakeOn { resumeWake(after: 0, why: "turned on") } else if waiting { stopAll(); stopMic() } }
    }
    var onFinal: (String) -> Void = { _ in }
    var busy: () -> Bool = { false }                            // vdos itself is talking: its own voice never wakes it
    var onWake: () -> Void = { }                                // "hey dos" heard: the app shows that it listens
    var onDone: () -> Void = { }                                // that request is over
    private var wakeRun = false, wakes = 0, lastOutcome = "none yet", wakeDeadline = Date.distantPast
    private var cur: [String: Any]? = nil                       // the request after the last "hey dos", as counts (never words)
    private var wakeLog: [[String: Any]] = []
    private(set) var lastWake = Date.distantPast
    private(set) var lastWasWake = false                        // the text just given came after "hey dos": a new request, even in a yes/no window
    private let engine = AVAudioEngine()
    private let feed = Feed()
    private var micOn = false
    private let recognizer = SFSpeechRecognizer(locale: Locale(identifier: "en-US"))
    private var request: SFSpeechAudioBufferRecognitionRequest?
    private var task: SFSpeechRecognitionTask?
    private var silence: Timer?, renew: Timer?
    private var delivered = false
    private var session = 0                                     // which recognition run a callback belongs to
    private var restarts = 0, lastWhy = "start", heardCount = 0, lastRunHeard = 0
    private var loudest = 0.0, lastLive = Date.distantPast

    func ask() {
        SFSpeechRecognizer.requestAuthorization { s in Task { @MainActor in self.allowed = (s == .authorized) } }
        AVCaptureDevice.requestAccess(for: .audio) { ok in Task { @MainActor in if !ok { self.allowed = false } } }
    }

    func toggle() { listening ? finish() : start() }

    /// take a request now: the orb, Option-Space, the Finder mic, or the answer to a question vdos asked
    func start() { run(wake: false, replay: false) }

    /// wait for "hey dos" again (after a request, or when it is turned on)
    func resumeWake(after s: Double = 0.8, why: String = "after a request") {
        guard wakeOn else { stopMic(); return }
        DispatchQueue.main.asyncAfter(deadline: .now() + s) { [weak self] in
            guard let self, self.wakeOn, !self.listening, !self.waiting, self.allowed else { return }
            self.feed.clearRing()                               // a request just said must not wake vdos again
            self.lastWhy = why
            self.run(wake: true, replay: false)
        }
    }

    /// "hey dos", "hey vdos", "hi dos"... (as the recognizer writes them): what was said after the last one at or after `from`, or nil
    nonisolated static let wakeRx = try! NSRegularExpression(
        pattern: "\\b(?:hey|hi|hay|okay|ok)[\\s,.!-]*(?:v[\\s.-]?|vee\\s)?(?:dos|doss|dose|das|dhas|dus|duss|doz|dios|vidos)\\b[\\s,.!?:;-]*",
        options: [.caseInsensitive])
    nonisolated static func wake(_ t: String, from: Int = 0) -> (rest: String, start: Int, end: Int)? {
        let ns = t as NSString
        guard let m = wakeRx.matches(in: t, range: NSRange(location: 0, length: ns.length)).last(where: { $0.range.location >= from }) else { return nil }
        let end = m.range.location + m.range.length
        return (ns.substring(from: end).trimmingCharacters(in: .whitespacesAndNewlines), m.range.location, end)
    }
    nonisolated static func afterWake(_ t: String) -> String? { wake(t)?.rest ?? loose(t)?.rest }
    /// "hey does what time is it", "hey those send hi to kabir": what the recognizer often writes for "hey dos" when it is unsure; it
    /// counts only when a request word comes right after, so "hey does it work" or "hey those are nice" never wake vdos
    nonisolated static let looseRx = try! NSRegularExpression(
        pattern: "\\b(?:hey|hi|okay|ok)[\\s,.!-]*(?:does|those|doors|toss|thus|dawes|dust|dosa|duz)\\b[\\s,.!?:;-]*(?=(?:what|whats|what's|send|tell|call|play|copy|open|mute|unmute|take|search|say|show|find|turn|set|whatsapp|text|message|make|start|is|how|when|which|who|google|read|lock|put|give|let|remind|stop|pause|skip|close|quit)\\b)",
        options: [.caseInsensitive])
    nonisolated static func loose(_ t: String, from: Int = 0) -> (rest: String, start: Int, end: Int)? {
        let ns = t as NSString
        guard let m = looseRx.matches(in: t, range: NSRange(location: 0, length: ns.length)).last(where: { $0.range.location >= from }) else { return nil }
        let end = m.range.location + m.range.length
        return (ns.substring(from: end).trimmingCharacters(in: .whitespacesAndNewlines), m.range.location, end)
    }
    /// the phrase in any of the recognizer's guesses (its best first, then up to 4 others)
    nonisolated static func wakeAny(_ texts: [String], from: Int) -> (rest: String, start: Int, end: Int)? {
        for t in texts { if let w = wake(t, from: from) ?? loose(t, from: from) { return w } }
        return nil
    }

    private func startMic() -> Bool {
        if micOn { return true }
        let input = engine.inputNode
        let format = input.outputFormat(forBus: 0)
        feed.keep = AVAudioFrameCount(max(8000, format.sampleRate * 1.5))
        input.removeTap(onBus: 0)
        let feed = self.feed
        input.installTap(onBus: 0, bufferSize: 1024, format: format) { [weak self] buffer, _ in
            feed.push(buffer)
            guard let ch = buffer.floatChannelData?[0] else { return }
            let n = Int(buffer.frameLength); var s: Float = 0
            for i in 0..<n { s += ch[i] * ch[i] }
            let rms = sqrt(s / Float(max(n, 1)))
            Task { @MainActor in
                guard let self else { return }
                if self.listening { self.level = CGFloat(min(1, rms * 14)) }
                if self.waiting { self.loudest = max(self.loudest, Double(rms)); self.liveNote() }
            }
        }
        engine.prepare()
        do { try engine.start() } catch { input.removeTap(onBus: 0); return false }
        micOn = true
        return true
    }

    private func stopMic() {
        guard micOn else { return }
        if engine.isRunning { engine.stop() }
        engine.inputNode.removeTap(onBus: 0)
        micOn = false; level = 0
    }

    private func run(wake: Bool, replay: Bool, afterWake: Bool = false) {
        guard let recognizer, recognizer.isAvailable else { if !wake { allowed = false }; return }
        if wake && !recognizer.supportsOnDeviceRecognition { note("off: this Mac cannot recognise speech on the device"); return }
        stopAll()
        session += 1; let me = session
        partial = ""; delivered = false; wakeRun = afterWake
        let r = SFSpeechAudioBufferRecognitionRequest()
        r.shouldReportPartialResults = true
        r.requiresOnDeviceRecognition = true
        r.contextualStrings = ["hey dos", "hey vdos", "dos", "vdos"]
        request = r
        guard startMic() else { if !wake { allowed = false }; return }
        feed.set(r, replay: replay)
        if afterWake { count("runs") }
        if wake { waiting = true; note("waiting for hey dos") } else { listening = true }
        var woke = false, skip = 0, inRequest = afterWake
        if wake { lastRunHeard = heardCount; heardCount = 0 }
        task = recognizer.recognitionTask(with: r) { [weak self] result, error in
            Task { @MainActor in
                guard let self, me == self.session else { return }
                if let result {
                    let text = result.bestTranscription.formattedString
                    let guesses = [text] + result.transcriptions.dropFirst().prefix(4).map { $0.formattedString }
                    if wake && !woke {                                    // waiting: only the phrase counts, the words are dropped
                        self.heardCount += 1; self.liveNote()
                        guard let w = Listener.wakeAny(guesses, from: skip) else { if result.isFinal { self.restartWake("a pause without the phrase") }; return }
                        if self.busy() { skip = (text as NSString).length; return }   // vdos's own voice
                        self.wokeNow(w.rest.isEmpty ? "pause after hey dos" : "one breath")
                        if w.rest.isEmpty {                               // the usual way, a pause after "hey dos": a fresh run hears only what comes after the chime
                            self.run(wake: false, replay: false, afterWake: true)
                            return
                        }
                        woke = true; skip = w.start                       // said in one breath: this run goes on as the request
                        self.waiting = false; self.listening = true; self.wakeRun = true; self.renew?.invalidate()
                        self.partial = w.rest
                        self.wait(1.8)
                        if result.isFinal { self.end() }
                        return
                    }
                    if woke {                                             // the one-breath request: the words after the phrase, in any guess
                        self.count("results")
                        if let w = Listener.wakeAny(guesses, from: max(0, skip - 40)), !w.rest.isEmpty { self.partial = w.rest }
                        self.wait(1.8)
                        if result.isFinal { self.end() }
                        return
                    }
                    if !inRequest, let w = Listener.wake(text), w.start < 3 {   // "hey dos" said into an open mic (the orb, a yes/no): a request as after a wake
                        inRequest = true; self.wokeNow("hey dos into an open mic")
                        self.wait(max(1, self.wakeDeadline.timeIntervalSinceNow))
                    }
                    let said = inRequest ? Listener.stripWake(text) : text
                    if inRequest { self.count("results"); if !said.isEmpty { self.count("results_with_words") } }
                    if said.isEmpty {                                     // nothing new: words already heard are kept (a last empty result must not erase them)
                        if result.isFinal { if self.partial.isEmpty { self.reopen(inRequest) } else { self.end() } }
                        return
                    }
                    self.partial = said
                    self.wait(inRequest ? 1.8 : 1.3)                      // after "hey dos" a longer pause before vdos takes it as done
                    if result.isFinal { self.end() }
                } else if error != nil {
                    if !wake || woke { self.noteError((error! as NSError).code) }
                    if wake && !woke { self.restartWake("recognizer stopped (\((error! as NSError).code))") }
                    else if self.partial.isEmpty { self.reopen(inRequest) } else { self.end() }
                }
            }
        }
        if wake { renew = Timer.scheduledTimer(withTimeInterval: 50, repeats: false) { [weak self] _ in Task { @MainActor in self?.restartWake("every 50 s") } } }
        else { wait(afterWake ? max(1, wakeDeadline.timeIntervalSinceNow) : 6) }
    }

    /// "hey dos" heard: a chime, the strip on screen, and 8 s to start the request
    private func wokeNow(_ how: String = "") {
        lastWake = Date(); wakes += 1; wakeDeadline = Date().addingTimeInterval(8); wakeRun = true
        cur = ["at": ISO8601DateFormatter().string(from: Date()), "how": how, "runs": 0, "results": 0, "results_with_words": 0, "errors": [Int](), "ended": ""]
        NSSound(named: "Glass")?.play()
        note("heard hey dos")
        onWake()
    }

    private func count(_ k: String) { guard var c = cur else { return }; c[k] = ((c[k] as? Int) ?? 0) + 1; cur = c }
    private func noteError(_ code: Int) { guard var c = cur else { return }; c["errors"] = ((c["errors"] as? [Int]) ?? []) + [code]; cur = c }

    /// the recognizer stopped before any request words: listen again until the time for the request is up
    private func reopen(_ afterWake: Bool) {
        if afterWake && Date() < wakeDeadline { run(wake: false, replay: false, afterWake: true) } else { end() }
    }

    /// a request that starts with "hey dos" anyway (said after tapping the orb): the phrase is not part of it
    nonisolated static func leadingWakeOff(_ t: String) -> String {
        if let w = wake(t), w.start < 3 { return w.rest }
        return t
    }

    /// the request said with "hey dos": the sound given to the request starts a little before, so the phrase (or the end of it) is cut off
    nonisolated static func stripWake(_ t: String) -> String {
        let s = t.trimmingCharacters(in: .whitespacesAndNewlines)
        if let w = wake(s) ?? loose(s), w.start < 40 { return w.rest }
        var words = s.split(separator: " ").map(String.init), dropped = 0
        let bits: Set<String> = ["hey", "hay", "hi", "ok", "okay", "he", "a", "dos", "doss", "dose", "das", "does", "those", "vdos", "v"]
        while let f = words.first, dropped < 3, bits.contains(f.lowercased().trimmingCharacters(in: .punctuationCharacters)) { words.removeFirst(); dropped += 1 }
        return words.joined(separator: " ")
    }

    /// a new waiting run at once, the mic still on, with the last 1.5 s of sound
    private func restartWake(_ why: String) {
        guard waiting else { return }
        restarts += 1; lastWhy = why
        run(wake: true, replay: true)
    }

    private func wait(_ seconds: Double) {
        silence?.invalidate()
        silence = Timer.scheduledTimer(withTimeInterval: seconds, repeats: false) { [weak self] _ in Task { @MainActor in self?.finish() } }
    }

    func finish() {
        guard listening else { return }
        if wakeRun, var c = cur, (c["ended"] as? String ?? "").isEmpty { c["ended"] = partial.isEmpty ? "time ran out with no words" : "pause after the words"; cur = c }
        request?.endAudio()
        feed.set(nil, replay: false)
        listening = false; level = 0
        let me = session                                        // a run started meanwhile is not ended by this one
        DispatchQueue.main.asyncAfter(deadline: .now() + 0.7) { [weak self] in if let self, me == self.session { self.end() } }
    }

    private func stopAll() {
        session += 1                                            // callbacks of the run being stopped are ignored
        silence?.invalidate(); renew?.invalidate()
        feed.set(nil, replay: false)
        task?.cancel(); task = nil; request = nil
        listening = false; waiting = false; level = 0
    }

    private func end() {
        silence?.invalidate()
        feed.set(nil, replay: false)
        task?.cancel(); task = nil; request = nil
        listening = false; level = 0
        let t = partial.trimmingCharacters(in: .whitespacesAndNewlines)
        lastWasWake = wakeRun
        if wakeRun {
            wakeRun = false; onDone(); lastOutcome = t.isEmpty ? "heard hey dos, then no request" : "heard hey dos and a request"
            if var c = cur {
                if (c["ended"] as? String ?? "").isEmpty { c["ended"] = "recognizer finished" }
                c["seconds"] = (Date().timeIntervalSince(lastWake) * 10).rounded() / 10
                c["request_words"] = t.split(separator: " ").count
                wakeLog.append(c); if wakeLog.count > 10 { wakeLog.removeFirst() }
                cur = nil
                let u = URL(fileURLWithPath: NSHomeDirectory()).appendingPathComponent(".vdos/listener-wakes.json")
                if let d = try? JSONSerialization.data(withJSONObject: wakeLog, options: [.prettyPrinted]) { try? d.write(to: u) }
            }
        }
        if !delivered && !t.isEmpty { delivered = true; onFinal(t) }
        if wakeOn { resumeWake() } else { stopMic() }
    }

    /// while waiting, once a second at most: how loud the mic hears things and how many speech results this run got (never any words)
    private func liveNote() {
        guard Date().timeIntervalSince(lastLive) >= 1 else { return }
        lastLive = Date()
        let u = URL(fileURLWithPath: NSHomeDirectory()).appendingPathComponent(".vdos/listener-live.json")
        let o: [String: Any] = ["at": ISO8601DateFormatter().string(from: Date()), "loudest_level_last_second": (loudest * 1000).rounded() / 1000, "results_this_run": heardCount]
        loudest = 0
        if let d = try? JSONSerialization.data(withJSONObject: o) { try? d.write(to: u) }
    }

    /// what the mic is doing, for checking (~/.vdos/listener.json): never any words
    private func note(_ state: String) {
        let u = URL(fileURLWithPath: NSHomeDirectory()).appendingPathComponent(".vdos/listener.json")
        let o: [String: Any] = ["state": state, "at": ISO8601DateFormatter().string(from: Date()), "on_device": recognizer?.supportsOnDeviceRecognition ?? false,
                                "restarts": restarts, "last_restart": lastWhy, "results_in_last_run": lastRunHeard, "wakes": wakes, "last_wake": lastOutcome]
        if let d = try? JSONSerialization.data(withJSONObject: o) { try? d.write(to: u) }
    }

    /// for testing the phrase without the mic: a sound file put at ~/.vdos/wake-test.aiff is read the same way (on this Mac), once with
    /// the "hey dos" hint and once without, while the waiting run pauses (one recognition at a time); the result goes to
    /// ~/.vdos/wake-test.json and the sound file is removed
    private var testing = false
    func testFileIfAny() {
        let dir = URL(fileURLWithPath: NSHomeDirectory()).appendingPathComponent(".vdos")
        let sim = dir.appendingPathComponent("wake-sim")
        if FileManager.default.fileExists(atPath: sim.path) {           // test: as if "hey dos" had just been heard
            try? FileManager.default.removeItem(at: sim)
            if waiting && !listening { wokeNow("simulated"); run(wake: false, replay: false, afterWake: true) }
            return
        }
        let f = dir.appendingPathComponent("wake-test.aiff")
        guard !testing, !listening, FileManager.default.fileExists(atPath: f.path), let recognizer else { return }
        let moved = dir.appendingPathComponent("wake-test-reading.aiff")
        try? FileManager.default.removeItem(at: moved)
        guard (try? FileManager.default.moveItem(at: f, to: moved)) != nil else { return }
        testing = true
        let wasWaiting = waiting
        stopAll()
        var out: [String: Any] = [:]
        func pass(_ hint: Bool, then: @escaping () -> Void) {
            let r = SFSpeechURLRecognitionRequest(url: moved)
            r.requiresOnDeviceRecognition = true; r.shouldReportPartialResults = false
            if hint { r.contextualStrings = ["hey dos", "hey vdos", "dos", "vdos"] }
            var done = false
            recognizer.recognitionTask(with: r) { result, error in
                guard !done, error != nil || result?.isFinal == true else { return }
                done = true
                let heard = result?.bestTranscription.formattedString ?? ""
                let guesses = (result?.transcriptions ?? []).prefix(5).map { $0.formattedString }
                out[hint ? "with_hint" : "plain"] = ["heard": heard, "guesses": guesses, "after_wake": Listener.wakeAny(guesses.isEmpty ? [heard] : guesses, from: 0)?.rest as Any? ?? NSNull(),
                                                     "error": error.map { "\(($0 as NSError).code)" } ?? ""]
                DispatchQueue.main.async { then() }
            }
        }
        pass(false) { pass(true) {
            if let d = try? JSONSerialization.data(withJSONObject: out) { try? d.write(to: dir.appendingPathComponent("wake-test.json")) }
            try? FileManager.default.removeItem(at: moved)
            self.testing = false
            if wasWaiting { self.resumeWake(after: 0.2, why: "after a file test") }
        } }
    }
}
