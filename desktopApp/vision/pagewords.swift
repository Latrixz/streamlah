// The words on a manga page, read with Apple's Vision (on the Mac itself: nothing is sent), for StreamLah to translate.
// pagewords <picture> <language, as "ko", or "-"> prints a JSON list of blocks: x, y, w, h (pixels from the top left), text, lines.
// A tall webtoon slice is read in overlapping pieces, so its words aren't shrunk to nothing; lines close together are one block (a balloon).
import Foundation
import Vision
import CoreGraphics
import ImageIO

struct Line { var x: Double; var y: Double; var w: Double; var h: Double; var text: String }

let args = CommandLine.arguments
guard args.count >= 2, let src = CGImageSourceCreateWithURL(URL(fileURLWithPath: args[1]) as CFURL, nil),
      let image = CGImageSourceCreateImageAtIndex(src, 0, nil) else { print("null"); exit(1) }
let lang = args.count >= 3 ? args[2].lowercased() : "-"
let languages: [String] = {
    switch lang.split(separator: "-").first.map(String.init) ?? lang {
    case "ko": return ["ko-KR", "en-US"]
    case "ja": return ["ja-JP", "en-US"]
    case "zh": return lang.contains("hant") || lang.contains("tw") || lang.contains("hk") ? ["zh-Hant", "en-US"] : ["zh-Hans", "en-US"]
    case "-", "", "all", "multi", "other": return ["en-US"]
    default: return [lang]
    }
}()
let spaced = !(lang.hasPrefix("ja") || lang.hasPrefix("zh"))

let W = image.width, H = image.height
let step = max(1200, Int(Double(W) * 1.5)), overlap = min(step / 4, 400)
var lines: [Line] = []
var top = 0
while top < H {
    let bottom = min(H, top + step)
    guard let piece = image.cropping(to: CGRect(x: 0, y: top, width: W, height: bottom - top)) else { break }
    let request = VNRecognizeTextRequest()
    request.recognitionLevel = .accurate
    request.usesLanguageCorrection = true
    request.recognitionLanguages = languages
    try? VNImageRequestHandler(cgImage: piece, options: [:]).perform([request])
    let ph = Double(bottom - top)
    for o in request.results ?? [] {
        guard let t = o.topCandidates(1).first?.string.trimmingCharacters(in: .whitespaces), !t.isEmpty else { continue }
        let b = o.boundingBox  // 0 to 1, from the bottom left
        let l = Line(x: b.minX * Double(W), y: Double(top) + (1 - b.maxY) * ph, w: b.width * Double(W), h: b.height * ph, text: t)
        // Found twice where the pieces overlap: kept once.
        let cx = l.x + l.w / 2, cy = l.y + l.h / 2
        if lines.contains(where: { cx >= $0.x && cx <= $0.x + $0.w && cy >= $0.y && cy <= $0.y + $0.h }) { continue }
        lines.append(l)
    }
    if bottom >= H { break }
    top = bottom - overlap
}

// Lines one under another, overlapping across and close down, are one balloon's.
lines.sort { $0.y < $1.y }
var blocks: [(x: Double, y: Double, r: Double, b: Double, lines: [Line])] = []
for l in lines {
    if let i = blocks.lastIndex(where: { k in
        let gap = l.y - k.b, lh = k.lines.last!.h
        let across = min(k.r, l.x + l.w) - max(k.x, l.x)
        return gap < lh * 0.9 && gap > -lh * 0.5 && across > min(l.w, k.r - k.x) * 0.3
    }) {
        blocks[i].x = min(blocks[i].x, l.x); blocks[i].r = max(blocks[i].r, l.x + l.w); blocks[i].b = max(blocks[i].b, l.y + l.h); blocks[i].lines.append(l)
    } else { blocks.append((l.x, l.y, l.x + l.w, l.y + l.h, [l])) }
}

let out: [[String: Any]] = blocks.compactMap { k in
    let text = k.lines.map { $0.text }.joined(separator: spaced ? " " : "")
    guard text.contains(where: { $0.isLetter }) else { return nil }
    return ["x": Int(k.x), "y": Int(k.y), "w": Int(k.r - k.x), "h": Int(k.b - k.y), "text": text, "lines": k.lines.count]
}
let data = try! JSONSerialization.data(withJSONObject: out)
FileHandle.standardOutput.write(data)
