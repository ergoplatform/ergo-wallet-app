package org.ergoplatform.ios.wallet

import com.badlogic.gdx.utils.I18NBundle
import org.ergoplatform.ErgoAmount
import org.ergoplatform.WalletStateSyncManager
import org.ergoplatform.ios.tokens.TokenAvatarLabel
import org.ergoplatform.ios.tokens.getBundledTokenIcon
import org.ergoplatform.ios.transactions.ReceiveToWalletViewController
import org.ergoplatform.ios.transactions.SendFundsViewController
import org.ergoplatform.ios.ui.*
import org.ergoplatform.persistance.Wallet
import org.ergoplatform.tokens.WALLET_CARD_TOKEN_ICONS
import org.ergoplatform.tokens.getTokenAvatarRgb
import org.ergoplatform.tokens.getTokenAvatarText
import org.ergoplatform.tokens.pickTokensForStrip
import org.ergoplatform.uilogic.*
import org.ergoplatform.utils.LogUtils
import org.ergoplatform.utils.formatFiatToString
import org.ergoplatform.wallet.getBalanceForAllAddresses
import org.ergoplatform.wallet.getTokensForAllAddresses
import org.ergoplatform.wallet.getUnconfirmedBalanceForAllAddresses
import org.ergoplatform.wallet.isReadOnly
import org.robovm.apple.coregraphics.CGRect
import org.robovm.apple.foundation.NSArray
import org.robovm.apple.uikit.*

const val WALLET_CELL = "EmptyCell"
const val EMPTY_CELL = "WalletCell"

/**
 * Wallet card on the wallets screen: initials on the wallet's color, name, balance, and a row of
 * token icons. The whole card opens the wallet; its settings are on the wallet's own screen.
 */
class WalletCell : AbstractTableViewCell(WALLET_CELL) {
    var clickListener: ((vc: UIViewController) -> Unit)? = null

    private lateinit var textBundle: I18NBundle
    private lateinit var avatarLabel: UILabel
    private lateinit var nameLabel: UILabel
    private lateinit var readOnlyTag: UIView
    private lateinit var balanceLabel: UILabel
    private lateinit var balanceUnitLabel: UILabel
    private lateinit var fiatBalance: UILabel
    private lateinit var unconfirmedBalance: UILabel
    private lateinit var tokenStrip: UIStackView
    private lateinit var tokenIconStack: UIStackView
    private lateinit var moreTokensLabel: UILabel
    private lateinit var transactionButtonStack: UIStackView

    private var wallet: Wallet? = null

    // Receive and Send are on the balance card of the wallets screen; the cards only carry
    // them when that card is not shown. Set before binding.
    var showTransactionButtons = true

