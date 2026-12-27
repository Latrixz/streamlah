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

/// The first click on a page counts, as in a browser: after the Browser's bar was used StreamLah is the app in front, and WebKit
/// took the click that brought the page's window back for that alone, so a link had to be clicked twice.
final class PageView: WKWebView {
  override func acceptsFirstMouse(for event: NSEvent?) -> Bool { true }
}

/// StreamLah (which started this) or this is the app in front: a docked page is shown only then.
/// The app that came to the front, as the notice of it said: asked of the workspace at that moment, it can still be the one before.
var activated: pid_t? = nil
func ours() -> Bool {
  let front = activated ?? NSWorkspace.shared.frontmostApplication?.processIdentifier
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
  /** When the app asked it to go somewhere (an address typed, Open anyway), until that page comes: sent on from there, it may leave the site. */
  var asked: Date?
  var blocked: Set<String> = []
  /** It has the filter lists' servers too (a website the person browses, a page a video is looked for on). */
  var filtered = false
  /** Off on a site the person let ads on ("shield"): its rules taken away, its ad servers asked as any other. */
  var shielded = true
  let blockList: [String]
  init(_ n: Int, _ watch: String, plays: Bool = false, block: [String] = [], site: Bool = false, popups: Bool = true, filters: String? = nil, privately: Bool = false, shield: Bool = true) {
    self.n = n
    self.site = site; self.popups = popups; self.blocked = Set(block); self.blockList = block; self.shielded = shield
    let c = WKWebViewConfiguration()
    // Inside a private space: its own store kept only in memory, apart from the person's, and let go when the space locks ("unprivate").
    if privately { c.websiteDataStore = privateData() }
    // A page a video is looked for on plays it by itself, as a person's press would start it.
    c.mediaTypesRequiringUserActionForPlayback = plays ? [] : .all
    // YouTube's player (a page the person sees that plays by itself) has a full screen of its own.
    if site && plays, #available(macOS 12.3, *) { c.preferences.isElementFullscreenEnabled = true }
    if !watch.isEmpty { c.userContentController.addUserScript(WKUserScript(source: watch, injectionTime: .atDocumentStart, forMainFrameOnly: false)) }
    if !block.isEmpty && shield { adRules(block, c.userContentController) }
    if let f = filters, f == filterId { filtered = true; if shield { filterRules(c.userContentController) } }
    // A video's own picture in picture (the Browser's ⌘⌥P), as Safari's.
    // A video's own picture in picture (the Browser's ⌘⌥P), as Safari has it: WebKit's own switches, off in an app's.
    let feature = NSSelectorFromString("_setEnabled:forFeature:")
    if c.preferences.responds(to: feature), let f = c.preferences.method(for: feature),
       let all = (WKPreferences.self as AnyObject).perform(NSSelectorFromString("_features"))?.takeUnretainedValue() as? [NSObject] {
      let set = unsafeBitCast(f, to: (@convention(c) (AnyObject, Selector, Bool, AnyObject) -> Void).self)
      for x in all where ["AllowsPictureInPictureMediaPlayback", "VideoPresentationManagerEnabled"].contains(x.value(forKey: "key") as? String ?? "") { set(c.preferences, feature, true, x) }
    }
    // (Safari's Develop menu lists it, and ⌘⌥I opens its inspector, where pages may be looked inside.)
    let made = PageView(frame: NSRect(x: 0, y: 0, width: 980, height: 720), configuration: c)
    if #available(macOS 13.3, *) { made.isInspectable = inspectable }
    // Two fingers along a trackpad (or a Magic Mouse's one) go back and forward, the page sliding away as in Safari.
    made.allowsBackForwardNavigationGestures = true
    view = made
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
  func shield(_ on: Bool) {
    if on == shielded { return }
    shielded = on
    let c = view.configuration.userContentController
    if on { if !blockList.isEmpty { adRules(blockList, c) }; if filtered { filterRules(c) } } else { c.removeAllContentRuleLists() }
  }
  func userContentController(_ c: WKUserContentController, didReceive m: WKScriptMessage) {
    if let a = m.body as? [Any], let u = a.first as? String { say(["p": n, "ask": u, "m": a.count > 1 ? (a[1] as? String ?? "GET") : "GET"]) }
  }
  /** A page at [host] is an ad's own: not gone to. What pages load is the content rules'. */
  func isAd(_ host: String) -> Bool {
    if !shielded { return false }
    var h = host.lowercased()
    while true {
      if blocked.contains(h) || (filtered && filterPages.contains(h)) { return true }
      guard let dot = h.firstIndex(of: "."), h[h.index(after: dot)...].contains(".") else { return false }
      h = String(h[h.index(after: dot)...])
    }
  }
  func siteOf(_ host: String) -> String { host.lowercased().split(separator: ".").suffix(2).joined(separator: ".") }
  func webView(_ w: WKWebView, decidePolicyFor a: WKNavigationAction, decisionHandler: @escaping (WKNavigationActionPolicy) -> Void) {
    let u = a.request.url?.absoluteString ?? ""
    // A website's page sent to another site: an ad's never; otherwise only where the person pressed a link to it.
    if site, a.targetFrame?.isMainFrame ?? true, let host = a.request.url?.host, let from = w.url?.host, siteOf(host) != siteOf(from) {
      let ours = asked.map { Date().timeIntervalSince($0) < 15 } ?? false
      if isAd(host) || (!popups && isStrict(from) && !ours && a.navigationType != .linkActivated && a.navigationType != .backForward && a.navigationType != .reload) { say(["p": n, "stop": "jump", "host": host, "url": u]); return decisionHandler(.cancel) }
    }
    // A link opened with ⌘ or the middle button: in a new tab of the Browser's, behind this one, as Chrome's.
    if site, a.navigationType == .linkActivated, a.targetFrame?.isMainFrame ?? true, a.modifierFlags.contains(.command) || a.buttonNumber == 4, u.hasPrefix("http") { say(["p": n, "tab": u]); return decisionHandler(.cancel) }
    if let s = stopAt, u == s || u.hasPrefix(s + "/") || u.hasPrefix(s + "?") || u.hasPrefix(s + "#") { say(["p": n, "go": u]); return decisionHandler(.cancel) }
    if !(u.hasPrefix("http") || u.hasPrefix("about:") || u.hasPrefix("blob:") || u.hasPrefix("data:")) { return decisionHandler(.cancel) }
    say(["p": n, "go": u])
    decisionHandler(.allow)
  }
  func webView(_ w: WKWebView, didCommit n: WKNavigation!) { asked = nil }
  func webView(_ w: WKWebView, createWebViewWith c: WKWebViewConfiguration, for a: WKNavigationAction, windowFeatures f: WKWindowFeatures) -> WKWebView? {
    if site, a.navigationType == .linkActivated, a.modifierFlags.contains(.command) || a.buttonNumber == 4, let u = a.request.url?.absoluteString, u.hasPrefix("http") { say(["p": n, "tab": u]); return nil }
    if site && !popups { say(["p": n, "stop": "popup", "host": a.request.url?.host ?? "", "url": a.request.url?.absoluteString ?? ""]); return nil }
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
    if !window.isVisible { window.orderFrontRegardless(); beneathOurs() }
  }
  /** The keyboard the game's: this app in front, its window key, the page answering keys. */
  func focus() {
    NSApp.activate(ignoringOtherApps: true)
    window.makeKeyAndOrderFront(nil)
    beneathOurs()
    window.makeFirstResponder(view)
  }
  /** Beneath what StreamLah lays over it (a card in a floating window of its own, at this one's level): brought to the front,
   *  this would cover it. */
  func beneathOurs() {
    guard docked, window.isVisible, let l = CGWindowListCopyWindowInfo([.optionOnScreenOnly], kCGNullWindowID) as? [[String: Any]] else { return }
    let floating = Int(CGWindowLevelForKey(.floatingWindow))
    // The list is front to back: the first is StreamLah's frontmost floating window.
    let mine = window.windowNumber
    // Only where it is above it now: a page's window laid again (a page changed, the bar's size with it) comes to the front.
    guard let at = l.firstIndex(where: { ($0[kCGWindowOwnerPID as String] as? Int).map { pid_t($0) } == getppid() && ($0[kCGWindowLayer as String] as? Int) == floating }),
          let n = l[at][kCGWindowNumber as String] as? Int,
          let me = l.firstIndex(where: { ($0[kCGWindowNumber as String] as? Int) == mine }), me < at else { return }
    window.order(.below, relativeTo: n)
  }
  /** Shown while StreamLah or it is in front, hidden while another app is. */
  func follow() {
    guard docked else { return }
    if dockShown && ours() { window.orderFrontRegardless(); tuck() } else {
      // Put out of sight beneath something of StreamLah's (a panel) while it had the keyboard: StreamLah has it back, for that panel's keys.
      let had = window.isKeyWindow && NSApp.isActive
      window.orderOut(nil)
      if had && !dockShown { NSRunningApplication(processIdentifier: getppid())?.activate(options: []) }
    }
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
/** Pages may be looked inside (Settings › Browser › Let pages be inspected): Safari's Develop menu lists them, and ⌘⌥I opens its inspector. */
var inspectable = false
extension Page {
  func letInspect() { if #available(macOS 13.3, *) { view.isInspectable = inspectable } }
  /** Safari's Web Inspector for this page, in a window of its own (WebKit's own way in; Safari › Develop otherwise). */
  func openInspector() {
    guard inspectable else { return }
    let get = NSSelectorFromString("_inspector")
    guard view.responds(to: get), let i = view.perform(get)?.takeUnretainedValue() as? NSObject else { return }
    for name in ["show", "detach"] { let s = NSSelectorFromString(name); if i.responds(to: s) { _ = i.perform(s) } }
  }
}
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
/// The filter lists' servers (EasyList's, EasyPrivacy's), as the app last gave them, and WebKit's rules for them: compiled
/// in pieces of 25,000 one at a time (kept by WebKit by their id, so only once), given to each website's page as it opens.
var filterId = ""
var filterAny: Set<String> = []
var filterPages: Set<String> = []
var filterThird: Set<String> = []
var filterLists: (String, [WKContentRuleList])?
var filterWaiting: [WKUserContentController] = []
func filterRules(_ c: WKUserContentController) {
  let name = "streamlah-filters-" + filterId
  if let (n, l) = filterLists, n == name { l.forEach { c.add($0) }; return }
  filterWaiting.append(c)
  if filterWaiting.count > 1 { return }
  let all = filterAny.sorted().map { ($0, false) } + filterThird.sorted().map { ($0, true) }
  let store = WKContentRuleListStore.default()!
  var got: [WKContentRuleList] = []
  func piece(_ i: Int) {
    let from = i * 25000
    if from >= all.count {
      DispatchQueue.main.async { filterLists = (name, got); filterWaiting.forEach { w in got.forEach { w.add($0) } }; filterWaiting = [] }
      return
    }
    let id = "\(name)-\(i)"
    store.lookUpContentRuleList(forIdentifier: id) { found, _ in
      if let f = found { got.append(f); return piece(i + 1) }
      let rules = all[from..<min(from + 25000, all.count)].map { (h, third) -> String in
        let e = h.replacingOccurrences(of: ".", with: "\\\\.")
        return "{\"trigger\":{\"url-filter\":\"^https?://([^/]*\\\\.)?\(e)[:/]\"" + (third ? ",\"load-type\":[\"third-party\"]" : "") + "},\"action\":{\"type\":\"block\"}}"
      }
      store.compileContentRuleList(forIdentifier: id, encodedContentRuleList: "[" + rules.joined(separator: ",") + "]") { l, _ in if let l = l { got.append(l) }; piece(i + 1) }
    }
  }
  // Those of lists before these are let go.
  store.getAvailableContentRuleListIdentifiers { ids in for i in ids ?? [] where i.hasPrefix("streamlah-filters-") && !i.hasPrefix(name + "-") { store.removeContentRuleList(forIdentifier: i) { _ in } } }
  piece(0)
}
/** A private space's pages' store: in memory only, one for all of them while the space is open. */
var privateStore: WKWebsiteDataStore?
func privateData() -> WKWebsiteDataStore { if let s = privateStore { return s }; let s = WKWebsiteDataStore.nonPersistent(); privateStore = s; return s }
func cookies(_ url: String, in store: WKWebsiteDataStore = .default(), _ f: @escaping ([HTTPCookie]) -> Void) {
  let host = URL(string: url)?.host?.lowercased() ?? ""
  store.httpCookieStore.getAllCookies { all in
    f(all.filter { c in let d = c.domain.lowercased().hasPrefix(".") ? String(c.domain.lowercased().dropFirst()) : c.domain.lowercased(); return host == d || host.hasSuffix("." + d) })
  }
}
/** The sites whose pages may not send themselves to another ("strict"): those added as sources. Any other's go where they like. */
var strictSites: Set<String> = []
func isStrict(_ host: String) -> Bool { let h = host.lowercased(); return strictSites.contains { h == $0 || h.hasSuffix("." + $0) } }
func heard(_ o: [String: Any]) {
  let p = o["p"] as? Int ?? 0, n = o["n"] as? Int ?? 0
  switch o["op"] as? String {
  case "open":
    if let f = o["filters"] as? String, let a = o["fany"] as? [String] { filterId = f; filterAny = Set(a); filterThird = Set(o["fthird"] as? [String] ?? []); filterPages = Set(o["fpages"] as? [String] ?? []) }
    pages[p] = Page(p, o["watch"] as? String ?? "", plays: o["plays"] as? Bool ?? false, block: o["block"] as? [String] ?? [], site: o["site"] as? Bool ?? false, popups: o["popups"] as? Bool ?? true, filters: o["filters"] as? String, privately: o["private"] as? Bool ?? false, shield: o["shield"] as? Bool ?? true)
  case "popups": pages[p]?.popups = o["on"] as? Bool ?? true
  case "strict": strictSites = Set(o["sites"] as? [String] ?? [])
  case "shield": pages[p]?.shield(o["on"] as? Bool ?? true)
  case "load":
    guard let u = URL(string: o["url"] as? String ?? "") else { return }
    var r = URLRequest(url: u)
    for (k, v) in o["headers"] as? [String: String] ?? [:] { r.setValue(v, forHTTPHeaderField: k) }
    pages[p]?.asked = Date()
    pages[p]?.view.load(r)
  case "eval", "pip":
    guard let page = pages[p] else { return say(["n": n, "r": NSNull()]) }
    page.view.evaluateJavaScript(o["js"] as? String ?? "") { r, _ in
      let d = r.flatMap { try? JSONSerialization.data(withJSONObject: $0, options: [.fragmentsAllowed]) }
      say(["n": n, "r": d.flatMap { String(data: $0, encoding: .utf8) } ?? "null"])
    }
  case "unprivate": privateStore = nil
  case "inspectable": inspectable = o["on"] as? Bool ?? false; for page in pages.values { page.letInspect() }
  case "inspect": pages[p]?.openInspector()
  case "cookies": cookies(o["url"] as? String ?? "", in: pages[p]?.view.configuration.websiteDataStore ?? .default()) { all in say(["n": n, "r": Dictionary(all.map { ($0.name, $0.value) }, uniquingKeysWith: { a, _ in a })]) }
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
  // StreamLah showed something over its pages: each beneath it.
  case "under": tuck()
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
NSWorkspace.shared.notificationCenter.addObserver(forName: NSWorkspace.didActivateApplicationNotification, object: nil, queue: .main) { n in
  if let app = n.userInfo?[NSWorkspace.applicationUserInfoKey] as? NSRunningApplication { activated = app.processIdentifier }
  for page in pages.values { page.follow() }
  // What StreamLah lays over a page (a corner card in a window of its own) shows only while it or this is in front, as pages do.
  // This helper itself came to the front: a page of it was clicked (StreamLah closes what it has open over the page).
  say(["front": ours(), "page": activated == ProcessInfo.processInfo.processIdentifier])
  if ours() { tuck() }
}
/** Each page beneath what StreamLah lays over it, now and a few times in the next second: StreamLah's window over it comes back
 *  on screen a moment after this hears (it was hidden while another app was in front), and a hidden one can't be gone beneath. */
func tuck() {
  for d in [0, 0.15, 0.4, 0.8, 1.5] { DispatchQueue.main.asyncAfter(deadline: .now() + d) { for page in pages.values { page.beneathOurs() } } }
}
// And looked at twice a second, whatever brought a page forward.
let tucking = Timer.scheduledTimer(withTimeInterval: 0.5, repeats: true) { _ in if ours() { for page in pages.values { page.beneathOurs() } } }
RunLoop.main.add(tucking, forMode: .common)
// A click on a docked page gives it the keyboard: it is a window of this app, which StreamLah's is not.
NSEvent.addLocalMonitorForEvents(matching: [.leftMouseDown, .rightMouseDown]) { e in
  // Told to the app too: what it has open over the page (the Downloads key's drawer) closes, as a click outside it would.
  if let page = pages.values.first(where: { $0.window === e.window }) {
    say(["p": page.n, "pressed": true])
    // Clicked, its window comes to the front, over a card StreamLah still shows: beneath it again at once, not half a second later (a flicker).
    if page.docked { DispatchQueue.main.async { page.beneathOurs() }; tuck() }
  }
  if let page = pages.values.first(where: { $0.docked && $0.window === e.window }), !(NSApp.isActive && page.window.isKeyWindow) { page.focus() }
  return e
}
let app = NSApplication.shared
app.setActivationPolicy(.accessory)
// Copy and paste, for a password from elsewhere.
/** The page's own keys a browser has: ⌘R and ⌃R reload the page that has the keyboard. */
final class Keys: NSObject {
  @objc func reload(_ sender: Any?) { pages.values.first(where: { $0.window.isKeyWindow })?.view.reload() }
  /** A browser's key pressed while a page has the keyboard: told to the app, whose Browser does it (a new tab, Back, a bookmark…). */
  @objc func pass(_ sender: NSMenuItem) { if let k = sender.representedObject as? String { say(["key": k]) } }
}
let keys = Keys()
let menu = NSMenu(), edit = NSMenuItem(), items = NSMenu(title: "Edit")
for (t, s, k) in [("Cut", "cut:", "x"), ("Copy", "copy:", "c"), ("Paste", "paste:", "v"), ("Select All", "selectAll:", "a")] { items.addItem(withTitle: t, action: NSSelectorFromString(s), keyEquivalent: k) }
menu.addItem(NSMenuItem()); edit.submenu = items; menu.addItem(edit)
let viewMenu = NSMenuItem(), viewItems = NSMenu(title: "View")
for mask in [NSEvent.ModifierFlags.command, .control] { let i = NSMenuItem(title: "Reload", action: #selector(Keys.reload(_:)), keyEquivalent: "r"); i.keyEquivalentModifierMask = mask; i.target = keys; viewItems.addItem(i) }
// The Browser's own keys, as Chrome's: each told to the app ([Keys.pass]), as it is the app's Browser that has the tabs and bookmarks.
func passed(_ title: String, _ k: String, _ key: String, _ mask: NSEvent.ModifierFlags = .command) { let i = NSMenuItem(title: title, action: #selector(Keys.pass(_:)), keyEquivalent: key); i.keyEquivalentModifierMask = mask; i.representedObject = k; i.target = keys; viewItems.addItem(i) }
// Said as the app's keys are: a capital for one with Shift ("T": ⌘⇧T), "tab<" for the tab before.
passed("Inspect", "inspect", "i", [.command, .option]); passed("Picture in Picture", "pip", "p", [.command, .option])
passed("New Tab", "t", "t"); passed("Reopen Closed Tab", "T", "t", [.command, .shift]); passed("Close Tab", "w", "w")
passed("Next Tab", "tab", "\t", .control); passed("Previous Tab", "tab<", "\t", [.control, .shift]); passed("Previous Tab", "tab<", "\u{19}", [.control, .shift])
passed("Next Tab", "tab", String(Character(UnicodeScalar(NSRightArrowFunctionKey)!)), [.command, .option]); passed("Previous Tab", "tab<", String(Character(UnicodeScalar(NSLeftArrowFunctionKey)!)), [.command, .option])
for d in 1...9 { passed("Tab \(d)", "\(d)", "\(d)") }
passed("Back", "[", "["); passed("Forward", "]", "]"); passed("Open Location", "l", "l"); passed("Bookmark", "d", "d"); passed("Find", "f", "f")
passed("Bookmarks Bar", "B", "b", [.command, .shift]); passed("Zoom In", "=", "="); passed("Zoom In", "=", "+"); passed("Zoom Out", "-", "-"); passed("Actual Size", "0", "0")
viewMenu.submenu = viewItems; menu.addItem(viewMenu); app.mainMenu = menu
Thread.detachNewThread {
  while let l = readLine() {
    if let o = (try? JSONSerialization.jsonObject(with: Data(l.utf8))) as? [String: Any] { DispatchQueue.main.async { heard(o) } }
  }
  exit(0)
}
app.run()
