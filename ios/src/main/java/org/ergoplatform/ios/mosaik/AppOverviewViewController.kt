package org.ergoplatform.ios.mosaik

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import org.ergoplatform.ios.IosCacheManager
import org.ergoplatform.ios.ui.*
import org.ergoplatform.ios.wallet.WIDTH_ICONS
import org.ergoplatform.mosaik.MosaikAppEntry
import org.ergoplatform.mosaik.MosaikAppOverviewUiLogic
import org.ergoplatform.mosaik.MosaikAppSuggestion
import org.ergoplatform.uilogic.*
import org.ergoplatform.utils.LogUtils
import org.robovm.apple.coregraphics.CGRect
import org.robovm.apple.foundation.NSData
import org.robovm.apple.uikit.*

class AppOverviewViewController : ViewControllerWithKeyboardLayoutGuide() {
    private val uiLogic = IosMosaikAppOverviewUiLogic()

    private lateinit var inputAddress: UITextField
    private lateinit var favoritesList: AppItemStackView
    private lateinit var lastVisitedList: AppItemStackView
    private lateinit var suggestionsList: AppItemStackView
    private lateinit var suggestionsLabel: UILabel

    override fun viewDidLoad() {
        super.viewDidLoad()

        view.backgroundColor = UIColor.systemBackground()
        navigationController.navigationBar?.tintColor = UIColor.label()

        val texts = getAppDelegate().texts

        title = texts.get(STRING_TITLE_MOSAIK)

        inputAddress = EndIconTextField().apply {
            returnKeyType = UIReturnKeyType.Continue
            placeholder = texts.get(STRING_HINT_APP_URL)
            textContentType = UITextContentType.URL
            autocapitalizationType = UITextAutocapitalizationType.None
            autocorrectionType = UITextAutocorrectionType.No

            delegate = object : UITextFieldDelegateAdapter() {
                override fun shouldReturn(textField: UITextField?): Boolean {
                    navigateToApp()
                    return true
                }
            }

            setCustomActionField(getIosSystemImage(IMAGE_ARROW_RIGHT, UIImageSymbolScale.Small)!!) {
                navigateToApp()
            }
        }

        val container = UIView()
        container.addSubview(inputAddress)

        inputAddress.topToSuperview(topInset = DEFAULT_MARGIN)
            .widthMatchesSuperview(inset = DEFAULT_MARGIN, maxWidth = MAX_WIDTH)

        val favoritesLabel = Body1BoldLabel().apply {
            text = texts.get(STRING_TITLE_FAVORITES)
            textColor = uiColorErgoText
        }
        container.addSubview(favoritesLabel)
        favoritesLabel.topToBottomOf(inputAddress, DEFAULT_MARGIN * 3)
            .widthMatchesSuperview(inset = DEFAULT_MARGIN, maxWidth = MAX_WIDTH)

        favoritesList = AppItemStackView()
        container.addSubview(favoritesList)
        favoritesList.topToBottomOf(favoritesLabel, DEFAULT_MARGIN).leftToLeftOf(favoritesLabel, DEFAULT_MARGIN)
            .rightToRightOf(favoritesLabel, DEFAULT_MARGIN)

        val lastVisitedLabel = Body1BoldLabel().apply {
            text = texts.get(STRING_TITLE_LAST_VISITED)
            textColor = uiColorErgoText
        }
        container.addSubview(lastVisitedLabel)
        lastVisitedLabel.topToBottomOf(favoritesList, DEFAULT_MARGIN * 3).leftToLeftOf(favoritesLabel)
            .rightToRightOf(favoritesLabel)
        lastVisitedList = AppItemStackView()
        container.addSubview(lastVisitedList)
        lastVisitedList.topToBottomOf(lastVisitedLabel, DEFAULT_MARGIN).leftToLeftOf(favoritesList).rightToRightOf(favoritesList)

        suggestionsLabel = Body1BoldLabel().apply {
            text = texts.get(STRING_TITLE_SUGGESTIONS)
            textColor = uiColorErgoText
            isHidden = true
        }
        container.addSubview(suggestionsLabel)
        suggestionsLabel.topToBottomOf(lastVisitedList, DEFAULT_MARGIN * 3).leftToLeftOf(favoritesLabel)
            .rightToRightOf(favoritesLabel)
        suggestionsList = AppItemStackView()
        container.addSubview(suggestionsList)
        suggestionsList.topToBottomOf(suggestionsLabel, DEFAULT_MARGIN).leftToLeftOf(favoritesList).rightToRightOf(favoritesList)
        suggestionsList.bottomToSuperview()
        suggestionsList.isHidden = true

        val scrollView = container.wrapInVerticalScrollView()
        view.addSubview(scrollView)
        scrollView.topToSuperview()
            .widthMatchesSuperview()
            .bottomToKeyboard(this, DEFAULT_MARGIN)
        scrollView.setDelaysContentTouches(false)

        if (!getAppDelegate().prefs.mosaikEnabled) {
            scrollView.isHidden = true
            val disclaimerView = DisclaimerView(scrollView)
            view.addSubview(disclaimerView)
            disclaimerView.widthMatchesSuperview(inset = DEFAULT_MARGIN * 3, maxWidth = MAX_WIDTH).centerVertical()
        }
    }

