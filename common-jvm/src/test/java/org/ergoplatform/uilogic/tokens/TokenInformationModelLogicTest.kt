package org.ergoplatform.uilogic.tokens

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okio.Buffer
import org.ergoplatform.ApiServiceManager
import org.ergoplatform.TestPreferencesProvider
import org.ergoplatform.appkit.ErgoValue
import org.ergoplatform.isErgoMainNet
import org.ergoplatform.persistance.IAppDatabase
import org.ergoplatform.persistance.TokenDbProvider
import org.ergoplatform.persistance.TokenInformation
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.mockito.kotlin.mock
import org.mockito.kotlin.whenever
import java.security.MessageDigest
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.coroutines.EmptyCoroutineContext

class TokenInformationModelLogicTest {

    @Test
    fun contentIsAvailableWhenDownloadIsDone() {
        val prevMainNet = isErgoMainNet
        val server = MockWebServer()
        val content = ByteArray(16 * 1024) { it.toByte() }
        server.enqueue(MockResponse().setBody(Buffer().write(content)))
        server.start()

        try {
            // use the content link of the token, not the mainnet CDN
            isErgoMainNet = false

            val uiLogic = TestTokenInformationModelLogic()
            runBlocking {
                val token = buildPictureToken("http://localhost:${server.port}/nft.png", content)
                val tokenDbProvider = mock<TokenDbProvider>()
                whenever(tokenDbProvider.loadTokenInformation(token.tokenId)).thenReturn(token)
                val database = mock<IAppDatabase>()
                whenever(database.tokenDbProvider).thenReturn(tokenDbProvider)

                uiLogic.init(
                    token.tokenId,
                    database,
                    TestPreferencesProvider().apply { downloadNftContent = true })
            }

            // check what the views see when they are told for the first time that the download is done
            assertTrue(uiLogic.done.await(10, TimeUnit.SECONDS))
            assertArrayEquals(content, uiLogic.contentWhenDone)
            assertEquals(true, uiLogic.sha256CheckWhenDone)
        } finally {
            isErgoMainNet = prevMainNet
            ApiServiceManager.resetApiService()
            server.shutdown()
        }
    }

    private fun buildPictureToken(contentLink: String, content: ByteArray): TokenInformation {
        val tokenId = "74251ce2cb4eb2024a1a155e19ad1d1f58ff8b9e6eb034a3bb1fd58802757d23"
        return TokenInformation(
            tokenId, tokenId, tokenId, "nft", "test nft", 0, 1,
            ErgoValue.of(byteArrayOf(1, 1)).toHex(),
            ErgoValue.of(MessageDigest.getInstance("SHA-256").digest(content)).toHex(),
            ErgoValue.of(contentLink.toByteArray()).toHex(),
            updatedMs = System.currentTimeMillis()
        )
    }

    class TestTokenInformationModelLogic : TokenInformationModelLogic() {
        val done = CountDownLatch(1)
        var contentWhenDone: ByteArray? = null
        var sha256CheckWhenDone: Boolean? = null

        override val coroutineScope: CoroutineScope
            get() = CoroutineScope(EmptyCoroutineContext)

        override fun onTokenInfoUpdated(tokenInformation: TokenInformation?) {

        }

        override fun onDownloadStateUpdated() {
            if (downloadState == StateDownload.DONE && done.count > 0) {
                contentWhenDone = downloadedData
                sha256CheckWhenDone = sha256Check
                done.countDown()
            }
        }
    }
}
