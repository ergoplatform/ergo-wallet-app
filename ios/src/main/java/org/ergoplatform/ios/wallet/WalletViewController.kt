package org.ergoplatform.ios.wallet

import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch
import org.ergoplatform.WalletStateSyncManager
import org.ergoplatform.ios.BottomNavigationBar
import org.ergoplatform.ios.ui.*
import org.ergoplatform.ErgoAmount
import org.ergoplatform.ios.transactions.ReceiveToWalletViewController
import org.ergoplatform.ios.transactions.SendFundsViewController
import org.ergoplatform.persistance.Wallet
import org.ergoplatform.uilogic.STRING_BUTTON_RECEIVE
import org.ergoplatform.uilogic.STRING_BUTTON_SEND
import org.ergoplatform.wallet.getBalanceForAllAddresses
import org.ergoplatform.uilogic.STRING_LABEL_ERG_PRICE
import org.ergoplatform.uilogic.STRING_LABEL_LAST_SYNC
import org.ergoplatform.utils.LogUtils
import org.ergoplatform.utils.formatFiatToString
import org.ergoplatform.utils.getTimeSpanString
import org.robovm.apple.coregraphics.CGRect
import org.robovm.apple.foundation.NSArray
import org.robovm.apple.foundation.NSIndexPath
import org.robovm.apple.uikit.*
import org.robovm.objc.annotation.CustomClass
import kotlin.math.max

class WalletViewController : CoroutineViewController() {

    private val tableView = UITableView(CGRect.Zero())

    // the data currently to be shown, only change on main thread
    private val shownData = ArrayList<Wallet>()
    private var loadedDataChanged = false

    // the data that should get shown on next table refresh
    private val loadedData = ArrayList<Wallet>()

    // did we actually already fetch dada from the db at least once?
    private var hasDataToShow = false

    private lateinit var header: HeaderView

    // Items of the navigation bar. They are only there when there is a wallet: without one,
    // the screen shows the ways to add a wallet and nothing else.
    private lateinit var statusBarItem: UIBarButtonItem
    private lateinit var actionBarItems: NSArray<UIBarButtonItem>
    private lateinit var hideBalancesButton: UIBarButtonItem

    override fun viewDidLoad() {
        val addWalletButton = UIBarButtonItem(UIBarButtonSystemItem.Add)
        addWalletButton.tintColor = UIColor.label()
        addWalletButton.setOnClickListener {
            val navController = UINavigationController(AddWalletChooserViewController())
            navController.modalPresentationStyle = UIModalPresentationStyle.FormSheet
            navController.isModalInPresentation = true
            this.presentViewController(navController, true) { }
        }

        val uiBarButtonItem = UIBarButtonItem(
            getIosSystemImage(IMAGE_QR_SCAN, UIImageSymbolScale.Small),
            UIBarButtonItemStyle.Plain
        )
        uiBarButtonItem.setOnClickListener { startQrScan() }
        uiBarButtonItem.tintColor = UIColor.label()
        // masks the balances on this screen
        hideBalancesButton = UIBarButtonItem(
            getIosSystemImage(IMAGE_SHOW_BALANCES, UIImageSymbolScale.Small),
            UIBarButtonItemStyle.Plain
        )
        hideBalancesButton.tintColor = UIColor.label()
        hideBalancesButton.setOnClickListener {
            val prefs = getAppDelegate().prefs
            prefs.hideBalances = !prefs.hideBalances
            updateHeaderHeight()
            // wallet cards mask their balances as well
            tableView.reloadData()
            updateBarItems()
        }
        // the first item is the outermost one
        actionBarItems = NSArray(addWalletButton, uiBarButtonItem, hideBalancesButton)

        view.addSubview(tableView)
        tableView.edgesToSuperview(true)

        tableView.dataSource = WalletDataSource()
        tableView.separatorStyle = UITableViewCellSeparatorStyle.None
        val uiRefreshControl = UIRefreshControl()
        tableView.refreshControl = uiRefreshControl
        uiRefreshControl.addOnValueChangedListener {
            if (uiRefreshControl.isRefreshing) {
                uiRefreshControl.endRefreshing()
                val appDelegate = getAppDelegate()
                WalletStateSyncManager.getInstance().refreshByUser(
                    appDelegate.prefs,
                    appDelegate.database,
                    IosStringProvider(appDelegate.texts),
                    rescheduleRefreshJob = null
                )
            }
        }
        tableView.registerReusableCellClass(WalletCell::class.java, WALLET_CELL)
        tableView.registerReusableCellClass(EmptyCell::class.java, EMPTY_CELL)
        tableView.rowHeight = UITableView.getAutomaticDimension()
        tableView.estimatedRowHeight = UITableView.getAutomaticDimension()

        header = HeaderView()
        header.onReceiveClicked = { startFromBalanceHero(false) }
        header.onSendClicked = { startFromBalanceHero(true) }
        tableView.tableHeaderView = header
        tableView.tableHeaderView.backgroundColor = UIColor.systemBackground()

        // Logo, ERG price and sync state take the left side of the bar.
        // The empty title view hides the centered title, which stays set for the back button
        // of the screens opened from here.
        val statusStack = UIStackView(NSArray(header.statusView)).apply {
            axis = UILayoutConstraintAxis.Horizontal
            alignment = UIStackViewAlignment.Center
            // iOS 26 and later draw a rounded capsule around the item: room at both ends keeps
            // the rounding from cutting into the content
            isLayoutMarginsRelativeArrangement = true
            layoutMargins = UIEdgeInsets(0.0, 12.0, 0.0, 14.0)
        }
        navigationItem.titleView = UIView()
        statusBarItem = UIBarButtonItem(statusStack)
        updateBarItems()
    }

