package org.ergoplatform.android

import android.content.Intent
import android.os.Bundle
import android.view.MenuItem
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import androidx.appcompat.app.AppCompatActivity
import androidx.biometric.BiometricPrompt
import androidx.core.app.NotificationManagerCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.updateLayoutParams
import androidx.core.view.updatePadding
import androidx.core.widget.NestedScrollView
import androidx.fragment.app.DialogFragment
import androidx.fragment.app.Fragment
import androidx.fragment.app.FragmentManager
import androidx.navigation.fragment.NavHostFragment
import androidx.recyclerview.widget.RecyclerView
import androidx.swiperefreshlayout.widget.SwipeRefreshLayout
import com.google.android.material.bottomsheet.BottomSheetDialogFragment
import android.widget.LinearLayout
import android.widget.ScrollView
import java.util.WeakHashMap
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.navigation.NavController
import androidx.navigation.findNavController
import androidx.navigation.ui.AppBarConfiguration
import androidx.navigation.ui.setupActionBarWithNavController
import androidx.navigation.ui.setupWithNavController
import com.google.android.material.bottomnavigation.BottomNavigationView
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.zxing.integration.android.IntentIntegrator
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.ergoplatform.android.transactions.ChooseSpendingWalletFragmentDialog
import org.ergoplatform.android.ui.AndroidStringProvider
import org.ergoplatform.android.ui.QrScannerActivity
import org.ergoplatform.android.ui.dpToPx
import org.ergoplatform.android.ui.keepClearOfNavigationBar
import org.ergoplatform.android.ui.postDelayed
import org.ergoplatform.android.wallet.WalletFragmentDirections
import org.ergoplatform.mosaik.getUnreadNotificationCount
import org.ergoplatform.uilogic.MainAppUiLogic

class MainActivity : AppCompatActivity() {
    private val _keyboardStateFlow = MutableStateFlow(false)
    val keyboardStateFlow: StateFlow<Boolean> get() = _keyboardStateFlow

    // The bottom bar floats above the screens, which reach down to the bottom edge behind it.
    // For each screen, the view listed here gets as much bottom padding as the bar covers:
    // its scrolling part where there is one, so the content scrolls behind the bar and can be
    // scrolled clear of it, otherwise the whole screen. The value is the view's own padding.
    private val viewsBehindFloatingBar = WeakHashMap<View, Int>()

    private val screenCallbacks = object : FragmentManager.FragmentLifecycleCallbacks() {
        override fun onFragmentViewCreated(
            fm: FragmentManager, f: Fragment, v: View, savedInstanceState: Bundle?
        ) {
            if (f is BottomSheetDialogFragment) {
                // sheets are windows of their own: their buttons stay above the system buttons
                v.keepClearOfNavigationBar()
            } else if (f !is DialogFragment && f.parentFragment is NavHostFragment) {
                val scrollingPart = findScrollingPart(v)
                (scrollingPart as? ViewGroup)?.clipToPadding = false
                val target = scrollingPart ?: v
                viewsBehindFloatingBar[target] = target.paddingBottom
                v.post { updateRoomForFloatingBar() }
            }
        }
    }

    /**
     * @return the part of a screen that scrolls and reaches its bottom edge, null if the
     *         screen is not built that way
     */
    private fun findScrollingPart(screen: View): View? {
        var view: View? = screen
        while (view != null) {
            val current: View = view
            if (current is NestedScrollView || current is ScrollView || current is RecyclerView)
                return current
            view = when {
                current is SwipeRefreshLayout -> {
                    var scrollingChild: View? = null
                    for (i in 0 until current.childCount) {
                        val child = current.getChildAt(i)
                        if (child is NestedScrollView || child is ScrollView || child is RecyclerView)
                            scrollingChild = child
                    }
                    scrollingChild
                }
                // a title or status row on top, the content below it
                current is LinearLayout && current.orientation == LinearLayout.VERTICAL
                        && current.childCount > 0 -> current.getChildAt(current.childCount - 1)
                else -> null
            }
        }
        return null
    }

