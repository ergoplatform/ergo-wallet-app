package org.ergoplatform.ios.wallet

import org.ergoplatform.ios.ui.buildIconBadge
import kotlinx.coroutines.delay
import org.ergoplatform.uilogic.STRING_LABEL_NFT_NO_IMAGE
import org.ergoplatform.uilogic.STRING_LABEL_NO_COLLECTIBLES
import org.ergoplatform.uilogic.STRING_LABEL_NO_TOKENS
import org.ergoplatform.uilogic.STRING_LABEL_SHOW_ALL_TOKENS
import org.ergoplatform.uilogic.STRING_LABEL_TAB_COLLECTIBLES
import org.ergoplatform.uilogic.STRING_LABEL_TAB_TOKENS
import kotlinx.coroutines.Dispatchers
import org.ergoplatform.ios.IosCacheManager
import org.ergoplatform.tokens.NftContentCache
import org.ergoplatform.ios.ui.scaleToSize
import com.badlogic.gdx.utils.I18NBundle
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.ergoplatform.ApiServiceManager
import org.ergoplatform.WalletStateSyncManager
import org.ergoplatform.ios.ergoauth.ErgoAuthenticationViewController
import org.ergoplatform.ios.tokens.TokenFilterButton
import org.ergoplatform.ios.tokens.TokenInformationViewController
import org.ergoplatform.ios.tokens.WalletDetailsTokenEntryView
import org.ergoplatform.ios.transactions.AddressTransactionEntryView
import org.ergoplatform.ios.transactions.AddressTransactionsViewController
import org.ergoplatform.ios.transactions.ColdWalletSigningViewController
import org.ergoplatform.ios.transactions.ErgoPaySigningViewController
import org.ergoplatform.ios.transactions.ReceiveToWalletViewController
import org.ergoplatform.ios.transactions.SendFundsViewController
import org.ergoplatform.ios.transactions.TransactionInfoViewController
import org.ergoplatform.ios.ui.uiColorErgoText
import org.ergoplatform.ios.ui.Body1BoldLabel
import org.ergoplatform.ios.ui.Body1Label
import org.ergoplatform.ios.ui.CardView
import org.ergoplatform.ios.ui.CoroutineViewController
import org.robovm.apple.uikit.UIImage
import org.robovm.apple.foundation.NSData
import org.ergoplatform.ios.ui.Body2Label
import org.ergoplatform.ios.ui.IMAGE_MUSIC_NOTE
import org.ergoplatform.ios.ui.IMAGE_VIDEO_PLAY
import org.ergoplatform.ios.ui.IMAGE_PHOTO_CAMERA
import org.ergoplatform.ios.ui.DEFAULT_MARGIN
import org.ergoplatform.ios.ui.ErgoAmountView
import org.ergoplatform.ios.ui.FONT_SIZE_HEADLINE1
import org.ergoplatform.ios.ui.FONT_SIZE_TEXTBUTTON
import org.ergoplatform.ios.ui.Headline2Label
import org.ergoplatform.ios.ui.IMAGE_ADDRESS
import org.ergoplatform.ios.ui.IMAGE_ADDRESS_LIST
import org.ergoplatform.ios.ui.IMAGE_CHEVRON_DOWN
import org.ergoplatform.ios.ui.IMAGE_CHEVRON_UP
import org.ergoplatform.ios.ui.IMAGE_QR_SCAN
import org.ergoplatform.ios.ui.IMAGE_RECEIVE
import org.ergoplatform.ios.ui.IMAGE_SEND
import org.ergoplatform.ios.ui.IMAGE_SETTINGS
import org.ergoplatform.ios.ui.IMAGE_TRANSACTIONS
import org.ergoplatform.ios.ui.IosStringProvider
import org.ergoplatform.ios.ui.MAX_WIDTH
import org.ergoplatform.ios.ui.QrScannerViewController
import org.ergoplatform.ios.ui.ThemedLabel
import org.ergoplatform.ios.ui.animateLayoutChanges
import org.ergoplatform.ios.ui.bottomToBottomOf
import org.ergoplatform.ios.ui.bottomToSuperview
import org.ergoplatform.ios.ui.buildAddressSelectorView
import org.ergoplatform.ios.ui.buildSimpleAlertController
import org.ergoplatform.ios.ui.centerInSuperviewWhenSmaller
import org.ergoplatform.ios.ui.centerVerticallyTo
import org.ergoplatform.ios.ui.clearArrangedSubviews
import org.ergoplatform.ios.ui.createHorizontalSeparator
import org.ergoplatform.ios.ui.edgesToSuperview
import org.ergoplatform.ios.ui.enforceKeepIntrinsicWidth
import org.ergoplatform.ios.ui.ergoLogoFilledImage
import org.ergoplatform.ios.ui.fixedHeight
import org.ergoplatform.ios.ui.fixedWidth
import org.ergoplatform.ios.ui.getAppDelegate
import org.ergoplatform.ios.ui.getIosSystemImage
import org.ergoplatform.ios.ui.leftToLeftOf
import org.ergoplatform.ios.ui.leftToRightOf
import org.ergoplatform.ios.ui.leftToSuperview
import org.ergoplatform.ios.ui.minHeight
import org.ergoplatform.ios.ui.rightToLeftOf
import org.ergoplatform.ios.ui.rightToSuperview
import org.ergoplatform.ios.ui.runOnMainThread
import org.ergoplatform.ios.ui.superViewWrapsHeight
import org.ergoplatform.ios.ui.tokenLogoImage
import org.ergoplatform.ios.ui.topToBottomOf
import org.ergoplatform.ios.ui.TextButton
import org.ergoplatform.ios.ui.topToSuperview
import org.ergoplatform.ios.ui.uiColorErgo
import org.ergoplatform.ios.ui.widthMatchesSuperview
import org.ergoplatform.ios.ui.wrapInVerticalScrollView
import org.ergoplatform.ios.wallet.addresses.WalletAddressesViewController
import org.ergoplatform.persistance.THUMBNAIL_TYPE_NONE
import org.ergoplatform.persistance.THUMBNAIL_TYPE_NFT_AUDIO
import org.ergoplatform.persistance.THUMBNAIL_TYPE_NFT_VID
import org.ergoplatform.persistance.TokenInformation
import org.ergoplatform.tokens.getTokenErgoValueSum
import org.ergoplatform.transactions.TransactionListManager
import org.ergoplatform.uilogic.STRING_LABEL_ERG_AMOUNT
import org.ergoplatform.uilogic.STRING_LABEL_TOKENS
import org.ergoplatform.uilogic.STRING_LABEL_UNCONFIRMED
import org.ergoplatform.uilogic.STRING_TITLE_TRANSACTIONS
import org.ergoplatform.uilogic.STRING_TITLE_WALLET_ADDRESS
import org.ergoplatform.uilogic.STRING_TITLE_WALLET_BALANCE
import org.ergoplatform.uilogic.STRING_TRANSACTIONS_NONE_YET
import org.ergoplatform.uilogic.STRING_TRANSACTIONS_VIEW_MORE
import org.ergoplatform.uilogic.transactions.AddressTransactionWithTokens
import org.ergoplatform.uilogic.wallet.WalletDetailsUiLogic
import org.ergoplatform.utils.LogUtils
import org.ergoplatform.utils.formatFiatToString
import org.ergoplatform.utils.formatTokenPriceToString
import org.robovm.apple.coregraphics.CGRect
import org.robovm.apple.foundation.NSArray
import org.robovm.apple.uikit.NSTextAlignment
import org.robovm.apple.uikit.UIActivityIndicatorView
import org.robovm.apple.uikit.UIActivityIndicatorViewStyle
import org.robovm.apple.uikit.UIBarButtonItem
import org.robovm.apple.uikit.UIBarButtonItemStyle
import org.robovm.apple.uikit.UIColor
import org.robovm.apple.uikit.UIEdgeInsets
import org.robovm.apple.uikit.UIImageSymbolScale
import org.robovm.apple.uikit.UIImageView
import org.robovm.apple.uikit.UILabel
import org.robovm.apple.uikit.UILayoutConstraintAxis
import org.robovm.apple.uikit.UIRefreshControl
import org.robovm.apple.uikit.UISegmentedControl
import org.robovm.apple.uikit.UIStackView
import org.robovm.apple.uikit.UIStackViewAlignment
import org.robovm.apple.uikit.UIStackViewDistribution
import org.robovm.apple.uikit.UITapGestureRecognizer
import org.robovm.apple.uikit.UIView
import org.robovm.apple.uikit.UIViewContentMode

