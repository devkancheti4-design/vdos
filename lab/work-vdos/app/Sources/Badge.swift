// The Finder badge: when a file is selected in Finder, a small mic appears beside it. Tap it and say "send this to Kabir" (or
// "WhatsApp to Kabir"): vdos shows what it will do, counts down 3 seconds (Cancel stops it), and sends. It never takes the focus
// from Finder (a non-activating panel), and it only looks at Finder while Finder is the app in front.
import AppKit
import SwiftUI

@MainActor
final class FinderBadge: ObservableObject {
    enum Phase { case idle, listening, working, plan, result }
    @Published var phase: Phase = .idle
    @Published var fileName = ""
    @Published var count = 0
    @Published var text = ""
    @Published var secondsLeft = 0
    private var panel: NSPanel?
    private var timer: Timer?
    private var countdown: Timer?
    private var lastSeen = "", dismissedFor = ""
    private var offerID: String?
    private var givenFiles: [String] = []                       // from Finder's right-click menu
    weak var model: AppModel?

    /// Finder's menu item: these files; show the mic where the pointer is and listen right away
    func openFiles(_ paths: [String]) {
        guard !paths.isEmpty, phase == .idle else { return }
        givenFiles = paths
        count = paths.count; fileName = (paths[0] as NSString).lastPathComponent
        lastSeen = "menu"; dismissedFor = ""
        show(at: NSEvent.mouseLocation)
        tap()
    }

    func start(model: AppModel) {
        self.model = model
        timer = Timer.scheduledTimer(withTimeInterval: 1.0, repeats: true) { [weak self] _ in Task { @MainActor in self?.tick() } }
    }

    private var finderInFront: Bool { NSWorkspace.shared.frontmostApplication?.bundleIdentifier == "com.apple.finder" }

    private func tick() {
        guard phase == .idle else { return }                        // busy: the badge stays where it is
        guard finderInFront else { hide(); return }
        let src = "tell application \"Finder\"\nset s to selection\nif (count of s) = 0 then return \"\"\nreturn ((count of s) as text) & tab & (name of item 1 of s)\nend tell"
        var err: NSDictionary?
        let out = NSAppleScript(source: src)?.executeAndReturnError(&err).stringValue ?? ""
        if out.isEmpty { hide(); lastSeen = ""; dismissedFor = ""; return }
        let parts = out.components(separatedBy: "\t")
        count = Int(parts.first ?? "0") ?? 0
        fileName = parts.count > 1 ? parts[1] : ""
        if out == dismissedFor { return }                           // done with this selection: wait for another
        if out != lastSeen || panel?.isVisible != true { lastSeen = out; show(at: NSEvent.mouseLocation) }
    }

    private func show(at point: NSPoint) {
        if panel == nil {
            let p = NSPanel(contentRect: NSRect(x: 0, y: 0, width: 340, height: 150), styleMask: [.borderless, .nonactivatingPanel],
                            backing: .buffered, defer: false)
            p.isFloatingPanel = true; p.level = .floating; p.backgroundColor = .clear; p.isOpaque = false; p.hasShadow = false
            p.hidesOnDeactivate = false; p.becomesKeyOnlyIfNeeded = true; p.collectionBehavior = [.canJoinAllSpaces, .fullScreenAuxiliary]
            if let model { p.contentView = NSHostingView(rootView: BadgeView(badge: self, listener: model.listener)) }
            panel = p
        }
        panel?.setFrameTopLeftPoint(NSPoint(x: point.x + 16, y: point.y - 4))   // just right of where the file was clicked
        panel?.orderFrontRegardless()
    }

    func hide() { if phase == .idle { panel?.orderOut(nil) } }

    func tap() {
        guard let model else { return }
        phase = .listening; text = ""
        model.badgeRoute = { [weak self] said in self?.heard(said) }
        model.listener.start()
        DispatchQueue.main.asyncAfter(deadline: .now() + 9) { [weak self] in    // nothing said: back to the mic
            guard let self, self.phase == .listening, !model.listener.listening else { return }
            model.badgeRoute = nil; self.phase = .idle
        }
    }