    private fun updateRoomForFloatingBar() {
        val navView = findViewById<View>(R.id.nav_view) ?: return
        val rootLayout = findViewById<View>(R.id.container) ?: return
        // nothing is covered while the bar is hidden for the keyboard
        val covered =
            if (navView.visibility != View.VISIBLE || navView.height == 0) 0
            else rootLayout.height - rootLayout.paddingBottom - navView.top + 8.dpToPx(resources)
        viewsBehindFloatingBar.entries.toList().forEach { (view, ownPadding) ->
            if (view != null && view.paddingBottom != ownPadding + covered)
                view.updatePadding(bottom = ownPadding + covered)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // The app lays itself out behind the system bars and pads its views (see below).
        // Android 15 enforces this; asking for it makes older versions behave the same way,
        // so the system never adds its own offset on top of ours.
        WindowCompat.setDecorFitsSystemWindows(window, false)
        // registered before any screen is built, so none is missed
        supportFragmentManager.registerFragmentLifecycleCallbacks(screenCallbacks, true)
        setContentView(R.layout.activity_main)
        val navView: BottomNavigationView = findViewById(R.id.nav_view)
        setSupportActionBar(findViewById(R.id.toolbar))

        val navController = findNavController(R.id.nav_host_fragment)
        // Passing each menu ID as a set of Ids because each
        // menu should be considered as top level destinations.
        val appBarConfiguration = AppBarConfiguration(
            setOf(
                R.id.navigation_wallet,
                R.id.navigation_mosaik,
                R.id.navigation_settings
            )
        )
        setupActionBarWithNavController(navController, appBarConfiguration)
        navView.setupWithNavController(navController)

        // set up badge
        val badge = navView.getOrCreateBadge(R.id.navigation_mosaik)
        badge.verticalOffset = 4.dpToPx(resources)
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                AppDatabase.getInstance(this@MainActivity).mosaikDbProvider.getAllAppFavoritesByLastVisited()
                    .collectLatest {
                        val notifications = it.getUnreadNotificationCount()
                        badge.isVisible = notifications > 0
                        badge.number = notifications
                    }
            }
        }


        // Edge-to-edge is enforced from Android 15 (targetSdk 35), so the window draws
        // behind the status bar and gesture/navigation bar. Apply system bar insets as
        // padding on the chrome views so content does not overlap with them.
        //
        // The nav_host_fragment is anchored to the top of the parent (not below the
        // toolbar), so each fragment's own top header draws at y=0 and overlaps the
        // status bar unless we add the top inset to the host container too.
        val toolbar = findViewById<View>(R.id.toolbar)
        val navHostFragmentView = findViewById<View>(R.id.nav_host_fragment)
        val lockedView = findViewById<View>(R.id.layout_app_locked)
        val toolbarBasePaddingTop = toolbar.paddingTop
        val navHostBasePaddingTop = navHostFragmentView.paddingTop
        val navViewBaseMarginBottom =
            (navView.layoutParams as ViewGroup.MarginLayoutParams).bottomMargin
        val lockedBasePaddingTop = lockedView.paddingTop
        val lockedBasePaddingBottom = lockedView.paddingBottom

        // The bottom bar floats: it must not pad itself for the system navigation bar, as the
        // Material component does by default. Its bottom margin is set below.
        ViewCompat.setOnApplyWindowInsetsListener(navView) { _, insets -> insets }

        // The listener is on the root of the layout, not on the window's decor view, so the
        // system's own inset handling stays in place
        val rootLayout = findViewById<View>(R.id.container)
        ViewCompat.setOnApplyWindowInsetsListener(rootLayout) { _, insets ->
            val bars = insets.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout()
            )
            toolbar.updatePadding(top = toolbarBasePaddingTop + bars.top)
            navHostFragmentView.updatePadding(top = navHostBasePaddingTop + bars.top)
            // the floating bar keeps its shape and moves up above the system navigation bar
            navView.updateLayoutParams<ViewGroup.MarginLayoutParams> {
                bottomMargin = navViewBaseMarginBottom + bars.bottom
            }
            lockedView.updatePadding(
                top = lockedBasePaddingTop + bars.top,
                bottom = lockedBasePaddingBottom + bars.bottom,
            )

            // hide bottom nav bar while soft keyboard is open
            val isImeOpen = insets.isVisible(WindowInsetsCompat.Type.ime())
            navView.visibility = if (isImeOpen) View.GONE else View.VISIBLE
            // the window is not resized for the keyboard any more, so the layout makes room for it
            rootLayout.updatePadding(
                bottom = if (isImeOpen) insets.getInsets(WindowInsetsCompat.Type.ime()).bottom else 0
            )
            _keyboardStateFlow.value = isImeOpen

