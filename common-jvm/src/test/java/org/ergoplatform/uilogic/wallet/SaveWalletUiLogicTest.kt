package org.ergoplatform.uilogic.wallet

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.ergoplatform.ApiServiceManager
import org.ergoplatform.explorer.client.model.Items
import org.ergoplatform.explorer.client.model.TransactionInfo
import org.ergoplatform.sdk.SecretString
import org.ergoplatform.getPublicErgoAddressFromMnemonic
import org.ergoplatform.isErgoMainNet
import org.ergoplatform.persistance.WalletAddress
import org.ergoplatform.persistance.WalletDbProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.mockito.kotlin.any
import org.mockito.kotlin.doAnswer
import org.mockito.kotlin.mock
import org.mockito.kotlin.whenever
import retrofit2.Call
import retrofit2.Response
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

class SaveWalletUiLogicTest {

    val safeMnemonic =
        SecretString.create("vast wave minute approve turn turn assault phrase ladder since initial reunion exhibit wolf horse")
    val diffMnemonic =
        SecretString.create("race relax argue hair sorry riot there spirit ready fetch food hedgehog hybrid mobile pretty")
    val fixedAddress = "9eYMpbGgBf42bCcnB2nG3wQdqPzpCCw5eB1YaWUUen9uCaW3wwm"
    val deprAddress = "9ewv8sxJ1jfr6j3WUSbGPMTVx3TZgcJKdnjKCbJWhiJp5U62uhP"

    @Test
    fun checkAlternativeAddress() {
        isErgoMainNet = true
        val safeFromCreate = SaveWalletUiLogic(safeMnemonic, false)
        safeFromCreate.apply {
            assertEquals(false, hasAlternativeAddress)
            assertEquals(false, signingSecrets.deprecatedDerivation)
        }

        val safeFromRestore = SaveWalletUiLogic(safeMnemonic, true)
        safeFromRestore.apply {
            assertEquals(false, hasAlternativeAddress)
            assertEquals(false, signingSecrets.deprecatedDerivation)
        }

        val diffFromCreate = SaveWalletUiLogic(diffMnemonic, false)
        diffFromCreate.apply {
            assertEquals(false, hasAlternativeAddress)
            assertEquals(fixedAddress, publicAddress)
            assertEquals(false, signingSecrets.deprecatedDerivation)
            assertEquals(fixedAddress, getPublicErgoAddressFromMnemonic(signingSecrets))
            switchAddress()
            assertEquals(fixedAddress, publicAddress)
            assertEquals(fixedAddress, getPublicErgoAddressFromMnemonic(signingSecrets))
        }

        val diffFromRestore = SaveWalletUiLogic(diffMnemonic, true)
        diffFromRestore.apply {
            assertEquals(true, hasAlternativeAddress)
            assertEquals(fixedAddress, publicAddress)
            assertEquals(fixedAddress, getPublicErgoAddressFromMnemonic(signingSecrets))
            assertEquals(false, signingSecrets.deprecatedDerivation)
            switchAddress()
            assertEquals(true, hasAlternativeAddress)
            assertEquals(deprAddress, publicAddress)
            assertEquals(deprAddress, getPublicErgoAddressFromMnemonic(signingSecrets))
            assertEquals(true, signingSecrets.deprecatedDerivation)
        }
    }

    @Test
    fun suspendSaveToDbCancelsSearchAndSnapshotsDerivedAddresses() {
        val prevMainNet = isErgoMainNet
        try {
            isErgoMainNet = true
            val uiLogic = SaveWalletUiLogic(SecretString.create(safeMnemonic.toStringUnsecure()), true)
            val firstFoundLatch = CountDownLatch(3)
            val callsMade = AtomicInteger(0)
            val insertedAddresses = CopyOnWriteArrayList<WalletAddress>()

            val apiService = mock<ApiServiceManager>()
            whenever(apiService.getConfirmedTransactionsForAddress(any(), any(), any())).doAnswer {
                val callNum = callsMade.incrementAndGet()
                val call = mock<Call<Items<TransactionInfo>>>()
                whenever(call.execute()).doAnswer {
                    Thread.sleep(15)
                    val items = Items<TransactionInfo>().apply {
                        this.items = if (callNum <= 25) listOf(TransactionInfo()) else emptyList()
                    }
                    Response.success(items)
                }
                call
            }

            val walletDbProvider = mock<WalletDbProvider>()
            runBlocking {
                whenever(walletDbProvider.loadWalletByFirstAddress(any())).thenReturn(null)
                whenever(walletDbProvider.insertWalletAddress(any())).doAnswer { invocation ->
                    Thread.sleep(10)
                    insertedAddresses.add(invocation.arguments[0] as WalletAddress)
                    Unit
                }

                val searchJob = launch(Dispatchers.Default) {
                    uiLogic.startDerivedAddressesSearch(apiService, walletDbProvider) {
                        firstFoundLatch.countDown()
                    }
                }

                assertTrue(firstFoundLatch.await(5, TimeUnit.SECONDS))

                // Must cancel search job and iterate an immutable snapshot without ConcurrentModificationException
                uiLogic.suspendSaveToDb(walletDbProvider, "Restored", 0, null)

                searchJob.join()
                assertTrue(insertedAddresses.size >= 3)
                assertEquals(
                    (1..insertedAddresses.size).toList(),
                    insertedAddresses.map { it.derivationIndex }
                )
            }
        } finally {
            isErgoMainNet = prevMainNet
        }
    }
}