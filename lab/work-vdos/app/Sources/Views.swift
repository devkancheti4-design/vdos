// The window: the DOS in the middle, the orb to talk, what it knows on the right (Claude -> Model L -> All Net), in Liquid Glass.
import SwiftUI

struct ContentView: View {
    @EnvironmentObject var m: AppModel
    var body: some View {
        ZStack {
            Backdrop()
            HStack(alignment: .top, spacing: 16) {
                VStack(spacing: 14) {
                    HeaderBar()
                    TranscriptView()
                    TalkBar(l: m.listener)
                }
                SidebarView().frame(width: 300)
            }
            .padding(.horizontal, 18).padding(.bottom, 18).padding(.top, 30)
        }
        .preferredColorScheme(.dark)
    }
}

struct Backdrop: View {
    @State private var t = false
    var body: some View {
        ZStack {
            LinearGradient(colors: [Color(red: 0.035, green: 0.04, blue: 0.09), Color(red: 0.07, green: 0.055, blue: 0.15)], startPoint: .top, endPoint: .bottom)
            Circle().fill(Color(red: 0.32, green: 0.36, blue: 0.98).opacity(0.33)).frame(width: 560).blur(radius: 130).offset(x: t ? -300 : -200, y: t ? -220 : -130)
            Circle().fill(Color(red: 0.10, green: 0.78, blue: 0.70).opacity(0.22)).frame(width: 480).blur(radius: 130).offset(x: t ? 330 : 240, y: t ? 240 : 170)
            Circle().fill(Color(red: 0.98, green: 0.48, blue: 0.32).opacity(0.16)).frame(width: 400).blur(radius: 130).offset(x: t ? 60 : 150, y: t ? -280 : -210)
        }
        .ignoresSafeArea()
        .onAppear { withAnimation(.easeInOut(duration: 14).repeatForever(autoreverses: true)) { t.toggle() } }
    }
}

struct HeaderBar: View {
    @EnvironmentObject var m: AppModel
    var body: some View {
        HStack(spacing: 12) {
            VStack(alignment: .leading, spacing: 2) {
                Text("vdos").font(.system(size: 30, weight: .semibold, design: .rounded))
                Text("Model L answers · All Nets perfect · Claude teaches")
                    .font(.system(size: 12)).foregroundStyle(.secondary).lineLimit(1).minimumScaleFactor(0.8)
            }
            Spacer(minLength: 8)
            Pill(icon: "brain.head.profile", text: m.brainUp ? "Model L + \(m.commands.count) tasks" : "Starting the brain…", tint: .blue)
            Pill(icon: "graduationcap.fill", text: m.teacherLabel, tint: .orange)
            GaugeRing(value: m.recentCount == 0 ? 0 : Double(m.claudeRecent) / Double(m.recentCount))
        }
    }
}

struct Pill: View {
    let icon: String, text: String, tint: Color
    var body: some View {
        Label(text, systemImage: icon)
            .font(.system(size: 12, weight: .medium))
            .padding(.horizontal, 12).padding(.vertical, 7)
            .glassEffect(.regular.tint(tint.opacity(0.22)), in: Capsule())
    }
}

struct GaugeRing: View {
    let value: Double
    var body: some View {
        ZStack {
            Circle().stroke(.white.opacity(0.12), lineWidth: 5)
            Circle().trim(from: 0, to: max(0.001, value)).stroke(Color.orange, style: StrokeStyle(lineWidth: 5, lineCap: .round)).rotationEffect(.degrees(-90))
            VStack(spacing: 0) {
                Text("\(Int((value * 100).rounded()))%").font(.system(size: 11, weight: .bold, design: .rounded))
                Text("Claude").font(.system(size: 8)).foregroundStyle(.secondary)
            }
        }
        .frame(width: 48, height: 48)
        .help("The training wheels: share of the last 20 requests that needed the teacher")
    }
}

