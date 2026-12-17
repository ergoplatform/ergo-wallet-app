package org.ergoplatform.ios.tokens

import org.ergoplatform.ios.ui.*
import org.robovm.apple.coregraphics.CGRect
import org.robovm.apple.uikit.*

class ThumbnailContainer(private val baseSize: Double = 24.0) : UIView(CGRect.Zero()) {
    private val thumbnailPicture = UIImageView(CGRect.Zero()).apply {
        contentMode = UIViewContentMode.ScaleAspectFit
        tintColor = UIColor.systemBackground()
        fixedWidth(baseSize / 2)
        fixedHeight(baseSize / 2)
    }

    init {
        // round badge behind the icon for the kind of NFT
        val backGround = UIView(CGRect.Zero()).apply {
            backgroundColor = UIColor.secondaryLabel()
            layer.cornerRadius = baseSize / 2
            layer.setMasksToBounds(true)
            fixedWidth(baseSize)
            fixedHeight(baseSize)
        }
        addSubview(backGround)
        backGround.edgesToSuperview()
        addSubview(thumbnailPicture)
        thumbnailPicture.centerVertical().centerHorizontallyTo(backGround)
        layoutMargins = UIEdgeInsets(0.0, 0.0, 0.0, DEFAULT_MARGIN)
        isHidden = true
    }

    fun setThumbnail(thumbnailType: Int) {
        val imageName = getTokenThumbnailImageName(thumbnailType)
        thumbnailPicture.image = imageName?.let {
            getIosSystemImage(it, UIImageSymbolScale.Small, 13.0)
        }
        isHidden = imageName == null
    }
}