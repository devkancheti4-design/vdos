// The one big Mac in the middle of the window, and what it turns into. Every form (the Mac, a phone, a message, a music note, a clock...)
// is built from the same 14 pieces; a change of form sends the pieces flying apart, flipping, and snapping back one after another
// into the new shape, like a machine refolding itself.
import SwiftUI

enum Form: String, Equatable {
    case mac, phone, message, music, clock, battery, camera, document, video, search, speaker, moon, lock, app, bell
}

enum Tone { case metal, body, glass, black, light, dim, accent, accent2, paper, fold, line, bar, bg, ink, outline, red, yellow, green, dial }

struct Part: Equatable {
    var x: CGFloat, y: CGFloat, w: CGFloat, h: CGFloat          // centre and size, in a 1 x 1 square
    var r: CGFloat = 0.02                                        // corner radius, same units
    var rot: Double = 0                                          // degrees, clockwise
    var tone: Tone = .metal
    var z: Double = 0
    var on = true                                                // false: tucked away inside the main body
    var blur: CGFloat = 0
}

enum Forms {
    static let n = 14

    static func accent(_ f: Form, level: CGFloat) -> (Color, Color) {
        switch f {
        case .mac: return (Color(red: 0.36, green: 0.44, blue: 1.0), Color(red: 1.0, green: 0.42, blue: 0.56))
        case .phone, .video: return (Color(red: 0.20, green: 0.78, blue: 0.35), .white)
        case .message: return (Color(red: 0.15, green: 0.80, blue: 0.42), .white)
        case .music: return (Color(red: 1.0, green: 0.19, blue: 0.34), Color(red: 1.0, green: 0.42, blue: 0.48))
        case .clock: return (Color(red: 1.0, green: 0.58, blue: 0.0), .white)
        case .battery: return (level < 0.2 ? Color(red: 1.0, green: 0.27, blue: 0.23) : Color(red: 0.20, green: 0.78, blue: 0.35), .white)
        case .camera: return (Color(red: 1.0, green: 0.27, blue: 0.23), .white)
        case .document, .search, .speaker, .app, .lock: return (Color(red: 0.0, green: 0.48, blue: 1.0), Color(red: 0.0, green: 0.48, blue: 1.0).opacity(0.45))
        case .moon: return (Color(red: 0.37, green: 0.36, blue: 0.92), .white)
        case .bell: return (Color(red: 1.0, green: 0.27, blue: 0.23), .white)
        }
    }

