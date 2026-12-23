package org.ergoplatform.uilogic.ergoauth

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.runBlocking
import org.ergoplatform.SigningSecrets
import org.ergoplatform.TestStringProvider
import org.ergoplatform.appkit.Address
import org.ergoplatform.appkit.SigmaProp
import org.ergoplatform.ergoauth.ErgoAuthRequest
import org.ergoplatform.getPublicErgoAddressFromMnemonic
import org.ergoplatform.persistance.WalletAddress
import org.ergoplatform.persistance.WalletConfig
import org.ergoplatform.transactions.QR_DATA_LENGTH_LIMIT
import org.ergoplatform.transactions.ergoAuthRequestToQrChunks
import org.ergoplatform.uilogic.TestUiWallet
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.mockito.kotlin.whenever
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.coroutines.EmptyCoroutineContext

class ErgoAuthSelectedWalletTest {

    @Test
    fun signsWithAddressesOfSelectedWallet() {
        val firstSecrets = SigningSecrets(
            "slow silly start wash bundle suffer bulb ancient height spin express remind today effort helmet",
            false
        )
        val otherSecrets = SigningSecrets(
            "vast wave minute approve turn turn assault phrase ladder since initial reunion exhibit wolf horse",
            false
        )
        val firstWallet = walletConfig(1, getPublicErgoAddressFromMnemonic(firstSecrets))
        val otherWallet = walletConfig(2, getPublicErgoAddressFromMnemonic(otherSecrets))
        val derivedAddress = getPublicErgoAddressFromMnemonic(otherSecrets, 1)

        // the dApp asks for a derived address of the other wallet
        val request = ErgoAuthRequest(
            "message",
            SigmaProp(Address.create(derivedAddress).publicKey),
            null,
            requestHost = "",
            sslValidatedBy = null
        ).toColdAuthRequest()

        val uiLogic = TestErgoAuthUiLogic()
        runBlocking {
            val database = TestUiWallet.getSingleWalletSingleAddressDbProvider(firstWallet.id)
            val walletDb = database.walletDbProvider
            whenever(walletDb.loadWalletConfigById(firstWallet.id)).thenReturn(firstWallet)
            whenever(walletDb.loadWalletAddresses(firstWallet.firstAddress!!))
                .thenReturn(emptyList())
            whenever(walletDb.loadWalletAddresses(otherWallet.firstAddress!!)).thenReturn(
                listOf(WalletAddress(1, otherWallet.firstAddress!!, 1, derivedAddress, null))
            )

            uiLogic.init(
                ergoAuthRequestToQrChunks(request, QR_DATA_LENGTH_LIMIT).single(),
                firstWallet.id, TestStringProvider(), database
            )
        }
        assertTrue(uiLogic.waitForAuth.await(10, TimeUnit.SECONDS))

        uiLogic.walletConfig = otherWallet
        uiLogic.startResponse(otherSecrets, TestStringProvider())
        assertTrue(uiLogic.done.await(10, TimeUnit.SECONDS))

        assertNotNull(uiLogic.lastMessage, uiLogic.coldSerializedAuthResponse)
    }

    private fun walletConfig(id: Int, firstAddress: String) =
        WalletConfig(id, "wallet $id", firstAddress, 0, null, false, null)

    class TestErgoAuthUiLogic : ErgoAuthUiLogic() {
        val waitForAuth = CountDownLatch(1)
        val done = CountDownLatch(1)

        override val coroutineScope: CoroutineScope
            get() = CoroutineScope(EmptyCoroutineContext)

        override fun notifyStateChanged(newState: State) {
            if (newState == State.WAIT_FOR_AUTH) waitForAuth.countDown()
            if (newState == State.DONE) done.countDown()
        }
    }
}