    override fun setupView() {
        this.selectionStyle = UITableViewCellSelectionStyle.None
        val cardView = CardView()
        contentView.addSubview(cardView)
        contentView.layoutMargins = UIEdgeInsets.Zero()

        // safe area is bigger than layout here due to margins
        cardView.widthMatchesSuperview(true, DEFAULT_MARGIN, MAX_WIDTH)
            .superViewWrapsHeight(true, 0.0)

        textBundle = getAppDelegate().texts

        // init components. This does not work in constructor, init() method is called before constructor
        // (yes - magic of RoboVM)
        avatarLabel = UILabel(CGRect.Zero()).apply {
            textColor = UIColor.white()
            font = appFont(15.0, true)
            textAlignment = NSTextAlignment.Center
            numberOfLines = 1
            layer.cornerRadius = AVATAR_SIZE / 2
            layer.setMasksToBounds(true)
        }
        avatarLabel.fixedWidth(AVATAR_SIZE).fixedHeight(AVATAR_SIZE)

        nameLabel = Body1BoldLabel().apply {
            font = appFont(16.0, true)
            numberOfLines = 1
            // the name gives way to the balance when both do not fit
            setContentCompressionResistancePriority(250f, UILayoutConstraintAxis.Horizontal)
        }
        val readOnlyLabel = Body2Label().apply {
            text = textBundle.get(STRING_LABEL_READ_ONLY)
            font = appFont(11.0, true)
            textColor = UIColor.secondaryLabel()
            numberOfLines = 1
        }
        readOnlyTag = UIView(CGRect.Zero()).apply {
            layoutMargins = UIEdgeInsets.Zero()
            layer.cornerRadius = 9.0
            layer.borderWidth = 1.0
            layer.borderColor = UIColor.tertiaryLabel().cgColor
            addSubview(readOnlyLabel)
        }
        readOnlyLabel.topToSuperview(false, 2.0).bottomToSuperview(false, 2.0)
            .leftToSuperview(false, 8.0).rightToSuperview(false, 8.0)
        val nameStack = UIStackView(NSArray(nameLabel, readOnlyTag))
        nameStack.axis = UILayoutConstraintAxis.Vertical
        nameStack.alignment = UIStackViewAlignment.Leading
        nameStack.spacing = 4.0

        balanceLabel = Body1BoldLabel().apply {
            font = appFont(16.0, true)
            numberOfLines = 1
            setContentCompressionResistancePriority(1000f, UILayoutConstraintAxis.Horizontal)
        }
        balanceUnitLabel = Body2Label().apply {
            text = "ERG"
            font = appFont(12.0)
            textColor = UIColor.secondaryLabel()
            numberOfLines = 1
            setContentCompressionResistancePriority(1000f, UILayoutConstraintAxis.Horizontal)
        }
        val amountStack = UIStackView(NSArray(balanceLabel, balanceUnitLabel))
        amountStack.axis = UILayoutConstraintAxis.Horizontal
        amountStack.alignment = UIStackViewAlignment.FirstBaseline
        amountStack.spacing = 4.0
        fiatBalance = Body2Label().apply {
            font = appFont(13.0)
            textColor = UIColor.secondaryLabel()
            numberOfLines = 1
        }
        val balanceStack = UIStackView(NSArray(amountStack, fiatBalance))
        balanceStack.axis = UILayoutConstraintAxis.Vertical
        balanceStack.alignment = UIStackViewAlignment.Trailing
        balanceStack.spacing = 2.0

        val chevron = UIImageView(getIosSystemImage(IMAGE_CHEVRON_RIGHT, UIImageSymbolScale.Small, 14.0)).apply {
            tintColor = UIColor.secondaryLabel()
            contentMode = UIViewContentMode.Center
        }
        chevron.enforceKeepIntrinsicWidth()

        val topRow = UIStackView(NSArray(avatarLabel, nameStack, balanceStack, chevron))
        topRow.axis = UILayoutConstraintAxis.Horizontal
        topRow.alignment = UIStackViewAlignment.Center
        topRow.spacing = 10.0

        unconfirmedBalance = Body2Label().apply {
            font = appFont(13.0)
            textColor = UIColor.secondaryLabel()
            numberOfLines = 1
        }

        // icons of some of the wallet's tokens, overlapping, then how many more there are
        tokenIconStack = UIStackView(CGRect.Zero())
        tokenIconStack.axis = UILayoutConstraintAxis.Horizontal
        tokenIconStack.spacing = -8.0
        moreTokensLabel = Body2Label().apply {
            font = appFont(13.0)
            textColor = UIColor.secondaryLabel()
            numberOfLines = 1
        }
        // takes the room that is left, so icons and text stay at the leading edge
        val stripFiller = UIView(CGRect.Zero())
        stripFiller.setContentHuggingPriority(1f, UILayoutConstraintAxis.Horizontal)
        tokenStrip = UIStackView(NSArray(tokenIconStack, moreTokensLabel, stripFiller))
        tokenStrip.axis = UILayoutConstraintAxis.Horizontal
        tokenStrip.alignment = UIStackViewAlignment.Center
        tokenStrip.spacing = 10.0

        val receiveButton = CommonButton(textBundle.get(STRING_BUTTON_RECEIVE))
        val sendButton = PrimaryButton(textBundle.get(STRING_BUTTON_SEND))
        transactionButtonStack = UIStackView(NSArray(receiveButton, sendButton))
        transactionButtonStack.spacing = DEFAULT_MARGIN
        transactionButtonStack.distribution = UIStackViewDistribution.FillEqually

        // one column, so parts that are hidden take no room
        val mainStack = UIStackView(NSArray(topRow, unconfirmedBalance, tokenStrip, transactionButtonStack))
        mainStack.axis = UILayoutConstraintAxis.Vertical
        mainStack.spacing = 12.0

        cardView.contentView.addSubview(mainStack)
        mainStack.topToSuperview(false, DEFAULT_MARGIN).bottomToSuperview(false, DEFAULT_MARGIN)
            .leftToSuperview(false, DEFAULT_MARGIN).rightToSuperview(false, DEFAULT_MARGIN / 2)

        cardView.contentView.isUserInteractionEnabled = true
        cardView.contentView.addGestureRecognizer(UITapGestureRecognizer {
            detailsClicked()
        })
        receiveButton.addOnTouchUpInsideListener { _, _ -> receiveButtonClicked() }
        sendButton.addOnTouchUpInsideListener { _, _ -> sendButtonClicked() }
    }