const val WIDTH_ICONS = 40.0

private const val NFT_GRID_COLUMNS = 3

// rows of the token list shown before "Show all tokens"
private const val TOKEN_LIST_LIMIT = 40

class WalletDetailsViewController(private val walletId: Int) : CoroutineViewController() {

    private lateinit var texts: I18NBundle
    private lateinit var addressContainer: AddressContainer
    private lateinit var balanceContainer: ErgoBalanceContainer
    private lateinit var tokenContainer: TokenListContainer
    private lateinit var transactionsContainer: TransactionsContainer
    private lateinit var tokenSeparator: UIView
    private lateinit var progressIndicator: UIActivityIndicatorView

    private val uiLogic = IosDetailsUiLogic()
    private var newDataLoaded: Boolean = false
    private var animateNextConfigRefresh = false

    override fun viewDidLoad() {
        super.viewDidLoad()

        texts = getAppDelegate().texts
        view.backgroundColor = UIColor.systemBackground()
        navigationController.navigationBar?.tintColor = UIColor.label()

        val walletConfigButton =
            UIBarButtonItem(getIosSystemImage(IMAGE_SETTINGS, UIImageSymbolScale.Small), UIBarButtonItemStyle.Plain)
        navigationItem.rightBarButtonItem = walletConfigButton
        walletConfigButton.tintColor = UIColor.label()
        walletConfigButton.setOnClickListener {
            navigationController.pushViewController(WalletConfigViewController(walletId), true)
        }

        addressContainer = AddressContainer()
        balanceContainer = ErgoBalanceContainer()
        tokenContainer = TokenListContainer()
        tokenSeparator = createHorizontalSeparator()
        transactionsContainer = TransactionsContainer()

        val ownContainer = UIStackView(
            NSArray(
                addressContainer,
                createHorizontalSeparator(),
                balanceContainer,
                createHorizontalSeparator(),
                tokenContainer,
                tokenSeparator,
                transactionsContainer
            )
        ).apply {
            axis = UILayoutConstraintAxis.Vertical
            spacing = DEFAULT_MARGIN
        }
        val scrollView = ownContainer.wrapInVerticalScrollView()
        view.addSubview(scrollView)
        scrollView.edgesToSuperview(maxWidth = MAX_WIDTH)
        progressIndicator = UIActivityIndicatorView(UIActivityIndicatorViewStyle.Medium)
        view.addSubview(progressIndicator)
        progressIndicator.topToSuperview().leftToSuperview(true)

        val uiRefreshControl = UIRefreshControl()
        scrollView.refreshControl = uiRefreshControl
        uiRefreshControl.addOnValueChangedListener {
            if (uiRefreshControl.isRefreshing) {
                uiRefreshControl.endRefreshing()
                val appDelegate = getAppDelegate()
                uiLogic.refreshByUser(
                    appDelegate.prefs,
                    appDelegate.database,
                    IosStringProvider(appDelegate.texts),
                    rescheduleRefreshJob = null
                )
            }
        }

    }