    /// the pieces of a form; `level` (0-1) is the battery's charge, `now` sets the clock's hands
    static func parts(_ f: Form, level: CGFloat, now: Date) -> [Part] {
        var p: [Part]
        switch f {
        case .mac:
            p = [Part(x: 0.5, y: 0.43, w: 0.76, h: 0.50, r: 0.036, tone: .metal, z: 0),                  // lid
                 Part(x: 0.5, y: 0.43, w: 0.72, h: 0.46, r: 0.022, tone: .glass, z: 1),                  // screen
                 Part(x: 0.5, y: 0.715, w: 0.90, h: 0.046, r: 0.023, tone: .metal, z: 2),                // base
                 Part(x: 0.5, y: 0.745, w: 0.86, h: 0.016, r: 0.008, tone: .body, z: 1.5),               // foot
                 Part(x: 0.5, y: 0.209, w: 0.085, h: 0.022, r: 0.009, tone: .black, z: 3),               // notch
                 Part(x: 0.5, y: 0.704, w: 0.15, h: 0.012, r: 0.006, tone: .body, z: 3),                 // thumb cut
                 Part(x: 0.42, y: 0.47, w: 0.30, h: 0.22, r: 0.11, tone: .accent, z: 2, blur: 18),       // wallpaper light
                 Part(x: 0.60, y: 0.39, w: 0.26, h: 0.20, r: 0.10, tone: .accent2, z: 2, blur: 18)]      // wallpaper light
        case .phone:
            p = [Part(x: 0.5, y: 0.5, w: 0.37, h: 0.74, r: 0.075, tone: .metal, z: 0),
                 Part(x: 0.5, y: 0.5, w: 0.34, h: 0.71, r: 0.064, tone: .glass, z: 1),
                 Part(x: 0.5, y: 0.73, w: 0.11, h: 0.11, r: 0.055, tone: .accent, z: 3),                 // call button
                 Part(x: 0.5, y: 0.73, w: 0.06, h: 0.02, r: 0.01, rot: -35, tone: .light, z: 4),         // handset
                 Part(x: 0.5, y: 0.184, w: 0.10, h: 0.028, r: 0.014, tone: .black, z: 3),                // island
                 Part(x: 0.689, y: 0.36, w: 0.012, h: 0.09, r: 0.006, tone: .metal, z: -1),              // side button
                 Part(x: 0.311, y: 0.33, w: 0.012, h: 0.055, r: 0.006, tone: .metal, z: -1),
                 Part(x: 0.311, y: 0.40, w: 0.012, h: 0.055, r: 0.006, tone: .metal, z: -1),
                 Part(x: 0.5, y: 0.39, w: 0.15, h: 0.15, r: 0.075, tone: .dim, z: 2),                    // avatar
                 Part(x: 0.5, y: 0.50, w: 0.17, h: 0.022, r: 0.011, tone: .light, z: 2),                 // name
                 Part(x: 0.5, y: 0.54, w: 0.10, h: 0.014, r: 0.007, tone: .dim, z: 2)]                   // "calling"
        case .message:
            p = [Part(x: 0.5, y: 0.45, w: 0.72, h: 0.46, r: 0.2, tone: .accent, z: 0),
                 Part(x: 0.29, y: 0.645, w: 0.11, h: 0.11, r: 0.025, rot: 45, tone: .accent, z: -0.5),   // tail
                 Part(x: 0.45, y: 0.36, w: 0.44, h: 0.042, r: 0.021, tone: .light, z: 1),
                 Part(x: 0.5, y: 0.45, w: 0.54, h: 0.042, r: 0.021, tone: .light, z: 1),
                 Part(x: 0.42, y: 0.54, w: 0.38, h: 0.042, r: 0.021, tone: .light, z: 1)]
        case .music:
            p = [Part(x: 0.5, y: 0.5, w: 0.62, h: 0.62, r: 0.14, tone: .accent, z: 0),
                 Part(x: 0.41, y: 0.665, w: 0.15, h: 0.11, r: 0.055, rot: -18, tone: .light, z: 2),      // note heads
                 Part(x: 0.64, y: 0.615, w: 0.15, h: 0.11, r: 0.055, rot: -18, tone: .light, z: 2),
                 Part(x: 0.468, y: 0.47, w: 0.032, h: 0.36, r: 0.016, tone: .light, z: 1),               // stems
                 Part(x: 0.698, y: 0.42, w: 0.032, h: 0.36, r: 0.016, tone: .light, z: 1),
                 Part(x: 0.583, y: 0.272, w: 0.27, h: 0.065, r: 0.016, rot: -12, tone: .light, z: 1)]   // beam
        case .clock:
            let c = Calendar.current, hr = Double(c.component(.hour, from: now) % 12), mi = Double(c.component(.minute, from: now)), se = Double(c.component(.second, from: now))
            func hand(_ a: Double, _ len: CGFloat, _ wid: CGFloat, _ t: Tone, _ z: Double) -> Part {
                let rad = a * .pi / 180
                return Part(x: 0.5 + CGFloat(sin(rad)) * len / 2, y: 0.5 - CGFloat(cos(rad)) * len / 2, w: wid, h: len, r: wid / 2, rot: a, tone: t, z: z)
            }
            func tick(_ a: Double) -> Part {
                let rad = a * .pi / 180
                return Part(x: 0.5 + CGFloat(sin(rad)) * 0.255, y: 0.5 - CGFloat(cos(rad)) * 0.255, w: 0.018, h: 0.055, r: 0.009, rot: a, tone: .ink, z: 2)
            }
            p = [Part(x: 0.5, y: 0.5, w: 0.66, h: 0.66, r: 0.33, tone: .metal, z: 0),
                 Part(x: 0.5, y: 0.5, w: 0.61, h: 0.61, r: 0.305, tone: .dial, z: 1),
                 hand((hr + mi / 60) * 30, 0.17, 0.034, .ink, 3),
                 hand((mi + se / 60) * 6, 0.25, 0.024, .ink, 3.1),
                 hand(se * 6, 0.27, 0.010, .accent, 3.2),
                 Part(x: 0.5, y: 0.5, w: 0.036, h: 0.036, r: 0.018, tone: .accent, z: 4),
                 tick(0), tick(90), tick(180), tick(270)]
        case .battery:
            let lv = max(0.06, min(1, level))
            p = [Part(x: 0.47, y: 0.5, w: 0.64, h: 0.34, r: 0.075, tone: .outline, z: 0),
                 Part(x: 0.47, y: 0.5, w: 0.59, h: 0.29, r: 0.058, tone: .bg, z: 1),
                 Part(x: 0.82, y: 0.5, w: 0.04, h: 0.12, r: 0.02, tone: .outline, z: 0),
                 Part(x: 0.47 - 0.27 + 0.27 * lv, y: 0.5, w: 0.54 * lv, h: 0.24, r: 0.045, tone: .accent, z: 2)]
        case .camera:
            p = [Part(x: 0.5, y: 0.55, w: 0.72, h: 0.46, r: 0.085, tone: .body, z: 0),
                 Part(x: 0.37, y: 0.305, w: 0.20, h: 0.08, r: 0.03, tone: .body, z: -0.5),
                 Part(x: 0.5, y: 0.56, w: 0.32, h: 0.32, r: 0.16, tone: .metal, z: 1),
                 Part(x: 0.5, y: 0.56, w: 0.24, h: 0.24, r: 0.12, tone: .glass, z: 2),
                 Part(x: 0.455, y: 0.515, w: 0.06, h: 0.06, r: 0.03, tone: .dim, z: 3),
                 Part(x: 0.71, y: 0.305, w: 0.10, h: 0.045, r: 0.02, tone: .accent, z: -0.5),
                 Part(x: 0.74, y: 0.43, w: 0.09, h: 0.05, r: 0.015, tone: .light, z: 1)]
        case .document:
            p = [Part(x: 0.5, y: 0.5, w: 0.50, h: 0.66, r: 0.04, tone: .paper, z: 0),
                 Part(x: 0.68, y: 0.225, w: 0.10, h: 0.10, r: 0.022, tone: .fold, z: 1),
                 Part(x: 0.47, y: 0.36, w: 0.32, h: 0.026, r: 0.013, tone: .line, z: 1),
                 Part(x: 0.48, y: 0.43, w: 0.34, h: 0.026, r: 0.013, tone: .line, z: 1),
                 Part(x: 0.46, y: 0.50, w: 0.30, h: 0.026, r: 0.013, tone: .line, z: 1),
                 Part(x: 0.48, y: 0.57, w: 0.34, h: 0.026, r: 0.013, tone: .line, z: 1),
                 Part(x: 0.43, y: 0.64, w: 0.24, h: 0.026, r: 0.013, tone: .line, z: 1),
                 Part(x: 0.5, y: 0.75, w: 0.22, h: 0.065, r: 0.022, tone: .accent, z: 1)]
        case .video:
            p = [Part(x: 0.43, y: 0.5, w: 0.50, h: 0.38, r: 0.085, tone: .accent, z: 0),
                 Part(x: 0.74, y: 0.5, w: 0.18, h: 0.26, r: 0.045, tone: .accent, z: -0.5),
                 Part(x: 0.43, y: 0.5, w: 0.10, h: 0.10, r: 0.05, tone: .light, z: 1)]
        case .search:
            p = [Part(x: 0.44, y: 0.43, w: 0.42, h: 0.42, r: 0.21, tone: .accent, z: 0),
                 Part(x: 0.44, y: 0.43, w: 0.31, h: 0.31, r: 0.155, tone: .bg, z: 1),
                 Part(x: 0.665, y: 0.655, w: 0.075, h: 0.26, r: 0.0375, rot: -45, tone: .accent, z: 0),
                 Part(x: 0.385, y: 0.375, w: 0.09, h: 0.035, r: 0.0175, rot: -40, tone: .accent2, z: 2)]
        case .speaker:
            p = [Part(x: 0.36, y: 0.5, w: 0.12, h: 0.20, r: 0.03, tone: .accent, z: 1),
                 Part(x: 0.45, y: 0.5, w: 0.10, h: 0.36, r: 0.04, tone: .accent, z: 0),
                 Part(x: 0.62, y: 0.5, w: 0.035, h: 0.14, r: 0.0175, tone: .accent, z: 0),
                 Part(x: 0.71, y: 0.5, w: 0.035, h: 0.24, r: 0.0175, tone: .accent, z: 0),
                 Part(x: 0.80, y: 0.5, w: 0.035, h: 0.34, r: 0.0175, tone: .accent, z: 0)]
        case .moon:
            p = [Part(x: 0.48, y: 0.5, w: 0.50, h: 0.50, r: 0.25, tone: .accent, z: 0),
                 Part(x: 0.61, y: 0.41, w: 0.42, h: 0.42, r: 0.21, tone: .bg, z: 1),
                 Part(x: 0.72, y: 0.68, w: 0.04, h: 0.04, r: 0.02, tone: .accent, z: 0),
                 Part(x: 0.80, y: 0.56, w: 0.025, h: 0.025, r: 0.0125, tone: .accent, z: 0),
                 Part(x: 0.26, y: 0.26, w: 0.03, h: 0.03, r: 0.015, tone: .accent, z: 0)]
        case .lock:
            p = [Part(x: 0.5, y: 0.62, w: 0.46, h: 0.36, r: 0.07, tone: .metal, z: 1),
                 Part(x: 0.5, y: 0.40, w: 0.32, h: 0.34, r: 0.16, tone: .outline, z: 0),
                 Part(x: 0.5, y: 0.43, w: 0.21, h: 0.29, r: 0.105, tone: .bg, z: 0.5),
                 Part(x: 0.5, y: 0.60, w: 0.055, h: 0.055, r: 0.0275, tone: .body, z: 2),
                 Part(x: 0.5, y: 0.645, w: 0.024, h: 0.07, r: 0.012, tone: .body, z: 2)]
        case .app:
            p = [Part(x: 0.5, y: 0.5, w: 0.70, h: 0.52, r: 0.045, tone: .paper, z: 0),
                 Part(x: 0.5, y: 0.27, w: 0.70, h: 0.07, r: 0.035, tone: .bar, z: 1),
                 Part(x: 0.22, y: 0.27, w: 0.026, h: 0.026, r: 0.013, tone: .red, z: 2),
                 Part(x: 0.26, y: 0.27, w: 0.026, h: 0.026, r: 0.013, tone: .yellow, z: 2),
                 Part(x: 0.30, y: 0.27, w: 0.026, h: 0.026, r: 0.013, tone: .green, z: 2),
                 Part(x: 0.30, y: 0.52, w: 0.14, h: 0.36, r: 0.02, tone: .bar, z: 1),
                 Part(x: 0.58, y: 0.42, w: 0.36, h: 0.05, r: 0.02, tone: .line, z: 1),
                 Part(x: 0.58, y: 0.52, w: 0.36, h: 0.05, r: 0.02, tone: .line, z: 1),
                 Part(x: 0.56, y: 0.62, w: 0.32, h: 0.05, r: 0.02, tone: .line, z: 1)]
        case .bell:
            p = [Part(x: 0.5, y: 0.46, w: 0.40, h: 0.44, r: 0.2, tone: .accent, z: 0),
                 Part(x: 0.5, y: 0.64, w: 0.54, h: 0.07, r: 0.035, tone: .accent, z: 1),
                 Part(x: 0.5, y: 0.71, w: 0.09, h: 0.09, r: 0.045, tone: .accent, z: -0.5),
                 Part(x: 0.5, y: 0.225, w: 0.06, h: 0.06, r: 0.03, tone: .accent, z: -0.5)]
        }
        let core = p[0]                                          // the pieces a form does not use wait inside its main body
        while p.count < n { p.append(Part(x: core.x, y: core.y, w: 0.02, h: 0.02, r: 0.01, tone: core.tone, z: -2, on: false)) }
        return p
    }
}