struct TranscriptView: View {
    @EnvironmentObject var m: AppModel
    var body: some View {
        ScrollViewReader { proxy in
            ScrollView {
                LazyVStack(alignment: .leading, spacing: 12) {
                    if m.entries.isEmpty { EmptyHint() }
                    ForEach(m.entries) { e in EntryCard(entry: e).id(e.id) }
                    Color.clear.frame(height: 1).id("bottom")
                }
                .padding(16)
            }
            .onChange(of: m.version) { _, _ in withAnimation(.snappy) { proxy.scrollTo("bottom", anchor: .bottom) } }
        }
        .glassEffect(.regular, in: RoundedRectangle(cornerRadius: 24, style: .continuous))
    }
}

struct EmptyHint: View {
    var body: some View {
        VStack(alignment: .leading, spacing: 10) {
            Text("C:\\DEV>").font(.system(size: 15, weight: .semibold, design: .monospaced)).foregroundStyle(Color(red: 0.55, green: 0.95, blue: 0.75))
            Text("Tap the orb and say something like “what did I change”, “how’s my battery” or “search the web for flights to Delhi”.")
                .font(.system(size: 14)).foregroundStyle(.secondary)
            Text("Something it has never heard goes to the teacher. Whatever happens, Model L and the All Nets learn from it.")
                .font(.system(size: 12)).foregroundStyle(.tertiary)
        }
        .padding(8)
    }
}

struct EntryCard: View {
    @EnvironmentObject var m: AppModel
    let entry: Entry
    var tint: Color { entry.replyID != nil ? .green : entry.tier == "allnet" ? .green : entry.tier == "claude" ? .orange : .blue }
    var offerPrompt: String {
        if entry.kind == "recipe" { return "A new command from the teacher. Add it and run?" }
        if !entry.choices.isEmpty { return "Which one? Say or tap its number (yes sends 1)" }
        return entry.needsClick ? "This one needs a click." : "Run it? (say yes or no)"
    }
    var body: some View {
        VStack(alignment: .leading, spacing: 10) {
            HStack(alignment: .firstTextBaseline, spacing: 10) {
                Image(systemName: entry.replyID == nil ? "waveform" : "bubble.left.fill").foregroundStyle(entry.replyID == nil ? Color.secondary : Color.green)
                Text(entry.replyID == nil ? "“\(entry.said)”" : entry.said).font(.system(size: 17, weight: .medium, design: .rounded))
                Spacer()
                if !entry.who.isEmpty { Badge(who: entry.who) }
            }
            if entry.state == .thinking {
                HStack(spacing: 8) {
                    ProgressView().controlSize(.small)
                    Text(entry.askingTeacher || entry.tier == "claude" ? "Asking the teacher…" : "Thinking…").font(.system(size: 13)).foregroundStyle(.secondary)
                }
            }
            if !entry.argv.isEmpty { DOSBlock(argv: entry.argv, output: entry.output) }
            if !entry.answer.isEmpty {
                Text(entry.answer).font(.system(size: 14)).textSelection(.enabled)
                    .padding(12).frame(maxWidth: .infinity, alignment: .leading)
                    .background(.white.opacity(0.06), in: RoundedRectangle(cornerRadius: 14, style: .continuous))
            }
            if !entry.note.isEmpty { Text(entry.note).font(.system(size: 11)).foregroundStyle(.secondary) }
            if entry.state == .offer && !entry.choices.isEmpty { ChoiceList(entry: entry) }
            if entry.state == .offer {
                HStack(spacing: 10) {
                    Text(offerPrompt)
                        .font(.system(size: 13)).foregroundStyle(.secondary)
                    Spacer()
                    Button(entry.kind == "recipe" ? "Add & run" : "Run") { m.confirm(entry.id, true) }.buttonStyle(.glassProminent).tint(.blue).focusable(false)
                    Button("Not that") { m.confirm(entry.id, false) }.buttonStyle(.glass).focusable(false)
                }
            }
            if entry.state == .reply {
                if entry.replying { ReplyField(entry: entry) }
                else {
                    HStack(spacing: 10) {
                        Text("Reply or no reply?").font(.system(size: 13)).foregroundStyle(.secondary)
                        Spacer()
                        Button("Reply") { m.startReply(entry.id) }.buttonStyle(.glassProminent).tint(.green).focusable(false)
                        Button("No reply") { m.answerReply(entry.id, text: nil) }.buttonStyle(.glass).focusable(false)
                    }
                }
            }
            if entry.state == .ran {
                HStack {
                    Text(entry.stageText).font(.system(size: 11)).foregroundStyle(.secondary)
                    Spacer()
                    if entry.auto { Button("Wrong?") { m.wrong(entry.id) }.buttonStyle(.glass).focusable(false) }
                }
            }
        }
        .padding(16)
        .glassEffect(.regular.tint(tint.opacity(0.08)), in: RoundedRectangle(cornerRadius: 20, style: .continuous))
    }
}