    override fun viewWillAppear(animated: Boolean) {
        super.viewWillAppear(animated)
        viewControllerScope.launch {
            // walletWithStateByIdAsFlow does not observe state and tokens, so we need observe
            // WalletStateSyncManager here too
            WalletStateSyncManager.getInstance().isRefreshing.collect { isRefreshing ->
                if (!isRefreshing && uiLogic.wallet != null) {
                    animateNextConfigRefresh = true
                    uiLogic.onWalletStateChanged(
                        getAppDelegate().database.walletDbProvider.loadWalletWithStateById(
                            walletId
                        ),
                        getAppDelegate().database.tokenDbProvider
                    )
                }
                updateRefreshState()
            }
        }
        viewControllerScope.launch {
            NftContentCache.lastCachedTokenId.collect { tokenId ->
                if (tokenId != null) runOnMainThread { tokenContainer.onNftContentCached(tokenId) }
            }
        }
        viewControllerScope.launch {
            TransactionListManager.isDownloading.collect { downloading ->
                updateRefreshState()
                if (!downloading)
                    runOnMainThread {
                        transactionsContainer.refresh()
                    }
            }
        }
        uiLogic.setUpWalletStateFlowCollector(getAppDelegate().database, walletId)
    }

    private fun startRefreshWhenNeeded() {
        val appDelegate = getAppDelegate()
        uiLogic.refreshWhenNeeded(
            appDelegate.prefs,
            appDelegate.database,
            IosStringProvider(appDelegate.texts),
            rescheduleRefreshJob = null
        )
    }

    private fun updateRefreshState() {
        runOnMainThread {
            val isRefreshing = WalletStateSyncManager.getInstance().isRefreshing.value
                    || TransactionListManager.isDownloading.value
            progressIndicator.isHidden = !isRefreshing
            if (isRefreshing)
                progressIndicator.startAnimating()
            else
                progressIndicator.stopAnimating()
        }
    }

    override fun onResume() {
        startRefreshWhenNeeded()
    }

    private fun refreshDataFromBackgroundThread() {
        startRefreshWhenNeeded() // calls first refresh when navigating to this screen

        newDataLoaded = true
        runOnMainThread {
            // usually, config changes are triggered by changes made on other screens (e.g. addresses list)
            // generally, there's no need to animate these changes. An exception is (un)folding tokens list:
            // this change should happen animated, as well as state change from WalletStateSyncManager
            if (animateNextConfigRefresh) {
                view.animateLayoutChanges { refresh() }
            } else
                refresh()
        }
    }

    private fun refresh() {
        if (uiLogic.wallet == null) {
            navigationController.popViewController(false)
        }

        animateNextConfigRefresh = false

        if (newDataLoaded)
            uiLogic.wallet?.let { wallet ->
                newDataLoaded = false
                LogUtils.logDebug("WalletDetailsViewController", "Refresh UI")
                title = wallet.walletConfig.displayName
                addressContainer.refresh()
                balanceContainer.refresh()
                tokenContainer.refresh()
                tokenSeparator.isHidden = tokenContainer.isHidden
            }

        transactionsContainer.refresh()
    }

