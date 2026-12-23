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
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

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
    fun saveWhileDerivedAddressesSearchIsRunning() {
        val uiLogic = SaveWalletUiLogic(safeMnemonic, true)
        val twoAddressesFound = CountDownLatch(2)
        val savingAddresses = CountDownLatch(1)
        val thirdAddressFound = CountDownLatch(3)

        // three derived addresses have transactions, the third one is only found while saving
        var requests = 0
        val apiService = mock<ApiServiceManager>()
        whenever(apiService.getConfirmedTransactionsForAddress(any(), any(), any())).doAnswer {
            val request = ++requests
            if (request == 3) savingAddresses.await(10, TimeUnit.SECONDS)
            val call = mock<Call<Items<TransactionInfo>>>()
            whenever(call.execute()).thenReturn(Response.success(Items<TransactionInfo>().apply {
                items = if (request <= 3) listOf(TransactionInfo()) else emptyList()
            }))
            call
        }

        val savedAddresses = ArrayList<WalletAddress>()
        val walletDbProvider = mock<WalletDbProvider>()

        runBlocking {
            whenever(walletDbProvider.insertWalletAddress(any())).doAnswer {
                savedAddresses.add(it.arguments[0] as WalletAddress)
                savingAddresses.countDown()
                thirdAddressFound.await(10, TimeUnit.SECONDS)
                Unit
            }

            val searchJob = launch(Dispatchers.IO) {
                uiLogic.startDerivedAddressesSearch(apiService, walletDbProvider) {
                    twoAddressesFound.countDown()
                    thirdAddressFound.countDown()
                }
            }
            assertTrue(twoAddressesFound.await(10, TimeUnit.SECONDS))

            uiLogic.suspendSaveToDb(walletDbProvider, "Restored", 0, null)
            searchJob.join()
        }

        assertEquals(listOf(1, 2), savedAddresses.map { it.derivationIndex })
    }
}