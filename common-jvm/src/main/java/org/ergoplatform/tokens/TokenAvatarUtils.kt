package org.ergoplatform.tokens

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
 * @return up to two characters to show in a token's avatar circle
 */
fun getTokenAvatarText(tokenName: String): String {
    val lettersAndDigits = tokenName.filter { it.isLetterOrDigit() }
    return (if (lettersAndDigits.isEmpty()) "?" else lettersAndDigits.take(2)).uppercase()
}
