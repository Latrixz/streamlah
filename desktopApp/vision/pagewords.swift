// The words on a manga page, read with Apple's Vision (on the Mac itself: nothing is sent), for StreamLah to translate.
// pagewords <picture> <language, as "ko", or "-"> [<top> <bottom>] prints a JSON list of lines: x, y, w, h (pixels from the
// top left of the whole picture), text; only rows top to bottom where they are given (a long page read a band at a time).
// A tall webtoon slice is read in overlapping pieces, so its words aren't shrunk to nothing. The app makes balloons of the lines (pageBlocks).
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
    case "en": return ["en-US"]
    default:
        // Vision's own codes (fr-FR, pt-BR…): a bare "fr" was not one of them.
        let all = (try? VNRecognizeTextRequest().supportedRecognitionLanguages()) ?? []
        return [all.first { $0.lowercased() == lang } ?? all.first { $0.lowercased().hasPrefix(lang + "-") } ?? lang, "en-US"]
    }
}()
// On the processor Vision reads some capitals of Latin pages as Cyrillic look-alikes ("НЕН", "Ктве"): put back, unless the
// page is written in Cyrillic.
let cyrillic = ["ru", "uk", "bg", "sr", "mk", "be", "kk", "mn"].contains { lang.hasPrefix($0) }
let lookAlikes: [Character: Character] = ["А": "A", "В": "B", "Е": "E", "К": "K", "М": "M", "Н": "H", "О": "O", "Р": "P", "С": "C",
    "Т": "T", "Х": "X", "У": "Y", "І": "I", "Ј": "J", "Ѕ": "S", "а": "a", "в": "b", "е": "e", "к": "k", "м": "m", "н": "h", "о": "o",
    "р": "p", "с": "c", "т": "t", "х": "x", "у": "y", "і": "i", "ј": "j", "ѕ": "s", "Ү": "Y", "ԛ": "q", "ԝ": "w"]
func latin(_ t: String) -> String { cyrillic ? t : String(t.map { lookAlikes[$0] ?? $0 }) }

let W = image.width
let H = args.count >= 5 ? min(image.height, max(0, Int(args[4]) ?? image.height)) : image.height
let step = max(1200, Int(Double(W) * 1.5)), overlap = min(step / 4, 400)
var lines: [Line] = [], cut: [Line] = []
// Read quickly somewhere, as the careful reading failed: said by leaving with 3, so its words aren't kept as the page's.
var rough = false
// PAGEWORDS_QUICK=1: read quickly only (no model to ready, a fraction of a second; rougher), as the careful reading is readied.
let quick = ProcessInfo.processInfo.environment["PAGEWORDS_QUICK"] == "1"
if quick { rough = true }
var top = args.count >= 5 ? min(H, max(0, Int(args[3]) ?? 0)) : 0
while top < H {
    let bottom = min(H, top + step)
    guard let piece = image.cropping(to: CGRect(x: 0, y: top, width: W, height: bottom - top)) else { break }
    let request = VNRecognizeTextRequest()
    request.recognitionLevel = quick ? .fast : .accurate
    request.usesLanguageCorrection = true
    request.recognitionLanguages = languages
    // Read on the processor: when macOS's Neural Engine compiler hangs (seen at full load for hours), Vision on it (or the
    // graphics chip) waits minutes and fails every page. On the processor a page takes a fraction of a second.
    if #available(macOS 14.0, *), let cpu = (try? request.supportedComputeStageDevices[.main])??
        .first(where: { if case .cpu = $0 { return true } else { return false } }) { request.setComputeDevice(cpu, for: .main) }
    do { try VNImageRequestHandler(cgImage: piece, options: [:]).perform([request]) } catch {
        // Once more, read quickly (it doesn't need the compiled model that failed); said if that fails too, not passed off
        // as a page without words.
        request.recognitionLevel = .fast
        // Quickly Vision reads only a few Latin languages: another (Chinese, Japanese…) comes out as other letters, so not at all.
        let fast = (try? request.supportedRecognitionLanguages()) ?? []
        if !fast.contains(languages[0]) { FileHandle.standardError.write("pagewords: \(error)\n".data(using: .utf8)!); exit(2) }
        FileHandle.standardError.write("pagewords: \(error), read quickly instead\n".data(using: .utf8)!)
        rough = true
        do { try VNImageRequestHandler(cgImage: piece, options: [:]).perform([request]) } catch {
            FileHandle.standardError.write("pagewords: \(error)\n".data(using: .utf8)!); exit(2)
        }
    }
    let ph = Double(bottom - top)
    for o in request.results ?? [] {
        guard let t = o.topCandidates(1).first.map({ latin($0.string).trimmingCharacters(in: .whitespaces) }), !t.isEmpty else { continue }
        let b = o.boundingBox  // 0 to 1, from the bottom left
        let l = Line(x: b.minX * Double(W), y: Double(top) + (1 - b.maxY) * ph, w: b.width * Double(W), h: b.height * ph, text: t)
        // A piece's end cut through it: half a line, read as other words. Whole in the piece this one overlaps, unless too tall (cutOff, Translate.kt).
        let edge = max(4, l.h * 0.2)
        if l.h <= Double(overlap) / 2, (top > 0 && l.y < Double(top) + edge) || (bottom < image.height && l.y + l.h > Double(bottom) - edge) { cut.append(l); continue }
        // Found twice where the pieces overlap: kept once.
        let cx = l.x + l.w / 2, cy = l.y + l.h / 2
        if lines.contains(where: { cx >= $0.x && cx <= $0.x + $0.w && cy >= $0.y && cy <= $0.y + $0.h }) { continue }
        lines.append(l)
    }
    if bottom >= H { break }
    top = bottom - overlap
}

// Cut lines: only where no other piece read anything in their place.
for l in cut where !lines.contains(where: { min($0.x + $0.w, l.x + l.w) > max($0.x, l.x) && min($0.y + $0.h, l.y + l.h) > max($0.y, l.y) }) { lines.append(l) }

let out: [[String: Any]] = lines.map { ["x": $0.x, "y": $0.y, "w": $0.w, "h": $0.h, "text": $0.text] }
FileHandle.standardOutput.write(try! JSONSerialization.data(withJSONObject: out))
if rough { exit(3) }