    fun bind(wallet: Wallet) {
        if (!wallet.walletConfig.firstAddress.equals(this.wallet?.walletConfig?.firstAddress)) {
            bindImmediately(wallet)
        } else {
            contentView.layer.removeAllAnimations()
            contentView.animateLayoutChanges { bindImmediately(wallet) }
        }
    }

    private fun bindImmediately(wallet: Wallet) {
        this.wallet = wallet
        val hideBalances = getAppDelegate().prefs.hideBalances
        transactionButtonStack.isHidden = !showTransactionButtons

        // name, and initials on a color that stays the same for this wallet
        val displayName = wallet.walletConfig.displayName ?: ""
        nameLabel.text = displayName
        avatarLabel.text = getTokenAvatarText(displayName)
        val rgb = getTokenAvatarRgb(wallet.walletConfig.firstAddress ?: displayName)
        avatarLabel.backgroundColor = UIColor(
            ((rgb shr 16) and 0xff) / 255.0, ((rgb shr 8) and 0xff) / 255.0, (rgb and 0xff) / 255.0, 1.0
        )
        readOnlyTag.isHidden = !wallet.isReadOnly()

        val ergoAmount = ErgoAmount(wallet.getBalanceForAllAddresses())
        // Hidden balances keep their lines, so the card keeps its height and nothing moves
        // when they are switched: only the numbers are masked
        balanceLabel.text = if (hideBalances) HIDDEN_AMOUNT else ergoAmount.toStringGrouped()

        val nodeConnector = WalletStateSyncManager.getInstance()
        val ergoPrice = nodeConnector.fiatValue.value
        val stringProvider = IosStringProvider(textBundle)
        fiatBalance.isHidden = ergoPrice == 0f
        fiatBalance.text =
            if (hideBalances) HIDDEN_AMOUNT + " " + nodeConnector.fiatCurrency.uppercase()
            else formatFiatToString(
                ergoPrice.toDouble() * ergoAmount.toDouble(),
                nodeConnector.fiatCurrency, stringProvider
            )

        val unconfirmedErgs = wallet.getUnconfirmedBalanceForAllAddresses()
        unconfirmedBalance.isHidden = unconfirmedErgs == 0L
        unconfirmedBalance.text = textBundle.format(
            STRING_LABEL_ERG_AMOUNT,
            if (hideBalances) HIDDEN_AMOUNT else ErgoAmount(unconfirmedErgs).toStringRoundToDecimals()
        ) + " " + textBundle.get(STRING_LABEL_UNCONFIRMED)

        // a row of token icons, then how many more tokens there are
        val tokens = wallet.getTokensForAllAddresses()
        tokenStrip.isHidden = tokens.isEmpty()
        tokenIconStack.clearArrangedSubviews()
        if (tokens.isNotEmpty()) {
            val shown = pickTokensForStrip(tokens, WALLET_CARD_TOKEN_ICONS) {
                getBundledTokenIcon(it.tokenId) != null
            }
            shown.forEach { token ->
                val icon = TokenAvatarLabel(TOKEN_ICON_SIZE)
                icon.bind(token.tokenId, token.name ?: "")
                // ring in the card color, so icons that overlap stay apart
                icon.layer.borderWidth = 2.0
                icon.layer.borderColor = UIColor.secondarySystemBackground().cgColor
                tokenIconStack.addArrangedSubview(icon)
            }
            val more = tokens.size - shown.size
            moreTokensLabel.isHidden = more <= 0
            moreTokensLabel.text = "+" + more + " " + textBundle.get(STRING_LABEL_MORE_TOKENS)
        }
    }

    private fun detailsClicked() {
        clickListener?.invoke(WalletDetailsViewController(wallet!!.walletConfig.id))
    }

    private fun receiveButtonClicked() {
        LogUtils.logDebug("WalletCell", "Clicked receive")
        clickListener?.invoke(ReceiveToWalletViewController(wallet!!.walletConfig.id))
    }

    private fun sendButtonClicked() {
        clickListener?.invoke(SendFundsViewController(wallet!!.walletConfig.id))
    }

    companion object {
        const val AVATAR_SIZE = 44.0
        const val TOKEN_ICON_SIZE = 28.0
    }
}

class EmptyCell : AbstractTableViewCell(EMPTY_CELL) {
    lateinit var walletChooserStackView: AddWalletChooserStackView

    override fun setupView() {
        this.selectionStyle = UITableViewCellSelectionStyle.None
        walletChooserStackView = AddWalletChooserStackView(getAppDelegate().texts)
        contentView.addSubview(walletChooserStackView)
        walletChooserStackView.edgesToSuperview(false, DEFAULT_MARGIN, MAX_WIDTH)
    }
}
