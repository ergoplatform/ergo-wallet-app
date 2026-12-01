package org.ergoplatform.uilogic.transactions

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.ergoplatform.ApiServiceManager
import org.ergoplatform.ErgoAmount
import org.ergoplatform.TestPreferencesProvider
import org.ergoplatform.TestStringProvider
import org.ergoplatform.appkit.Parameters
import org.ergoplatform.isErgoMainNet
import org.ergoplatform.names.NameLookupException
import org.ergoplatform.names.NameResolution
import org.ergoplatform.names.NameResolver
import org.ergoplatform.transactions.MessageSeverity
import org.ergoplatform.transactions.TransactionInfo
import org.ergoplatform.transactions.TransactionResult
import org.ergoplatform.uilogic.*
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.mockito.kotlin.doReturn
import org.mockito.kotlin.mock
import kotlin.coroutines.EmptyCoroutineContext

class SendFundsUiLogicTest {
    private var wasMainNet = isErgoMainNet
    private val texts = TestStringProvider()

    /** Answers like the name service would after checking the chain; tests change it. */
    private var nameAnswer: (String) -> NameResolution = { resolved(it, ADDRESS_A) }
    private val nameResolver = object : NameResolver {
        override suspend fun resolve(input: String): NameResolution = nameAnswer(input)
    }

    @Before
    fun setUp() {
        wasMainNet = isErgoMainNet
        isErgoMainNet = true
    }

    @After
    fun tearDown() {
        isErgoMainNet = wasMainNet
    }

    @Test
    fun paysANameOnlyOnceItResolved() {
        runBlocking {
            val uiLogic = buildUiLogicWithWallet()
            uiLogic.setAmountToSendErg(ErgoAmount(Parameters.MinChangeValue))
            val preferences = TestPreferencesProvider()

            uiLogic.receiverAddress = NAME
            // still waiting for the lookup
            assertTrue(uiLogic.checkCanMakePayment(preferences).receiverError)
            assertEquals(STRING_ERROR_NAME_CHECKING, uiLogic.getReceiverErrorMessage(texts))
            assertEquals(STRING_LABEL_NAME_CHECKING, uiLogic.getReceiverNameHint(texts)?.first)

            waitForLookup()
            assertTrue(uiLogic.checkCanMakePayment(preferences).canPay)
            assertEquals(
                Pair(STRING_LABEL_NAME_RESOLVES_TO, MessageSeverity.NONE),
                uiLogic.getReceiverNameHint(texts)
            )

            // an address again
            uiLogic.receiverAddress = ADDRESS_B
            assertNull(uiLogic.receiverName)
            assertNull(uiLogic.getReceiverNameHint(texts))
            assertTrue(uiLogic.checkCanMakePayment(preferences).canPay)
        }
    }

    @Test
    fun saysWhyANameCantBePaid() {
        runBlocking {
            val uiLogic = buildUiLogicWithWallet()
            uiLogic.setAmountToSendErg(ErgoAmount(Parameters.MinChangeValue))

            nameAnswer = { NameResolution.Unresolved(it, NameResolution.Status.NOT_REGISTERED) }
            uiLogic.receiverAddress = NAME
            waitForLookup()
            assertTrue(uiLogic.checkCanMakePayment(TestPreferencesProvider()).receiverError)
            assertEquals(STRING_ERROR_NAME_NOT_REGISTERED, uiLogic.getReceiverErrorMessage(texts))
            assertEquals(
                Pair(STRING_ERROR_NAME_NOT_REGISTERED, MessageSeverity.ERROR),
                uiLogic.getReceiverNameHint(texts)
            )

            nameAnswer = { throw NameLookupException(NameLookupException.Reason.UNVERIFIED, "") }
            uiLogic.receiverAddress = "other.erg"
            waitForLookup()
            assertEquals(STRING_ERROR_NAME_UNVERIFIED, uiLogic.getReceiverErrorMessage(texts))
        }
    }

    @Test
    fun looksAFailedNameUpAgainOnSend() {
        runBlocking {
            val uiLogic = buildUiLogicWithWallet()
            uiLogic.setAmountToSendErg(ErgoAmount(Parameters.MinChangeValue))
            val preferences = TestPreferencesProvider()

            nameAnswer = { throw NameLookupException(NameLookupException.Reason.UNAVAILABLE, "") }
            uiLogic.receiverAddress = NAME
            waitForLookup()
            assertEquals(STRING_ERROR_NAME_UNAVAILABLE, uiLogic.getReceiverErrorMessage(texts))

            // back online: the first Send looks the name up again, the next one can pay
            nameAnswer = { resolved(it, ADDRESS_A) }
            assertTrue(uiLogic.checkCanMakePayment(preferences).receiverError)
            assertEquals(STRING_ERROR_NAME_CHECKING, uiLogic.getReceiverErrorMessage(texts))
            waitForLookup()
            assertTrue(uiLogic.checkCanMakePayment(preferences).canPay)
        }
    }

