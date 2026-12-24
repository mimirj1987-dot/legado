//
//  ContentView.swift
//  iosApp
//
//  legado KMP iOS UI 根: 用 UIViewControllerRepresentable 包装 shared 模块的
//  `MainViewController()` (Compose Multiplatform ComposeUIViewController)。
//
//  ## 调用链
//
//  ```
//  iOSApp (SwiftUI App)
//    └── ContentView (UIViewControllerRepresentable)
//          └── LegadoRootViewController (本文件: 状态栏图标明暗的决定者)
//                └── MainViewControllerKt.MainViewController() (Kotlin, shared framework)
//                      └── ComposeUIViewController
//                            └── AppTheme { LegadoApp(navigator, screenModelStore) }
//                                  └── shared RouteContent 按 AppRoute 分发全部路由
//                                        (零薄壳: 平台薄壳 Composable 已删, 见 README.md)
//  ```
//
//  ## Kotlin / Swift 互操作
//
//  - Kotlin `fun MainViewController(): UIViewController` 导出为 Swift `MainViewControllerKt.MainViewController()`
//  - Kotlin `platform.UIKit.UIViewController` 映射为 Swift `UIViewController`
//  - Compose Multiplatform `ComposeUIViewController` 即一个普通的 UIViewController,
//    内部用 Metal 渲染 Compose 树, 无需额外桥接
//

import SwiftUI
import UIKit
import shared  // Kotlin Multiplatform shared framework

/// iOS 应用内方向锁 (Kotlin → Swift)。
///
/// Kotlin 侧 `IosSceneOrientation.publishSceneOrientationMask` 每次改变允许方向时同步发出
/// `legado.supportedInterfaceOrientationsChanged` 通知, 这里更新静态 mask:
/// - `AppDelegate.application(_:supportedInterfaceOrientationsFor:)` 返回它, 系统据此限制窗口;
/// - `LegadoRootViewController.supportedInterfaceOrientations` 也返回它, 让 UIKit 重新查询时得到一致结果。
///
/// 只调用 `requestGeometryUpdate` 只会在那一刻转一次, 不会形成方向锁; 因此两处必须并存。
/// 该 mask 是当前页面的临时策略 (启动/离开阅读页即恢复全开放), 不写入偏好持久层。
enum LegadoOrientationLock {
    private static let notificationName = Notification.Name("legado.supportedInterfaceOrientationsChanged")
    private static let maskKey = "mask"
    private static var observer: NSObjectProtocol?

    private static var defaultMask: UIInterfaceOrientationMask {
        UIDevice.current.userInterfaceIdiom == .pad ? .all : .allButUpsideDown
    }

    // 真正生效前由 AppDelegate 调 install() 重置为 defaultMask; 这里先给安全的全开放初值。
    private(set) static var mask: UIInterfaceOrientationMask = .allButUpsideDown

    /// 在 AppDelegate 启动时调用: 重置为默认全集并开始监听 Kotlin 的策略变更。
    static func install() {
        mask = defaultMask
        guard observer == nil else { return }
        // queue: nil → 在发通知的线程同步回调。Kotlin 在请求旋转前立刻发通知,
        // 必须保证 mask 已更新, 后面的 requestGeometryUpdate 才能看到新集合。
        observer = NotificationCenter.default.addObserver(
            forName: notificationName,
            object: nil,
            queue: nil
        ) { note in
            guard let raw = note.userInfo?[maskKey] as? NSNumber else { return }
            apply(UIInterfaceOrientationMask(rawValue: UInt(raw.uint64Value)))
        }
    }

    private static func apply(_ next: UIInterfaceOrientationMask) {
        let update = {
            mask = next
            if #available(iOS 16.0, *) {
                for scene in UIApplication.shared.connectedScenes.compactMap({ $0 as? UIWindowScene }) {
                    for window in scene.windows {
                        refreshSupportedOrientations(window.rootViewController)
                    }
                }
            }
        }
        if Thread.isMainThread {
            update()
        } else {
            DispatchQueue.main.async { update() }
        }
    }

    @available(iOS 16.0, *)
    private static func refreshSupportedOrientations(_ controller: UIViewController?) {
        guard let controller = controller else { return }
        controller.setNeedsUpdateOfSupportedInterfaceOrientations()
        for child in controller.children {
            refreshSupportedOrientations(child)
        }
    }
}

