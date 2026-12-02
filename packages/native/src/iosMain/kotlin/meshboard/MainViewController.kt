package meshboard

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import platform.Foundation.NSNotificationCenter
import platform.Foundation.NSOperationQueue
import platform.UIKit.UIApplication
import platform.UIKit.UIApplicationState
import platform.UIKit.UIApplicationWillResignActiveNotification
import platform.UIKit.UIApplicationDidBecomeActiveNotification
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.graphics.toComposeImageBitmap
import kotlin.io.encoding.Base64
import org.jetbrains.skia.Image
import androidx.compose.ui.Modifier
import androidx.compose.ui.window.ComposeUIViewController
import platform.Foundation.NSUserDefaults
import platform.UIKit.UIActivityViewController
import platform.UIKit.UIViewController
import platform.UIKit.popoverPresentationController
import platform.CoreGraphics.CGRectMake
import kotlinx.cinterop.ExperimentalForeignApi

@OptIn(ExperimentalForeignApi::class)
fun MainViewController(network: AppleNetwork, origin: String, scanner: QrScanner): UIViewController {
    lateinit var host: UIViewController
    host = ComposeUIViewController {
        val controller = remember { AppleBoardController(network) }
        var appActive by remember { mutableStateOf(UIApplication.sharedApplication.applicationState == UIApplicationState.UIApplicationStateActive) }
        DisposableEffect(Unit) {
            val center = NSNotificationCenter.defaultCenter
            val inactive = center.addObserverForName(UIApplicationWillResignActiveNotification, null, NSOperationQueue.mainQueue) { appActive = false }
            val active = center.addObserverForName(UIApplicationDidBecomeActiveNotification, null, NSOperationQueue.mainQueue) { appActive = true }
            onDispose { center.removeObserver(inactive); center.removeObserver(active) }
        }
        // Appearance is separate from explicitly opted-in local board recovery.
        val appearance = remember {
            val defaults = NSUserDefaults.standardUserDefaults
            KeyValueAppearanceStore(read = { defaults.stringForKey(it) }, write = { key, value -> defaults.setObject(value, key) })
        }
        DisposableEffect(controller) { onDispose { controller.close() } }
        Box(Modifier.fillMaxSize().safeDrawingPadding()) {
            MobileBoardApp(controller, origin, appActive = appActive, appearanceStore = appearance, scanner = { events ->
                DisposableEffect(scanner, events) {
                    scanner.start(events)
                    onDispose { scanner.stop() }
                }
            }, contactPressure = ::appleContactPressure, shareInvite = { invite ->
                var presenter = host
                while (presenter.presentedViewController != null) presenter = presenter.presentedViewController!!
                val activity = UIActivityViewController(activityItems = listOf(invite), applicationActivities = null)
                // iPad sharing requires an explicit popover anchor, including in resized windows.
                activity.popoverPresentationController?.let { popover ->
                    popover.sourceView = presenter.view
                    popover.sourceRect = CGRectMake(0.0, 0.0, 1.0, 1.0)
                }
                presenter.presentViewController(activity, animated = true, completion = null)
            }) {
                Image.makeFromEncoded(Base64.decode(network.qrPng(it))).toComposeImageBitmap()
            }
        }
    }
    return host
}