    /**
     * Shows the items of the navigation bar when there is a wallet and removes them otherwise
     */
    private fun updateBarItems() {
        if (shownData.isEmpty()) {
            navigationItem.leftBarButtonItem = null
            navigationItem.rightBarButtonItems = NSArray<UIBarButtonItem>()
        } else {
            hideBalancesButton.image = getIosSystemImage(
                if (getAppDelegate().prefs.hideBalances) IMAGE_HIDE_BALANCES else IMAGE_SHOW_BALANCES,
                UIImageSymbolScale.Small
            )
            if (navigationItem.leftBarButtonItem == null) {
                navigationItem.leftBarButtonItem = statusBarItem
                navigationItem.rightBarButtonItems = actionBarItems
            }
        }
    }

    private fun startQrScan() {
        presentViewController(QrScannerViewController(dismissAnimated = false) {
            (navigationController.parentViewController as? BottomNavigationBar)?.handlePaymentRequest(it, true)
        }, true) {}
    }

    /**
     * Send or receive from the balance hero: goes straight to the wallet when there is only one,
     * asks which wallet to use otherwise
     */
    private fun startFromBalanceHero(send: Boolean) {
        val openForWallet = { walletId: Int ->
            navigationController.pushViewController(
                if (send) SendFundsViewController(walletId) else ReceiveToWalletViewController(walletId),
                true
            )
        }

        if (shownData.size == 1) {
            openForWallet(shownData.first().walletConfig.id)
        } else if (shownData.size > 1) {
            presentViewController(ChooseWalletViewController { walletConfig ->
                openForWallet(walletConfig.id)
            }, true) {}
        }
    }

    override fun viewWillAppear(p0: Boolean) {
        super.viewWillAppear(p0)
        val appDelegate = getAppDelegate()
        val nodeConnector = WalletStateSyncManager.getInstance()
        viewControllerScope.launch {
            appDelegate.database.walletDbProvider.getWalletsWithStatesFlow().collect {
                LogUtils.logDebug("WalletViewController", "New wallet data from flow change")
                newDataLoaded(it)
                // do we have a new wallet or wallet address and need to trigger NodeConnector?
                val needStateRefresh = (WalletStateSyncManager.getInstance().lastRefreshMs == 0L)
                runOnMainThread {
                    refreshListShownData()
                    if (needStateRefresh) {
                        onResume()
                    }
                }
            }
        }
        viewControllerScope.launch {
            nodeConnector.isRefreshing.collect { refreshing ->
                runOnMainThread {
                    header.isRefreshing = refreshing
                }
                if (!refreshing) {
                    LogUtils.logDebug(
                        "WalletViewController",
                        "Node connector refresh done, reload shown data"
                    )
                    newDataLoaded(appDelegate.database.walletDbProvider.getWalletsWithStates())
                    runOnMainThread { refreshListShownData() }
                }
            }
        }
        viewControllerScope.launch {
            nodeConnector.fiatValue.collect {
                runOnMainThread {
                    header.refreshFiatValue()
                }
            }
        }

        onResume()
    }

    private fun newDataLoaded(walletData: List<Wallet>) {
        synchronized(loadedData) {
            loadedData.clear()
            loadedData.addAll(walletData)
            loadedDataChanged = true
        }
    }