    @Test
    fun warnsWhenANameExpiresSoon() {
        runBlocking {
            val uiLogic = buildUiLogicWithWallet()
            nameAnswer = { NameResolution.Resolved(it, ADDRESS_A, HEIGHT + 100L, HEIGHT) }
            uiLogic.receiverAddress = NAME
            waitForLookup()
            assertEquals(MessageSeverity.WARNING, uiLogic.getReceiverNameHint(texts)?.second)
        }
    }

    @Test
    fun stopsWhenTheAddressChangedSinceItWasShown() {
        runBlocking {
            val uiLogic = buildUiLogicWithWallet()
            uiLogic.receiverAddress = NAME
            waitForLookup()

            // the name was transferred after the user saw address A
            nameAnswer = { resolved(it, ADDRESS_B) }
            try {
                uiLogic.resolveReceiverName(texts)
                fail("Paid an address the user didn't see")
            } catch (e: SendFundsUiLogic.ReceiverNameException) {
                assertEquals(STRING_ERROR_NAME_ADDRESS_CHANGED, e.message)
            }

            // address B is shown now, so sending again pays it
            assertEquals(ADDRESS_B, uiLogic.receiverName?.lookup?.resolved?.address)
            assertEquals(ADDRESS_B, uiLogic.resolveReceiverName(texts)?.address)
        }
    }

    @Test
    fun stopsWhenTheAddressChangedBetweenReviewAndSigning() {
        runBlocking {
            val uiLogic = buildUiLogicWithWallet()
            uiLogic.receiverAddress = NAME
            waitForLookup()

            // the transaction for review pays address A
            assertEquals(ADDRESS_A, uiLogic.resolveReceiverName(texts)?.address)
            assertNull(uiLogic.checkBeforeSending(texts))

            // the name was transferred while the review was open
            nameAnswer = { resolved(it, ADDRESS_B) }
            assertEquals(STRING_ERROR_NAME_CHANGED_BEFORE_SIGNING, uiLogic.checkBeforeSending(texts))

            nameAnswer = { NameResolution.Unresolved(it, NameResolution.Status.EXPIRED) }
            assertEquals(STRING_ERROR_NAME_CHANGED_BEFORE_SIGNING, uiLogic.checkBeforeSending(texts))

            nameAnswer = { throw NameLookupException(NameLookupException.Reason.UNAVAILABLE, "") }
            assertEquals(STRING_ERROR_NAME_UNAVAILABLE, uiLogic.checkBeforeSending(texts))
        }
    }

    @Test
    fun checksNothingMoreForAnAddress() {
        runBlocking {
            val uiLogic = buildUiLogicWithWallet()
            nameAnswer = { fail("Looked up an address"); throw IllegalStateException() }
            uiLogic.receiverAddress = ADDRESS_A
            assertNull(uiLogic.resolveReceiverName(texts))
            assertNull(uiLogic.checkBeforeSending(texts))
        }
    }

    @Test
    fun opensWithANodeUrlThatIsNotValid() {
        runBlocking {
            // Connection settings take a node URL without a scheme; nothing here is reachable
            val apiServiceManager = ApiServiceManager(
                mock(), "127.0.0.1:9053", false, mock(), "http://127.0.0.1:9/api"
            )
            val uiLogic = TestSendFundsUiLogic()
            uiLogic.initWallet(
                TestUiWallet.getSingleWalletSingleAddressDbProvider(1), apiServiceManager, 1, 0, null
            )
            delay(100)
            uiLogic.setAmountToSendErg(ErgoAmount(Parameters.MinChangeValue))

            uiLogic.receiverAddress = ADDRESS_A
            assertTrue(uiLogic.checkCanMakePayment(TestPreferencesProvider()).canPay)

            uiLogic.receiverAddress = NAME
            waitForLookup()
            assertEquals(STRING_ERROR_NAME_UNAVAILABLE, uiLogic.getReceiverErrorMessage(texts))
        }
    }

    private suspend fun waitForLookup() = delay(600)

    private fun resolved(name: String, address: String) =
        NameResolution.Resolved(name, address, HEIGHT + 100_000L, HEIGHT)

