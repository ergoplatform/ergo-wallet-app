package org.ergoplatform

import java.math.BigDecimal
import java.math.RoundingMode

const val nanoPowerOfTen = 9
const val ergoCurrencyText = "ERG"

class ErgoAmount(val nanoErgs: Long) {

    companion object {
        val ZERO = ErgoAmount(0)
    }

    constructor(bigDecimal: BigDecimal) :
            this(
                bigDecimal.setScale(nanoPowerOfTen, RoundingMode.HALF_UP)
                    .movePointRight(nanoPowerOfTen).longValueExact()
            )

    constructor(ergString: String) : this(
        if (ergString.isBlank()) 0 else ergString.toBigDecimal()
            .movePointRight(nanoPowerOfTen).longValueExact()
    )

    override fun toString(): String {
        return toBigDecimal().toPlainString()
    }

    /**
     * converts the amount to a string rounded to given number of decimals places
     */
    fun toStringRoundToDecimals(numDecimals: Int = 4): String {
        return toBigDecimal()
            .setScale(numDecimals, RoundingMode.HALF_UP)
            .toPlainString()
    }

    fun toBigDecimal() = nanoErgs.toBigDecimal().movePointLeft(nanoPowerOfTen)

    /**
     * Amount with thousands separators and two to four decimals, for large displays.
     * Decimals beyond the fourth are cut off, not rounded up.
     */
    fun toStringGrouped(): String =
        java.text.DecimalFormat("#,##0.00##").apply {
            roundingMode = java.math.RoundingMode.DOWN
        }.format(toBigDecimal())

    fun toStringTrimTrailingZeros(): String {
        return toString().trimEnd('0').trimEnd('.')
    }

    /**
     * @return double amount, only for representation purposes because double has floating point issues
     */
    fun toDouble(): Double {
        val microErgs = nanoErgs / (1000L * 100L)
        val ergs = microErgs.toDouble() / 10000.0
        return ergs
    }

    operator fun plus(other: ErgoAmount): ErgoAmount {
        return ErgoAmount(java7.compat.Math.addExact(this.nanoErgs, other.nanoErgs))
    }

    operator fun minus(other: ErgoAmount): ErgoAmount {
        return ErgoAmount(java7.compat.Math.subtractExact(this.nanoErgs, other.nanoErgs))
    }

    fun isZero(): Boolean {
        return nanoErgs == 0L
    }
}

fun String.toErgoAmount(): ErgoAmount? {
    try {
        return ErgoAmount(this)
    } catch (t: Throwable) {
        return null
    }
}