    private fun refreshListShownData() {
        LogUtils.logDebug(
            "WalletViewController",
            "Refresh changed wallet data in UI: $loadedDataChanged"
        )
        if (loadedDataChanged) {
            synchronized(loadedData) {
                loadedDataChanged = false
                shownData.clear()
                shownData.addAll(loadedData.sortedBy { it.walletConfig.displayName })
            }
            hasDataToShow = true
            tableView.reloadData()

            updateHeaderHeight()
            updateBarItems()
        }
    }

    /**
     * The balance hero needs two or more wallets and can be turned off in the settings
     */
    private fun isBalanceHeroShown() = shownData.size > 1 && getAppDelegate().prefs.showBalanceHero

    /**
     * The header's height depends on whether the balance hero is shown
     */
    private fun updateHeaderHeight() {
        val headerHeight = header.bindWallets(shownData)
        if (header.frame.height != headerHeight) {
            header.frame = CGRect(0.0, 0.0, header.frame.width, headerHeight)
            tableView.tableHeaderView = header
        }
    }

    override fun onResume() {
        header.updateLastRefreshLabel()
        val appDelegate = getAppDelegate()
        WalletStateSyncManager.getInstance().refreshWhenNeeded(
            appDelegate.prefs,
            appDelegate.database,
            IosStringProvider(appDelegate.texts),
            rescheduleRefreshJob = null
        )
    }

    override fun viewWillDisappear(animated: Boolean) {
        super.viewWillDisappear(animated)
        tableView.refreshControl.endRefreshing()
    }

    inner class WalletDataSource : UITableViewDataSourceAdapter() {
        override fun getNumberOfRowsInSection(p0: UITableView?, p1: Long): Long {
            // When we already have data to show, show the empty cell if no wallets configured
            return max(if (hasDataToShow) 1 else 0, shownData.size.toLong())
        }

        override fun getCellForRow(p0: UITableView, p1: NSIndexPath): UITableViewCell {
            if (shownData.isEmpty()) {
                val cell = p0.dequeueReusableCell(EMPTY_CELL)
                (cell as? EmptyCell)?.walletChooserStackView?.clickListener = { vc ->
                    val navController = UINavigationController(vc)
                    navController.modalPresentationStyle = UIModalPresentationStyle.FormSheet
                    navController.isModalInPresentation = true
                    presentViewController(navController, true) { }
                }
                return cell
            } else {
                val cell = p0.dequeueReusableCell(WALLET_CELL)
                (cell as? WalletCell)?.let {
                    it.showTransactionButtons = !isBalanceHeroShown()
                    it.bind(shownData.get(p1.row))
                    it.clickListener =
                        { vc -> this@WalletViewController.navigationController.pushViewController(vc, true) }
                }
                return cell
            }
        }

        override fun getNumberOfSections(p0: UITableView?): Long {
            return 1
        }

        override fun canEditRow(p0: UITableView?, p1: NSIndexPath?): Boolean {
            return false
        }

        override fun canMoveRow(p0: UITableView?, p1: NSIndexPath?): Boolean {
            return false
        }
    }

    @CustomClass
    class HeaderView : UIView(CGRect(0.0, 0.0, 0.0, HERO_MARGIN)) {
        // Balance hero: the sum over all wallets on brand orange, send and receive next to it.
        // Shown with two or more wallets, as it repeats the only wallet card otherwise.
        private val heroCard = UIView(CGRect.Zero())
        private val totalBalanceLabel = Headline1Label()
        private val totalFiatLabel = Body1Label()
        private var totalBalance = ErgoAmount.ZERO
        var onReceiveClicked: (() -> Unit)? = null
        var onSendClicked: (() -> Unit)? = null

        // logo, ERG price and last sync time: not part of this view, shown in the navigation bar
        lateinit var statusView: UIView
        private val ergoLogo: UIImageView
        private val noConnection: UIImageView
        private val fiatLabel = Body1Label()
        private val syncLabel = Body1Label()
        private val refreshView = UIActivityIndicatorView()
        private val stringProvider = IosStringProvider(getAppDelegate().texts)

        var isRefreshing: Boolean = false
            set(refreshing) {
                field = refreshing
                // balance is dimmed while new data is loaded
                totalBalanceLabel.alpha = if (refreshing) 0.4 else 1.0
                totalFiatLabel.alpha = totalBalanceLabel.alpha
                // the logo makes room for the activity indicator while data is loaded
                ergoLogo.alpha = if (refreshing) 0.0 else 1.0
                if (refreshing) {
                    refreshView.startAnimating()
                    noConnection.isHidden = true
                } else {
                    refreshView.stopAnimating()
                    updateLastRefreshLabel()
                }
            }

