// StreamLah's pages on a Mac: WebKit in a process of its own, told what to do line by line (JSON) and ending with the app.
import AppKit
import Network
import WebKit

func say(_ o: [String: Any]) {
  guard let d = try? JSONSerialization.data(withJSONObject: o, options: [.fragmentsAllowed]) else { return }
  FileHandle.standardOutput.write(d + Data([10]))
}

/// A window that takes the keyboard without a frame: a page docked in StreamLah's window has none.
final class KeyWindow: NSWindow {
  override var canBecomeKey: Bool { true }
  override var canBecomeMain: Bool { true }
}

/// StreamLah (which started this) or this is the app in front: a docked page is shown only then.
func ours() -> Bool {
  let front = NSWorkspace.shared.frontmostApplication?.processIdentifier
  return front == getppid() || front == getpid()
}

final class Page: NSObject, WKNavigationDelegate, WKUIDelegate, WKScriptMessageHandler, NSWindowDelegate {
  let n: Int
  let view: WKWebView
  let window: NSWindow
  var stopAt: String?
  var closing = false
  /** Drawn in StreamLah's own window: its pictures sent there, as they change, while this runs. */
  var mirror: Timer?
  var lastFrame: Data?
  /** A website the person browses (StreamLah's Websites): ad servers never asked, pop-ups and jumps to other sites stopped and told. */
  var site = false
  var popups = true
  var blocked: Set<String> = []
  init(_ n: Int, _ watch: String, plays: Bool = false, block: [String] = [], site: Bool = false, popups: Bool = true) {
    self.n = n
    self.site = site; self.popups = popups; self.blocked = Set(block)
    let c = WKWebViewConfiguration()
    // A page a video is looked for on plays it by itself, as a person's press would start it.
    c.mediaTypesRequiringUserActionForPlayback = plays ? [] : .all
    if !watch.isEmpty { c.userContentController.addUserScript(WKUserScript(source: watch, injectionTime: .atDocumentStart, forMainFrameOnly: false)) }
    if !block.isEmpty { adRules(block, c.userContentController) }
    view = WKWebView(frame: NSRect(x: 0, y: 0, width: 980, height: 720), configuration: c)
    // Out of sight, macOS counts its window as covered and WebKit then tells the page it is hidden, stopping its
    // animation frames: a countdown drawn by them (IDLIX's picture advert before its check) never ends. A page here
    // runs as one in view does, whether or not anyone sees it.
    let occlusion = NSSelectorFromString("_setWindowOcclusionDetectionEnabled:")
    if view.responds(to: occlusion), let f = view.method(for: occlusion) {
      unsafeBitCast(f, to: (@convention(c) (AnyObject, Selector, Bool) -> Void).self)(view, occlusion, false)
    }
    // Drawn, so that it runs as a page in view does, but nowhere to be seen.
    window = KeyWindow(contentRect: NSRect(x: -20000, y: -20000, width: 980, height: 720), styleMask: [.titled, .closable, .resizable], backing: .buffered, defer: false)
    super.init()
    c.userContentController.add(self, name: "sl")
    view.customUserAgent = "Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/18.0 Safari/605.1.15"
    view.navigationDelegate = self
    view.uiDelegate = self
    window.isReleasedWhenClosed = false
    window.delegate = self
    window.contentView = view
    window.alphaValue = 0
    window.ignoresMouseEvents = true
    window.acceptsMouseMovedEvents = true
    window.orderBack(nil)
  }
  func userContentController(_ c: WKUserContentController, didReceive m: WKScriptMessage) {
    if let a = m.body as? [Any], let u = a.first as? String { say(["p": n, "ask": u, "m": a.count > 1 ? (a[1] as? String ?? "GET") : "GET"]) }
  }
  /** [host] or a server under it is an ad's. */
  func isAd(_ host: String) -> Bool {
    var h = host.lowercased()
    while true {
      if blocked.contains(h) { return true }
      guard let dot = h.firstIndex(of: "."), h[h.index(after: dot)...].contains(".") else { return false }
      h = String(h[h.index(after: dot)...])
    }
  }
  func siteOf(_ host: String) -> String { host.lowercased().split(separator: ".").suffix(2).joined(separator: ".") }
  func webView(_ w: WKWebView, decidePolicyFor a: WKNavigationAction, decisionHandler: @escaping (WKNavigationActionPolicy) -> Void) {
    let u = a.request.url?.absoluteString ?? ""
    // A website's page sent to another site: an ad's never; otherwise only where the person pressed a link to it.
    if site, a.targetFrame?.isMainFrame ?? true, let host = a.request.url?.host, let from = w.url?.host, siteOf(host) != siteOf(from) {
      if isAd(host) || (!popups && a.navigationType != .linkActivated && a.navigationType != .backForward && a.navigationType != .reload) { say(["p": n, "stop": "jump", "host": host]); return decisionHandler(.cancel) }
    }
    if let s = stopAt, u == s || u.hasPrefix(s + "/") || u.hasPrefix(s + "?") || u.hasPrefix(s + "#") { say(["p": n, "go": u]); return decisionHandler(.cancel) }
    if !(u.hasPrefix("http") || u.hasPrefix("about:") || u.hasPrefix("blob:") || u.hasPrefix("data:")) { return decisionHandler(.cancel) }
    say(["p": n, "go": u])
    decisionHandler(.allow)
  }
  func webView(_ w: WKWebView, createWebViewWith c: WKWebViewConfiguration, for a: WKNavigationAction, windowFeatures f: WKWindowFeatures) -> WKWebView? {
    if site && !popups { say(["p": n, "stop": "popup", "host": a.request.url?.host ?? ""]); return nil }
    if window.alphaValue > 0, a.navigationType == .linkActivated { w.load(a.request) }
    return nil
  }
  func webViewWebContentProcessDidTerminate(_ w: WKWebView) { say(["p": n, "shut": true]) }
  func windowShouldClose(_ s: NSWindow) -> Bool { if !closing { say(["p": n, "shut": true]) }; return true }
  func show(_ title: String) {
    window.title = title
    window.alphaValue = 1
    window.ignoresMouseEvents = false
    window.setContentSize(NSSize(width: 980, height: 720))
    window.center()
    NSApp.setActivationPolicy(.regular)
    window.makeKeyAndOrderFront(nil)
    NSApp.activate(ignoringOtherApps: true)
  }
  /** Its page drawn in StreamLah's window, [w]×[h] points: it stays out of sight here, its pictures sent as they change. */
  func mirror(_ w: CGFloat, _ h: CGFloat) {
    window.setContentSize(NSSize(width: w, height: h))
    view.frame = NSRect(x: 0, y: 0, width: w, height: h)
    // Out of reach of the mouse (off every screen), it takes the pointer StreamLah sends.
    window.ignoresMouseEvents = false
    if mirror != nil { return }
    lastFrame = nil
    mirror = Timer.scheduledTimer(withTimeInterval: 0.15, repeats: true) { [weak self] _ in self?.frame() }
  }
  func frame() {
    let c = WKSnapshotConfiguration()
    c.afterScreenUpdates = false
    view.takeSnapshot(with: c) { [weak self] image, _ in
      guard let self = self, self.mirror != nil, let image = image, let cg = image.cgImage(forProposedRect: nil, context: nil, hints: nil) else { return }
      guard let jpeg = NSBitmapImageRep(cgImage: cg).representation(using: .jpeg, properties: [.compressionFactor: 0.75]), jpeg != self.lastFrame else { return }
      self.lastFrame = jpeg
      say(["p": self.n, "frame": jpeg.base64EncodedString(), "w": cg.width, "h": cg.height])
    }
  }
  /** Docked: laid over the part of StreamLah's window that holds it, frameless, and kept with it. */
  var docked = false
  var dockShown = false
  /** StreamLah's window it is laid over (the window server's number), where it is in it, and the follower of its moves. */
  var parent: CGWindowID = 0
  var offset = CGPoint.zero
  var tracker: Timer?
  /**
   * Over StreamLah's window at [x], [y] (points from the top left of the main screen), [w]×[h]: it runs and is drawn as
   * any window, keyboard and sound its own, and shows while StreamLah or it is in front ([shown]: StreamLah's window is
   * there to be over).
   */
  func dock(_ x: CGFloat, _ y: CGFloat, _ ox: CGFloat?, _ oy: CGFloat?, _ w: CGFloat, _ h: CGFloat, _ shown: Bool) {
    let first = !docked
    if first {
      docked = true
      mirror?.invalidate(); mirror = nil
      window.styleMask = [.borderless]
      window.hasShadow = false
      window.level = .floating
      window.collectionBehavior = [.canJoinAllSpaces, .fullScreenAuxiliary]
      window.alphaValue = 1
      window.ignoresMouseEvents = false
      window.backgroundColor = .black
      say(["p": n, "docked": true])
      // StreamLah's window, as it is dragged: followed as the window server sees it, every frame, not after the move.
      tracker = Timer.scheduledTimer(withTimeInterval: 1.0 / 60, repeats: true) { [weak self] _ in self?.track() }
      RunLoop.main.add(tracker!, forMode: .common)
    }
    // The window it lies in, and where in it: StreamLah says where in its window, as where its window is may be old
    // by now (dragged on since), so it is laid where the window is now.
    let b = parentNow() ?? parentBounds(containing: CGPoint(x: x + w / 2, y: y + h / 2))
    if let ox = ox, let oy = oy { offset = CGPoint(x: ox, y: oy) } else if let b = b { offset = CGPoint(x: x - b.origin.x, y: y - b.origin.y) }
    if let b = b { place(CGRect(x: b.origin.x + offset.x, y: b.origin.y + offset.y, width: max(w, 1), height: max(h, 1))) }
    else { place(CGRect(x: x, y: y, width: max(w, 1), height: max(h, 1))) }
    dockShown = shown
    follow()
    // Its keys the game's from the start, as a window just opened has them.
    if first && shown { focus() }
  }
  /** At [r] (points from the top left of the main screen). */
  func place(_ r: CGRect) {
    let top = NSScreen.screens.first?.frame.height ?? 0
    let f = NSRect(x: r.origin.x, y: top - r.origin.y - r.height, width: r.width, height: r.height)
    if window.frame != f { window.setFrame(f, display: true) }
  }
  /** StreamLah's window with [point] in it: its bounds (top-left points), keeping its number. */
  func parentBounds(containing point: CGPoint) -> CGRect? {
    guard let all = CGWindowListCopyWindowInfo([.optionOnScreenOnly, .excludeDesktopElements], kCGNullWindowID) as? [[String: Any]] else { return nil }
    for w in all where (w[kCGWindowOwnerPID as String] as? Int32) == getppid() && (w[kCGWindowLayer as String] as? Int) == 0 {
      guard let d = w[kCGWindowBounds as String] as? NSDictionary, let b = CGRect(dictionaryRepresentation: d), b.contains(point) else { continue }
      parent = CGWindowID(w[kCGWindowNumber as String] as? Int ?? 0)
      return b
    }
    return nil
  }
  /** The window it was laid over, where it is now (top-left points), and whether it is on screen. */
  func parentInfo() -> (CGRect, Bool)? {
    guard parent != 0, let info = (CGWindowListCopyWindowInfo(.optionIncludingWindow, parent) as? [[String: Any]])?.first,
          let d = info[kCGWindowBounds as String] as? NSDictionary, let b = CGRect(dictionaryRepresentation: d) else { return nil }
    return (b, (info[kCGWindowIsOnscreen as String] as? Bool) == true)
  }
  func parentNow() -> CGRect? { parentInfo().flatMap { $0.1 ? $0.0 : nil } }
  /** Where StreamLah's window is now: laid there with it, its size as StreamLah last said. */
  func track() {
    guard docked, dockShown, ours(), let (b, onScreen) = parentInfo() else { return }
    // Minimised, or on another Space: not on screen, nor is this.
    if !onScreen { if window.isVisible { window.orderOut(nil) }; return }
    place(CGRect(x: b.origin.x + offset.x, y: b.origin.y + offset.y, width: window.frame.width, height: window.frame.height))
    if !window.isVisible { window.orderFrontRegardless() }
  }
  /** The keyboard the game's: this app in front, its window key, the page answering keys. */
  func focus() {
    NSApp.activate(ignoringOtherApps: true)
    window.makeKeyAndOrderFront(nil)
    window.makeFirstResponder(view)
  }
  /** Shown while StreamLah or it is in front, hidden while another app is. */
  func follow() {
    guard docked else { return }
    if dockShown && ours() { window.orderFrontRegardless() } else { window.orderOut(nil) }
  }
  /** The person's pointer in StreamLah's window, at [x], [y] points from the page's top left. */
  func pointer(_ kind: String, _ x: CGFloat, _ y: CGFloat) {
    let type: NSEvent.EventType
    switch kind { case "down": type = .leftMouseDown; case "up": type = .leftMouseUp; case "drag": type = .leftMouseDragged; default: type = .mouseMoved }
    let at = NSPoint(x: x, y: view.bounds.height - y)
    guard let e = NSEvent.mouseEvent(with: type, location: at, modifierFlags: [], timestamp: ProcessInfo.processInfo.systemUptime, windowNumber: window.windowNumber, context: nil, eventNumber: 0, clickCount: kind == "move" ? 0 : 1, pressure: kind == "down" || kind == "drag" ? 1 : 0) else { return }
    // Straight to the view under it: through the window, a click on a window that isn't the active one would only activate it.
    let target = view.hitTest(view.convert(at, to: view.superview)) ?? view
    switch type { case .leftMouseDown: target.mouseDown(with: e); case .leftMouseUp: target.mouseUp(with: e); case .leftMouseDragged: target.mouseDragged(with: e); default: target.mouseMoved(with: e) }
  }
  func close() {
    mirror?.invalidate(); mirror = nil
    tracker?.invalidate(); tracker = nil
    closing = true
    view.stopLoading()
    view.configuration.userContentController.removeScriptMessageHandler(forName: "sl")
    window.orderOut(nil)
    window.contentView = nil
  }
}

