package org.ergoplatform.ios.tokens

import org.ergoplatform.ios.ui.appFont
import org.ergoplatform.ios.ui.fixedHeight
import org.ergoplatform.ios.ui.fixedWidth
import org.ergoplatform.tokens.getTokenAvatarRgb
import org.ergoplatform.tokens.getTokenAvatarText
import org.robovm.apple.coregraphics.CGRect
import org.robovm.apple.uikit.NSTextAlignment
import org.robovm.apple.uikit.UIColor
import org.robovm.apple.uikit.UILabel

/**
 * Colored circle with a token's initials
 */
class TokenAvatarLabel(size: Double) : UILabel(CGRect.Zero()) {
    init {
        textColor = UIColor.white()
        font = appFont(size * 0.38, true)
        textAlignment = NSTextAlignment.Center
        numberOfLines = 1
        layer.cornerRadius = size / 2
        layer.setMasksToBounds(true)
        fixedWidth(size).fixedHeight(size)
    }

    fun bind(tokenId: String?, tokenName: String) {
        val rgb = getTokenAvatarRgb(tokenId ?: tokenName)
        backgroundColor = UIColor(
            ((rgb shr 16) and 0xff) / 255.0, ((rgb shr 8) and 0xff) / 255.0, (rgb and 0xff) / 255.0, 1.0
        )
        text = getTokenAvatarText(tokenName)
    }
}