            rootLayout.post { updateRoomForFloatingBar() }
            insets
        }
        ViewCompat.requestApplyInsets(rootLayout)
        navView.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
            navView.post { updateRoomForFloatingBar() }
        }

        if (savedInstanceState == null) {
            handleIntent(navController)
        }

        // set up app lock
        findViewById<Button>(R.id.button_unlock).setOnClickListener { unlockWithBiometricPrompt() }

        if (walletApp?.shouldLockApp == true)
            lifecycleScope.launch {
                repeatOnLifecycle(Lifecycle.State.RESUMED) {
                    while (isActive) {
                        delay(App.appLockMs / 2)
                        if (walletApp?.isAppLocked() == true)
                            lockAppUi()
                    }
                }
            }
    }

    override fun onResume() {
        super.onResume()

        // removes pending notifications from system bar
        NotificationManagerCompat.from(this).cancel(BackgroundSync.NOTIF_ID_BALANCE)
        NotificationManagerCompat.from(this).cancel(BackgroundSync.NOTIF_ID_DAPP)

        if (walletApp?.isAppLocked() == false)
            unlockApp()
        else
            lockAppUi()
    }

    private fun unlockApp() {
        findViewById<View>(R.id.layout_app_locked).visibility = View.GONE
    }

    private fun lockAppUi() {
        findViewById<View>(R.id.layout_app_locked).visibility = View.VISIBLE

        // dialogs stay in front of the lock screen, we need to close all of them
        val navController = findNavController(R.id.nav_host_fragment)
        while (navController.currentDestination?.navigatorName == "dialog") {
            navController.popBackStack()
        }
        // FIXME this does not affect dialogs shown without navigation like ConfirmationDialog,
        // AlertDialog etc.

    }

    fun scanQrCode() {
        QrScannerActivity.startFromActivity(this)
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        val result = IntentIntegrator.parseActivityResult(requestCode, resultCode, data)
        if (result != null) {
            result.contents?.let {
                // post on Main thread, otherwise navigate() not working
                postDelayed(0) { handleRequests(it, true) }
            }
        } else {
            super.onActivityResult(requestCode, resultCode, data)
        }
    }

    private fun handleRequests(
        data: String,
        fromQrCode: Boolean,
        optNavController: NavController? = null
    ) {
        val navController = optNavController ?: findNavController(R.id.nav_host_fragment)

        MainAppUiLogic.handleRequests(data, fromQrCode, AndroidStringProvider(this),
            navigateToChooseWalletDialog = {
                navController.navigate(
                    R.id.chooseSpendingWalletFragmentDialog,
                    ChooseSpendingWalletFragmentDialog.buildArgs(it)
                )
            },
            navigateToErgoPay = {
                navController.navigate(
                    WalletFragmentDirections.actionNavigationWalletToErgoPaySigningFragment(
                        it
                    ).setCloseApp(!fromQrCode)
                )
            },
            navigateToAuthentication = {
                navController.navigate(
                    WalletFragmentDirections.actionNavigationWalletToErgoAuthFragment(
                        it
                    )
                )
            },
            navigateToMosaikApp = { url ->
                navController.navigate(
                    WalletFragmentDirections.actionNavigationWalletToMosaikFragment(url, null)
                )
            },
            presentUserMessage = {
                MaterialAlertDialogBuilder(this)
                    .setMessage(it)
                    .setPositiveButton(android.R.string.ok, null)
                    .show()
            })
    }

    private fun handleIntent(navController: NavController? = null) {
        intent.dataString?.let {
            handleRequests(it, false, navController)
        }
    }

    override fun onOptionsItemSelected(item: MenuItem): Boolean {
        if (item.itemId == android.R.id.home) {
            onBackPressed()
            return true
        }
        return false
    }

    override fun onNewIntent(intent: Intent?) {
        super.onNewIntent(intent)
        handleIntent()
    }

    override fun onUserInteraction() {
        super.onUserInteraction()
        walletApp?.userInteracted()
    }

    private fun unlockWithBiometricPrompt() {
        showBiometricPrompt {
            walletApp?.appUnlocked()
            unlockApp()
        }
    }

    fun showBiometricPrompt(authSucceeded: () -> Unit) {

        // setDeviceCredentialAllowed is deprecated, but needed for older SDK level
        @Suppress("DEPRECATION") val promptInfo = BiometricPrompt.PromptInfo.Builder()
            .setTitle(getString(R.string.title_authenticate))
            .setConfirmationRequired(false)
            .setDeviceCredentialAllowed(true)
            .build()

        val callback = object : BiometricPrompt.AuthenticationCallback() {
            override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                authSucceeded()
            }
        }

        try {
            BiometricPrompt(this, callback).authenticate(promptInfo)
        } catch (_: Throwable) {

        }
    }

    private val walletApp get() = (application as? App)
}