    inner class AddressContainer : UIView(CGRect.Zero()) {
        private val addressNameLabel: UILabel

        init {
            val addressImage = UIImageView(getIosSystemImage(IMAGE_ADDRESS, UIImageSymbolScale.Medium)).apply {
                tintColor = UIColor.secondaryLabel()
                contentMode = UIViewContentMode.Center
                fixedWidth(WIDTH_ICONS)
            }
            val addressTitle = Body1BoldLabel().apply {
                text = texts.get(STRING_TITLE_WALLET_ADDRESS)
            }
            val scanQrButton =
                UIImageView(getIosSystemImage(IMAGE_QR_SCAN, UIImageSymbolScale.Small)).apply {
                    enforceKeepIntrinsicWidth()
                    tintColor = UIColor.label()
                    isUserInteractionEnabled = true
                    addGestureRecognizer(UITapGestureRecognizer {
                        presentViewController(QrScannerViewController(false) {
                            uiLogic.qrCodeScanned(
                                it,
                                IosStringProvider(texts),
                                navigateToColdWalletSigning = { data ->
                                    navigationController.pushViewController(
                                        ColdWalletSigningViewController(
                                            data,
                                            walletId
                                        ), true
                                    )
                                },
                                navigateToErgoPaySigning = { ergoPayRequest ->
                                    navigationController.pushViewController(
                                        ErgoPaySigningViewController(
                                            ergoPayRequest, walletId, uiLogic.addressIdx ?: -1
                                        ), true
                                    )
                                },
                                navigateToSendFundsScreen = { requestData ->
                                    navigationController.pushViewController(
                                        SendFundsViewController(
                                            walletId,
                                            uiLogic.addressIdx ?: -1,
                                            requestData
                                        ),
                                        true
                                    )
                                },
                                navigateToAuthentication = { request ->
                                    navigationController.pushViewController(
                                        ErgoAuthenticationViewController(request, walletId), true
                                    )
                                },
                                showErrorMessage = { errorMessage ->
                                    presentViewController(
                                        buildSimpleAlertController(
                                            "",
                                            errorMessage,
                                            texts
                                        ), true
                                    ) {}
                                }
                            )
                        }, true) {}
                    })
                }

            val addressNameContainer = buildAddressSelectorView(this@WalletDetailsViewController, walletId, true) {
                val appDelegate = getAppDelegate()
                uiLogic.newAddressIdxChosen(it, appDelegate.prefs, appDelegate.database)
            }
            addressNameLabel = addressNameContainer.content

            val sendButton = UIImageView(getIosSystemImage(IMAGE_SEND, UIImageSymbolScale.Small)).apply {
                contentMode = UIViewContentMode.ScaleAspectFit
                tintColor = UIColor.label()
                isUserInteractionEnabled = true
                addGestureRecognizer(UITapGestureRecognizer {
                    navigationController.pushViewController(
                        SendFundsViewController(walletId, uiLogic.addressIdx ?: -1),
                        true
                    )
                })
            }
            val receiveButton = UIImageView(getIosSystemImage(IMAGE_RECEIVE, UIImageSymbolScale.Small)).apply {
                contentMode = UIViewContentMode.ScaleAspectFit
                tintColor = UIColor.label()
                isUserInteractionEnabled = true
                addGestureRecognizer(UITapGestureRecognizer {
                    navigationController.pushViewController(
                        ReceiveToWalletViewController(walletId, uiLogic.addressIdx ?: 0),
                        true
                    )
                })
            }
            val addressListButton =
                UIImageView(getIosSystemImage(IMAGE_ADDRESS_LIST, UIImageSymbolScale.Small)).apply {
                    contentMode = UIViewContentMode.ScaleAspectFit
                    tintColor = UIColor.label()
                    isUserInteractionEnabled = true
                    addGestureRecognizer(UITapGestureRecognizer {
                        navigationController.pushViewController(WalletAddressesViewController(walletId), true)
                    })
                }

            val horizontalStack = UIStackView(NSArray(receiveButton, sendButton, addressListButton)).apply {
                axis = UILayoutConstraintAxis.Horizontal
                distribution = UIStackViewDistribution.FillEqually
            }

            addSubview(addressImage)
            addSubview(addressTitle)
            addSubview(scanQrButton)
            addSubview(addressNameContainer)
            addSubview(horizontalStack)
            addressImage.leftToSuperview(inset = DEFAULT_MARGIN).topToSuperview().bottomToBottomOf(addressNameContainer)
            addressTitle.leftToRightOf(addressImage, DEFAULT_MARGIN * 2).topToSuperview()
                .rightToSuperview(inset = DEFAULT_MARGIN)
            scanQrButton.rightToSuperview(inset = DEFAULT_MARGIN).centerVerticallyTo(addressTitle)
            addressNameContainer.leftToLeftOf(addressTitle).topToBottomOf(addressTitle, DEFAULT_MARGIN / 2)
                .rightToSuperview(inset = DEFAULT_MARGIN)
            horizontalStack.topToBottomOf(addressNameContainer, DEFAULT_MARGIN).rightToSuperview(inset = DEFAULT_MARGIN)
                .leftToLeftOf(addressNameContainer)
                .bottomToSuperview(bottomInset = DEFAULT_MARGIN)
        }

        fun refresh() {
            addressNameLabel.text = uiLogic.getAddressLabel(IosStringProvider(texts))
        }
    }

    inner class ErgoBalanceContainer : UIView(CGRect.Zero()) {
        private val balanceLabel = ErgoAmountView(true, FONT_SIZE_HEADLINE1)
        private val fiatBalance = Body1Label().apply {
            textColor = UIColor.secondaryLabel()
        }

        private val unconfirmedBalance = Body1BoldLabel().apply {
            numberOfLines = 1
        }

        init {
            val ergoCoinImage = buildIconBadge("sum", WIDTH_ICONS)
            val balanceTitle = Body1BoldLabel().apply {
                text = texts.get(STRING_TITLE_WALLET_BALANCE)
                textColor = uiColorErgoText
            }

            val stackView = UIStackView(
                NSArray(
                    balanceTitle,
                    balanceLabel,
                    fiatBalance,
                    unconfirmedBalance
                )
            ).apply {
                alignment = UIStackViewAlignment.Leading
                axis = UILayoutConstraintAxis.Vertical
            }

            addSubview(ergoCoinImage)
            addSubview(stackView)

            ergoCoinImage.leftToSuperview(inset = DEFAULT_MARGIN).centerVerticallyTo(balanceLabel)
            stackView.leftToRightOf(ergoCoinImage, DEFAULT_MARGIN * 2).rightToSuperview().superViewWrapsHeight()
        }

        fun refresh() {
            // fill balances
            val ergoAmount = uiLogic.getErgoBalance()
            balanceLabel.setErgoAmount(ergoAmount)

            val unconfirmed = uiLogic.getUnconfirmedErgoBalance()
            unconfirmedBalance.text = texts.format(STRING_LABEL_ERG_AMOUNT, unconfirmed.toStringRoundToDecimals()) +
                    " " + texts.get(STRING_LABEL_UNCONFIRMED)
            unconfirmedBalance.isHidden = (unconfirmed.isZero())

            // Fill fiat value
            val nodeConnector = WalletStateSyncManager.getInstance()
            val ergoPrice = nodeConnector.fiatValue.value
            fiatBalance.isHidden = ergoPrice == 0f

            fiatBalance.text = formatFiatToString(
                ergoPrice.toDouble() * ergoAmount.toDouble(),
                nodeConnector.fiatCurrency, IosStringProvider(texts)
            )
        }
    }

