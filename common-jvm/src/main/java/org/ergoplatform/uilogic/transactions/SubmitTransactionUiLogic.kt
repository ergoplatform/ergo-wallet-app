package org.ergoplatform.uilogic.transactions

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.ergoplatform.ApiServiceManager
import org.ergoplatform.ErgoFacade
import org.ergoplatform.SigningSecrets
import org.ergoplatform.WalletStateSyncManager
import org.ergoplatform.appkit.UnsignedTransaction
import org.ergoplatform.persistance.*
import org.ergoplatform.transactions.*
import org.ergoplatform.uilogic.StringProvider
import org.ergoplatform.wallet.getDerivedAddress
import org.ergoplatform.wallet.getDerivedAddressEntity
import org.ergoplatform.wallet.getNumOfAddresses
import org.ergoplatform.wallet.getSortedDerivedAddressesList

abstract class SubmitTransactionUiLogic {
    abstract val coroutineScope: CoroutineScope
    var wallet: Wallet? = null
        private set
    var derivedAddressIdx: Int? = null
        set(value) {
            field = value
            derivedAddressChanged()
        }
    var derivedAddress: WalletAddress? = null
        private set
    var signingPromptDialogConfig: SigningPromptDialogDataSource? = null
        private set

    protected suspend fun initWallet(
        database: WalletDbProvider,
        walletId: Int,
        derivationIdx: Int
    ) {
        val firstInit = wallet == null
        wallet = database.loadWalletWithStateById(walletId)

        wallet?.let {
            notifyWalletStateLoaded()
        }

        // no address set (yet)?
        if (derivedAddressIdx == null && firstInit) {
            // if there is only a single address available, fix it to this one
            if (wallet?.getNumOfAddresses() == 1) {
                derivedAddressIdx = 0
            } else {
                // make sure to post to observer the first time
                derivedAddressIdx = if (derivationIdx >= 0) derivationIdx else null
            }
        }
    }

    protected open fun derivedAddressChanged() {
        derivedAddress = derivedAddressIdx?.let { wallet?.getDerivedAddressEntity(it) }
        notifyDerivedAddressChanged()
    }

    abstract fun startPaymentWithMnemonicAsync(
        signingSecrets: SigningSecrets,
        preferences: PreferencesProvider,
        texts: StringProvider,
        db: IAppDatabase,
    )

    abstract fun startColdWalletPayment(preferences: PreferencesProvider, texts: StringProvider)

    fun getSigningDerivedAddressesIndices(): List<Int> {
        return derivedAddressIdx?.let { listOf(it) }
            ?: wallet?.getSortedDerivedAddressesList()?.map { it.derivationIndex }
            ?: listOf(0)
    }

    fun getSigningDerivedAddresses(): List<String> {
        return derivedAddressIdx?.let { listOf(wallet!!.getDerivedAddress(it)!!) }
            ?: wallet!!.getSortedDerivedAddressesList().map { it.publicAddress }
    }

    fun startColdWalletPaymentPrompt(serializedTx: PromptSigningResult) {
        if (serializedTx.success) {
            buildColdSigningRequest(serializedTx)?.let {
                signingPromptDialogConfig = SigningPromptConfig(it)
                notifyHasSigningPromptData(it)
            }
        }
        notifyHasErgoTxResult(serializedTx)
    }

    fun sendColdWalletSignedTx(
        preferences: PreferencesProvider,
        texts: StringProvider,
        db: IAppDatabase,
    ) {
        val qrCodes = signingPromptDialogConfig?.responsePagesCollector?.getAllPages()
        signingPromptDialogConfig = null

        if (qrCodes.isNullOrEmpty()) return // should not happen

        notifyUiLocked(true)
        coroutineScope.launch {
            checkBeforeSending(texts)?.let { error ->
                notifyUiLocked(false)
                notifyHasErgoTxResult(SendTransactionResult(false, errorMsg = error))
                return@launch
            }

            val ergoTxResult: SendTransactionResult
            withContext(Dispatchers.IO) {
                val signingResult = coldSigningResponseFromQrChunks(qrCodes)
                if (signingResult.success) {
                    ergoTxResult = ErgoFacade.sendSignedErgoTx(
                        signingResult.serializedTx!!,
                        preferences, texts
                    )
                } else {
                    ergoTxResult = SendTransactionResult(false, errorMsg = signingResult.errorMsg)
                }
                notifyUiLocked(false)
                transactionSubmitted(ergoTxResult, db, preferences)
            }
        }

    }

    /**
     * Runs after the user confirmed the transaction, right before it is signed or, for a cold
     * wallet, sent. Returns why it must not be sent, or `null` to go on.
     */
    open suspend fun checkBeforeSending(texts: StringProvider): String? = null

    protected suspend fun transactionSubmitted(
        ergoTxResult: SendTransactionResult,
        db: IAppDatabase,
        preferences: PreferencesProvider,
        transactionInfo: TransactionInfo? = null
    ) {
        if (ergoTxResult.success) {
            try {
                // save submitted transaction to every address
                val txInfoToSave = (transactionInfo
                    ?: ergoTxResult.sentTransaction?.buildTransactionInfo(
                        ApiServiceManager.getOrInit(preferences),
                        preferences,
                        db.tokenDbProvider,
                    ))

                txInfoToSave?.let {
                    getSigningDerivedAddresses().forEach { address ->
                        TransactionListManager.convertAndSaveTransactionInfoToDb(
                            txInfoToSave,
                            address,
                            System.currentTimeMillis(),
                            INCLUSION_HEIGHT_UNCONFIRMED,
                            TX_STATE_SUBMITTED,
                            db.transactionDbProvider,
                        )
                    }
                }

            } catch (t: Throwable) {
                // ignore, don't save submitted tx
            }
            WalletStateSyncManager.getInstance().invalidateCache()
            notifyHasTxId(ergoTxResult.txId!!)
        }
        notifyHasErgoTxResult(ergoTxResult)
    }

    abstract fun notifyWalletStateLoaded()
    abstract fun notifyDerivedAddressChanged()
    abstract fun notifyUiLocked(locked: Boolean)
    abstract fun notifyHasTxId(txId: String)
    abstract fun notifyHasErgoTxResult(txResult: TransactionResult)
    abstract fun notifyHasSigningPromptData(signingPrompt: String)

    private inner class SigningPromptConfig(override val signingPromptData: String) :
        SigningPromptDialogDataSource {

        override val responsePagesCollector: QrCodePagesCollector =
            QrCodePagesCollector(::getColdSignedTxChunk)

        override fun signingRequestToQrChunks(
            serializedSigningRequest: String,
            sizeLimit: Int
        ): List<String> = coldSigningRequestToQrChunks(serializedSigningRequest, sizeLimit)
    }
}