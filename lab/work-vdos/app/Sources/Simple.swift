// The simple window: blank, one big Mac in the middle that turns into what was asked for, one line of words under it, and a yes/no
// only when vdos waits for one. Click the Mac to talk (or say "hey dos"). The detailed view is one click away (top right).
import SwiftUI

struct RootView: View {
    @EnvironmentObject var m: AppModel
    @AppStorage("vdos.details") private var details = false
    var body: some View {
        ZStack(alignment: .topTrailing) {
            if details { ContentView() } else { SimpleView(l: m.listener) }
            Button { withAnimation(.easeInOut(duration: 0.25)) { details.toggle() } } label: {
                Image(systemName: details ? "macbook" : "list.bullet").font(.system(size: 13, weight: .medium))
                    .foregroundStyle(.secondary).padding(10).contentShape(Rectangle())
            }
            .buttonStyle(.plain).focusable(false)
            .help(details ? "Simple view" : "Details: everything vdos did, files, permissions")
            .padding(.top, 6).padding(.trailing, 8)
        }
    }
}

struct SimpleView: View {
    @EnvironmentObject var m: AppModel
    @ObservedObject var l: Listener
    @Environment(\.colorScheme) private var scheme
    @State private var form: Form = .mac

    var body: some View {
        let e = current
        GeometryReader { g in
            let side = min(g.size.width * 0.6, g.size.height * 0.58)
            VStack(spacing: 0) {
                Spacer(minLength: 16)
                TimelineView(.periodic(from: .now, by: 1)) { t in
                    MorphView(form: form, level: Self.level(e), now: t.date, listening: l.listening, voice: l.level)
                }
                .frame(width: side, height: side)
                .contentShape(Rectangle())
                .onTapGesture { l.toggle() }
                .help("Click and talk, or say \u{201C}hey dos\u{201D}")
                Text(line(e))
                    .font(.system(size: 22, weight: .medium))
                    .multilineTextAlignment(.center)
                    .foregroundStyle(hint(e) ? Color.secondary : Color.primary)
                    .lineLimit(3)
                    .frame(maxWidth: 640)
                    .padding(.horizontal, 32).padding(.top, 14)
                    .contentTransition(.opacity)
                    .animation(.easeInOut(duration: 0.2), value: line(e))
                actions(e).padding(.top, 18)
                Spacer(minLength: 16)
            }
            .frame(maxWidth: .infinity, maxHeight: .infinity)
        }
        .background(scheme == .dark ? Color.black : Color.white)
        .ignoresSafeArea()
        .task(id: key(e)) { await play(e) }
        .onChange(of: l.listening) { _, on in                            // the Mac listens for a new request; a yes or no keeps what was asked for
            let e = current
            if on && !answering(e) { form = .mac } else if !on { Task { await play(e) } }
        }
    }

    /// the newest thing vdos did, unless it is over and a minute old: then the window is blank again
    private var current: Entry? {
        guard let e = m.entries.last else { return nil }
        let waiting = e.state == .offer || e.state == .thinking || e.state == .reply
        return waiting || Date().timeIntervalSince(e.at) < 60 ? e : nil
    }

    private func key(_ e: Entry?) -> String { guard let e else { return "idle" }; return "\(e.id)-\(e.state)-\(e.steps.joined(separator: ","))-\(e.command)" }

    /// a plan of several steps turns into each step's thing in turn, and stays as the last
    private func play(_ e: Entry?) async {
        let fs = forms(e)
        for (i, f) in fs.enumerated() {
            if Task.isCancelled { return }
            if !l.listening || answering(e) { form = f }
            if i < fs.count - 1 { try? await Task.sleep(nanoseconds: 1_400_000_000) }
        }
    }

    private func forms(_ e: Entry?) -> [Form] {
        guard let e else { return [.mac] }
        if e.replyID != nil { return [.message] }
        if e.state == .thinking { return [.mac] }
        let text = [e.argv, e.output, e.answer, e.said].joined(separator: " ")
        if !e.steps.isEmpty { return e.steps.map { Self.form(prim: $0, text: text) } }
        return [Self.form(prim: e.command.isEmpty ? e.said : e.command, text: text)]
    }

    private func hint(_ e: Entry?) -> Bool { !l.listening && e == nil }
    private func answering(_ e: Entry?) -> Bool { e?.state == .offer || e?.state == .reply }

