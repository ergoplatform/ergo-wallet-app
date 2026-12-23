package org.ergoplatform.ios.mosaik

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import org.ergoplatform.ergoauth.isErgoAuthRequestUri
import org.ergoplatform.ios.CrashHandler
import org.ergoplatform.ios.IosCacheManager
import org.ergoplatform.ios.ergoauth.ErgoAuthenticationViewController
import org.ergoplatform.ios.tokens.TokenInformationViewController
import org.ergoplatform.ios.transactions.ErgoPaySigningViewController
import org.ergoplatform.ios.ui.*
import org.ergoplatform.ios.wallet.ChooseWalletViewController
import org.ergoplatform.ios.wallet.addresses.ChooseAddressListDialogViewController
import org.ergoplatform.mosaik.AppMosaikRuntime
import org.ergoplatform.mosaik.MosaikDialog
import org.ergoplatform.mosaik.MosaikGuidManager
import org.ergoplatform.mosaik.model.MosaikManifest
import org.ergoplatform.mosaik.model.actions.ErgoAuthAction
import org.ergoplatform.mosaik.model.actions.ErgoPayAction
import org.ergoplatform.transactions.isErgoPaySigningRequest
import org.ergoplatform.uilogic.STRING_BUTTON_RETRY
import org.robovm.apple.coregraphics.CGRect
import org.robovm.apple.foundation.NSArray
import org.robovm.apple.uikit.*

/**
 * How long a backend request may take before the view is covered with the progress overlay
 */
private const val LOCK_INDICATOR_DELAY_MS = 300L

