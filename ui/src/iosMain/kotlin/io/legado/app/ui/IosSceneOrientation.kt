@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package io.legado.app.ui

import io.legado.app.constant.AppLog
import io.legado.app.platform.sceneorientation.lg_request_scene_orientation
import kotlinx.cinterop.useContents
import platform.Foundation.NSNotificationCenter
import platform.Foundation.NSProcessInfo
import platform.UIKit.UIApplication
import platform.UIKit.UIInterfaceOrientationMaskAll
import platform.UIKit.UIInterfaceOrientationMaskAllButUpsideDown
import platform.UIKit.UIInterfaceOrientationMaskLandscape
import platform.UIKit.UISceneActivationStateForegroundActive
import platform.UIKit.UIDevice
import platform.UIKit.UIUserInterfaceIdiomPad
import platform.UIKit.UIWindowScene

// iOS 方向锁定共用件: 视频页锁横屏 (IosVideoPlayPlatformProvider.applySystemFullScreen) 与
// 阅读页/漫画页方向锁 (IosWindowController.setOrientation) 共用同一份, 不各写一遍。
//
// 真正的"锁定"必须同时改两处:
// 1. 告诉 Swift 宿主当前允许的 supportedInterfaceOrientations 集合。Kotlin 通过
//    NSNotificationCenter 把 mask 交给 LegadoOrientationLock, Swift 在
//    AppDelegate.application(_:supportedInterfaceOrientationsFor:) 与根控制器里返回它。
//    只调用旧版的 requestGeometryUpdate 只是"请求旋转一次", 并不会限制之后设备转动;
// 2. iOS 16+ 再通过 `UIWindowScene.requestGeometryUpdateWithPreferences:errorHandler:` 配
//    `UIWindowSceneGeometryPreferencesIOS(interfaceOrientations:)` 主动转到目标方向。
//    (iOS 14/15 没有这个主动请求 API, 但第 1 步的 mask 仍会让系统按方向锁旋转。)
//
// 边界 (如实保留, 不静默):
// - iOS 16 以下没有主动旋转 API, 只落一条日志; 偏好对象的构造与请求本身由
//   src/cinterop/sceneorientation.def 编译 (Kotlin 里直接构造会让产物留下对 iOS 16 类的
//   强引用, iOS 14/15 启动时符号绑定失败, 进程在任何代码执行前就被终止);
// - 请求由系统裁决: 目标方向不在应用/场景允许集合内、或 iPad 处于分屏多任务时会被拒,
//   拒绝原因由 errorHandler 落日志。iPhone 的倒竖屏由 Info.plist 显式声明后可用。

/** 进全屏锁横屏: 两个横向方向都允许 (对照 Android SENSOR_LANDSCAPE / 鸿蒙 2)。 */
internal fun landscapeMask(): ULong = UIInterfaceOrientationMaskLandscape

/**
 * 恢复/跟随系统/跟随传感器时的方向集合: iPhone 为竖屏 + 两横向 = 26 (默认仍排除倒竖屏),
 * iPad 为 Info.plist 声明的全集 = 30, 语义同鸿蒙的 0=UNSPECIFIED。
 *
 * iPhone 的 Info.plist 也声明了倒竖屏, 只是默认策略刻意排除它; 仅当用户显式选择"反向竖屏"时
 * 才下发 [UIInterfaceOrientationMaskPortraitUpsideDown], 这样该选项在 iPhone 上也能生效。
 *
 * 刻意不照搬 Android 退出视频全屏时锁竖屏 (SCREEN_ORIENTATION_PORTRAIT): iOS 只有一个窗口场景,
 * 锁竖屏会溢出到视频页之外的所有页面, 而本应用其余页面本就允许横屏。
 */
internal fun appSupportedOrientationMask(): ULong =
    if (UIDevice.currentDevice.userInterfaceIdiom == UIUserInterfaceIdiomPad) {
        UIInterfaceOrientationMaskAll
    } else {
        UIInterfaceOrientationMaskAllButUpsideDown
    }

/** 通知名与 payload key 必须与 Swift 端 LegadoOrientationLock 保持一致。 */
private const val IOS_ORIENTATION_MASK_NOTIFICATION = "legado.supportedInterfaceOrientationsChanged"
private const val IOS_ORIENTATION_MASK_KEY = "mask"

/**
 * 把当前允许的方向集合同步给 Swift 宿主。
 *
 * 这是方向锁生效的关键: Swift 的 AppDelegate / 根控制器读取该 mask 作为
 * supportedInterfaceOrientations, 系统才会在本次请求之后继续限制设备旋转。
 * 同步发送通知 (主线程调用), 保证紧接着的 requestGeometryUpdate 已能看到新 mask。
 */
internal fun publishSceneOrientationMask(mask: ULong) {
    NSNotificationCenter.defaultCenter.postNotificationName(
        aName = IOS_ORIENTATION_MASK_NOTIFICATION,
        `object` = null,
        userInfo = mapOf(IOS_ORIENTATION_MASK_KEY to mask.toLong()),
    )
}

/**
 * 更新方向锁并请求前台窗口场景转到 [mask] 允许的方向。
 *
 * @param context 落日志用的场景名 ("视频全屏" / "阅读页方向"), 便于区分调用方
 */
internal fun requestSceneOrientation(mask: ULong, context: String) {
    // 先让 Swift 的 supportedInterfaceOrientations 收窄/放开到目标集合, 再请求旋转。
    // 只有这一步做了, 旋转之后才不会被系统按旧的全开放集合再次转走。
    publishSceneOrientationMask(mask)
    val scene = UIApplication.sharedApplication().connectedScenes
        .filterIsInstance<UIWindowScene>()
        .firstOrNull { it.activationState == UISceneActivationStateForegroundActive }
    if (scene == null) {
        AppLog.put("iOS 找不到前台窗口场景, $context 方向请求未下发 (方向锁已更新)")
        return
    }
    // 构造与请求都在 cinterop 包装里, 原因见 src/cinterop/sceneorientation.def
    val requested = lg_request_scene_orientation(scene, mask) { error ->
        AppLog.put("iOS $context 方向请求被拒: ${error?.localizedDescription}")
    }
    if (!requested) {
        val osMajorVersion = NSProcessInfo.processInfo.operatingSystemVersion.useContents {
            majorVersion
        }
        AppLog.put("iOS $osMajorVersion 无主动旋转 API, $context 方向锁已更新但未主动旋转")
    }
}
