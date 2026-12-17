package org.ergoplatform.ios.transactions

import com.badlogic.gdx.utils.I18NBundle
import org.ergoplatform.ios.tokens.TokenEntryView
import org.ergoplatform.ios.ui.*
import org.ergoplatform.persistance.TX_STATE_SUBMITTED
import org.ergoplatform.persistance.TX_STATE_WAITING
import org.ergoplatform.uilogic.STRING_LABEL_ERG_AMOUNT
import org.ergoplatform.uilogic.transactions.AddressTransactionWithTokens
import org.ergoplatform.uilogic.transactions.getTransactionStateString
import org.ergoplatform.utils.millisecondsToLocalTime
import org.robovm.apple.coregraphics.CGRect
import org.robovm.apple.uikit.*

class AddressTransactionEntryView : UIView(CGRect.Zero()) {
    private val stateLabel = Body1BoldLabel().apply {
        textColor = uiColorErgoText
        numberOfLines = 1
    }
    // arrow down for incoming, arrow up for outgoing
    private val directionImage = UIImageView().apply {
        contentMode = UIViewContentMode.Center
        tintColor = UIColor.label()
    }
    private val dateLabel = Body1Label().apply {
        numberOfLines = 1
        textAlignment = NSTextAlignment.Right
    }
    private val labelErgAmount = Body1BoldLabel().apply {
        numberOfLines = 1
    }
    private val labelPurpose = Body1Label().apply {
        numberOfLines = 3
    }
    private val tokensList = UIStackView().apply {
        axis = UILayoutConstraintAxis.Vertical
    }

    init {
        addSubview(labelErgAmount)
        addSubview(labelPurpose)
        addSubview(tokensList)
        addSubview(stateLabel)
        addSubview(dateLabel)
        addSubview(directionImage)
        directionImage.topToSuperview().leftToSuperview().fixedWidth(22.0).fixedHeight(22.0)
        stateLabel.apply {
            layer.cornerRadius = 8.0
            layer.setMasksToBounds(true)
        }
        stateLabel.topToSuperview().leftToRightOf(directionImage, inset = DEFAULT_MARGIN).enforceKeepIntrinsicWidth()
        dateLabel.topToSuperview().rightToSuperview().leftToRightOf(stateLabel, inset = DEFAULT_MARGIN * 2)
        labelErgAmount.topToBottomOf(stateLabel, DEFAULT_MARGIN).leftToSuperview(inset = DEFAULT_MARGIN * 2)
            .enforceKeepIntrinsicWidth()
        labelPurpose.topToTopOf(labelErgAmount).leftToRightOf(labelErgAmount, inset = DEFAULT_MARGIN * 2)
            .rightToSuperview(inset = DEFAULT_MARGIN * 2)
        tokensList.topToBottomOf(labelPurpose, DEFAULT_MARGIN / 2).widthMatchesSuperview(inset = DEFAULT_MARGIN * 2)
            .bottomToSuperview()
    }

    fun bind(txInfo: AddressTransactionWithTokens, tokenClickListener: ((String) -> Unit), texts: I18NBundle) {
        val txHeader = txInfo.addressTransaction
        labelErgAmount.text = texts.format(
            STRING_LABEL_ERG_AMOUNT,
            txHeader.ergAmount.toStringTrimTrailingZeros()
        )
        labelPurpose.text = (txHeader.message ?: "").ifBlank { " " } // use at least a space to ensure height > 0
        dateLabel.text = if (txHeader.timestamp > 0) millisecondsToLocalTime(txHeader.timestamp) else ""
        directionImage.image = getIosSystemImage(
            if (txHeader.ergAmount.nanoErgs < 0) "arrow.up.right" else "arrow.down.left",
            UIImageSymbolScale.Small, 16.0
        )
        // transactions that are not confirmed yet show their state on a tinted background
        val pending = txHeader.state == TX_STATE_SUBMITTED || txHeader.state == TX_STATE_WAITING
        val stateText = txHeader.getTransactionStateString(IosStringProvider(texts))
        stateLabel.text = if (pending) " $stateText " else stateText
        stateLabel.backgroundColor = if (pending) uiColorErgo.addAlpha(0.18) else UIColor.clear()

        tokensList.apply {
            clearArrangedSubviews()

            txInfo.tokens.forEach { token ->
                addArrangedSubview(TokenEntryView().apply {
                    bindWalletToken(
                        token.name.ifBlank { token.tokenId },
                        token.tokenAmount.toStringUsFormatted()
                    )
                    addGestureRecognizer(UITapGestureRecognizer { tokenClickListener(token.tokenId) })
                })
            }
        }
    }
}