    func heard(_ heardText: String) {
        guard let model else { return }
        var said = heardText.trimmingCharacters(in: .whitespacesAndNewlines)
        let low = said.lowercased()
        if !["mail", "gmail", "e-mail", "email"].contains(where: { low.hasPrefix($0) }) {   // through the mic it is always "send these files to ..."
            var people = said.replacingOccurrences(of: "^(?i)(?:please |can you )?(?:send|share|forward|whats ?app|message)(?: (?:this|these|it|them|that|those|the files?))?(?: (?:on|via|in) whats ?app)?\\s*",
                                                   with: "", options: .regularExpression)
            people = people.replacingOccurrences(of: "^(?i)(?:to|with)\\s+", with: "", options: .regularExpression)
                           .replacingOccurrences(of: "(?i)\\s+(?:on|via|in) whats ?app$", with: "", options: .regularExpression)
            if !people.isEmpty { said = (count > 1 ? "send these to " : "send this to ") + people }
        }
        phase = .working; text = "\u{201C}\(said)\u{201D}"
        var body: [String: Any] = ["text": said, "context": "finder"]
        if !givenFiles.isEmpty { body["files"] = givenFiles }
        Task {
            let r = await model.api("/hear", body)
            let kind = r["kind"] as? String ?? ""
            let choices = r["choices"] as? [String] ?? []
            if kind == "command", let id = r["id"] as? String, (r["needsClick"] as? Bool) != true, choices.isEmpty {
                offerID = id
                text = r["ask"] as? String ?? (r["argv"] as? String ?? "")
                phase = .plan; secondsLeft = 3
                countdown?.invalidate()
                countdown = Timer.scheduledTimer(withTimeInterval: 1.0, repeats: true) { [weak self] t in
                    Task { @MainActor in
                        guard let self else { t.invalidate(); return }
                        self.secondsLeft -= 1
                        if self.secondsLeft <= 0 { t.invalidate(); self.send() }
                    }
                }
            } else if kind == "answer" || kind == "cant" {
                show(result: r["text"] as? String ?? "I could not do that.")
            } else {
                model.showInWindow(said, r)                            // a choice or a click is needed: the vdos window takes it
                finish()
            }
        }
    }

    func send() {
        guard let model, let id = offerID else { return }
        phase = .working; text = "Sending\u{2026}"
        Task {
            let r = await model.api("/confirm", ["id": id, "yes": true])
            let out = (r["output"] as? String ?? r["text"] as? String ?? "Done.").components(separatedBy: "\n").last ?? ""
            show(result: out.replacingOccurrences(of: "^[\u{2460}-\u{2468}] ", with: "", options: .regularExpression))
        }
    }

    func cancel() {
        countdown?.invalidate(); offerID = nil
        show(result: "Cancelled: nothing was sent.")
    }

    private func show(result: String) {
        text = result; phase = .result
        DispatchQueue.main.asyncAfter(deadline: .now() + 4) { [weak self] in self?.finish() }
    }

    func finish() {
        guard phase != .idle || panel?.isVisible == true else { return }
        countdown?.invalidate(); model?.badgeRoute = nil; givenFiles = []
        dismissedFor = lastSeen; phase = .idle; text = ""; panel?.orderOut(nil)
    }
}

struct BadgeView: View {
    @ObservedObject var badge: FinderBadge
    @ObservedObject var listener: Listener
    var body: some View {
        VStack(alignment: .leading, spacing: 0) {
            if badge.phase == .idle {
                Button { badge.tap() } label: { MicDot(active: false) }
                    .buttonStyle(.plain)
                    .help(badge.count > 1 ? "Say what to do with these \(badge.count) files" : "Say what to do with \u{201C}\(badge.fileName)\u{201D}")
            } else {
                card
            }
            Spacer(minLength: 0)
        }
        .frame(width: 340, height: 150, alignment: .topLeading)
    }