    private func line(_ e: Entry?) -> String {
        if l.listening && !answering(e) { return l.partial.isEmpty ? "Listening\u{2026}" : l.partial }
        guard let e else { return l.waiting ? "Say \u{201C}hey dos\u{201D}" : "Click the Mac and talk" }
        switch e.state {
        case .thinking: return "\u{201C}\(e.said)\u{201D}"
        case .offer: return !e.choices.isEmpty ? "Which one?" : (e.ask.isEmpty ? e.command : e.ask)
        case .ran: return Self.lastLine(e.output)
        case .answered: return Self.lastLine(e.answer.isEmpty ? e.note : e.answer)
        case .failed: return Self.lastLine(e.answer)
        case .reply: return "\(e.replyName) replied: \u{201C}\(e.answer)\u{201D}"
        }
    }

    @ViewBuilder private func actions(_ e: Entry?) -> some View {
        if let e, !l.listening {
            if e.state == .offer {
                VStack(spacing: 14) {
                    if !e.choices.isEmpty {
                        VStack(alignment: .leading, spacing: 4) {
                            ForEach(Array(e.choices.enumerated()), id: \.offset) { i, c in
                                Button { m.pick(e.id, i + 1) } label: {
                                    Text(c).font(.system(size: 13)).lineLimit(1).truncationMode(.middle)
                                        .padding(.horizontal, 12).padding(.vertical, 6).frame(maxWidth: 460, alignment: .leading)
                                        .contentShape(Rectangle())
                                }
                                .buttonStyle(.plain).focusable(false)
                            }
                        }
                    }
                    HStack(spacing: 12) {
                        Button(e.kind == "recipe" ? "Add and run" : (e.choices.isEmpty ? "Yes" : "Send 1")) { m.confirm(e.id, true) }
                            .buttonStyle(.glassProminent).tint(.blue).focusable(false)
                        Button("No") { m.confirm(e.id, false) }.buttonStyle(.glass).focusable(false)
                    }
                    .controlSize(.large)
                }
            } else if e.state == .reply {
                if e.replying { ReplyField(entry: e).frame(maxWidth: 460) }
                else {
                    HStack(spacing: 12) {
                        Button("Reply") { m.startReply(e.id) }.buttonStyle(.glassProminent).tint(.green).focusable(false)
                        Button("No reply") { m.answerReply(e.id, text: nil) }.buttonStyle(.glass).focusable(false)
                    }
                    .controlSize(.large)
                }
            }
        }
    }

    /// the last line of what ran (a plan's last step is its result), without the step numbers
    static func lastLine(_ s: String) -> String {
        let lines = s.split(separator: "\n").map { $0.trimmingCharacters(in: .whitespaces) }.filter { !$0.isEmpty }
        var t = lines.last ?? s
        if let f = t.unicodeScalars.first, (0x2460...0x2468).contains(Int(f.value)) { t = String(t.dropFirst()).trimmingCharacters(in: .whitespaces) }
        return t
    }

    /// the battery's charge from what was read ("Battery 85%, ..."), for the battery form
    static func level(_ e: Entry?) -> CGFloat {
        guard let e else { return 0.8 }
        let s = [e.output, e.argv, e.answer].joined(separator: " ")
        if let r = s.range(of: #"(\d{1,3})%"#, options: .regularExpression), let n = Double(s[r].dropLast()) { return CGFloat(min(100, n) / 100) }
        return 0.8
    }

    /// what a step turns the Mac into: by its building block or mac.py function, and the words of the plan
    static func form(prim: String, text: String) -> Form {
        let p = prim.lowercased(), t = text.lowercased()
        func has(_ s: String...) -> Bool { s.contains { p.contains($0) } }
        switch p {
        case "call": return .phone
        case "meet": return .video
        case "play": return .music
        case "copy": return .document
        case "send":
            let file = t.contains("the file") || t.contains("files") || t.range(of: #"\.(pdf|png|jpe?g|heic|docx?|xlsx?|pptx?|key|mov|mp4|zip)\b"#, options: .regularExpression) != nil
            return file ? .document : .message
        default: break
        }
        if has("battery") { return .battery }
        if has("time_now", "what time", "date", "clock") { return .clock }
        if has("screenshot", "camera", "photo_booth") { return .camera }
        if has("find_file", "finder_selected", "file") { return .document }
        if has("search", "open_website", "google", "safari", "chrome", "browser") { return .search }
        if has("say_aloud", "volume", "mute", "sound", "speak") { return .speaker }
        if has("dark_mode") { return .moon }
        if has("lock") { return .lock }
        if has("notify", "notification", "remind") { return .bell }
        if has("spotify", "music", "now_playing", "song", "tv_", "podcast") { return .music }
        if has("whatsapp_call", "facetime") { return .phone }
        if has("whatsapp_send", "message", "mail") { return .message }
        if has("meet_") { return .video }
        if p.hasSuffix("_open") || p.hasSuffix("_quit") || p.hasPrefix("cmd:open") || p.hasPrefix("open ") { return .app }
        return .mac
    }
}