struct ChoiceList: View {                                        // the files Model L listed, each with its own Send
    @EnvironmentObject var m: AppModel
    let entry: Entry
    var body: some View {
        VStack(alignment: .leading, spacing: 6) {
            ForEach(0..<entry.choices.count, id: \.self) { k in ChoiceRow(entry: entry, k: k) }
        }
    }
}

struct ChoiceRow: View {
    @EnvironmentObject var m: AppModel
    let entry: Entry
    let k: Int
    var body: some View {
        HStack(spacing: 10) {
            Text(entry.choices[k]).font(.system(size: 13, design: .monospaced)).lineLimit(1).truncationMode(.middle)
            Spacer()
            if k == 0 {
                Button("Send") { m.pick(entry.id, k + 1) }.buttonStyle(.glassProminent).tint(.green).focusable(false)
            } else {
                Button("Send") { m.pick(entry.id, k + 1) }.buttonStyle(.glass).focusable(false)
            }
        }
        .padding(.horizontal, 10).padding(.vertical, 6)
        .background(Color.white.opacity(k == 0 ? 0.08 : 0.04), in: RoundedRectangle(cornerRadius: 10, style: .continuous))
    }
}

struct ReplyField: View {
    @EnvironmentObject var m: AppModel
    let entry: Entry
    @State private var draft = ""
    @FocusState private var focused: Bool
    var body: some View {
        HStack(spacing: 10) {
            TextField("Your reply to \(entry.replyName)…", text: $draft)
                .textFieldStyle(.plain).font(.system(size: 14)).focused($focused)
                .padding(.horizontal, 12).padding(.vertical, 9)
                .background(.white.opacity(0.07), in: RoundedRectangle(cornerRadius: 12, style: .continuous))
                .onSubmit(send)
            Button("Send", action: send).buttonStyle(.glassProminent).tint(.green).focusable(false)
                .disabled(draft.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty)
            Button("Cancel") { m.cancelReply(entry.id) }.buttonStyle(.glass).focusable(false)
        }
        .onAppear { focused = true }
    }
    private func send() { let t = draft.trimmingCharacters(in: .whitespacesAndNewlines); if !t.isEmpty { m.answerReply(entry.id, text: t) } }
}

struct Badge: View {
    let who: String
    var body: some View {
        let style: (String, Color) = who == "WhatsApp" ? ("bubble.left.and.bubble.right.fill", .green) : who == "All Net" ? ("checkmark.seal.fill", .green) : who == "Model L" ? ("sparkles", .blue)
            : who == "Claude" ? ("graduationcap.fill", .orange) : ("graduationcap", .gray)
        Label(who, systemImage: style.0)
            .font(.system(size: 11, weight: .semibold))
            .padding(.horizontal, 10).padding(.vertical, 5)
            .background(style.1.opacity(0.22), in: Capsule())
            .foregroundStyle(style.1)
    }
}

struct DOSBlock: View {
    let argv: String, output: String
    var body: some View {
        VStack(alignment: .leading, spacing: 6) {
            Text("C:\\DEV> " + argv).font(.system(size: 13, weight: .semibold, design: .monospaced))
                .foregroundStyle(Color(red: 0.55, green: 0.95, blue: 0.75)).textSelection(.enabled)
            if !output.isEmpty {
                ScrollView([.horizontal, .vertical]) {
                    Text(output).font(.system(size: 12, design: .monospaced)).foregroundStyle(.white.opacity(0.86))
                        .textSelection(.enabled).fixedSize(horizontal: true, vertical: true).frame(maxWidth: .infinity, alignment: .leading)
                }
                .frame(maxHeight: 240)
            }
        }
        .padding(12).frame(maxWidth: .infinity, alignment: .leading)
        .background(Color.black.opacity(0.55), in: RoundedRectangle(cornerRadius: 14, style: .continuous))
    }
}

