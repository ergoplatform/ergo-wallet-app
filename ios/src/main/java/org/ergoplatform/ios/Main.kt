package org.ergoplatform.ios

import SQLite.JDBCDriver
import com.badlogic.gdx.utils.I18NBundle
import com.squareup.sqldelight.sqlite.driver.JdbcSqliteDriver
import org.ergoplatform.BabelFees
import org.ergoplatform.WalletStateSyncManager
import org.ergoplatform.api.AesEncryptionManager
import org.ergoplatform.ios.api.IosAuthentication
import org.ergoplatform.ios.ui.AppLockViewController
import org.ergoplatform.ios.ui.CoroutineViewController
import org.ergoplatform.ios.ui.ViewControllerWithKeyboardLayoutGuide
import org.ergoplatform.isErgoMainNet
import org.ergoplatform.persistance.AppDatabase
import org.ergoplatform.persistance.DbInitializer
import org.ergoplatform.persistance.SqlDelightAppDb
import org.ergoplatform.utils.LogUtils
import org.robovm.apple.foundation.NSAutoreleasePool
import org.robovm.apple.foundation.NSBundle
import org.robovm.apple.foundation.NSURL
import org.robovm.apple.uikit.*
import java.io.File
import java.sql.DriverManager


class Main : UIApplicationDelegateAdapter() {
    // The window is created and owned by SceneDelegate (UIScene lifecycle, required by iOS 27).
    // A strong reference is kept here as well (https://github.com/MobiVM/robovm/issues/621)
    var sceneWindow: UIWindow? = null

    lateinit var database: SqlDelightAppDb
        private set
    lateinit var texts: I18NBundle
        private set
    lateinit var prefs: Preferences
        private set

    private val keyboardObservers = ArrayList<ViewControllerWithKeyboardLayoutGuide>()
    private val appActiveObservers = ArrayList<CoroutineViewController>()

    // xibless no story board approach
    // see https://github.com/lanqy/swift-programmatically

    override fun didFinishLaunching(
        application: UIApplication,
        launchOptions: UIApplicationLaunchOptions?
    ): Boolean {
        val internalPath = NSBundle.getMainBundle().bundlePath

        // activate for testnet: isErgoMainNet = false
        LogUtils.logDebug = !isErgoMainNet
        AesEncryptionManager.isOnLegacyApi = true

        CrashHandler.registerUncaughtExceptionHandler()
        LogUtils.stackTraceLogger = { CrashHandler.writeToDebugFile(it) }
        database = SqlDelightAppDb(setupDatabase())
        texts = I18NBundle.createBundle(File(internalPath, "i18n/strings"))
        prefs = Preferences()
        WalletStateSyncManager.getInstance().loadPreferenceValues(prefs, database)
        // token prices are a larger download, by default not made over the mobile network
        WalletStateSyncManager.getInstance().isConnectionMetered = { isOnMobileNetwork() }

        // The window and root view controller are set up in SceneDelegate.willConnect

        startKeyboardObserver()
        return true
    }

    override fun getConfigurationForConnectingSceneSession(
        application: UIApplication?,
        connectingSceneSession: UISceneSession,
        options: UISceneConnectionOptions?
    ): UISceneConfiguration {
        return UISceneConfiguration("Default Configuration", connectingSceneSession.role).apply {
            delegateClass = SceneDelegate::class.java
        }
    }

    /**
     * called by SceneDelegate for urls the app is asked to open (ergo:, ergopay:, ergoauth:, mosaikapp:)
     */
    fun handleOpenUrl(url: NSURL?) {
        url?.absoluteString?.let {
            LogUtils.logDebug("openURL", it)
            (sceneWindow?.rootViewController as? BottomNavigationBar)?.handlePaymentRequest(it, false)
        }
    }

    private var timeWentToBackground = 0L

    /**
     * called by SceneDelegate, replaces UIApplicationDelegate.didBecomeActive
     */
    fun onSceneDidBecomeActive() {
        appActiveObservers.forEach { it.onResume() }

        val rootViewController = sceneWindow?.rootViewController ?: return

        if (prefs.enableAppLock &&
            System.currentTimeMillis() - timeWentToBackground > 2L * 60 * 1000L &&
            IosAuthentication.canAuthenticate()
        ) {
            AppLockViewController().presentModalAbove(
                rootViewController.getTopController()
            )
        }
    }

    /**
     * called by SceneDelegate, replaces UIApplicationDelegate.willResignActive
     */
    fun onSceneWillResignActive() {
        val rootViewController = sceneWindow?.rootViewController ?: return

        if (rootViewController.getTopController() !is AppLockViewController) {
            timeWentToBackground = System.currentTimeMillis()
        }
    }

    fun appUnlocked() {
        timeWentToBackground = System.currentTimeMillis()
    }

    private fun startKeyboardObserver() {
        UIWindow.Notifications.observeKeyboardWillShow { keyboard ->
            val duration = keyboard.animationDuration
            keyboardObservers.forEach { it.adjustKeyboardHeight(keyboard.endFrame, duration) }

        }
        UIWindow.Notifications.observeKeyboardWillChangeFrame { keyboard ->
            val duration = keyboard.animationDuration
            keyboardObservers.forEach { it.adjustKeyboardHeight(keyboard.endFrame, duration) }

        }
        UIWindow.Notifications.observeKeyboardWillHide { keyboard ->
            keyboardObservers.forEach { it.adjustKeyboardHeight(null, keyboard.animationDuration) }
        }
    }

    fun addKeyboardObserver(vc: ViewControllerWithKeyboardLayoutGuide) {
        keyboardObservers.add(vc)
    }

    fun removeKeyboardObserver(vc: ViewControllerWithKeyboardLayoutGuide) {
        keyboardObservers.remove(vc)
    }

    fun addAppActiveObserver(vc: CoroutineViewController) {
        appActiveObservers.add(vc)
    }

    fun removeAppActiveObserver(vc: CoroutineViewController) {
        appActiveObservers.remove(vc)
    }

    private fun setupDatabase(): AppDatabase {
        val dbname = if (isErgoMainNet) "wallet" else "wallet_test"

        // retrieve directory
        val libraryPath = File(System.getenv("HOME"), "Library")
        val dbFileName = File(libraryPath, "$dbname.db").absolutePath
        LogUtils.logDebug("Database", "Open db at $dbFileName")

        // register RoboVMs Sqlite driver
        DriverManager.registerDriver(JDBCDriver())

        val driver = JdbcSqliteDriver("sqlite:/$dbFileName")

        DbInitializer.initDbSchema(driver)

        return AppDatabase(driver)
    }

    private fun UIViewController.getTopController(): UIViewController {
        return when (this) {
            is UINavigationController ->
                this.visibleViewController.getTopController()

            else -> {
                if (presentedViewController != null)
                    presentedViewController.getTopController()
                else
                    this
            }
        }
    }

    companion object {
        @JvmStatic
        fun main(args: Array<String>) {
            NSAutoreleasePool().use {
                UIApplication.main(
                    args,
                    null as? Class<UIApplication>?,
                    Main::class.java
                )
            }
        }
    }
}

/**
 * @return true when the internet is reached over the mobile network, false on Wi-Fi and when
 *         this could not be found out
 */
fun isOnMobileNetwork(): Boolean = try {
    val flags = org.robovm.apple.systemconfiguration.SCNetworkReachability("api.ergoplatform.com").flags
    flags != null && flags.contains(org.robovm.apple.systemconfiguration.SCNetworkReachabilityFlags.IsWWAN)
} catch (t: Throwable) {
    false
}