/// Compose 根容器: 唯一职责是持有状态栏图标明暗的决定权。
///
/// iOS 的状态栏底色应用无法设置 (系统栏区域恒为内容透出), 可控的只有图标明暗与显隐:
/// - 显隐: SwiftUI 根视图的 `.statusBarHidden` (见 iOSApp.swift)
/// - 明暗: 只能由视图控制器级 `preferredStatusBarStyle` 决定 (Apple TN3105); 而
///   `UIStatusBarStyle.default` 是按界面风格选的 (UIKit 头文件: "Automatically chooses
///   light or dark content based on the user interface style"), **不**采样状态栏下方的实际底色 ——
///   浅色界面 + 阅读页深色背景时图标会看不清, 必须由本应用显式指定。
///
/// SwiftUI 的宿主控制器把样式决定权交给子控制器 (UIHostingController override 了
/// `childForStatusBarStyle`), 而 Compose 的根控制器不提供该覆盖点, 故这里包一层:
/// 本容器不把决定权继续下传, 由 Kotlin 侧按阅读样式/深色覆盖层驱动。
final class LegadoRootViewController: UIViewController {

    /// 状态栏样式通道 (Kotlin → Swift): 与状态栏显隐同一套通知桥。
    /// Kotlin 常量: IosStatusBarStyleNotification = "legado.statusBarStyle",
    /// userInfo key "style" = Int (0=跟随界面风格 / 1=浅色图标 / 2=深色图标)
    private static let styleNotification = Notification.Name("legado.statusBarStyle")
    private static let styleKey = "style"

    private let content: UIViewController
    private var statusBarStyle: UIStatusBarStyle = .default

    init(content: UIViewController) {
        self.content = content
        super.init(nibName: nil, bundle: nil)
    }

    required init?(coder: NSCoder) {
        fatalError("LegadoRootViewController 只支持代码创建")
    }

    override var preferredStatusBarStyle: UIStatusBarStyle { statusBarStyle }

    /// 与 AppDelegate 的 window 级 mask 保持一致: SwiftUI 宿主控制器会向子控制器询问方向,
    /// 这里返回 Kotlin 当前下发的策略, 否则 UIKit 可能仍按 Info.plist 的全集合继续旋转。
    override var supportedInterfaceOrientations: UIInterfaceOrientationMask {
        LegadoOrientationLock.mask
    }

    override func viewDidLoad() {
        super.viewDidLoad()
        addChild(content)
        content.view.frame = view.bounds
        content.view.autoresizingMask = [.flexibleWidth, .flexibleHeight]
        view.addSubview(content.view)
        content.didMove(toParent: self)
        NotificationCenter.default.addObserver(
            self,
            selector: #selector(applyStatusBarStyle(_:)),
            name: Self.styleNotification,
            object: nil
        )
    }

    @objc private func applyStatusBarStyle(_ note: Notification) {
        let raw = note.userInfo?[Self.styleKey] as? Int ?? 0
        let next: UIStatusBarStyle
        switch raw {
        case 1: next = .lightContent
        case 2: next = .darkContent
        default: next = .default
        }
        if next == statusBarStyle { return }
        statusBarStyle = next
        setNeedsStatusBarAppearanceUpdate()
    }
}

/// UI 根: 用 `UIViewControllerRepresentable` 把 Kotlin 端 `MainViewController()` 包装为 SwiftUI 视图。
///
/// - `makeUIViewController`: 创建一次 Compose 根容器 (内部承载 Kotlin 端 MainViewController)
/// - `updateUIViewController`: SwiftUI 更新时回调 (本场景无更新逻辑, 留空)
///
/// 用法: `ContentView()` 直接作为 SwiftUI 视图使用, 例如 `WindowGroup { ContentView() }`。
struct ContentView: UIViewControllerRepresentable {

    /// 创建 Compose 根容器 (调用 shared 模块导出的 MainViewController 作为其子控制器)。
    func makeUIViewController(context: Context) -> UIViewController {
        // MainViewControllerKt: Kotlin 顶层函数 MainViewController() 的 Swift 桥接类
        // (Kotlin 编译器自动生成 <FileName>Kt 类, 文件名为 MainViewController.kt)
        LegadoRootViewController(content: MainViewControllerKt.MainViewController())
    }

    /// SwiftUI 更新回调 (本场景 Compose 自管理状态, 无更新逻辑)。
    func updateUIViewController(_ uiViewController: UIViewController, context: Context) {
        // No-op: Compose Multiplatform 内部自管理 UI 状态,
        // SwiftUI 侧无需在更新时干预 UIViewController
    }
}
