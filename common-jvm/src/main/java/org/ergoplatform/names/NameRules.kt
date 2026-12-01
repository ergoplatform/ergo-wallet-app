package org.ergoplatform.names

import org.ergoplatform.isErgoMainNet

/*
 * Mew Names (`alice.erg`, `alice.ergo`), https://names.mewfinance.com. This file holds the rule
 * for what counts as a name, the same as Registrar V6 and the Mew Names site use.
 */

private const val MAX_LABEL_LENGTH = 63
private const val MAX_DNS_LABEL_LENGTH = 63
private const val DNS_PREFIX = "xn--"
private val NAME_SUFFIXES = listOf(".erg", ".ergo")
private val VARIATION_SELECTORS = Regex("[︎️]")

/**
 * Emoji Registrar V6 allows: U+1F000 to U+1FFFF, except U+1F100 to U+1F16F and U+1F190 (digits
 * with stops, parenthesized, circled and squared letters, which NFKC maps to letters or digits)
 * and U+1FB00 to U+1FBFF (Symbols for Legacy Computing, whose segmented digits look like 0-9).
 */
private val NAME_EMOJI = listOf(
    0x1f000..0x1f0ff, 0x1f170..0x1f18f, 0x1f191..0x1faff, 0x1fc00..0x1ffff
)

/**
 * Emoji whose DNS form (UTS #46, as in browsers) maps back to the same emoji, as Mew Names lists
 * them. The rest of U+1F000-U+1FFFF is unassigned, not valid in DNS, maps to other text (U+1F21A
 * to "無"), so it would share a web address with another name, or is not a valid V6 character.
 */
private val WEB_EMOJI = listOf(
    0x1f000..0x1f02b, 0x1f030..0x1f093, 0x1f0a0..0x1f0ae, 0x1f0b1..0x1f0bf,
    0x1f0c1..0x1f0cf, 0x1f0d1..0x1f0f5, 0x1f170..0x1f18f, 0x1f191..0x1f1ad,
    0x1f1e6..0x1f1ff, 0x1f260..0x1f265, 0x1f300..0x1f6d7, 0x1f6dc..0x1f6ec,
    0x1f6f0..0x1f6fc, 0x1f700..0x1f776, 0x1f77b..0x1f7d9, 0x1f7e0..0x1f7eb,
    0x1f7f0..0x1f7f0, 0x1f800..0x1f80b, 0x1f810..0x1f847, 0x1f850..0x1f859,
    0x1f860..0x1f887, 0x1f890..0x1f8ad, 0x1f8b0..0x1f8b1, 0x1f900..0x1fa53,
    0x1fa60..0x1fa6d, 0x1fa70..0x1fa7c, 0x1fa80..0x1fa88, 0x1fa90..0x1fabd,
    0x1fabf..0x1fac5, 0x1face..0x1fadb, 0x1fae0..0x1fae8, 0x1faf0..0x1faf8
)

/**
 * Trimmed and lowercased, without emoji variation selectors (U+FE0E, U+FE0F): keyboards add them
 * to some emoji, and the name is the same without them.
 */
fun normalizeName(value: String): String =
    value.trim().lowercase().replace(VARIATION_SELECTORS, "")

/**
 * Whether the input is meant as a name rather than an address: 1 to 63 characters, counted in
 * code points, of a-z, 0-9, inner hyphens and the emoji Registrar V6 allows, then `.erg` or
 * `.ergo`. No other Unicode, so letters from other scripts that look like a-z can't occur.
 *
 * Names are mainnet only, and only names with a DNS form of their own are used: not a label that
 * is already a DNS form (`xn--`), not emoji that map to other text, and not one whose DNS label is
 * over 63 characters. Other names can exist on chain, but Mew Names doesn't sell them, and the
 * same web address would stand for two names.
 */
fun isName(value: String?): Boolean {
    if (!isErgoMainNet || value.isNullOrEmpty()) return false

    val label = nameLabel(normalizeName(value)) ?: return false
    if (label.startsWith(DNS_PREFIX)) return false

    val codePoints = label.toCodePoints()
    val emoji = codePoints.filter { it >= 0x80 }
    if (emoji.isEmpty()) return true
    if (!emoji.all { codePoint -> WEB_EMOJI.any { codePoint in it } }) return false

    return DNS_PREFIX.length + punycode(codePoints).length <= MAX_DNS_LABEL_LENGTH
}

/** The part before `.erg` or `.ergo` if it follows the Registrar V6 rule, otherwise null. */
private fun nameLabel(normalized: String): String? {
    val suffix = NAME_SUFFIXES.firstOrNull { normalized.endsWith(it) } ?: return null
    val label = normalized.dropLast(suffix.length)
    val codePoints = label.toCodePoints()

    if (codePoints.size !in 1..MAX_LABEL_LENGTH) return null
    if (label.startsWith("-") || label.endsWith("-")) return null
    if (!codePoints.all(::isLabelCharacter)) return null

    return label
}

private fun isLabelCharacter(codePoint: Int): Boolean =
    codePoint in 'a'.code..'z'.code || codePoint in '0'.code..'9'.code ||
            codePoint == '-'.code || NAME_EMOJI.any { codePoint in it }

private fun String.toCodePoints(): List<Int> {
    val codePoints = ArrayList<Int>(length)
    var i = 0
    while (i < length) {
        val codePoint = codePointAt(i)
        codePoints.add(codePoint)
        i += Character.charCount(codePoint)
    }
    return codePoints
}

/**
 * Punycode (RFC 3492) of a label, the part of its DNS form after `xn--`. Labels are short and
 * their code points below U+20000, so the counters can't overflow.
 */
internal fun punycode(codePoints: List<Int>): String {
    val base = 36
    val tMin = 1
    val tMax = 26
    val output = StringBuilder()

    fun digit(d: Int): Char = if (d < 26) 'a' + d else '0' + (d - 26)

    fun adapt(delta: Int, numPoints: Int, firstTime: Boolean): Int {
        var d = if (firstTime) delta / 700 else delta / 2
        d += d / numPoints
        var k = 0
        while (d > ((base - tMin) * tMax) / 2) {
            d /= base - tMin
            k += base
        }
        return k + (base - tMin + 1) * d / (d + 38)
    }

    codePoints.filter { it < 0x80 }.forEach { output.append(it.toChar()) }
    val basicCount = output.length
    var handled = basicCount
    if (basicCount > 0) output.append('-')

    var n = 0x80
    var delta = 0
    var bias = 72
    while (handled < codePoints.size) {
        val m = codePoints.filter { it >= n }.minOrNull()!!
        delta += (m - n) * (handled + 1)
        n = m
        for (codePoint in codePoints) {
            if (codePoint < n) delta++
            if (codePoint == n) {
                var q = delta
                var k = base
                while (true) {
                    val t = if (k <= bias) tMin else if (k >= bias + tMax) tMax else k - bias
                    if (q < t) break
                    output.append(digit(t + (q - t) % (base - t)))
                    q = (q - t) / (base - t)
                    k += base
                }
                output.append(digit(q))
                bias = adapt(delta, handled + 1, handled == basicCount)
                delta = 0
                handled++
            }
        }
        delta++
        n++
    }
    return output.toString()
}
