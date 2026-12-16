package org.ergoplatform.android.tokens

import android.content.res.ColorStateList
import android.view.LayoutInflater
import android.view.View
import android.widget.LinearLayout
import org.ergoplatform.TokenAmount
import org.ergoplatform.android.R
import org.ergoplatform.android.databinding.EntryWalletTokenBinding
import org.ergoplatform.android.databinding.EntryWalletTokenDetailsBinding
import org.ergoplatform.android.databinding.FragmentChooseTokenDialogItemBinding
import org.ergoplatform.android.ui.AndroidStringProvider
import org.ergoplatform.android.ui.setTextAndVisibility
import org.ergoplatform.persistance.WalletToken
import org.ergoplatform.uilogic.StringProvider
import org.ergoplatform.uilogic.tokens.TokenEntryViewUiLogic

fun inflateAndBindTokenView(
    walletToken: WalletToken,
    linearLayout: LinearLayout,
    layoutInflater: LayoutInflater
) {
    val itemBinding =
        EntryWalletTokenBinding.inflate(
            layoutInflater,
            linearLayout,
            true
        )

    itemBinding.labelTokenName.text =
        walletToken.name ?: layoutInflater.context.getString(R.string.label_unnamed_token)
    itemBinding.labelTokenVal.text =
        TokenAmount(
            walletToken.amount ?: 0,
            walletToken.decimals,
        ).toStringPrettified()
    itemBinding.root.background = null // no selectable item background

    val displayName = itemBinding.labelTokenName.text.toString()
    itemBinding.tokenAvatar.text = getTokenAvatarText(displayName)
    itemBinding.tokenAvatar.backgroundTintList =
        ColorStateList.valueOf(getTokenAvatarColor(walletToken.tokenId ?: displayName))
    itemBinding.tokenAvatar.visibility = View.VISIBLE
}

private val tokenAvatarColors = intArrayOf(
    0xFF1F5FBF.toInt(), 0xFF6B3FB5.toInt(), 0xFF0F6B63.toInt(), 0xFF9C2F6B.toInt(),
    0xFF8A5A00.toInt(), 0xFF2F6B2A.toInt(), 0xFF3D4A9C.toInt(), 0xFF7A3B2E.toInt()
)

/**
 * @return one of a fixed set of colors, always the same for a given token id.
 *         All colors are dark enough for white text.
 */
fun getTokenAvatarColor(tokenId: String): Int =
    tokenAvatarColors[(tokenId.hashCode() and 0x7fffffff) % tokenAvatarColors.size]

/**
 * @return up to two characters to show in a token's avatar circle
 */
fun getTokenAvatarText(tokenName: String): String {
    val lettersAndDigits = tokenName.filter { it.isLetterOrDigit() }
    return (if (lettersAndDigits.isEmpty()) "?" else lettersAndDigits.take(2)).uppercase()
}

class WalletDetailsTokenEntryView(
    val binding: EntryWalletTokenDetailsBinding,
    walletToken: WalletToken
) : TokenEntryViewUiLogic(walletToken, noIdWhenPriceAvail = true) {
    override val texts: StringProvider
        get() = AndroidStringProvider(binding.root.context)

    override fun setDisplayedTokenName(tokenName: String) {
        binding.labelTokenName.text = tokenName
    }

    override fun setGenuineFlag(genuineFlag: Int) {
        binding.labelTokenName.setCompoundDrawablesRelativeWithIntrinsicBounds(
            0,
            0,
            getGenuineDrawableId(genuineFlag),
            0
        )
    }

    override fun setDisplayedTokenId(tokenId: String?) {
        binding.labelTokenId.setTextAndVisibility(tokenId)
    }

    override fun setDisplayedBalance(value: String?) {
        binding.labelTokenVal.setTextAndVisibility(value)
    }

    override fun setDisplayedPrice(price: String?) {
        binding.labelBalanceValue.setTextAndVisibility(price)
    }

    override fun setThumbnail(thumbnailType: Int) {
        val thumbnail = getThumbnailDrawableId(thumbnailType)
        binding.layoutThumbnail.visibility = if (thumbnail != 0) View.VISIBLE else View.GONE
        binding.imgThumbnail.setImageResource(thumbnail)
    }
}

class ChooseTokenEntryView(
    val binding: FragmentChooseTokenDialogItemBinding,
    walletToken: WalletToken
) : TokenEntryViewUiLogic(walletToken, noIdWhenPriceAvail = false) {
    override val texts: StringProvider
        get() = AndroidStringProvider(binding.root.context)

    override fun setDisplayedTokenName(tokenName: String) {
        binding.labelTokenName.text = tokenName
    }

    override fun setDisplayedTokenId(tokenId: String?) {
        binding.labelTokenId.setTextAndVisibility(tokenId)
    }

    override fun setDisplayedBalance(value: String?) {
        // not done here
    }

    override fun setDisplayedPrice(price: String?) {
        // not done here
    }

    override fun setGenuineFlag(genuineFlag: Int) {
        binding.labelTokenName.setCompoundDrawablesRelativeWithIntrinsicBounds(
            0,
            0,
            getGenuineDrawableId(genuineFlag),
            0
        )
    }

    override fun setThumbnail(thumbnailType: Int) {
        val thumbnail = getThumbnailDrawableId(thumbnailType)
        binding.layoutThumbnail.visibility = if (thumbnail != 0) View.VISIBLE else View.GONE
        binding.imgThumbnail.setImageResource(thumbnail)
    }
}