struct MorphView: View {
    let form: Form
    var level: CGFloat = 0.8                                     // battery charge for the battery form
    var now: Date = Date()                                       // the clock's time
    var listening = false
    var voice: CGFloat = 0                                       // how loud the owner is speaking, 0-1
    @Environment(\.colorScheme) private var scheme
    @State private var shown: Form = .mac
    @State private var apart = false                             // mid-change: the pieces fly apart
    @State private var phase = 0

    var body: some View {
        GeometryReader { g in
            let side = min(g.size.width, g.size.height)
            let parts = Forms.parts(shown, level: level, now: now)
            let (a1, a2) = Forms.accent(shown, level: level)
            ZStack {
                ForEach(0..<Forms.n, id: \.self) { i in
                    piece(parts[i], i, side, a1, a2)
                }
            }
            .frame(width: side, height: side)
            .position(x: g.size.width / 2, y: g.size.height / 2)
            .compositingGroup()
            .shadow(color: .black.opacity(scheme == .dark ? 0.5 : 0.14), radius: side * 0.03, y: side * 0.015)
        }
        .onAppear { shown = form }
        .onChange(of: form) { _, new in refold(to: new) }
    }

    private func refold(to new: Form) {
        guard new != shown else { return }
        apart = true; phase += 1
        DispatchQueue.main.asyncAfter(deadline: .now() + 0.2) { shown = new; apart = false; phase += 1 }
    }