    inner class TokenListContainer : UIView(CGRect.Zero()) {
        private val tokensNumLabel = Headline2Label()
        private val tokensListStack = UIStackView(CGRect.Zero()).apply {
            axis = UILayoutConstraintAxis.Vertical
        }
        private val tokensDetailViewMap = HashMap<String, WalletDetailsTokenEntryView>()
        private val expandButton = UIImageView().apply {
            tintColor = UIColor.label()
        }
        private val filterButton = TokenFilterButton(uiLogic)
        private val tokenValueLabel = Body1Label().apply {
            textColor = UIColor.secondaryLabel()
            numberOfLines = 1
        }

        // Tokens and collectibles (NFTs) are shown on two tabs, tokens first.
        // Null until the user chose a tab.
        private var showCollectibles: Boolean? = null

        // true when the user asked for the whole token list, see TOKEN_LIST_LIMIT
        private var showAllTokens = false
        private val tabControl = UISegmentedControl(
            texts.get(STRING_LABEL_TAB_TOKENS), texts.get(STRING_LABEL_TAB_COLLECTIBLES)
        ).apply {
            selectedSegment = 0L
            addOnValueChangedListener {
                showCollectibles = selectedSegment == 1L
                refresh()
            }
        }
        private val tabContainer = UIView(CGRect.Zero()).apply {
            layoutMargins = UIEdgeInsets.Zero()
            addSubview(tabControl)
            tabControl.topToSuperview(topInset = DEFAULT_MARGIN).widthMatchesSuperview()
                .bottomToSuperview(bottomInset = DEFAULT_MARGIN)
        }

        init {
            val tokenImage = buildIconBadge("square.stack.3d.up", WIDTH_ICONS)
            val tokensTitle = Body1BoldLabel().apply {
                text = texts.get(STRING_LABEL_TOKENS)
                textColor = uiColorErgoText
                numberOfLines = 1
            }

            addSubview(tokenImage)
            addSubview(tokensTitle)
            addSubview(tokensNumLabel)
            addSubview(tokenValueLabel)
            addSubview(tokensListStack)
            addSubview(expandButton)
            addSubview(filterButton)

            isUserInteractionEnabled = true
            addGestureRecognizer(UITapGestureRecognizer {
                switchTokenVisibility()
            })

            tokenImage.leftToSuperview(inset = DEFAULT_MARGIN).topToSuperview()
            tokensNumLabel.leftToRightOf(tokenImage, DEFAULT_MARGIN * 2).centerVerticallyTo(tokenImage)
                .enforceKeepIntrinsicWidth()
            tokensTitle.leftToRightOf(tokensNumLabel, DEFAULT_MARGIN).centerVerticallyTo(tokensNumLabel)
            expandButton.rightToSuperview(inset = DEFAULT_MARGIN)
                .centerVerticallyTo(tokensTitle).enforceKeepIntrinsicWidth()
            filterButton.rightToLeftOf(expandButton, inset = DEFAULT_MARGIN * 2).centerVerticallyTo(tokensTitle)
                .leftToRightOf(tokensTitle)
                .enforceKeepIntrinsicWidth()
            tokensListStack.topToBottomOf(tokenImage).bottomToSuperview()
                .widthMatchesSuperview(inset = DEFAULT_MARGIN)
            tokenValueLabel.topToBottomOf(tokenImage).leftToLeftOf(tokensNumLabel).rightToSuperview()
                .bottomToSuperview(canBeLess = true)
        }

        private fun switchTokenVisibility() {
            uiLogic.wallet?.walletConfig?.let { walletConfig ->
                viewControllerScope.launch {
                    animateNextConfigRefresh = true
                    getAppDelegate().database.walletDbProvider.updateWalletDisplayTokens(
                        !walletConfig.unfoldTokens,
                        walletId
                    )
                }
            }
        }

        fun refresh() {
            val tokensList = uiLogic.tokensList
            val infoHashMap = uiLogic.tokenInformation
            isHidden = !uiLogic.hasTokens
            tokensNumLabel.text = tokensList.size.toString()

            tokensListStack.clearArrangedSubviews()
            tokensDetailViewMap.clear()
            nftTileImages.clear()
            nftTokenIdsWithoutPicture.clear()
            val listExpanded = uiLogic.wallet?.walletConfig?.unfoldTokens == true
            tokenValueLabel.text = ""
            if (listExpanded) {
                // tokens already known to be NFTs are shown as a grid of tiles on their own tab.
                // The tiles are built in any case, so their pictures load while the tokens are shown
                val tokenRows = ArrayList<UIView>()
                val nftTiles = ArrayList<UIView>()
                // tiles of NFTs the app could not get a picture for, shown as own group at the very end
                val nftTilesWithoutPicture = ArrayList<UIView>()
                val nftCacheManager = IosCacheManager()
                val nftInformation = ArrayList<TokenInformation>()
                // tokens left out of a long list until the user asks for all of them
                var tokensNotShown = 0
                tokensList.forEach {
                    val tokenId = it.tokenId!!
                    val knownTokenInfo = infoHashMap[tokenId]
                    if (knownTokenInfo != null && knownTokenInfo.thumbnailType != THUMBNAIL_TYPE_NONE) {
                        nftInformation.add(knownTokenInfo)
                        val tile = buildNftTile(knownTokenInfo) {
                            presentViewController(TokenInformationViewController(tokenId, it.amount), true) {}
                        }
                        if (NftContentCache.hasNoPicture(nftCacheManager, knownTokenInfo)) {
                            nftTilesWithoutPicture.add(tile)
                            nftTokenIdsWithoutPicture.add(tokenId)
                        } else
                            nftTiles.add(tile)
                        return@forEach
                    }
                    if (!showAllTokens && tokenRows.size >= TOKEN_LIST_LIMIT) {
                        tokensNotShown++
                        return@forEach
                    }
                    val detailView = WalletDetailsTokenEntryView(it, texts) {
                        presentViewController(TokenInformationViewController(tokenId, it.amount), true) {}
                    }.bindWalletToken(infoHashMap[tokenId])
                    val container = UIView(CGRect.Zero()).apply {
                        addSubview(detailView)
                        minHeight(50.0)
                        detailView.widthMatchesSuperview().centerInSuperviewWhenSmaller()
                        layoutMargins = UIEdgeInsets.Zero()
                    }
                    tokenRows.add(container)
                    tokensDetailViewMap[tokenId] = detailView
                }
                val hasCollectibles = nftTiles.isNotEmpty() || nftTilesWithoutPicture.isNotEmpty()
                // the tabs are always there; a wallet holding nothing but NFTs opens on them
                val collectiblesTab = showCollectibles ?: (hasCollectibles && tokenRows.isEmpty())
                tabControl.selectedSegment = if (collectiblesTab) 1L else 0L
                tokensListStack.addArrangedSubview(tabContainer)
                if (!collectiblesTab) {
                    tokenRows.forEach { tokensListStack.addArrangedSubview(it) }
                    // a wallet with hundreds of tokens would make this page endless: the list
                    // stops after TOKEN_LIST_LIMIT rows and continues on request
                    if (tokensNotShown > 0) {
                        val showAllButton = TextButton(
                            texts.format(STRING_LABEL_SHOW_ALL_TOKENS, (tokenRows.size + tokensNotShown).toString())
                        )
                        showAllButton.addOnTouchUpInsideListener { _, _ ->
                            showAllTokens = true
                            refresh()
                        }
                        val showAllContainer = UIView(CGRect.Zero()).apply {
                            layoutMargins = UIEdgeInsets.Zero()
                            addSubview(showAllButton)
                            showAllButton.topToSuperview(topInset = DEFAULT_MARGIN).widthMatchesSuperview()
                                .bottomToSuperview(bottomInset = DEFAULT_MARGIN)
                        }
                        tokensListStack.addArrangedSubview(showAllContainer)
                    }
                } else {
                    nftTiles.chunked(NFT_GRID_COLUMNS).forEach { rowTiles ->
                        tokensListStack.addArrangedSubview(buildNftRow(rowTiles))
                    }
                }
                if ((collectiblesTab && !hasCollectibles) || (!collectiblesTab && tokenRows.isEmpty())) {
                    val emptyLabel = Body2Label().apply {
                        text = texts.get(
                            if (collectiblesTab) STRING_LABEL_NO_COLLECTIBLES else STRING_LABEL_NO_TOKENS
                        )
                        textColor = UIColor.secondaryLabel()
                        textAlignment = NSTextAlignment.Center
                    }
                    val emptyContainer = UIView(CGRect.Zero()).apply {
                        layoutMargins = UIEdgeInsets.Zero()
                        addSubview(emptyLabel)
                        emptyLabel.topToSuperview(topInset = DEFAULT_MARGIN * 3).widthMatchesSuperview()
                            .bottomToSuperview(bottomInset = DEFAULT_MARGIN * 3)
                    }
                    tokensListStack.addArrangedSubview(emptyContainer)
                }
                if (collectiblesTab && nftTilesWithoutPicture.isNotEmpty()) {
                    val headline = Body2Label().apply {
                        text = texts.get(STRING_LABEL_NFT_NO_IMAGE)
                        textColor = UIColor.secondaryLabel()
                        numberOfLines = 1
                    }
                    val headlineContainer = UIView(CGRect.Zero()).apply {
                        layoutMargins = UIEdgeInsets.Zero()
                        addSubview(headline)
                        headline.topToSuperview(topInset = DEFAULT_MARGIN * 3).widthMatchesSuperview().bottomToSuperview()
                    }
                    tokensListStack.addArrangedSubview(headlineContainer)
                    nftTilesWithoutPicture.chunked(NFT_GRID_COLUMNS).forEach { rowTiles ->
                        tokensListStack.addArrangedSubview(buildNftRow(rowTiles))
                    }
                }
                // with NFT content downloads turned on in the settings, missing pictures are loaded
                if (nftInformation.isNotEmpty()) {
                    viewControllerScope.launch {
                        val foundNftWithoutPicture =
                            NftContentCache.downloadMissing(nftInformation, getAppDelegate().prefs, nftCacheManager)
                        // regroup when NFTs turned out to have no picture
                        if (foundNftWithoutPicture) scheduleRebuild()
                    }
                }

                val appDelegate = getAppDelegate()
                uiLogic.gatherTokenInformation(
                    appDelegate.database.tokenDbProvider, ApiServiceManager.getOrInit(appDelegate.prefs)
                )
            } else {
                // add fiat value sum if we have it
                val walletSyncManager = WalletStateSyncManager.getInstance()
                val tokenErgAmount = getTokenErgoValueSum(tokensList, walletSyncManager)
                if (!tokenErgAmount.isZero()) {
                    tokenValueLabel.text = formatTokenPriceToString(
                        tokenErgAmount,
                        walletSyncManager,
                        IosStringProvider(texts)
                    )
                }
            }

            expandButton.image = getIosSystemImage(
                if (listExpanded) IMAGE_CHEVRON_UP else IMAGE_CHEVRON_DOWN,
                UIImageSymbolScale.Small,
                20.0
            )
            filterButton.isHidden = !listExpanded
        }

        // image views of the NFT grid by token id
        private val nftTileImages = HashMap<String, UIImageView>()

        /**
         * An NFT picture was downloaded on the token screen: show it on its tile
         */
        fun onNftContentCached(tokenId: String) {
            nftTileImages[tokenId]?.let { loadNftTilePicture(tokenId, null, it) }
            // it has a picture now and leaves the group of NFTs without one
            if (nftTokenIdsWithoutPicture.contains(tokenId)) scheduleRebuild()
        }

        // NFTs currently shown in the group "No image available"
        private val nftTokenIdsWithoutPicture = HashSet<String>()

        /**
         * Shows the picture of an NFT on its grid tile: the thumbnail stored with the token
         * information, or the content the user downloaded before (see NftContentCache).
         * Reading and scaling is done off the main thread.
         */
        private fun loadNftTilePicture(tokenId: String, thumbnailBytes: ByteArray?, imageView: UIImageView) {
            viewControllerScope.launch(Dispatchers.IO) {
                val picture = try {
                    (thumbnailBytes ?: NftContentCache.read(IosCacheManager(), tokenId))?.let { bytes ->
                        val image = UIImage(NSData(bytes))
                        // tiles are small, keep a scaled down copy only
                        val scale = 240.0 / maxOf(image.size.width, image.size.height, 1.0)
                        if (scale < 1.0)
                            image.scaleToSize(image.size.width * scale, image.size.height * scale) ?: image
                        else image
                    }
                } catch (t: Throwable) {
                    null
                }
                if (picture != null) runOnMainThread {
                    if (nftTileImages[tokenId] === imageView) {
                        imageView.image = picture
                        imageView.contentMode = UIViewContentMode.ScaleAspectFill
                    }
                }
            }
        }

        fun addTokenInfo(tokenInformation: TokenInformation) {
            val listEntry = tokensDetailViewMap[tokenInformation.tokenId]
            listEntry?.bindWalletToken(tokenInformation)
            // a token shown in the list turned out to be an NFT: it moves to the NFT grid
            if (listEntry != null && tokenInformation.thumbnailType != THUMBNAIL_TYPE_NONE) scheduleRebuild()
        }

        private var rebuildScheduled = false

        /**
         * Rebuilds the token list shortly, so that several changes arriving together cause one rebuild
         */
        private fun scheduleRebuild() {
            if (rebuildScheduled) return
            rebuildScheduled = true
            viewControllerScope.launch {
                delay(600)
                runOnMainThread {
                    rebuildScheduled = false
                    refresh()
                }
            }
        }

        private fun buildNftRow(rowTiles: List<UIView>): UIView {
            val row = UIStackView(CGRect.Zero()).apply {
                axis = UILayoutConstraintAxis.Horizontal
                distribution = UIStackViewDistribution.FillEqually
                alignment = UIStackViewAlignment.Top
                spacing = DEFAULT_MARGIN
                isLayoutMarginsRelativeArrangement = true
                layoutMargins = UIEdgeInsets(DEFAULT_MARGIN, 0.0, DEFAULT_MARGIN, 0.0)
            }
            rowTiles.forEach { row.addArrangedSubview(it) }
            // keep the tiles of an incomplete row at the same width
            repeat(NFT_GRID_COLUMNS - rowTiles.size) { row.addArrangedSubview(UIView(CGRect.Zero())) }
            return row
        }

        /**
         * Tile of the NFT grid: stored thumbnail when there is one, an icon for the kind of NFT otherwise
         */
        private fun buildNftTile(tokenInformation: TokenInformation, onClick: () -> Unit): UIView {
            // icon for the kind of NFT until a picture is available
            val imageView = UIImageView(
                getIosSystemImage(
                    when (tokenInformation.thumbnailType) {
                        THUMBNAIL_TYPE_NFT_AUDIO -> IMAGE_MUSIC_NOTE
                        THUMBNAIL_TYPE_NFT_VID -> IMAGE_VIDEO_PLAY
                        else -> IMAGE_PHOTO_CAMERA
                    }, UIImageSymbolScale.Small, 24.0
                )
            ).apply {
                contentMode = UIViewContentMode.Center
                // audio and video NFTs: white icon on a colored box, grey placeholder otherwise
                when (tokenInformation.thumbnailType) {
                    THUMBNAIL_TYPE_NFT_AUDIO -> {
                        tintColor = UIColor.white()
                        backgroundColor = UIColor(0.42, 0.247, 0.71, 1.0)
                    }
                    THUMBNAIL_TYPE_NFT_VID -> {
                        tintColor = UIColor.white()
                        backgroundColor = UIColor(0.122, 0.373, 0.749, 1.0)
                    }
                    else -> {
                        tintColor = UIColor.tertiaryLabel()
                        backgroundColor = UIColor.secondarySystemBackground()
                    }
                }
                layer.cornerRadius = 12.0
                layer.setMasksToBounds(true)
            }
            imageView.fixedHeight(72.0)
            nftTileImages[tokenInformation.tokenId] = imageView
            loadNftTilePicture(tokenInformation.tokenId, tokenInformation.thumbnailBytes, imageView)

            val nameLabel = Body2Label().apply {
                text = tokenInformation.displayName
                numberOfLines = 2
                textAlignment = NSTextAlignment.Center
            }

            return UIStackView(NSArray(imageView, nameLabel)).apply {
                axis = UILayoutConstraintAxis.Vertical
                spacing = 4.0
                isUserInteractionEnabled = true
                addGestureRecognizer(UITapGestureRecognizer { onClick() })
            }
        }
    }

