package org.ergoplatform.uilogic.ergoauth

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.ergoplatform.TestStringProvider
import org.ergoplatform.uilogic.STRING_LABEL_ERROR_OCCURED
import org.ergoplatform.uilogic.STRING_LABEL_MESSAGE_FROM_DAPP
import org.ergoplatform.uilogic.TestUiWallet
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.mockito.kotlin.whenever
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.coroutines.EmptyCoroutineContext

class ErgoAuthMessageOnlyResponseTest {

    @Test
    fun messageOnlyResponseIsShown() {
        assertEquals(
            STRING_LABEL_MESSAGE_FROM_DAPP,
            getDoneMessageForResponse("{\"userMessage\":\"Session expired\"}")
        )

        // a reply url on another host is still refused
        assertEquals(
            STRING_LABEL_ERROR_OCCURED,
            getDoneMessageForResponse("{\"userMessage\":\"Hello\",\"replyTo\":\"http://example.com/\"}")
        )
    }

    private fun getDoneMessageForResponse(response: String): String {
        val server = MockWebServer()
        server.enqueue(MockResponse().setBody(response))
        server.start()

        val uiLogic = TestErgoAuthUiLogic()
        runBlocking {
            val wallet = TestUiWallet.singleAddressWallet.walletConfig
            val database = TestUiWallet.getSingleWalletSingleAddressDbProvider(wallet.id)
            whenever(database.walletDbProvider.loadWalletConfigById(wallet.id)).thenReturn(wallet)
            whenever(database.walletDbProvider.loadWalletAddresses(wallet.firstAddress!!))
                .thenReturn(emptyList())

            uiLogic.init(
                "ergoauth://localhost:${server.port}/auth", wallet.id, TestStringProvider(), database
            )
        }
        assertTrue(uiLogic.done.await(10, TimeUnit.SECONDS))
        server.shutdown()

        return uiLogic.getDoneMessage(TestStringProvider())
    }

    class TestErgoAuthUiLogic : ErgoAuthUiLogic() {
        val done = CountDownLatch(1)

        override val coroutineScope: CoroutineScope
            get() = CoroutineScope(EmptyCoroutineContext)

        override fun notifyStateChanged(newState: State) {
            if (newState == State.DONE) done.countDown()
        }
    }
}