    @ViewBuilder private func piece(_ p: Part, _ i: Int, _ side: CGFloat, _ a1: Color, _ a2: Color) -> some View {
        let out: CGFloat = apart ? 1.45 : 1                       // fly outward from the middle
        let jx = apart ? CGFloat((i * 37) % 11 - 5) * 0.012 : 0, jy = apart ? CGFloat((i * 53) % 9 - 4) * 0.012 : 0
        let x = 0.5 + (p.x - 0.5) * out + jx, y = 0.5 + (p.y - 0.5) * out + jy
        let breathe: CGFloat = listening && p.blur > 0 ? 1 + voice * 0.6 : 1
        let shrink: CGFloat = apart ? 0.78 : 1
        RoundedRectangle(cornerRadius: max(0, p.r * side), style: .continuous)
            .fill(fill(p.tone, a1, a2))
            .frame(width: max(1, p.w * side * shrink * breathe), height: max(1, p.h * side * shrink * breathe))
            .blur(radius: p.blur * side / 500)
            .rotation3DEffect(.degrees(apart ? Double((i % 3) - 1) * 75 + 20 : 0), axis: i % 2 == 0 ? (x: 0, y: 1, z: 0) : (x: 1, y: 0, z: 0), perspective: 0.6)
            .rotationEffect(.degrees(p.rot + (apart ? Double((i * 29) % 41 - 20) : 0)))
            .opacity(p.on ? 1 : 0)
            .position(x: x * side, y: y * side)
            .zIndex(p.z)
            .animation(.spring(response: apart ? 0.22 : 0.62, dampingFraction: apart ? 0.9 : 0.7)
                .delay(apart ? Double(Forms.n - i) * 0.006 : Double(i) * 0.032), value: phase)
            .animation(.easeInOut(duration: 0.12), value: voice)
    }