    inner class TransactionsContainer : CardView() {
        private var shownTransactions: List<AddressTransactionWithTokens>? = null

        private val transactionStack = UIStackView(CGRect.Zero())

        init {
            val transactionsImage =
                UIImageView(getIosSystemImage(IMAGE_TRANSACTIONS, UIImageSymbolScale.Medium)).apply {
                    tintColor = UIColor.secondaryLabel()
                    contentMode = UIViewContentMode.ScaleAspectFit
                    fixedWidth(WIDTH_ICONS)
                }
            val transactionsTitle = Body1BoldLabel().apply {
                text = texts.get(STRING_TITLE_TRANSACTIONS)
                textColor = uiColorErgoText
            }

            contentView.apply {
                addSubview(transactionsImage)
                addSubview(transactionsTitle)
                addSubview(transactionStack)
            }

            transactionsImage.leftToSuperview(inset = DEFAULT_MARGIN).topToSuperview(topInset = DEFAULT_MARGIN)
            transactionsTitle.leftToRightOf(transactionsImage, DEFAULT_MARGIN * 2).centerVerticallyTo(transactionsImage)
                .rightToSuperview(inset = DEFAULT_MARGIN)
            transactionStack.apply {
                axis = UILayoutConstraintAxis.Vertical
                leftToSuperview().rightToSuperview().topToBottomOf(transactionsImage, inset = DEFAULT_MARGIN)
                    .bottomToSuperview()
            }

            isUserInteractionEnabled = true
            addGestureRecognizer(UITapGestureRecognizer {
                navigationController.pushViewController(
                    AddressTransactionsViewController(walletId, uiLogic.addressIdx ?: 0),
                    true
                )
            })
        }

        fun refresh() {
            val transactions = runBlocking {
                uiLogic.loadTransactionsToShow(getAppDelegate().database.transactionDbProvider)
            }
            if (uiLogic.hasChangedNewTxList(transactions, shownTransactions)) {
                shownTransactions = transactions

                transactionStack.clearArrangedSubviews()
                transactions.forEach { txInfo ->
                    transactionStack.addArrangedSubview(createHorizontalSeparator())
                    val txEntryView = AddressTransactionEntryView()
                    txEntryView.bind(txInfo, tokenClickListener = { tokenId ->
                        presentViewController(TokenInformationViewController(tokenId, null), true) {}
                    }, texts)
                    txEntryView.apply {
                        isUserInteractionEnabled = true
                        addGestureRecognizer(UITapGestureRecognizer {
                            navigationController.pushViewController(
                                TransactionInfoViewController(
                                    txInfo.addressTransaction.txId,
                                    txInfo.addressTransaction.address
                                ), true
                            )
                        })
                    }
                    transactionStack.addArrangedSubview(txEntryView)
                }

                // empty view
                if (transactions.isEmpty()) {
                    transactionStack.addArrangedSubview(Body1Label().apply {
                        text = texts.get(STRING_TRANSACTIONS_NONE_YET)
                        textAlignment = NSTextAlignment.Center
                    })
                }

                // more view
                if (transactions.size == uiLogic.maxTransactionsToShow) {
                    val moreButton = object : ThemedLabel() {
                        override fun getFontSize() = FONT_SIZE_TEXTBUTTON
                        override fun isBold() = true
                    }.apply {
                        text = texts.get(STRING_TRANSACTIONS_VIEW_MORE)
                        textAlignment = NSTextAlignment.Center
                        textColor = uiColorErgoText
                    }
                    val lastSeperator = createHorizontalSeparator()
                    transactionStack.addArrangedSubview(lastSeperator)
                    transactionStack.addArrangedSubview(moreButton)
                    transactionStack.setCustomSpacing(DEFAULT_MARGIN, lastSeperator)
                }
            }
        }
    }


    inner class IosDetailsUiLogic : WalletDetailsUiLogic() {
        override val coroutineScope: CoroutineScope get() = viewControllerScope

        override fun onDataChanged() {
            refreshDataFromBackgroundThread()
        }

        override fun onNewTokenInfoGathered(tokenInformation: TokenInformation) {
            runOnMainThread { tokenContainer.addTokenInfo(tokenInformation) }
        }
    }
}