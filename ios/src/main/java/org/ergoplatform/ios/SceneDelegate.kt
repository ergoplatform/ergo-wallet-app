package org.ergoplatform.ios

import org.ergoplatform.ios.ui.getAppDelegate
import org.ergoplatform.ios.ui.runOnMainThread
import org.robovm.apple.foundation.NSSet
import org.robovm.apple.uikit.UIOpenURLContext
import org.robovm.apple.uikit.UIScene
import org.robovm.apple.uikit.UISceneConnectionOptions
import org.robovm.apple.uikit.UISceneSession
import org.robovm.apple.uikit.UIWindow
import org.robovm.apple.uikit.UIWindowScene
import org.robovm.apple.uikit.UIWindowSceneDelegateAdapter

/**
 * UIScene lifecycle. iOS 27 does not launch apps that only use the UIApplicationDelegate
 * window lifecycle, so the window is set up here and activity events are forwarded to [Main].
 * The app uses a single scene.
 */
class SceneDelegate : UIWindowSceneDelegateAdapter() {
    private var sceneWindow: UIWindow? = null

    override fun getWindow(): UIWindow? = sceneWindow

    override fun setWindow(v: UIWindow?) {
        sceneWindow = v
    }

    override fun willConnect(
        scene: UIScene?,
        session: UISceneSession?,
        connectionOptions: UISceneConnectionOptions?
    ) {
        val windowScene = scene as? UIWindowScene ?: return

        // xibless no story board approach
        val newWindow = UIWindow(windowScene)
        newWindow.rootViewController = BottomNavigationBar()
        sceneWindow = newWindow
        getAppDelegate().sceneWindow = newWindow
        newWindow.makeKeyAndVisible()

        // app was started by opening an url
        connectionOptions?.getURLContexts()?.let { urlContexts ->
            if (urlContexts.isNotEmpty())
                runOnMainThread { handleUrlContexts(urlContexts) }
        }
    }

    override fun openURLContexts(scene: UIScene?, URLContexts: NSSet<UIOpenURLContext>?) {
        URLContexts?.let { handleUrlContexts(it) }
    }

    private fun handleUrlContexts(urlContexts: Set<UIOpenURLContext>) {
        urlContexts.forEach { getAppDelegate().handleOpenUrl(it.getURL()) }
    }

    override fun sceneDidBecomeActive(scene: UIScene?) {
        getAppDelegate().onSceneDidBecomeActive()
    }

    override fun sceneWillResignActive(scene: UIScene?) {
        getAppDelegate().onSceneWillResignActive()
    }
}
