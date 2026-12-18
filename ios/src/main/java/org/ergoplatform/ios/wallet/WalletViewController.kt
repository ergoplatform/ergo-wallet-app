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
import org.ergoplatform.uilogic.STRING_LABEL_SCAN_QR
import org.ergoplatform.uilogic.STRING_LABEL_TOTAL_BALANCE
import org.ergoplatform.uilogic.STRING_TITLE_WALLETS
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
        // the first item is the outermost one
        navigationItem.rightBarButtonItems = NSArray(addWalletButton, uiBarButtonItem)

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
        header.onScanClicked = { startQrScan() }
        header.onReceiveClicked = { startFromBalanceHero(false) }
        header.onSendClicked = { startFromBalanceHero(true) }
        header.onCollapseChanged = { updateHeaderHeight() }
        header.onHideBalancesChanged = {
            updateHeaderHeight()
            // wallet cards mask their balances as well
            tableView.reloadData()
        }
        tableView.tableHeaderView = header
        tableView.tableHeaderView.backgroundColor = UIColor.systemBackground()

        // Title with ERG price and sync state next to it take the left side of the bar.
        // The empty title view hides the centered title, which stays set for the back button
        // of the screens opened from here.
        val titleLabel = Headline2Label().apply {
            text = getAppDelegate().texts.get(STRING_TITLE_WALLETS)
            numberOfLines = 1
        }
        val titleStack = UIStackView(NSArray(titleLabel, header.statusView)).apply {
            axis = UILayoutConstraintAxis.Horizontal
            alignment = UIStackViewAlignment.Center
            spacing = 10.0
            // iOS 26 and later draw a rounded capsule around the item: room at both ends keeps
            // the rounding from cutting into the title
            isLayoutMarginsRelativeArrangement = true
            layoutMargins = UIEdgeInsets(0.0, 14.0, 0.0, 14.0)
        }
        navigationItem.titleView = UIView()
        navigationItem.leftBarButtonItem = UIBarButtonItem(titleStack)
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
        }
    }

    /**
     * The header's height depends on whether the balance hero is shown and whether it is collapsed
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
        // Balance hero: total over all wallets and the main actions, shown when there is a wallet
        private val heroCard = UIView(CGRect.Zero())
        private val totalBalanceView = ErgoAmountView(true, FONT_SIZE_HEADLINE1)
        private val totalFiatLabel = Body1Label()
        private var totalBalance = ErgoAmount.ZERO
        var onReceiveClicked: (() -> Unit)? = null
        var onSendClicked: (() -> Unit)? = null
        var onScanClicked: (() -> Unit)? = null
        var onCollapseChanged: (() -> Unit)? = null
        var onHideBalancesChanged: (() -> Unit)? = null
        private val hideButton = UIImageView()
        private val hiddenBalanceLabel = Headline1Label()
        private val collapseButton = UIImageView()
        private lateinit var heroButtonRow: UIView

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
                totalBalanceView.alpha = if (refreshing) 0.4 else 1.0
                totalFiatLabel.alpha = totalBalanceView.alpha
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
                font = appFont(STATUS_FONT_SIZE)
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

            heroCard.apply {
                backgroundColor = UIColor.secondarySystemBackground()
                layer.cornerRadius = 16.0
                layer.setMasksToBounds(true)
                isHidden = true
            }
            addSubview(heroCard)
            // the card is as high as its content, see bindWallets for the height of the header
            // same side inset as the wallet cards below, so their edges line up
            heroCard.topToSuperview(topInset = HERO_MARGIN)
                .widthMatchesSuperview(inset = DEFAULT_MARGIN, maxWidth = MAX_WIDTH)

            val captionLabel = Body2Label().apply {
                text = texts.get(STRING_LABEL_TOTAL_BALANCE)
                textColor = UIColor.secondaryLabel()
                numberOfLines = 1
            }
            totalFiatLabel.apply {
                textColor = UIColor.secondaryLabel()
                numberOfLines = 1
                text = " "
            }

            val buttonRow = UIStackView(
                NSArray(
                    buildHeroAction(texts.get(STRING_BUTTON_RECEIVE), IMAGE_RECEIVE, false) { onReceiveClicked?.invoke() },
                    buildHeroAction(texts.get(STRING_BUTTON_SEND), IMAGE_SEND, true) { onSendClicked?.invoke() },
                    buildHeroAction(texts.get(STRING_LABEL_SCAN_QR), IMAGE_QR_SCAN, false) { onScanClicked?.invoke() },
                )
            ).apply {
                axis = UILayoutConstraintAxis.Horizontal
                distribution = UIStackViewDistribution.FillEqually
            }

            hiddenBalanceLabel.apply {
                text = "••••••"
                numberOfLines = 1
                isHidden = true
            }

            val heroStack = UIStackView(
                NSArray(captionLabel, totalBalanceView, hiddenBalanceLabel, totalFiatLabel, buttonRow)
            ).apply {
                axis = UILayoutConstraintAxis.Vertical
                spacing = 4.0
                setCustomSpacing(14.0, totalFiatLabel)
            }
            heroButtonRow = buttonRow
            heroCard.addSubview(heroStack)
            heroStack.topToSuperview(topInset = 16.0).widthMatchesSuperview(inset = 16.0)
                .bottomToSuperview(bottomInset = 16.0)

            // collapses the hero to the balance only
            collapseButton.apply {
                contentMode = UIViewContentMode.Center
                tintColor = UIColor.secondaryLabel()
                isUserInteractionEnabled = true
                addGestureRecognizer(UITapGestureRecognizer {
                    val prefs = getAppDelegate().prefs
                    prefs.walletHeroCollapsed = !prefs.walletHeroCollapsed
                    onCollapseChanged?.invoke()
                })
            }
            heroCard.addSubview(collapseButton)
            collapseButton.topToSuperview(topInset = 4.0).rightToSuperview(inset = 4.0)
                .fixedWidth(40.0).fixedHeight(40.0)

            // masks the balances on this screen
            hideButton.apply {
                contentMode = UIViewContentMode.Center
                tintColor = UIColor.secondaryLabel()
                isUserInteractionEnabled = true
                addGestureRecognizer(UITapGestureRecognizer {
                    val prefs = getAppDelegate().prefs
                    prefs.hideBalances = !prefs.hideBalances
                    onHideBalancesChanged?.invoke()
                })
            }
            heroCard.addSubview(hideButton)
            hideButton.topToSuperview(topInset = 4.0).rightToLeftOf(collapseButton)
                .fixedWidth(40.0).fixedHeight(40.0)
        }

        private fun buildHeroAction(caption: String, imageName: String, primary: Boolean, action: () -> Unit): UIView {
            val circle = UIImageView(getIosSystemImage(imageName, UIImageSymbolScale.Small, 22.0)).apply {
                contentMode = UIViewContentMode.Center
                backgroundColor = if (primary) uiColorErgo else UIColor.systemBackground()
                tintColor = if (primary) uiColorOnErgo else UIColor.label()
                layer.cornerRadius = HERO_BUTTON_SIZE / 2
                layer.setMasksToBounds(true)
            }
            circle.fixedWidth(HERO_BUTTON_SIZE).fixedHeight(HERO_BUTTON_SIZE)

            val label = Body2Label().apply {
                text = caption
                numberOfLines = 1
                textAlignment = NSTextAlignment.Center
                // long captions shrink instead of being cut off
                setAdjustsFontSizeToFitWidth(true)
                setMinimumScaleFactor(0.7)
            }

            // the label may use the full column width
            label.setContentCompressionResistancePriority(250f, UILayoutConstraintAxis.Horizontal)

            return UIStackView(NSArray(circle, label)).apply {
                axis = UILayoutConstraintAxis.Vertical
                alignment = UIStackViewAlignment.Center
                spacing = 6.0
                isUserInteractionEnabled = true
                addGestureRecognizer(UITapGestureRecognizer { action() })
            }
        }

        /**
         * Shows the total balance for the given wallets, hides the hero when there are none.
         * @return height the header needs
         */
        fun bindWallets(wallets: List<Wallet>): Double {
            val collapsed = getAppDelegate().prefs.walletHeroCollapsed
            // the card can be turned off in the settings
            val showHero = wallets.isNotEmpty() && getAppDelegate().prefs.showBalanceHero
            heroCard.isHidden = !showHero
            heroButtonRow.isHidden = collapsed
            collapseButton.image = getIosSystemImage(
                if (collapsed) "chevron.down" else "chevron.up", UIImageSymbolScale.Small, 18.0
            )
            val hideBalances = getAppDelegate().prefs.hideBalances
            hideButton.image = getIosSystemImage(
                if (hideBalances) "eye.slash" else "eye", UIImageSymbolScale.Small, 18.0
            )
            totalBalanceView.isHidden = hideBalances
            hiddenBalanceLabel.isHidden = !hideBalances
            totalBalance = ErgoAmount(wallets.sumOf { it.getBalanceForAllAddresses() })
            totalBalanceView.setErgoAmount(totalBalance)
            refreshFiatValue()
            if (!showHero) return HERO_MARGIN
            // the card's height is measured, so it fits its content in the expanded and in the
            // collapsed state; the same margin as above the card separates it from the wallets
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
            totalFiatLabel.text =
                if (ergoPrice == 0f || getAppDelegate().prefs.hideBalances) " "
                else "≈ " + formatFiatToString(
                    ergoPrice.toDouble() * totalBalance.toDouble(), nodeConnector.fiatCurrency, stringProvider
                )
        }

        companion object {
            const val STATUS_LOGO_SIZE = 26.0
            const val STATUS_FONT_SIZE = 12.0
            const val HERO_MARGIN = 12.0
            const val HERO_BUTTON_SIZE = 52.0
        }
    }

}