        init {
            ergoLogo = UIImageView(ergoLogoImage.imageWithTintColor(uiColorErgo))
            ergoLogo.contentMode = UIViewContentMode.ScaleAspectFit

            noConnection = UIImageView(
                getIosSystemImage(IMAGE_NO_CONNECTION, UIImageSymbolScale.Small, 14.0)
            )
            noConnection.contentMode = UIViewContentMode.Center
            noConnection.tintColor = UIColor.systemRed()
            noConnection.isHidden = true

            // the labels keep the width their text needs, so the bar gives them the room
            fiatLabel.apply {
                font = appFont(STATUS_FONT_SIZE + 1.0)
                numberOfLines = 1
                setContentCompressionResistancePriority(900f, UILayoutConstraintAxis.Horizontal)
            }
            syncLabel.apply {
                font = appFont(STATUS_FONT_SIZE)
                textColor = UIColor.secondaryLabel()
                numberOfLines = 1
                setContentCompressionResistancePriority(800f, UILayoutConstraintAxis.Horizontal)
            }

            // logo with the activity indicator on top of it
            val logoContainer = UIView(CGRect.Zero())
            logoContainer.addSubview(ergoLogo)
            logoContainer.addSubview(refreshView)
            logoContainer.fixedWidth(STATUS_LOGO_SIZE).fixedHeight(STATUS_LOGO_SIZE)
            ergoLogo.edgesToSuperview()
            refreshView.edgesToSuperview()

            val textStack = UIStackView(NSArray(fiatLabel, syncLabel))
            textStack.axis = UILayoutConstraintAxis.Vertical

            statusView = UIStackView(NSArray(logoContainer, textStack, noConnection)).apply {
                axis = UILayoutConstraintAxis.Horizontal
                alignment = UIStackViewAlignment.Center
                spacing = 6.0
            }

            setupHero()
        }

        private fun setupHero() {
            val texts = getAppDelegate().texts
            val secondaryOnErgo = UIColor(0.067, 0.067, 0.067, 0.7)

            heroCard.apply {
                backgroundColor = uiColorErgo
                layer.cornerRadius = 20.0
                layer.setMasksToBounds(true)
                isHidden = true
            }
            addSubview(heroCard)
            // the card is as high as its content, see bindWallets for the height of the header
            // same side inset as the wallet cards below, so their edges line up
            heroCard.topToSuperview(topInset = HERO_MARGIN)
                .widthMatchesSuperview(inset = DEFAULT_MARGIN, maxWidth = MAX_WIDTH)

            // small label above the number: the number stands alone and reads at a glance
            val unitLabel = Body2Label().apply {
                text = "ERG"
                font = appFont(12.0, true)
                textColor = secondaryOnErgo
                numberOfLines = 1
            }
            totalBalanceLabel.apply {
                textColor = uiColorOnErgo
                // the text font has plainer digits than the headline font
                font = appFont(FONT_SIZE_HEADLINE1, true)
                numberOfLines = 1
                text = " "
                // large amounts shrink to stay on one line
                setAdjustsFontSizeToFitWidth(true)
                setMinimumScaleFactor(0.45)
                setContentCompressionResistancePriority(250f, UILayoutConstraintAxis.Horizontal)
            }
            totalFiatLabel.apply {
                textColor = secondaryOnErgo
                font = appFont(15.0)
                numberOfLines = 1
                text = " "
                setContentCompressionResistancePriority(250f, UILayoutConstraintAxis.Horizontal)
            }
            val balanceStack = UIStackView(NSArray(unitLabel, totalBalanceLabel, totalFiatLabel)).apply {
                axis = UILayoutConstraintAxis.Vertical
                spacing = 1.0
            }

            val buttonStack = UIStackView(
                NSArray(
                    buildHeroButton(texts.get(STRING_BUTTON_SEND), IMAGE_SEND, true) { onSendClicked?.invoke() },
                    buildHeroButton(texts.get(STRING_BUTTON_RECEIVE), IMAGE_RECEIVE, false) { onReceiveClicked?.invoke() },
                )
            ).apply {
                axis = UILayoutConstraintAxis.Vertical
                spacing = 10.0
            }

            val heroStack = UIStackView(NSArray(balanceStack, buttonStack)).apply {
                axis = UILayoutConstraintAxis.Horizontal
                alignment = UIStackViewAlignment.Center
                spacing = 12.0
            }
            heroCard.addSubview(heroStack)
            heroStack.topToSuperview(topInset = 20.0).widthMatchesSuperview(inset = 20.0)
                .bottomToSuperview(bottomInset = 20.0)
        }