var pages: [Int: Page] = [:]
/// Requests to ad servers ([hosts]) never made: WebKit's own rules, made once and kept for every page that wants them.
var adList: WKContentRuleList?
var adWaiting: [WKUserContentController] = []
func adRules(_ hosts: [String], _ c: WKUserContentController) {
  if let l = adList { c.add(l); return }
  adWaiting.append(c)
  if adWaiting.count > 1 { return }
  let rules = hosts.map { h -> String in
    let e = h.replacingOccurrences(of: ".", with: "\\\\.")
    return "{\"trigger\":{\"url-filter\":\"^https?://([^/]*\\\\.)?\(e)[:/]\"},\"action\":{\"type\":\"block\"}}"
  }
  WKContentRuleListStore.default().compileContentRuleList(forIdentifier: "streamlah-ads-\(hosts.count)", encodedContentRuleList: "[" + rules.joined(separator: ",") + "]") { list, _ in
    DispatchQueue.main.async { adList = list; if let l = list { adWaiting.forEach { $0.add(l) } }; adWaiting = [] }
  }
}
func cookies(_ url: String, _ f: @escaping ([HTTPCookie]) -> Void) {
  let host = URL(string: url)?.host?.lowercased() ?? ""
  WKWebsiteDataStore.default().httpCookieStore.getAllCookies { all in
    f(all.filter { c in let d = c.domain.lowercased().hasPrefix(".") ? String(c.domain.lowercased().dropFirst()) : c.domain.lowercased(); return host == d || host.hasSuffix("." + d) })
  }
}
func heard(_ o: [String: Any]) {
  let p = o["p"] as? Int ?? 0, n = o["n"] as? Int ?? 0
  switch o["op"] as? String {
  case "open": pages[p] = Page(p, o["watch"] as? String ?? "", plays: o["plays"] as? Bool ?? false, block: o["block"] as? [String] ?? [], site: o["site"] as? Bool ?? false, popups: o["popups"] as? Bool ?? true)
  case "popups": pages[p]?.popups = o["on"] as? Bool ?? true
  case "load":
    guard let u = URL(string: o["url"] as? String ?? "") else { return }
    var r = URLRequest(url: u)
    for (k, v) in o["headers"] as? [String: String] ?? [:] { r.setValue(v, forHTTPHeaderField: k) }
    pages[p]?.view.load(r)
  case "eval":
    guard let page = pages[p] else { return say(["n": n, "r": NSNull()]) }
    page.view.evaluateJavaScript(o["js"] as? String ?? "") { r, _ in
      let d = r.flatMap { try? JSONSerialization.data(withJSONObject: $0, options: [.fragmentsAllowed]) }
      say(["n": n, "r": d.flatMap { String(data: $0, encoding: .utf8) } ?? "null"])
    }
  case "cookies": cookies(o["url"] as? String ?? "") { all in say(["n": n, "r": Dictionary(all.map { ($0.name, $0.value) }, uniquingKeysWith: { a, _ in a })]) }
  case "forget": cookies("https://" + (o["site"] as? String ?? "")) { _ in
    let site = o["site"] as? String ?? ""
    let jar = WKWebsiteDataStore.default().httpCookieStore
    jar.getAllCookies { all in
      for c in all { let d = c.domain.hasPrefix(".") ? String(c.domain.dropFirst()) : c.domain; if d == site || d.hasSuffix("." + site) { jar.delete(c) } }
      say(["n": n, "r": true])
    }
  }
  case "agent": pages[p]?.view.customUserAgent = o["name"] as? String
  case "stop": pages[p]?.stopAt = o["at"] as? String
  case "show": pages[p]?.show(o["title"] as? String ?? "StreamLah")
  case "dock": pages[p]?.dock(CGFloat(o["x"] as? Double ?? 0), CGFloat(o["y"] as? Double ?? 0), (o["ox"] as? Double).map { CGFloat($0) }, (o["oy"] as? Double).map { CGFloat($0) }, CGFloat(o["w"] as? Double ?? 980), CGFloat(o["h"] as? Double ?? 720), o["shown"] as? Bool ?? true)
  case "mirror": pages[p]?.mirror(CGFloat(o["w"] as? Double ?? 980), CGFloat(o["h"] as? Double ?? 720))
  case "pointer": pages[p]?.pointer(o["kind"] as? String ?? "move", CGFloat(o["x"] as? Double ?? 0), CGFloat(o["y"] as? Double ?? 0))
  case "scroll":
    let x = o["x"] as? Double ?? 0, y = o["y"] as? Double ?? 0, dx = o["dx"] as? Double ?? 0, dy = o["dy"] as? Double ?? 0
    // The nearest part under the pointer that scrolls, else the page.
    pages[p]?.view.evaluateJavaScript("(function(){var e=document.elementFromPoint(\(x),\(y));while(e&&e!==document.body&&e!==document.documentElement&&!(e.scrollHeight>e.clientHeight&&/(auto|scroll)/.test(getComputedStyle(e).overflowY)))e=e.parentElement;(e&&e!==document.body&&e!==document.documentElement?e:window).scrollBy(\(dx),\(dy))})()")
  case "close":
    pages.removeValue(forKey: p)?.close()
    if !pages.values.contains(where: { $0.window.alphaValue > 0 }) { NSApp.setActivationPolicy(.accessory) }
  default: break
  }
}