    private fun navigateToApp() {
        val appUrl = inputAddress.text
        if (appUrl.isNotBlank())
            navigateToApp(appUrl, null)
        inputAddress.text = ""
    }

    private fun navigateToApp(appUrl: String, appName: String?) {
        navigationController.pushViewController(
            MosaikViewController(appUrl, appName), true
        )
    }

    override fun viewWillAppear(animated: Boolean) {
        super.viewWillAppear(animated)
        val db = getAppDelegate().database
        val setupFlows = uiLogic.init(db)
        if (!setupFlows) uiLogic.setupDbFlows(db)
        viewControllerScope.launch {
            uiLogic.favoritesFlow.collectLatest {
                runOnMainThread {
                    favoritesList.updateList(it)
                }
            }
        }
        viewControllerScope.launch {
            uiLogic.lastVisitedFlow.collectLatest {
                runOnMainThread {
                    lastVisitedList.updateList(it)
                }
            }
        }
        viewControllerScope.launch {
            uiLogic.suggestionFlow.collectLatest {
                runOnMainThread {
                    suggestionsList.updateList(it)
                    suggestionsList.isHidden = it.isEmpty()
                    suggestionsLabel.isHidden = it.isEmpty()
                }
            }
        }
    }

    private inner class IosMosaikAppOverviewUiLogic : MosaikAppOverviewUiLogic() {
        override val coroutineScope: CoroutineScope
            get() = viewControllerScope
    }

    inner class AppItemStackView : UIStackView(CGRect.Zero()) {
        init {
            axis = UILayoutConstraintAxis.Vertical
            spacing = DEFAULT_MARGIN
        }

        fun updateList(list: List<Any>) {
            this.clearArrangedSubviews()

            if (list.isEmpty()) {
                addArrangedSubview(Body1Label().apply {
                    text = getAppDelegate().texts.get(STRING_DESC_NONE)
                })
            }

            // two column grid: rows holding two tiles each
            val tiles = list.mapNotNull { appEntry ->
                when (appEntry) {
                    is MosaikAppEntry -> AppItem().bind(appEntry)
                    is MosaikAppSuggestion -> AppItem().bind(appEntry)
                    else -> null
                }
            }
            tiles.chunked(2).forEach { rowTiles ->
                val row = UIStackView(CGRect.Zero()).apply {
                    axis = UILayoutConstraintAxis.Horizontal
                    distribution = UIStackViewDistribution.FillEqually
                    spacing = DEFAULT_MARGIN
                }
                rowTiles.forEach { row.addArrangedSubview(it) }
                // keep a single tile at half width
                if (rowTiles.size == 1) row.addArrangedSubview(UIView(CGRect.Zero()))
                addArrangedSubview(row)
            }
        }

    }