class MosaikViewController(
    private val appUrl: String,
    private val appName: String?,
) : ViewControllerWithKeyboardLayoutGuide() {

    private lateinit var mosaikView: MosaikView
    private lateinit var waitingView: UIView
    private lateinit var scrollView: UIScrollView
    private lateinit var noAppLoadedView: NoAppLoadedView
    private lateinit var favoriteButton: UIBarButtonItem
    private lateinit var resetDataButton: UIBarButtonItem
    private lateinit var imageNoFavorite: UIImage
    private lateinit var imageFavorite: UIImage

    override fun viewDidLoad() {
        super.viewDidLoad()

        title = appName ?: ""
        view.backgroundColor = UIColor.systemBackground()

        val appDelegate = getAppDelegate()
        mosaikRuntime.apply {
            appDatabase = appDelegate.database
            guidManager.appDatabase = appDatabase
            cacheFileManager = IosCacheManager()
            stringProvider = IosStringProvider(appDelegate.texts)
            preferencesProvider = appDelegate.prefs

            loadUrlEnteredByUser(this@MosaikViewController.appUrl)
        }

        mosaikView = MosaikView(mosaikRuntime)
        scrollView = mosaikView.wrapInVerticalScrollView(centerContent = true)

        view.addSubview(scrollView)
        scrollView.topToSuperview(true).widthMatchesSuperview(true).bottomToKeyboard(this)
        waitingView = WaitingView().apply {
            isHidden = true
        }
        view.addSubview(waitingView)
        waitingView.edgesToSuperview(true)

        noAppLoadedView = NoAppLoadedView()
        view.addSubview(noAppLoadedView)
        noAppLoadedView.centerVertical().centerHorizontal(true)

        navigationItem.setHidesBackButton(true)
        val backButton = UIBarButtonItem(
            getIosSystemImage(IMAGE_CHEVRON_LEFT, UIImageSymbolScale.Small),
            UIBarButtonItemStyle.Plain
        )
        navigationItem.leftBarButtonItem = backButton
        backButton.setOnClickListener {
            if (mosaikRuntime.canNavigateBack())
                mosaikRuntime.navigateBack()
            else
                navigationController.popViewController(true)
        }

        imageFavorite = getIosSystemImage(IMAGE_STAR_FILLED, UIImageSymbolScale.Small)!!
        imageNoFavorite = getIosSystemImage(IMAGE_STAR_OUTLINED, UIImageSymbolScale.Small)!!
        favoriteButton = UIBarButtonItem(imageNoFavorite, UIBarButtonItemStyle.Plain)
        favoriteButton.isEnabled = false
        favoriteButton.setOnClickListener {
            mosaikRuntime.switchFavorite()
        }
        resetDataButton =
            UIBarButtonItem(
                getIosSystemImage(IMAGE_RESET_DATA, UIImageSymbolScale.Small)!!,
                UIBarButtonItemStyle.Plain
            )
        resetDataButton.setOnClickListener { mosaikRuntime.resetAppData() }
        resetDataButton.isEnabled = false
        navigationController.topViewController.navigationItem.rightBarButtonItems =
            NSArray(
                resetDataButton,
                favoriteButton
            )

    }

    private var actionToRunOnAppearance: String? = null

    override fun viewDidAppear(animated: Boolean) {
        super.viewDidAppear(animated)
        viewControllerScope.launch {
            mosaikRuntime.viewTree.contentState.collect {
                runOnMainThread {
                    lastViewInteracted = null
                    mosaikView.updateView()
                }
            }
        }
        viewControllerScope.launch {
            // collectLatest: a request answered within the delay never shows the overlay, so
            // the screen does not flash on every change of an input. The view tree does not
            // accept clicks during a request either way.
            mosaikRuntime.viewTree.uiLockedState.collectLatest { locked ->
                if (locked)
                    delay(LOCK_INDICATOR_DELAY_MS)
                runOnMainThread {
                    // check here: a change of the overlay may still wait for the main thread
                    if (waitingView.isHidden == locked) {
                        waitingView.isHidden = !locked
                        if (locked)
                            view.endEditing(true)
                    }
                }
            }
        }
        actionToRunOnAppearance?.let { mosaikRuntime.runAction(it) }
        actionToRunOnAppearance = null
        onResume()
    }

    override fun onResume() {
        super.onResume()
        mosaikRuntime.checkViewTreeValidity()
    }

    private val mosaikRuntime = IosMosaikRuntime()

    internal var lastViewInteracted: UIView? = null

    inner class IosMosaikRuntime : AppMosaikRuntime(
        "Ergo Wallet App (iOS)",
        CrashHandler.getAppVersion() ?: "",
        platformType = {
            when (UIDevice.getCurrentDevice().userInterfaceIdiom) {
                UIUserInterfaceIdiom.Phone ->
                    org.ergoplatform.mosaik.model.MosaikContext.Platform.PHONE
                UIUserInterfaceIdiom.Pad ->
                    org.ergoplatform.mosaik.model.MosaikContext.Platform.TABLET
                else -> org.ergoplatform.mosaik.model.MosaikContext.Platform.DESKTOP
            }
        },
        { getAppDelegate().texts.locale },
        MosaikGuidManager().apply {
            appDatabase = getAppDelegate().database
        }
    ) {
        override fun onAppNavigated(manifest: MosaikManifest) {
            org.ergoplatform.ios.ui.runOnMainThread {
                title = manifest.appName
                scrollView.scrollToTop(false)
                resetDataButton.isEnabled = true
            }
        }

        override fun onRefreshFavorite() {
            org.ergoplatform.ios.ui.runOnMainThread {
                favoriteButton.isEnabled = canSwitchFavorite()
                favoriteButton.image = if (isFavoriteApp) imageFavorite else imageNoFavorite
            }
        }

        override fun appNotLoaded(cause: Throwable) {
            org.ergoplatform.ios.ui.runOnMainThread {
                noAppLoadedView.errorLabel.text = getUserErrorMessage(cause)
                noAppLoadedView.isHidden = false
                scrollView.isHidden = true
                resetDataButton.isEnabled = false
            }
        }

        override val coroutineScope: CoroutineScope
            get() = viewControllerScope

        override fun onAddressLongPress(address: String) {
            pasteToClipboard(address)
        }

        override fun openBrowser(url: String) {
            openUrlInBrowser(url)
        }

        override fun pasteToClipboard(text: String) {
            shareText(text, lastViewInteracted ?: mosaikView)
        }

        override fun runErgoAuthAction(action: ErgoAuthAction) {
            if (isErgoAuthRequestUri(action.url)) {
                navigationController.pushViewController(
                    ErgoAuthenticationViewController(action.url, null,
                        doOnComplete = { actionToRunOnAppearance = action.onFinished }),
                    true
                )
            } else {
                raiseError(IllegalArgumentException("ErgoAuthAction without actual authentication request: ${action.url}"))
            }
        }

        override fun runErgoPayAction(action: ErgoPayAction) {
            if (isErgoPaySigningRequest(action.url)) {
                navigationController.pushViewController(
                    ErgoPaySigningViewController(action.url,
                        doOnComplete = { actionToRunOnAppearance = action.onFinished }),
                    true
                )
            } else {
                raiseError(IllegalArgumentException("ErgoPayAction without actual signing request: ${action.url}"))
            }
        }

        override fun runTokenInformationAction(tokenId: String) {
            presentViewController(TokenInformationViewController(tokenId, null), true) {}
        }

        override fun scanQrCode(actionId: String) {
            presentViewController(QrScannerViewController(true, true) {
                qrCodeScanned(actionId, it)
            }, true) {}
        }

        override fun showDialog(dialog: MosaikDialog) {
            val uac = UIAlertController("", dialog.message, UIAlertControllerStyle.Alert)
            uac.addAction(
                UIAlertAction(
                    dialog.positiveButtonText,
                    UIAlertActionStyle.Default
                ) {
                    dialog.positiveButtonClicked?.invoke()
                })

            dialog.negativeButtonText?.let { buttonText ->
                uac.addAction(
                    UIAlertAction(
                        buttonText,
                        UIAlertActionStyle.Default
                    ) {
                        dialog.negativeButtonClicked?.invoke()
                    }
                )
            }

            org.ergoplatform.ios.ui.runOnMainThread {
                presentViewController(uac, true) {}
            }
        }

        override fun startWalletChooser() {
            presentViewController(
                ChooseWalletViewController { walletConfig ->
                    viewControllerScope.launch(Dispatchers.IO) {
                        val wallet =
                            getAppDelegate().database.walletDbProvider.loadWalletWithStateById(
                                walletConfig.id
                            )
                        runOnMainThread {
                            onWalletChosen(wallet!!)
                        }
                    }
                }, true
            ) {}
        }

        override fun startAddressIdxChooser() {
            presentViewController(
                ChooseAddressListDialogViewController(
                    walletForAddressChooser!!.walletConfig.id,
                    false
                ) {
                    onAddressChosen(it!!)
                }, true
            ) {}
        }

        override suspend fun runOnMainThread(method: () -> Unit) {
            org.ergoplatform.ios.ui.runOnMainThread {
                method()
            }
        }

        val viewController get() = this@MosaikViewController
    }

    class WaitingView : UIView(CGRect.Zero()) {
        init {
            backgroundColor = UIColor.black().addAlpha(0.5)

            val progressIndicator = UIActivityIndicatorView()
            progressIndicator.activityIndicatorViewStyle = UIActivityIndicatorViewStyle.Large

            addSubview(progressIndicator)
            progressIndicator.centerVertical().centerHorizontal()

            progressIndicator.startAnimating()
        }
    }

    inner class NoAppLoadedView : UIStackView() {
        val errorLabel = Body1Label()

        init {
            axis = UILayoutConstraintAxis.Vertical
            spacing = DEFAULT_MARGIN * 3
            alignment = UIStackViewAlignment.Center
            isLayoutMarginsRelativeArrangement = true
            layoutMargins = UIEdgeInsets(
                DEFAULT_MARGIN * 3, DEFAULT_MARGIN * 3,
                DEFAULT_MARGIN * 3, DEFAULT_MARGIN * 3
            )

            addArrangedSubview(errorLabel)
            errorLabel.textAlignment = NSTextAlignment.Center

            val retryButton = PrimaryButton(getAppDelegate().texts.get(STRING_BUTTON_RETRY))
            retryButton.addOnTouchUpInsideListener { _, _ ->
                this.isHidden = true
                scrollView.isHidden = false
                mosaikRuntime.retryLoadingLastAppNotLoaded()
            }
            addArrangedSubview(retryButton.fixedWidth(200.0))

            isHidden = true
        }
    }
}