/// The proxy set in StreamLah (host:port, from the app): every page goes through it but this Mac's own and its network's. WebKit has it from macOS 14.
func proxied() {
  guard #available(macOS 14.0, *) else { return }
  guard let at = ProcessInfo.processInfo.environment["STREAMLAH_PROXY"], let colon = at.lastIndex(of: ":"), let port = NWEndpoint.Port(String(at[at.index(after: colon)...])) else { return }
  let host = String(at[..<colon]).trimmingCharacters(in: CharacterSet(charactersIn: "[]"))
  var p = ProxyConfiguration(httpCONNECTProxy: .hostPort(host: NWEndpoint.Host(host), port: port))
  p.excludedDomains = ["localhost", "local", "lan", "127.0.0.1", "::1"]
  p.allowFailover = false
  WKWebsiteDataStore.default().proxyConfigurations = [p]
}
proxied()
// Another app came to the front, or StreamLah came back: docked pages follow.
NSWorkspace.shared.notificationCenter.addObserver(forName: NSWorkspace.didActivateApplicationNotification, object: nil, queue: .main) { _ in
  for page in pages.values { page.follow() }
}
// A click on a docked page gives it the keyboard: it is a window of this app, which StreamLah's is not.
NSEvent.addLocalMonitorForEvents(matching: [.leftMouseDown, .rightMouseDown]) { e in
  if let page = pages.values.first(where: { $0.docked && $0.window === e.window }), !(NSApp.isActive && page.window.isKeyWindow) { page.focus() }
  return e
}
let app = NSApplication.shared
app.setActivationPolicy(.accessory)
// Copy and paste, for a password from elsewhere.
let menu = NSMenu(), edit = NSMenuItem(), items = NSMenu(title: "Edit")
for (t, s, k) in [("Cut", "cut:", "x"), ("Copy", "copy:", "c"), ("Paste", "paste:", "v"), ("Select All", "selectAll:", "a"), ("Close", "performClose:", "w")] { items.addItem(withTitle: t, action: NSSelectorFromString(s), keyEquivalent: k) }
menu.addItem(NSMenuItem()); edit.submenu = items; menu.addItem(edit); app.mainMenu = menu
Thread.detachNewThread {
  while let l = readLine() {
    if let o = (try? JSONSerialization.jsonObject(with: Data(l.utf8))) as? [String: Any] { DispatchQueue.main.async { heard(o) } }
  }
  exit(0)
}
app.run()
