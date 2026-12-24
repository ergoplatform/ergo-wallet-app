package org.ergoplatform.tokens

import org.ergoplatform.persistance.WalletToken

private val tokenAvatarColors = intArrayOf(
    0x1F5FBF, 0x6B3FB5, 0x0F6B63, 0x9C2F6B,
    0x8A5A00, 0x2F6B2A, 0x3D4A9C, 0x7A3B2E
)

/**
 * @return RGB value (0xRRGGBB) of one of a fixed set of colors, always the same for a given token id.
 *         All colors are dark enough for white text.
 */
fun getTokenAvatarRgb(tokenId: String): Int =
    tokenAvatarColors[(tokenId.hashCode() and 0x7fffffff) % tokenAvatarColors.size]

/**
 * @return text to show in a token's avatar circle: when the name starts with an emoji or another
 *         symbol, that emoji or symbol, otherwise up to two letters or digits of the name
 */
fun getTokenAvatarText(tokenName: String): String {
    val name = tokenName.trim()
    if (name.isEmpty()) return "?"

    val firstCodePoint = name.codePointAt(0)
    // plain punctuation like a leading $ is skipped, see below
    if (firstCodePoint > 0xFF && !Character.isLetterOrDigit(firstCodePoint)) {
        var end = Character.charCount(firstCodePoint)
        // keep what belongs to the emoji: variation selectors, skin tones and joined emojis
        while (end < name.length) {
            val codePoint = name.codePointAt(end)
            val joiner = codePoint == 0x200D
            val modifier = codePoint == 0xFE0F || codePoint in 0x1F3FB..0x1F3FF
            if (!joiner && !modifier) break
            end += Character.charCount(codePoint)
            if (joiner && end < name.length) end += Character.charCount(name.codePointAt(end))
        }
        return name.substring(0, end)
    }

    return name.filter { it.isLetterOrDigit() }.take(2).uppercase().ifEmpty { name.take(1) }
}

/**
 * @return the tokens to show as a row of icons on a wallet card: tokens the app has an icon for
 *         come first, then by name
 */
fun pickTokensForStrip(
    tokens: List<WalletToken>,
    max: Int,
    hasIcon: (WalletToken) -> Boolean
): List<WalletToken> =
    tokens.sortedWith(
        compareByDescending<WalletToken> { hasIcon(it) }.thenBy { it.name?.lowercase() ?: "" }
    ).take(max)

/**
 * Number of token icons a wallet card shows before "+n more tokens"
 */
const val WALLET_CARD_TOKEN_ICONS = 5
