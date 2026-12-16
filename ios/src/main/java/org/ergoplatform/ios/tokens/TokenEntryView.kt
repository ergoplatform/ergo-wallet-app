package org.ergoplatform.ios.tokens

import org.ergoplatform.tokens.getTokenAvatarRgb
import org.ergoplatform.tokens.getTokenAvatarText
import com.badlogic.gdx.utils.I18NBundle
import org.ergoplatform.TokenAmount
import org.ergoplatform.ios.ui.*
import org.ergoplatform.persistance.WalletToken
import org.ergoplatform.uilogic.STRING_LABEL_MORE_TOKENS
import org.ergoplatform.uilogic.STRING_LABEL_UNNAMED_TOKEN
import org.robovm.apple.coregraphics.CGRect
import org.robovm.apple.uikit.NSTextAlignment
import org.robovm.apple.uikit.UIColor
import org.robovm.apple.uikit.UILabel
import org.robovm.apple.uikit.UILayoutConstraintAxis
import org.robovm.apple.uikit.UIStackViewAlignment
import org.robovm.apple.uikit.UIStackView

/**
 * View template for displaying token information on wallet overview and wallet details screen
 */
class TokenEntryView : UIStackView(CGRect.Zero()) {

    private val labelTokenVal = Body1BoldLabel()
    private val labelTokenName = Body1Label()

    // colored circle with the token's initials, only shown for wallet tokens
    private val avatarLabel = UILabel(CGRect.Zero()).apply {
        textColor = UIColor.white()
        font = appFont(10.0, true)
        textAlignment = NSTextAlignment.Center
        numberOfLines = 1
        layer.cornerRadius = AVATAR_SIZE / 2
        layer.setMasksToBounds(true)
        isHidden = true
    }

    init {
        axis = UILayoutConstraintAxis.Horizontal
        alignment = UIStackViewAlignment.Center
        spacing = 0.0

        addArrangedSubview(avatarLabel)
        avatarLabel.fixedWidth(AVATAR_SIZE).fixedHeight(AVATAR_SIZE)
        setCustomSpacing(6.0, avatarLabel)
        addArrangedSubview(labelTokenVal)
        addArrangedSubview(labelTokenName)

        labelTokenVal.numberOfLines = 1
        labelTokenName.numberOfLines = 1

        // never shrink or grow the value, but the name
        labelTokenVal.enforceKeepIntrinsicWidth()
    }

    fun bindWalletToken(walletToken: WalletToken, texts: I18NBundle): TokenEntryView {
        val displayName = walletToken.name ?: texts.get(STRING_LABEL_UNNAMED_TOKEN)
        labelTokenName.text = displayName
        val rgb = getTokenAvatarRgb(walletToken.tokenId ?: displayName)
        avatarLabel.backgroundColor = UIColor(
            ((rgb shr 16) and 0xff) / 255.0, ((rgb shr 8) and 0xff) / 255.0, (rgb and 0xff) / 255.0, 1.0
        )
        avatarLabel.text = getTokenAvatarText(displayName)
        avatarLabel.isHidden = false
        setTokenAmount(
            TokenAmount(
                walletToken.amount ?: 0,
                walletToken.decimals,
            ).toStringPrettified()
        )
        return this
    }

    fun bindWalletToken(tokenName: String?, amount: String?) {
        setTokenName(tokenName)
        setTokenAmount(amount)
    }

    fun setTokenName(tokenName: String?) {
        labelTokenName.text = tokenName ?: ""
    }

    fun setTokenAmount(amount: String?) {
        labelTokenVal.text = if (!amount.isNullOrBlank()) "$amount " else ""
    }

    fun bindHasMoreTokenHint(moreTokenNum: Int): TokenEntryView {
        setTokenAmount("+$moreTokenNum")
        labelTokenName.text = getAppDelegate().texts.get(STRING_LABEL_MORE_TOKENS)
        return this
    }

    companion object {
        private const val AVATAR_SIZE = 26.0
    }
}
