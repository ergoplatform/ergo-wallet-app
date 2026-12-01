package org.ergoplatform.names

import org.ergoplatform.isErgoMainNet
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class NameRulesTest {
    private var wasMainNet = isErgoMainNet

    @Before
    fun setUp() {
        wasMainNet = isErgoMainNet
        isErgoMainNet = true
    }

    @After
    fun tearDown() {
        isErgoMainNet = wasMainNet
    }

    private fun cp(vararg codePoints: Int) = String(codePoints, 0, codePoints.size)

    @Test
    fun recognisesErgAndErgoNames() {
        assertTrue(isName("alice.erg"))
        assertTrue(isName("alice.ergo"))
        assertTrue(isName("a.erg"))
        assertTrue(isName("7.ergo"))
        assertTrue(isName("my-name-1.erg"))
        assertTrue(isName("a".repeat(63) + ".erg"))
    }

    @Test
    fun countsAnEmojiAsOneCharacter() {
        assertTrue(isName(cp(0x1F431) + ".erg")) // cat face
        assertTrue(isName("cat-" + cp(0x1F431, 0x1F680) + ".ergo"))
    }

    @Test
    fun onlyRecognisesNamesWithADnsFormOfTheirOwn() {
        assertEquals("5o8h", punycode(listOf(0x1F431))) // xn--5o8h.erg
        assertFalse(isName("xn--5o8h.erg"))
        assertFalse(isName("xn--abc.ergo"))
        assertTrue(isName("xn-abc.erg"))
        assertFalse(isName(cp(0x1F21A) + ".erg")) // maps to "無"
        assertFalse(isName(cp(0x1FFFD) + ".erg")) // unassigned
        assertTrue(isName(cp(0x1F90C) + ".erg")) // in a listed range
        assertFalse(isName(cp(0x1F6D8) + ".erg")) // outside the listed ranges
    }

    @Test
    fun refusesLetterAndDigitForms() {
        // squared letters that read "alice"
        assertFalse(isName(cp(0x1F130, 0x1F13B, 0x1F138, 0x1F132, 0x1F134) + ".erg"))
        for (codePoint in listOf(0x1f100, 0x1f13f, 0x1f140, 0x1f150, 0x1f16f, 0x1f190)) {
            assertFalse(isName(cp(codePoint) + ".erg"))
        }
        assertTrue(isName(cp(0x1F170) + ".erg")) // negative squared A
        assertTrue(isName(cp(0x1F197) + ".erg")) // squared OK
        assertTrue(isName(cp(0x1F1FA, 0x1F1F8) + ".erg")) // US flag
        assertTrue(isName(cp(0x1F191) + ".erg")) // squared CL
    }

    @Test
    fun refusesSymbolsForLegacyComputing() {
        assertFalse(isName(cp(0x1FB00) + ".erg"))
        assertFalse(isName(cp(0x1FBF1) + ".erg")) // segmented digit one
        assertFalse(isName("a" + cp(0x1FBCA) + "b.ergo"))
        assertFalse(isName(cp(0x1FAF8, 0x1FC00) + ".erg")) // U+1FC00 is unassigned
        assertTrue(isName(cp(0x1FAF8) + ".erg")) // just below the range
    }

    @Test
    fun refusesNamesWhoseDnsLabelIsOver63Characters() {
        fun emoji(count: Int) = (0 until count).map { 0x1f300 + it * 37 }

        // the same lengths browsers give (node:url domainToASCII in the Nautilus tests)
        assertEquals(61, "xn--".length + punycode(emoji(26)).length)
        assertTrue(isName(cp(*emoji(26).toIntArray()) + ".erg"))
        assertEquals(64, "xn--".length + punycode(emoji(27)).length)
        assertFalse(isName(cp(*emoji(27).toIntArray()) + ".erg"))
        // repeated emoji compress well, so many of them still fit
        assertTrue(isName(cp(0x1F431).repeat(40) + ".erg"))
        assertFalse(isName(cp(0x1F431).repeat(64) + ".erg"))
    }

    @Test
    fun encodesPunycodeAsRfc3492() {
        // RFC 3492 section 7.1 (B), and labels mixing a-z and emoji (as Python's codec writes them)
        assertEquals(
            "ihqwcrb4cv8a8dqg056pqjye",
            punycode(listOf(0x4ED6, 0x4EEC, 0x4E3A, 0x4EC0, 0x4E48, 0x4E0D, 0x8BF4, 0x4E2D, 0x6587))
        )
        assertEquals("cat--te63c", punycode("cat-".map { it.code } + 0x1F431))
        assertEquals("ls8h", punycode(listOf(0x1F4A9)))
    }

    @Test
    fun trimsLowercasesAndDropsVariationSelectors() {
        assertTrue(isName("  Alice.ERG "))
        assertEquals("alice.erg", normalizeName("  Alice.ERG "))
        assertEquals(cp(0x1F431) + ".erg", normalizeName(cp(0x1F431) + "️.erg"))
        assertEquals(cp(0x1F431) + ".erg", normalizeName(cp(0x1F431) + "︎.erg"))
        assertTrue(isName(cp(0x1F431) + "️.erg"))
    }

    @Test
    fun doesNotTreatOtherInputAsAName() {
        assertFalse(isName("9gvDVNy1XvDeFoi4ZHn5v6u3tFRECMXGKbwuHbijJu6Z2hLQTQz"))
        assertFalse(isName(""))
        assertFalse(isName(null))
        assertFalse(isName("alice"))
        assertFalse(isName(".erg"))
        assertFalse(isName("a".repeat(64) + ".erg"))
        assertFalse(isName("-alice.erg"))
        assertFalse(isName("alice-.erg"))
        assertFalse(isName("sub.alice.erg"))
        assertFalse(isName("alice.eth"))
        assertFalse(isName("al ice.erg"))
        assertFalse(isName("al_ice.erg"))
    }

    @Test
    fun refusesUnicodeOtherThanEmoji() {
        assertFalse(isName("аlice.erg")) // Cyrillic "а"
        assertFalse(isName("café.erg")) // accented "é"
        assertFalse(isName("❤.erg")) // heavy black heart, below the emoji range
        assertFalse(isName(cp(0x1F469, 0x200D, 0x1F4BB) + ".erg")) // joined emoji
        assertFalse(isName(cp(0x20000) + ".erg")) // above the emoji range
    }

    @Test
    fun namesAreMainnetOnly() {
        isErgoMainNet = false
        assertFalse(isName("alice.erg"))
    }
}