struct TalkBar: View {
    @EnvironmentObject var m: AppModel
    @ObservedObject var l: Listener
    @State private var typed = ""
    var body: some View {
        HStack(spacing: 16) {
            Button { l.toggle() } label: { Orb(listening: l.listening, level: l.level) }
                .buttonStyle(.plain).keyboardShortcut(.space, modifiers: .option).help("Talk (Option-Space)")
            VStack(alignment: .leading, spacing: 8) {
                Text(l.listening ? (l.partial.isEmpty ? "Listening…" : l.partial)
                     : (!l.allowed ? "Allow the microphone and speech recognition for vdos in System Settings"
                        : l.waiting ? "Say \u{201C}hey dos\u{201D} from any app, or tap the orb" : "Tap the orb or press Option-Space, then talk"))
                    .font(.system(size: 16, weight: .medium, design: .rounded))
                    .foregroundStyle(l.listening ? .primary : .secondary).lineLimit(2)
                HStack(spacing: 10) {
                    TextField("…or type it and press Return", text: $typed)
                        .textFieldStyle(.plain).font(.system(size: 13))
                        .onSubmit { let t = typed.trimmingCharacters(in: .whitespaces); if !t.isEmpty { m.heard(t) }; typed = "" }
                    Toggle(isOn: $m.speakReplies) { Image(systemName: m.speakReplies ? "speaker.wave.2.fill" : "speaker.slash.fill") }
                        .toggleStyle(.button).buttonStyle(.glass).help("Speak replies")
                    Toggle(isOn: $l.wakeOn) { Image(systemName: l.wakeOn ? "ear.fill" : "ear") }
                        .toggleStyle(.button).buttonStyle(.glass).help("Listen for \u{201C}hey dos\u{201D} (on this Mac only)")
                }
            }
            Spacer(minLength: 0)
        }
        .padding(14)
        .glassEffect(.regular, in: RoundedRectangle(cornerRadius: 26, style: .continuous))
    }
}

struct Orb: View {
    let listening: Bool, level: CGFloat
    @State private var spin = false
    var body: some View {
        ZStack {
            Circle().fill(AngularGradient(colors: [.blue, .purple, .pink, .orange, .teal, .blue], center: .center))
                .rotationEffect(.degrees(spin ? 360 : 0)).blur(radius: listening ? 5 : 9).opacity(listening ? 1 : 0.6)
            Circle().fill(.black.opacity(0.28)).padding(listening ? 10 - 6 * level : 12)
            Image(systemName: listening ? "waveform" : "mic.fill").font(.system(size: 24, weight: .semibold)).foregroundStyle(.white)
        }
        .frame(width: 74, height: 74)
        .scaleEffect(1 + (listening ? 0.12 * level : 0))
        .animation(.easeOut(duration: 0.12), value: level)
        .onAppear { withAnimation(.linear(duration: 6).repeatForever(autoreverses: false)) { spin = true } }
        .contentShape(Circle())
    }
}

struct SidebarView: View {
    @EnvironmentObject var m: AppModel
    var body: some View {
        VStack(alignment: .leading, spacing: 10) {
            Text("What it knows").font(.system(size: 18, weight: .semibold, design: .rounded))
            HStack(spacing: 6) {
                Label("Claude", systemImage: "graduationcap.fill").foregroundStyle(.orange)
                Image(systemName: "arrow.right").foregroundStyle(.tertiary)
                Label("Model L", systemImage: "sparkles").foregroundStyle(.blue)
                Image(systemName: "arrow.right").foregroundStyle(.tertiary)
                Label("All Net", systemImage: "checkmark.seal.fill").foregroundStyle(.green)
            }
            .font(.system(size: 10, weight: .semibold)).labelStyle(.titleAndIcon)
            ScrollView { LazyVStack(spacing: 8) { ForEach(m.commands) { c in CommandRow(c: c) } } }
            if !m.perms.isEmpty { PermGrid() }
            if !m.seedCheck.isEmpty { Text(m.seedCheck).font(.system(size: 10)).foregroundStyle(.secondary) }
            if !m.teacherNote.isEmpty { Text(m.teacherNote).font(.system(size: 10, weight: .medium)).foregroundStyle(.orange).textSelection(.enabled) }
        }
        .padding(16)
        .glassEffect(.regular, in: RoundedRectangle(cornerRadius: 24, style: .continuous))
    }
}