        /**
         * Pill shaped button of the balance hero: filled with ink or outlined
         */
        private fun buildHeroButton(caption: String, imageName: String, filled: Boolean, action: () -> Unit): UIView {
            val contentColor = if (filled) UIColor.white() else uiColorOnErgo
            val icon = UIImageView(getIosSystemImage(imageName, UIImageSymbolScale.Small, 16.0)).apply {
                contentMode = UIViewContentMode.Center
                tintColor = contentColor
            }
            val label = Body1BoldLabel().apply {
                text = caption
                numberOfLines = 1
                textColor = contentColor
                font = appFont(15.0, true)
            }
            val content = UIStackView(NSArray(icon, label)).apply {
                axis = UILayoutConstraintAxis.Horizontal
                alignment = UIStackViewAlignment.Center
                spacing = 8.0
            }

            val button = UIView(CGRect.Zero()).apply {
                layer.cornerRadius = HERO_BUTTON_HEIGHT / 2
                layer.setMasksToBounds(true)
                if (filled) {
                    backgroundColor = uiColorOnErgo
                } else {
                    layer.borderWidth = 1.5
                    layer.borderColor = uiColorOnErgo.cgColor
                }
                isUserInteractionEnabled = true
                addGestureRecognizer(UITapGestureRecognizer { action() })
            }
            button.addSubview(content)
            button.fixedWidth(HERO_BUTTON_WIDTH).fixedHeight(HERO_BUTTON_HEIGHT)
            content.centerVertical().centerHorizontal()
            return button
        }

        /**
         * Shows the total balance for the given wallets. The hero is hidden with less than two.
         * @return height the header needs
         */
        fun bindWallets(wallets: List<Wallet>): Double {
            val prefs = getAppDelegate().prefs
            // the card can be turned off in the settings
            val showHero = wallets.size > 1 && prefs.showBalanceHero
            heroCard.isHidden = !showHero
            totalBalance = ErgoAmount(wallets.sumOf { it.getBalanceForAllAddresses() })
            totalBalanceLabel.text =
                if (prefs.hideBalances) HIDDEN_AMOUNT
                else totalBalance.toStringGrouped()
            refreshFiatValue()
            if (!showHero) return HERO_MARGIN
            // the card's height is measured; the same margin as above the card separates it
            // from the wallets
            val cardHeight = heroCard.getSystemLayoutSizeFittingSize(UILayoutFittingSize.Compressed).height
            return HERO_MARGIN + cardHeight + HERO_MARGIN
        }

        fun updateLastRefreshLabel() {
            val nodeConnector = WalletStateSyncManager.getInstance()
            val lastRefreshMs = nodeConnector.lastRefreshMs
            val lastRefreshTimeSpan = (System.currentTimeMillis() - lastRefreshMs) / 1000L
            val timeSpanString: String = getTimeSpanString(lastRefreshTimeSpan, stringProvider)
            syncLabel.text =
                if (lastRefreshMs == 0L) " " // needs to be a blank, iOS handles empty like hidden
                else stringProvider.getString(STRING_LABEL_LAST_SYNC, timeSpanString)
            noConnection.isHidden = !nodeConnector.lastHadError
        }

        fun refreshFiatValue() {
            val nodeConnector = WalletStateSyncManager.getInstance()
            val ergoPrice = nodeConnector.fiatValue.value
            fiatLabel.text =
                if (ergoPrice == 0f) " " // needs to be a blank, iOS handles empty like hidden
                else stringProvider.getString(STRING_LABEL_ERG_PRICE) + " " +
                        formatFiatToString(ergoPrice.toDouble(), nodeConnector.fiatCurrency, stringProvider)
            // hidden balances keep the line, with the number masked
            totalFiatLabel.text =
                if (ergoPrice == 0f) " "
                else if (getAppDelegate().prefs.hideBalances)
                    "≈ " + HIDDEN_AMOUNT + " " + nodeConnector.fiatCurrency.uppercase()
                else "≈ " + formatFiatToString(
                    ergoPrice.toDouble() * totalBalance.toDouble(), nodeConnector.fiatCurrency, stringProvider
                )
        }

        companion object {
            const val STATUS_LOGO_SIZE = 32.0
            const val STATUS_FONT_SIZE = 12.0
            const val HERO_MARGIN = 12.0
            const val HERO_BUTTON_WIDTH = 128.0
            const val HERO_BUTTON_HEIGHT = 44.0
        }
    }

}