package org.ergoplatform.uilogic.tokens

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okio.Buffer
import org.ergoplatform.TestPreferencesProvider
import org.ergoplatform.appkit.ErgoValue
import org.ergoplatform.persistance.IAppDatabase
import org.ergoplatform.persistance.TokenDbProvider
import org.ergoplatform.persistance.TokenInformation
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.mockito.kotlin.mock
import org.mockito.kotlin.whenever
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

class TokenInformationModelLogicTest {

    @Test
    fun downloadContentNeverEmitsDoneBeforeDownloadedDataIsAssigned() {
        val payload = ByteArray(16 * 1024) { (it % 251).toByte() }
        val payloadSha256 = MessageDigest.getInstance("SHA-256").digest(payload)

        val server = MockWebServer()
        server.enqueue(
            MockResponse()
                .setBody(Buffer().write(payload))
                .addHeader("Content-Length", payload.size.toString())
        )
        server.start()

        val testScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val contentUrl = server.url("/nft.png").toString()
            val tokenId = "74251ce2cb4eb2024a1a155e19ad1d1f58ff8b9e6eb034a3bb1fd58802757d23"
            val tokenInfo = TokenInformation(
                tokenId = tokenId,
                issuingBoxId = tokenId,
                mintingTxId = tokenId,
                displayName = "Test NFT",
                description = "Test",
                decimals = 0,
                fullSupply = 1L,
                reg7hex = ErgoValue.of(byteArrayOf(0x01, 0x01)).toHex(),
                reg8hex = ErgoValue.of(payloadSha256).toHex(),
                reg9hex = ErgoValue.of(contentUrl.toByteArray(StandardCharsets.UTF_8)).toHex(),
                updatedMs = System.currentTimeMillis()
            )

            val tokenDb = mock<TokenDbProvider>()
            runBlocking {
                whenever(tokenDb.loadTokenInformation(tokenId)).thenReturn(tokenInfo)
            }
            val database = mock<IAppDatabase>()
            whenever(database.tokenDbProvider).thenReturn(tokenDb)

            val prefs = TestPreferencesProvider().apply {
                downloadNftContent = true
            }

            val doneLatch = CountDownLatch(1)
            val observedStates = CopyOnWriteArrayList<Triple<TokenInformationModelLogic.StateDownload, ByteArray?, Boolean?>>()

            val logic = object : TokenInformationModelLogic() {
                override val coroutineScope: CoroutineScope = testScope

                override fun onTokenInfoUpdated(tokenInformation: TokenInformation?) {
                }

                override fun onDownloadStateUpdated() {
                    val state = downloadState
                    val data = downloadedData
                    val hashOk = sha256Check
                    observedStates.add(Triple(state, data, hashOk))
                    if (state == StateDownload.DONE || state == StateDownload.ERROR) {
                        doneLatch.countDown()
                    }
                }
            }

            logic.init(tokenId, database, prefs)

            assertTrue("Download did not finish in time", doneLatch.await(10, TimeUnit.SECONDS))

            val doneObservations = observedStates.filter { it.first == TokenInformationModelLogic.StateDownload.DONE }
            assertEquals("Expected exactly one DONE state notification", 1, doneObservations.size)
            val doneObs = doneObservations.single()
            assertNotNull("downloadedData must be assigned before DONE is emitted", doneObs.second)
            assertArrayEquals(payload, doneObs.second)
            assertEquals(true, doneObs.third)
        } finally {
            testScope.cancel()
            server.shutdown()
        }
    }
}