struct PermGrid: View {
    @EnvironmentObject var m: AppModel
    func look(_ s: String) -> (String, Color, String) {
        switch s {
        case "on": return ("checkmark.circle.fill", .green, "Allowed")
        case "off": return ("xmark.circle.fill", .orange, "Not allowed: click to open its page in System Settings")
        case "ask": return ("questionmark.circle", .gray, "macOS will ask the first time vdos needs it")
        default: return ("minus.circle", .gray, "That app is not running, so this cannot be checked now")
        }
    }
    var body: some View {
        VStack(alignment: .leading, spacing: 6) {
            Text("Mac permissions").font(.system(size: 11, weight: .semibold)).foregroundStyle(.secondary)
            LazyVGrid(columns: [GridItem(.flexible(), spacing: 6), GridItem(.flexible(), spacing: 6)], alignment: .leading, spacing: 6) {
                ForEach(m.perms) { p in
                    let l = look(p.state)
                    Button { m.openSettings(p) } label: {
                        Label(p.label, systemImage: l.0).font(.system(size: 10, weight: .medium)).foregroundStyle(l.1)
                            .frame(maxWidth: .infinity, alignment: .leading).padding(.horizontal, 8).padding(.vertical, 5)
                            .background(l.1.opacity(0.14), in: Capsule())
                    }
                    .buttonStyle(.plain).focusable(false).help(l.2)
                }
            }
        }
    }
}

struct CommandRow: View {
    let c: CommandInfo
    var body: some View {
        VStack(alignment: .leading, spacing: 6) {
            HStack {
                Text(c.name).font(.system(size: 13, weight: .medium))
                Spacer()
                if c.risk != "safe" {
                    Text(c.risk).font(.system(size: 9, weight: .bold)).padding(.horizontal, 6).padding(.vertical, 2).background(.yellow.opacity(0.22), in: Capsule())
                }
            }
            StageTrack(stage: c.stage, streak: c.streak, graduate: c.graduate, fromClaude: c.by == "claude")
            Text(c.stage == "allnet" ? "\(c.lessons) lessons · perfected: runs by itself" : "\(c.lessons) lessons · leads now: \(c.lead) · All Nets \(min(c.streak, c.graduate))/\(c.graduate)")
                .font(.system(size: 10)).foregroundStyle(.secondary)
        }
        .padding(10)
        .background(.white.opacity(0.05), in: RoundedRectangle(cornerRadius: 12, style: .continuous))
        .help(c.argv)
    }
}

struct StageTrack: View {
    let stage: String, streak: Int, graduate: Int, fromClaude: Bool
    var body: some View {
        HStack(spacing: 4) {
            Circle().fill(fromClaude ? Color.orange : Color.orange.opacity(0.25)).frame(width: 8, height: 8)
            Capsule().fill(.white.opacity(0.18)).frame(height: 3)
            Circle().fill(stage == "claude" ? Color.blue.opacity(0.25) : Color.blue).frame(width: 8, height: 8)
            GeometryReader { g in
                ZStack(alignment: .leading) {
                    Capsule().fill(.white.opacity(0.12))
                    Capsule().fill(Color.green).frame(width: g.size.width * (stage == "allnet" ? 1 : min(1, Double(streak) / Double(max(1, graduate)))))
                }
            }
            .frame(height: 3)
            Circle().fill(stage == "allnet" ? Color.green : Color.green.opacity(0.25)).frame(width: 8, height: 8)
        }
        .frame(height: 10)
    }
}