    @Test
    fun checkCanMakePayment() {
        runBlocking {
            val uiLogic = buildUiLogicWithWallet()
            val preferences = TestPreferencesProvider()

            var checkResponse = uiLogic.checkCanMakePayment(preferences)
            assertFalse(checkResponse.canPay)
            assertTrue(checkResponse.receiverError)
            assertTrue(checkResponse.amountError)
            assertFalse(checkResponse.tokenError)

            uiLogic.newTokenChosen(TestUiWallet.token.tokenId!!)

            // when a token is chosen there's no amount error any more
            checkResponse = uiLogic.checkCanMakePayment(preferences)
            assertFalse(checkResponse.amountError)
            assertTrue(checkResponse.tokenError)

            // only if we've set an amount that is not possible
            uiLogic.setAmountToSendErg(ErgoAmount(Parameters.MinChangeValue - 1))
            checkResponse = uiLogic.checkCanMakePayment(preferences)
            assertTrue(checkResponse.amountError)
        }
    }

    @Test
    fun testTokenAmounts() {
        runBlocking {
            val uiLogic = buildUiLogicWithWallet()
            val token = TestUiWallet.token
            val singularToken = TestUiWallet.singularToken

            uiLogic.newTokenChosen(token.tokenId!!)
            uiLogic.newTokenChosen(singularToken.tokenId!!)

            assertEquals(2, uiLogic.tokensChosen.size)
            assertEquals(1L, uiLogic.tokensChosen.get(singularToken.tokenId)?.value)
            assertEquals(0L, uiLogic.tokensChosen.get(token.tokenId)?.value)

            val uiLogic2 = buildUiLogicWithWallet()
            val qrHash = HashMap<String, String>()
            qrHash.put(singularToken.tokenId!!, "")
            qrHash.put(token.tokenId!!, "")
            uiLogic2.addTokensFromPaymentRequest(qrHash)
            assertEquals(1L, uiLogic2.tokensChosen.get(singularToken.tokenId)?.value)
            assertEquals(0L, uiLogic2.tokensChosen.get(token.tokenId)?.value)
            val uiLogic3 = buildUiLogicWithWallet()
            qrHash.clear()
            qrHash.put(singularToken.tokenId!!, "2")
            qrHash.put(token.tokenId!!, "2")
            uiLogic3.addTokensFromPaymentRequest(qrHash)
            assertEquals(2L, uiLogic3.tokensChosen.get(singularToken.tokenId)?.value)
            assertEquals(2L, uiLogic3.tokensChosen.get(token.tokenId)?.value)
        }
    }

    private suspend fun buildUiLogicWithWallet(): TestSendFundsUiLogic {
        val uiLogic = TestSendFundsUiLogic()

        val walletId = 1
        val apiServiceManager = mock<ApiServiceManager> { on { nameResolver } doReturn nameResolver }
        uiLogic.initWallet(TestUiWallet.getSingleWalletSingleAddressDbProvider(walletId), apiServiceManager, walletId, 0, null)

        delay(100)
        return uiLogic
    }

    class TestSendFundsUiLogic : SendFundsUiLogic() {

        override val coroutineScope: CoroutineScope
            get() = CoroutineScope(EmptyCoroutineContext)

        override fun notifyWalletStateLoaded() {

        }

        override fun notifyDerivedAddressChanged() {

        }

        override fun notifyReceiverNameChanged() {

        }

        override fun notifyTokensChosenChanged() {

        }

        override fun onNotifySuggestedFees() {

        }

        override fun notifyAmountsChanged() {

        }

        override fun notifyBalanceChanged() {

        }

        override fun notifyUiLocked(locked: Boolean) {

        }

        override fun notifyHasTxId(txId: String) {

        }

        override fun notifyHasErgoTxResult(txResult: TransactionResult) {

        }

        override fun notifyHasSigningPromptData(signingPrompt: String) {

        }

        override fun notifyHasPreparedTx(preparedTx: TransactionInfo) {

        }

        override fun showErrorMessage(message: String) {

        }

    }

    private companion object {
        const val NAME = "aco.erg"
        const val ADDRESS_A = "9hpu8DGHQSE4Myea9DkimHpWBvBu8AMwLBSuNcuS4HNBE2TAQno"
        const val ADDRESS_B = "9gvDVNy1XvDeFoi4ZHn5v6u3tFRECMXGKbwuHbijJu6Z2hLQTQz"
        const val HEIGHT = 1_928_882
    }
}
