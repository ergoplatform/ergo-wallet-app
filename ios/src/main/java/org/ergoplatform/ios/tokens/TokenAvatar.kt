package org.ergoplatform.ios.tokens

import org.ergoplatform.ios.ui.appFont
import org.ergoplatform.ios.ui.centerHorizontal
import org.ergoplatform.ios.ui.centerVertical
import org.ergoplatform.ios.ui.fixedHeight
import org.ergoplatform.ios.ui.fixedWidth
import org.ergoplatform.tokens.getTokenAvatarRgb
import org.ergoplatform.tokens.getTokenAvatarText
import org.robovm.apple.coregraphics.CGRect
import org.robovm.apple.uikit.NSTextAlignment
import org.robovm.apple.uikit.UIColor
import org.robovm.apple.uikit.UIImage
import org.robovm.apple.uikit.UIImageView
import org.robovm.apple.uikit.UILabel
import org.robovm.apple.uikit.UIViewContentMode

// token ids the app has no bundled icon for, so the lookup is done only once
private val tokensWithoutIcon = HashSet<String>()

/**
 * @return icon shipped with the app for well-known tokens (resources/tokenicons, built by
 *         tools/token-icons/build_token_icons.py), null when there is none for this token
 */
fun getBundledTokenIcon(tokenId: String?): UIImage? {
    if (tokenId == null || tokensWithoutIcon.contains(tokenId)) return null
    val icon = try {
        UIImage.getImage("tokenicons/$tokenId.png")
    } catch (t: Throwable) {
        null
    }
    if (icon == null) tokensWithoutIcon.add(tokenId)
    return icon
}

/**
 * Circle showing the bundled icon of a token, or its initials on a colored background when there
 * is no icon
 */
class TokenAvatarLabel(size: Double) : UILabel(CGRect.Zero()) {
    private val iconView = UIImageView(CGRect.Zero())

    init {
        textColor = UIColor.white()
        font = appFont(size * 0.38, true)
        textAlignment = NSTextAlignment.Center
        numberOfLines = 1
        layer.cornerRadius = size / 2
        layer.setMasksToBounds(true)
        fixedWidth(size).fixedHeight(size)

        iconView.contentMode = UIViewContentMode.ScaleAspectFit
        iconView.isHidden = true
        addSubview(iconView)
        iconView.centerHorizontal().centerVertical().fixedWidth(size).fixedHeight(size)
    }

    fun bind(tokenId: String?, tokenName: String) {
        val icon = getBundledTokenIcon(tokenId)
        iconView.image = icon
        iconView.isHidden = icon == null
        if (icon != null) {
            text = ""
            backgroundColor = UIColor.clear()
        } else {
            val rgb = getTokenAvatarRgb(tokenId ?: tokenName)
            backgroundColor = UIColor(
                ((rgb shr 16) and 0xff) / 255.0, ((rgb shr 8) and 0xff) / 255.0, (rgb and 0xff) / 255.0, 1.0
            )
            text = getTokenAvatarText(tokenName)
        }
    }
}
