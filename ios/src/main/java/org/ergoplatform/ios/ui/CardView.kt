package org.ergoplatform.ios.ui

import org.robovm.apple.coregraphics.CGColor
import org.robovm.apple.coregraphics.CGRect
import org.robovm.apple.uikit.UIColor
import org.robovm.apple.uikit.UIView

/**
 * Space between the rounded border of a card and its content. Without it, content in the
 * corners is cut off by the rounding and text touches the border.
 */
const val CARD_PADDING = 8.0

/**
 * Space a card keeps free above and below itself, so the borders of cards that follow each
 * other in a list do not touch.
 */
const val CARD_SPACING = 5.0

open class CardView : UIView(CGRect.Zero()) {
    // rounded background with the border, the content lies on top of it
    private val backgroundView = UIView(CGRect.Zero())
    val contentView = UIView(CGRect.Zero())
    val defaultBorderColor: CGColor = uiColorOutline.cgColor

    init {
        backgroundView.apply {
            this.layer.setMasksToBounds(true)
            this.layer.cornerRadius = 16.0
            this.backgroundColor = UIColor.secondarySystemBackground()
            this.layer.borderWidth = 1.0
            this.layer.borderColor = defaultBorderColor
            this.isUserInteractionEnabled = false
        }
        contentView.layer.setMasksToBounds(true)

        this.setClipsToBounds(false)

        this.addSubview(backgroundView)
        this.addSubview(contentView)
        backgroundView.widthMatchesSuperview().superViewWrapsHeight(constant = CARD_SPACING)
        contentView.widthMatchesSuperview(inset = CARD_PADDING)
            .superViewWrapsHeight(constant = CARD_SPACING + CARD_PADDING)
    }

    var cardBorderColor: CGColor?
        get() = backgroundView.layer.borderColor
        set(value) {
            backgroundView.layer.borderColor = value
        }
}
