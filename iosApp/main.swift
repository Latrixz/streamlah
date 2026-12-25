import BackgroundTasks
import Shared
import UIKit
import UserNotifications

/// Holds the app's page, and does what it says of the system's bars and how the phone is held.
final class Root: UIViewController {
  private let page = Shared.shared.controller()
  private let clock = ClockTap()
  override func viewDidLoad() {
    super.viewDidLoad()
    view.backgroundColor = UIColor(red: 0x0B / 255, green: 0x0C / 255, blue: 0x0F / 255, alpha: 1)
    UIDevice.current.beginGeneratingDeviceOrientationNotifications()
    addChild(page)
    page.view.frame = view.bounds
    page.view.autoresizingMask = [.flexibleWidth, .flexibleHeight]
    view.addSubview(page.view)
    page.didMove(toParent: self)
    clock.view.frame = view.bounds
    clock.view.autoresizingMask = [.flexibleWidth, .flexibleHeight]
    view.insertSubview(clock.view, at: 0)
    Window.shared.onChange = { [weak self] in DispatchQueue.main.async { self?.settle() } }
  }
  override func viewDidLayoutSubviews() {
    super.viewDidLayoutSubviews()
    clock.fit()
  }
  private var way: Int32 = 0
  private func settle() {
    setNeedsStatusBarAppearanceUpdate()
    setNeedsUpdateOfHomeIndicatorAutoHidden()
    guard way != Window.shared.way else { return }
    way = Window.shared.way
    setNeedsUpdateOfSupportedInterfaceOrientations()
    // Let go, it turns back to how the phone is held.
    let to: UIInterfaceOrientationMask = way != 0 || UIDevice.current.userInterfaceIdiom == .pad ? supportedInterfaceOrientations : UIDevice.current.orientation.isLandscape ? .landscape : .portrait
    view.window?.windowScene?.requestGeometryUpdate(.iOS(interfaceOrientations: to)) { _ in }
  }
  override var childForStatusBarStyle: UIViewController? { nil }
  override var childForStatusBarHidden: UIViewController? { nil }
  override var childForHomeIndicatorAutoHidden: UIViewController? { nil }
  override var preferredStatusBarStyle: UIStatusBarStyle { Window.shared.lightBars ? .darkContent : .lightContent }
  override var prefersStatusBarHidden: Bool { Window.shared.hideBars }
  override var prefersHomeIndicatorAutoHidden: Bool { Window.shared.hideBars }
  override var supportedInterfaceOrientations: UIInterfaceOrientationMask {
    if UIDevice.current.userInterfaceIdiom == .pad { return .all }
    switch Window.shared.way { case 1: return .portrait; case 2: return .landscape; default: return .allButUpsideDown }
  }
}

final class AppScene: UIResponder, UIWindowSceneDelegate {
  var window: UIWindow?
  func scene(_ scene: UIScene, willConnectTo session: UISceneSession, options: UIScene.ConnectionOptions) {
    guard let s = scene as? UIWindowScene else { return }
    let w = UIWindow(windowScene: s)
    w.rootViewController = Root()
    w.makeKeyAndVisible()
    window = w
    options.urlContexts.forEach { Shared.shared.offer(link: $0.url.absoluteString) }
  }
  func scene(_ scene: UIScene, openURLContexts contexts: Set<UIOpenURLContext>) {
    contexts.forEach { Shared.shared.offer(link: $0.url.absoluteString) }
  }
}

final class AppDelegate: UIResponder, UIApplicationDelegate, UNUserNotificationCenterDelegate {
  func application(_ app: UIApplication, didFinishLaunchingWithOptions options: [UIApplication.LaunchOptionsKey: Any]? = nil) -> Bool {
    // Notifications of new episodes and chapters: shown over the app too, a tap opening the title's page.
    UNUserNotificationCenter.current().delegate = self
    // What is new looked for while the app is closed, when iOS lets it (IosNotes.kt).
    BGTaskScheduler.shared.register(forTaskWithIdentifier: "com.streamlah.app.new", using: nil) { task in
      task.expirationHandler = { Shared.shared.stopLooking() }
      Shared.shared.lookForNew { task.setTaskCompleted(success: true) }
    }
    return true
  }
  func userNotificationCenter(_ c: UNUserNotificationCenter, willPresent n: UNNotification, withCompletionHandler done: @escaping (UNNotificationPresentationOptions) -> Void) {
    done([.banner, .list, .sound])
  }
  func userNotificationCenter(_ c: UNUserNotificationCenter, didReceive r: UNNotificationResponse, withCompletionHandler done: @escaping () -> Void) {
    if let key = r.notification.request.content.userInfo["open"] as? String { Shared.shared.openTitle(key: key) }
    done()
  }
  func application(_ app: UIApplication, configurationForConnecting s: UISceneSession, options: UIScene.ConnectionOptions) -> UISceneConfiguration {
    let c = UISceneConfiguration(name: nil, sessionRole: s.role)
    c.delegateClass = AppScene.self
    return c
  }
}

UIApplicationMain(CommandLine.argc, CommandLine.unsafeArgv, nil, NSStringFromClass(AppDelegate.self))

/// The clock at the top tapped. Compose's lists aren't UIKit's, so the iPhone has none of its own to take to the top: this one,
/// behind the page and out of sight, is the only scroll view that answers to it, and tells the page (ClockTap) instead. As wide
/// and tall as the page: the iPhone looks for one under where the clock was tapped (a small one in a corner never heard it).
final class ClockTap: NSObject, UIScrollViewDelegate {
  let view = UIScrollView()
  override init() {
    super.init()
    view.scrollsToTop = true
    view.showsVerticalScrollIndicator = false
    view.showsHorizontalScrollIndicator = false
    view.contentInsetAdjustmentBehavior = .never
    view.delegate = self
  }
  /// Taller than itself and a point down, so that there is a top to go to.
  func fit() {
    view.contentSize = CGSize(width: view.bounds.width, height: view.bounds.height + 2)
    if view.contentOffset.y != 1 { view.contentOffset = CGPoint(x: 0, y: 1) }
  }
  func scrollViewShouldScrollToTop(_ scrollView: UIScrollView) -> Bool {
    Shared.shared.clockTapped()
    return false
  }
}