    private var card: some View {
        VStack(alignment: .leading, spacing: 8) {
            HStack(spacing: 8) {
                MicDot(active: badge.phase == .listening).scaleEffect(0.7).frame(width: 26, height: 26)
                Text(badge.count > 1 ? "\(badge.count) files selected" : badge.fileName)
                    .font(.system(size: 12, weight: .semibold)).lineLimit(1).truncationMode(.middle)
                Spacer()
            }
            Text(badge.phase == .listening ? (listener.partial.isEmpty ? "Say it: \u{201C}send this to Kabir\u{201D}" : listener.partial) : badge.text)
                .font(.system(size: 12)).foregroundStyle(.white.opacity(0.9)).lineLimit(3)
            if badge.phase == .plan {
                HStack {
                    Text("Sending in \(badge.secondsLeft)\u{2026}").font(.system(size: 11)).foregroundStyle(.secondary)
                    Spacer()
                    Button("Cancel") { badge.cancel() }.buttonStyle(.glass).focusable(false)
                    Button("Send now") { badge.send() }.buttonStyle(.glassProminent).tint(.green).focusable(false)
                }
            }
        }
        .padding(12)
        .frame(width: 320, alignment: .leading)
        .background(Color(red: 0.07, green: 0.08, blue: 0.16).opacity(0.94), in: RoundedRectangle(cornerRadius: 16, style: .continuous))
        .overlay(RoundedRectangle(cornerRadius: 16, style: .continuous).stroke(Color.white.opacity(0.12)))
    }
}

struct MicDot: View {
    let active: Bool
    var body: some View {
        ZStack {
            Circle().fill(AngularGradient(colors: [.blue, .purple, .pink, .orange, .teal, .blue], center: .center)).opacity(active ? 1 : 0.85)
            Circle().fill(.black.opacity(0.3)).padding(4)
            Image(systemName: active ? "waveform" : "mic.fill").font(.system(size: 14, weight: .semibold)).foregroundStyle(.white)
        }
        .frame(width: 34, height: 34)
        .shadow(color: .black.opacity(0.35), radius: 4, y: 2)
        .contentShape(Circle())
    }
}

/// after "hey dos" from any app: a strip at the top of the screen with what vdos hears, so the owner sees it listens (it never takes the focus)
@MainActor
final class WakeHUD {
    private var panel: NSPanel?
    func show(listener: Listener) {
        if panel == nil {
            let p = NSPanel(contentRect: NSRect(x: 0, y: 0, width: 440, height: 70), styleMask: [.borderless, .nonactivatingPanel], backing: .buffered, defer: false)
            p.isFloatingPanel = true; p.level = .statusBar; p.backgroundColor = .clear; p.isOpaque = false; p.hasShadow = true
            p.hidesOnDeactivate = false; p.ignoresMouseEvents = true; p.collectionBehavior = [.canJoinAllSpaces, .fullScreenAuxiliary]
            p.contentView = NSHostingView(rootView: WakeHUDView(listener: listener))
            panel = p
        }
        if let f = NSScreen.main?.visibleFrame { panel?.setFrameTopLeftPoint(NSPoint(x: f.midX - 220, y: f.maxY - 10)) }
        panel?.orderFrontRegardless()
    }
    func hide() { panel?.orderOut(nil) }
}

struct WakeHUDView: View {
    @ObservedObject var listener: Listener
    var body: some View {
        HStack(spacing: 10) {
            MicDot(active: true).scaleEffect(0.75).frame(width: 28, height: 28)
            Text(listener.partial.isEmpty ? "Listening\u{2026} say it" : listener.partial)
                .font(.system(size: 14, weight: .medium)).foregroundStyle(.white).lineLimit(2)
            Spacer(minLength: 0)
        }
        .padding(12)
        .frame(width: 420, alignment: .leading)
        .background(Color(red: 0.07, green: 0.08, blue: 0.16).opacity(0.94), in: RoundedRectangle(cornerRadius: 16, style: .continuous))
        .overlay(RoundedRectangle(cornerRadius: 16, style: .continuous).stroke(Color.white.opacity(0.12)))
        .padding(10)
    }
}