    private func fill(_ t: Tone, _ a1: Color, _ a2: Color) -> AnyShapeStyle {
        let dark = scheme == .dark
        func g(_ top: Double, _ bottom: Double) -> AnyShapeStyle {
            AnyShapeStyle(LinearGradient(colors: [Color(white: top), Color(white: bottom)], startPoint: .top, endPoint: .bottom))
        }
        switch t {
        case .metal: return dark ? g(0.66, 0.44) : g(0.90, 0.74)
        case .body: return dark ? g(0.30, 0.20) : g(0.62, 0.50)
        case .glass: return AnyShapeStyle(LinearGradient(colors: [Color(red: 0.10, green: 0.11, blue: 0.15), Color(red: 0.03, green: 0.035, blue: 0.05)], startPoint: .top, endPoint: .bottom))
        case .black: return AnyShapeStyle(Color.black)
        case .light: return AnyShapeStyle(Color.white.opacity(0.96))
        case .dim: return AnyShapeStyle(Color.white.opacity(0.42))
        case .accent: return AnyShapeStyle(LinearGradient(colors: [a1.opacity(0.95), a1], startPoint: .top, endPoint: .bottom))
        case .accent2: return AnyShapeStyle(a2)
        case .paper: return dark ? g(0.93, 0.86) : g(0.995, 0.955)
        case .fold: return dark ? g(0.74, 0.66) : g(0.86, 0.80)
        case .line: return AnyShapeStyle(Color(white: dark ? 0.62 : 0.80))
        case .bar: return AnyShapeStyle(Color(white: dark ? 0.80 : 0.91))
        case .bg: return AnyShapeStyle(dark ? Color.black : Color.white)
        case .ink: return AnyShapeStyle(Color(white: dark ? 0.94 : 0.10))
        case .outline: return AnyShapeStyle(Color(white: dark ? 0.62 : 0.55))
        case .red: return AnyShapeStyle(Color(red: 1.0, green: 0.37, blue: 0.34))
        case .yellow: return AnyShapeStyle(Color(red: 1.0, green: 0.74, blue: 0.18))
        case .green: return AnyShapeStyle(Color(red: 0.16, green: 0.78, blue: 0.25))
        case .dial: return AnyShapeStyle(dark ? Color(white: 0.08) : Color.white)
        }
    }
}
