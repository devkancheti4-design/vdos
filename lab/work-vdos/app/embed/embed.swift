// vdos-embed: one line of text in, Apple's on-device sentence numbers out (512, space-separated), or NONE. Nothing leaves the Mac.
import Foundation
import NaturalLanguage

setvbuf(stdout, nil, _IOLBF, 0)
let model = NLEmbedding.sentenceEmbedding(for: .english)
while let line = readLine() {
    if let m = model, let v = m.vector(for: line.lowercased()) {
        print(v.map { String(format: "%.6f", $0) }.joined(separator: " "))
    } else {
        print("NONE")
    }
    fflush(stdout)
}