    inner class AppItem : CardView() {
        private val titleLabel = Body1BoldLabel()
        private val descLabel = Body2Label()
        private val appIconImage = UIImageView()
        private var appUrl: String? = null
        private var appName: String? = null

        init {
            layoutMargins = UIEdgeInsets.Zero()
            titleLabel.apply {
                textColor = uiColorErgoText
                numberOfLines = 1
            }
            appIconImage.contentMode = UIViewContentMode.ScaleAspectFit

            addSubview(titleLabel)
            addSubview(descLabel)
            addSubview(appIconImage)

            titleLabel.numberOfLines = 2
            // grid tile: icon on top, title and description below
            appIconImage.topToSuperview(topInset = DEFAULT_MARGIN * 2)
                .leftToSuperview(inset = DEFAULT_MARGIN * 2)
                .fixedWidth(WIDTH_ICONS).fixedHeight(WIDTH_ICONS)
            titleLabel.topToBottomOf(appIconImage, DEFAULT_MARGIN).leftToSuperview(inset = DEFAULT_MARGIN * 2)
                .rightToSuperview(inset = DEFAULT_MARGIN * 2)
            descLabel.topToBottomOf(titleLabel)
                .bottomToSuperview(bottomInset = DEFAULT_MARGIN * 2, canBeLess = true)
                .leftToLeftOf(titleLabel).rightToRightOf(titleLabel)

            isUserInteractionEnabled = true
            addGestureRecognizer(UITapGestureRecognizer {
                appUrl?.let {
                    navigateToApp(appUrl!!, appName)
                }
            })
        }

        fun bind(mosaikApp: MosaikAppEntry): CardView {
            val hasUnreadNotification =
                mosaikApp.favorite && mosaikApp.notificationUnread && mosaikApp.lastNotificationMessage != null
            bind(
                mosaikApp.name,
                (if (hasUnreadNotification)
                    mosaikApp.lastNotificationMessage
                else if (mosaikApp.description.isNullOrBlank())
                    mosaikApp.url
                else
                    mosaikApp.description)!!,
                mosaikApp.url,
                try {
                    mosaikApp.iconFile?.let { fileId ->
                        IosCacheManager().readFileContent(fileId)?.let { bytes -> UIImage(NSData(bytes)) }
                    }
                } catch (t: Throwable) {
                    LogUtils.logDebug("MosaikOverview", "Error accessing icon file", t)
                    null
                },
                hasUnreadNotification,
            )
            return this
        }

        fun bind(mosaikAppSuggestion: MosaikAppSuggestion): CardView {
            bind(
                mosaikAppSuggestion.appName,
                mosaikAppSuggestion.appDescription,
                mosaikAppSuggestion.appUrl,
                image = null,
                emphasizeDesc = false,
            )
            return this
        }

        fun bind(title: String, description: String, url: String, image: UIImage?, emphasizeDesc: Boolean) {
            titleLabel.text = title
            descLabel.text = description
            this.appName = title
            this.appUrl = url
            descLabel.numberOfLines = if (url == description) 1 else 3
            cardBorderColor =
                if (emphasizeDesc) uiColorErgo.cgColor
                else defaultBorderColor

            appIconImage.image = image ?: getIosSystemImage(IMAGE_MOSAIK, UIImageSymbolScale.Medium)
            appIconImage.tintColor = if (image == null) UIColor.label() else null
        }
    }

    inner class DisclaimerView(private val viewToShow: UIView) : UIStackView() {
        private val disclaimerLabel = Body1Label()

        init {
            axis = UILayoutConstraintAxis.Vertical
            spacing = DEFAULT_MARGIN * 3
            alignment = UIStackViewAlignment.Center
            isLayoutMarginsRelativeArrangement = true
            layoutMargins = UIEdgeInsets(
                DEFAULT_MARGIN * 3, DEFAULT_MARGIN * 3,
                DEFAULT_MARGIN * 3, DEFAULT_MARGIN * 3
            )

            addArrangedSubview(disclaimerLabel)

            val texts = getAppDelegate().texts
            disclaimerLabel.textAlignment = NSTextAlignment.Center
            disclaimerLabel.text = texts.get(STRING_DESC_MOSAIK)

            val optInButton = PrimaryButton(texts.get(STRING_INFO_PURPOSE_MESSAGE_ACCEPT))
            optInButton.addOnTouchUpInsideListener { _, _ ->
                this.isHidden = true
                viewToShow.isHidden = false
                getAppDelegate().prefs.mosaikEnabled = true
            }
            addArrangedSubview(optInButton.fixedWidth(200.0))
        }
    }
}