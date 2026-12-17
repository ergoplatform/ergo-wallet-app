package org.ergoplatform.ios.tokens

import com.badlogic.gdx.utils.I18NBundle
import org.ergoplatform.ios.ui.*
import org.ergoplatform.persistance.TokenInformation
import org.ergoplatform.persistance.WalletToken
import org.ergoplatform.uilogic.StringProvider
import org.ergoplatform.uilogic.tokens.TokenEntryViewUiLogic
import org.robovm.apple.coregraphics.CGRect
import org.robovm.apple.foundation.NSArray
import org.robovm.apple.uikit.*

/**
 * View template for displaying token information on wallet details screen
 */
class WalletDetailsTokenEntryView(
    private val walletToken: WalletToken,
    private val texts: I18NBundle,
    clickListener: () -> Unit
) : UIView(CGRect.Zero()) {

    private val genuineImageContainer = GenuineImageContainer()
    private val thumbnailContainer = ThumbnailContainer(22.0)
    private val avatarLabel = TokenAvatarLabel(36.0)

    private val nameLabel = Body1Label().apply {
        numberOfLines = 1
        lineBreakMode = NSLineBreakMode.TruncatingTail
    }
    private val tokenId = Body2Label().apply {
        numberOfLines = 1
        lineBreakMode = NSLineBreakMode.TruncatingMiddle
        textColor = UIColor.secondaryLabel()
    }
    private val amountLabel = Body1BoldLabel().apply {
        numberOfLines = 1
        textAlignment = NSTextAlignment.Right
    }
    private val balanceLabel = Body2Label().apply {
        numberOfLines = 1
        textColor = UIColor.secondaryLabel()
        textAlignment = NSTextAlignment.Right
    }

    init {
        layoutMargins = UIEdgeInsets.Zero()

        // avatar, name and id on the left, amount and value on the right
        val nameRow = UIStackView(NSArray(thumbnailContainer, nameLabel, genuineImageContainer)).apply {
            axis = UILayoutConstraintAxis.Horizontal
            alignment = UIStackViewAlignment.Center
            spacing = 4.0
        }
        val leftStack = UIStackView(NSArray(nameRow, tokenId)).apply {
            axis = UILayoutConstraintAxis.Vertical
            alignment = UIStackViewAlignment.Leading
            spacing = 2.0
        }
        val rightStack = UIStackView(NSArray(amountLabel, balanceLabel)).apply {
            axis = UILayoutConstraintAxis.Vertical
            alignment = UIStackViewAlignment.Trailing
            spacing = 2.0
        }
        // the amount is never cut off, the name gives way
        amountLabel.enforceKeepIntrinsicWidth()
        nameLabel.setContentCompressionResistancePriority(250f, UILayoutConstraintAxis.Horizontal)
        tokenId.setContentCompressionResistancePriority(240f, UILayoutConstraintAxis.Horizontal)
        rightStack.setContentHuggingPriority(900f, UILayoutConstraintAxis.Horizontal)

        val rowStack = UIStackView(NSArray(avatarLabel, leftStack, rightStack)).apply {
            axis = UILayoutConstraintAxis.Horizontal
            alignment = UIStackViewAlignment.Center
            spacing = 10.0
        }
        addSubview(rowStack)
        rowStack.topToSuperview(topInset = DEFAULT_MARGIN).widthMatchesSuperview()
            .bottomToSuperview(bottomInset = DEFAULT_MARGIN)

        isUserInteractionEnabled = true
        addGestureRecognizer(UITapGestureRecognizer { clickListener() })
    }

    fun bindWalletToken(tokenInformation: TokenInformation? = null): WalletDetailsTokenEntryView {
        displayLogic.bind(tokenInformation)
        return this
    }

    private val displayLogic = object : TokenEntryViewUiLogic(
        walletToken, noIdWhenPriceAvail = true
    ) {
        override val texts: StringProvider
            get() = IosStringProvider(this@WalletDetailsTokenEntryView.texts)

        override fun setDisplayedTokenName(tokenName: String) {
            nameLabel.text = tokenName
            avatarLabel.bind(walletToken.tokenId, tokenName)
        }

        override fun setDisplayedTokenId(tokenId: String?) {
            this@WalletDetailsTokenEntryView.tokenId.text = tokenId ?: ""
            this@WalletDetailsTokenEntryView.tokenId.isHidden = tokenId.isNullOrEmpty()
        }

        override fun setDisplayedBalance(value: String?) {
            amountLabel.text = value ?: ""
        }

        override fun setDisplayedPrice(price: String?) {
            balanceLabel.text = price ?: ""
            balanceLabel.isHidden = price.isNullOrEmpty()
        }

        override fun setGenuineFlag(genuineFlag: Int) {
            genuineImageContainer.setGenuineFlag(genuineFlag)
        }

        override fun setThumbnail(thumbnailType: Int) {
            thumbnailContainer.setThumbnail(thumbnailType)
        }

    }
}