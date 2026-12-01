package org.ergoplatform.uilogic.transactions

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.ergoplatform.*
import org.ergoplatform.appkit.Address
import org.ergoplatform.sdk.ErgoToken
import org.ergoplatform.appkit.Parameters
import org.ergoplatform.ergoauth.isErgoAuthRequestUri
import org.ergoplatform.names.NAME_EXPIRY_WARNING_BLOCKS
import org.ergoplatform.names.NameLookupException
import org.ergoplatform.names.NameResolution
import org.ergoplatform.names.NameResolver
import org.ergoplatform.names.isName
import org.ergoplatform.names.normalizeName
import org.ergoplatform.persistance.IAppDatabase
import org.ergoplatform.persistance.PreferencesProvider
import org.ergoplatform.persistance.TokenInformation
import org.ergoplatform.persistance.WalletToken
import org.ergoplatform.tokens.TokenInfoManager
import org.ergoplatform.tokens.isSingularToken
import org.ergoplatform.transactions.*
import org.ergoplatform.uilogic.*
import org.ergoplatform.uilogic.tokens.FilterTokenListUiLogic
import org.ergoplatform.utils.LogUtils
import org.ergoplatform.utils.formatFiatToString
import org.ergoplatform.wallet.*
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.max

abstract class SendFundsUiLogic : SubmitTransactionUiLogic(), FilterTokenListUiLogic {

    /** An address, or a name (`alice.erg`) to look up and pay the address of. */
    var receiverAddress: String = ""
        set(value) {
            field = value
            calcGrossAmount()
            receiverChanged()
        }

    private var nameResolver: NameResolver? = null

    /** The lookup of the name [receiverAddress] holds, `null` while it holds an address. */
    @Volatile
    var receiverName: ReceiverName? = null
        private set
    private var nameLookupJob: Job? = null
    private val nameLookupCount = AtomicInteger()

    /** The name the prepared transaction pays, with the address it pays. */
    @Volatile
    private var preparedName: NameResolution.Resolved? = null
    var message: String = ""
    val maxMessageLength = 1000 // we allow only 1k characters to be sent - no pollution wanted

    /**
     * amount to send, entered by user
     */
    val amountToSend: ErgoAmount get() = _amountToSend.ergAmount
    private val _amountToSend = ErgoOrFiatAmount()
    val inputIsFiat: Boolean get() = _amountToSend.inputIsFiat
    val inputAmountString get() = _amountToSend.getInputAmountString()

    private val feeTxSize =
        1000 // we use constant size of 1000 here, our user-made transactions are small
    var feeAmount: ErgoAmount = ErgoAmount(Parameters.MinFee)
        private set
    var feeMinutesToWait: Int? = null
        private set
    private var minutesToWaitFetchJob: Job? = null

    var suggestedFeeItems: List<SuggestedFee> = emptyList()
        private set
    private var suggestedFeeJob: Job? = null

    var grossAmount: ErgoAmount = ErgoAmount.ZERO
        private set
    var balance: ErgoAmount = ErgoAmount.ZERO
        private set

    val tokensAvail: HashMap<String, WalletToken> = HashMap()
    val tokensChosen: HashMap<String, ErgoToken> = HashMap()
    val tokensInfo: HashMap<String, TokenInformation> = HashMap()
    override val tokenFilterMap: MutableMap<Int, Boolean> = HashMap()

    private val paymentRequestWarnings = ArrayList<PaymentRequestWarning>()

    fun initWallet(
        database: IAppDatabase,
        ergoApiService: ApiServiceManager,
        walletId: Int,
        derivationIdx: Int,
        paymentRequest: String?
    ) {
        val firstInit = wallet == null
        nameResolver = ergoApiService.nameResolver

        // on first init, we read an send payment request. Don't do it again on device rotation
        // to not mess with user inputs
        val content: PaymentRequest?
        if (firstInit) {
            content = paymentRequest?.let { parsePaymentRequest(paymentRequest) }
            content?.let {
                receiverAddress = content.address
                setAmountToSendErg(content.amount)
                message = content.description
            }
        } else content = null

        coroutineScope.launch {
            initWallet(database.walletDbProvider, walletId, derivationIdx)

            content?.let {
                addTokensFromPaymentRequest(content.tokens)
                notifyTokensChosenChanged()
            }

            if (firstInit) {
                wallet?.getTokensForAllAddresses()?.forEach {
                    it.tokenId?.let {
                        TokenInfoManager.getInstance()
                            .getTokenInformation(it, database.tokenDbProvider, ergoApiService)
                            ?.let {
                                synchronized(tokensInfo) {
                                    tokensInfo.put(it.tokenId, it)
                                }
                            }
                    }
                }
                fetchFeeWaitTime(ergoApiService)
            }
        }
        calcGrossAmount()
    }

    private fun fetchFeeWaitTime(ergoApiService: ApiServiceManager) {
        minutesToWaitFetchJob?.cancel()
        feeMinutesToWait = null
        minutesToWaitFetchJob = coroutineScope.launch(Dispatchers.IO) {
            feeMinutesToWait = try {
                ergoApiService.getExpectedWaitTime(
                    feeAmount.nanoErgs,
                    feeTxSize
                ).execute().body()?.toInt()
            } catch (t: Throwable) {
                LogUtils.logDebug(
                    this.javaClass.simpleName,
                    "Error requesting wait time for fee",
                    t
                )
                null
            }
            notifyAmountsChanged()
        }
    }

    fun setNewFeeAmount(feeAmount: ErgoAmount, ergoApiService: ApiServiceManager) {
        val newFeeAmount = ErgoAmount(max(feeAmount.nanoErgs, Parameters.MinFee))
        if (newFeeAmount.nanoErgs != this.feeAmount.nanoErgs) {
            this.feeAmount = newFeeAmount
            feeMinutesToWait = null
            calcGrossAmount()
            fetchFeeWaitTime(ergoApiService)
        }
    }

    // called when needed (user goes into fee choose dialog)
    fun fetchSuggestedFeeData(ergoApiService: ApiServiceManager) {
        if (suggestedFeeJob?.isActive != true && suggestedFeeItems.isEmpty()) {
            suggestedFeeJob = coroutineScope.launch(Dispatchers.IO) {
                suggestedFeeItems = emptyList()
                val fetchedItems = ArrayList<SuggestedFee>()
                val listSpeedPairs: List<Pair<ExecutionSpeed, Int>> = listOf(
                    Pair(ExecutionSpeed.Fast, 5), // five minutes: fast
                    Pair(ExecutionSpeed.Medium, 30), // 30 minutes: medium speed
                    Pair(ExecutionSpeed.Slow, 240), // 240 minutes: slow execution
                )

                listSpeedPairs.takeWhile { speedPair ->
                    val suggestedFee = try {
                        ergoApiService.getSuggestedFee(speedPair.second, feeTxSize).execute().body()
                    } catch (t: Throwable) {
                        LogUtils.logDebug(
                            this.javaClass.simpleName,
                            "Error requesting suggested fees",
                            t
                        )
                        null
                    }

                    suggestedFee?.let {
                        fetchedItems.add(
                            SuggestedFee(
                                speedPair.first,
                                speedPair.second,
                                max(it.toLong(), Parameters.MinFee)
                            )
                        )
                    }

                    suggestedFee != null && suggestedFee > Parameters.MinFee
                }
                suggestedFeeItems = fetchedItems

                onNotifySuggestedFees()
            }
        }
    }

    fun getFeeDescriptionLabel(stringProvider: StringProvider): String {
        val feeText = stringProvider.getString(
            STRING_DESC_FEE,
            feeAmount.toStringRoundToDecimals()
        )

        return feeMinutesToWait?.let { feeMinutesToWait ->
            "$feeText " + stringProvider.getString(
                STRING_DESC_FEE_EXECUTION_TIME,
                feeMinutesToWait.coerceAtLeast(2)
            )
        } ?: feeText
    }

    override fun derivedAddressChanged() {
        super.derivedAddressChanged()

        val address = derivedAddress?.publicAddress
        val addressState = address?.let { wallet?.getStateForAddress(it) }
        wallet?.let { wallet ->
            balance = ErgoAmount(
                addressState?.balance ?: wallet.getBalanceForAllAddresses()
            )
            notifyBalanceChanged()
        }
        tokensAvail.clear()
        val tokensList = address?.let { wallet?.getTokensForAddress(address) }
            ?: wallet?.getTokensForAllAddresses()
        tokensList?.forEach { tokensAvail[it.tokenId ?: ""] = it }
        // remove from chosen what's not available
        // toMutableList copies the list, so we don't get a ConcurrentModificationException when
        // removing elements from the HashMap
        tokensChosen.keys.toMutableList().forEach { tokenId ->
            if (!tokensAvail.containsKey(tokenId))
                tokensChosen.remove(tokenId)
        }

        notifyTokensChosenChanged()
    }

    fun switchInputAmountMode(): Boolean {
        return _amountToSend.switchInputAmountMode()
    }

    fun inputAmountChanged(input: String) {
        _amountToSend.inputAmountChanged(input)
        calcGrossAmount()
    }

    fun setAmountToSendErg(erg: ErgoAmount) {
        _amountToSend.setErgAmount(erg)
        calcGrossAmount()
    }

    fun getOtherCurrencyLabel(textProvider: StringProvider): String? {
        val nodeConnector = WalletStateSyncManager.getInstance()
        return if (nodeConnector.hasFiatValue) {
            if (!_amountToSend.inputIsFiat) {
                textProvider.getString(
                    STRING_LABEL_FIAT_AMOUNT,
                    formatFiatToString(
                        amountToSend.toDouble() * nodeConnector.fiatValue.value.toDouble(),
                        nodeConnector.fiatCurrency, textProvider
                    )
                )
            } else {
                textProvider.getString(
                    STRING_LABEL_FIAT_AMOUNT,
                    textProvider.getString(
                        STRING_LABEL_ERG_AMOUNT,
                        amountToSend.toStringRoundToDecimals()
                    )
                )
            }
        } else
            null
    }

    private fun calcGrossAmount() {
        grossAmount = feeAmount + amountToSend
        notifyAmountsChanged()
    }

    fun getMaxPossibleAmountToSend(): ErgoAmount {
        return ErgoAmount(
            max(
                0L,
                (balance.nanoErgs) - (feeAmount.nanoErgs)
            )
        )
    }

    /**
     * actual amount to send is user entered amount or
     * min possible amount in case no amount was entered and token should be sent
     */
    private fun getActualAmountToSendNanoErgs(): Long {
        return if (tokensChosen.isNotEmpty() && amountToSend.isZero())
            Parameters.MinChangeValue
        else
            amountToSend.nanoErgs
    }

    private fun getActualMessageToSend(): String? {
        return if (message.isBlank()) null else message.take(maxMessageLength)
    }

    fun checkCanMakePayment(preferences: PreferencesProvider): CheckCanPayResponse {
        val name = receiverName
        // the service or the node may be back, so try again
        if (name?.lookup is ReceiverName.Lookup.Failed) startNameLookup(name.name, 0)

        val receiverOk = if (name != null)
            name.lookup?.resolved != null
        else
            isValidErgoAddress(receiverAddress)
        val amountOk = getActualAmountToSendNanoErgs() >= Parameters.MinChangeValue
        val tokensOk = tokensChosen.values.none { it.value <= 0 }
        val messageOk = getActualMessageToSend() == null || preferences.sendTxMessages

        return CheckCanPayResponse(
            canPay = receiverOk && amountOk && tokensOk && messageOk,
            receiverError = !receiverOk,
            messageError = !messageOk,
            amountError = !amountOk,
            tokenError = !tokensOk
        )
    }

    private var preparedTransaction: ByteArray? = null
    private var transactionInfo: TransactionInfo? = null
    fun prepareTransactionForSigning(preferences: PreferencesProvider, texts: StringProvider) {
        preparedTransaction = null
        wallet?.let { wallet ->
            notifyUiLocked(true)
            coroutineScope.launch {
                val serializedTx = prepareSerializedTx(preferences, texts)
                notifyUiLocked(false)
                preparedTransaction = serializedTx.serializedTx
                if (serializedTx.success) {
                    transactionInfo = serializedTx.buildTransactionInfo(tokensAvail)
                    notifyHasPreparedTx(transactionInfo!!)
                }
                notifyHasErgoTxResult(serializedTx)
            }
        }
    }

    override fun startPaymentWithMnemonicAsync(
        signingSecrets: SigningSecrets,
        preferences: PreferencesProvider,
        texts: StringProvider,
        db: IAppDatabase,
    ) {
        notifyUiLocked(true)

        coroutineScope.launch {
            checkBeforeSending(texts)?.let { error ->
                signingSecrets.clearMemory()
                preparedTransaction = null
                transactionInfo = null
                notifyUiLocked(false)
                notifyHasErgoTxResult(SigningResult(false, errorMsg = error))
                return@launch
            }

            val ergoTxResult: SendTransactionResult
            withContext(Dispatchers.IO) {
                val signingResult = ErgoFacade.signSerializedErgoTx(
                    preparedTransaction!!,
                    signingSecrets, getSigningDerivedAddressesIndices(), texts
                )
                signingSecrets.clearMemory()
                preparedTransaction = null
                if (!signingResult.success) {
                    notifyUiLocked(false)
                    notifyHasErgoTxResult(signingResult)
                } else {
                    ergoTxResult = ErgoFacade.sendSignedErgoTx(
                        signingResult.serializedTx!!, preferences, texts
                    )
                    notifyUiLocked(false)
                    transactionSubmitted(
                        ergoTxResult,
                        db,
                        preferences,
                        transactionInfo
                    )
                }
                transactionInfo = null
            }
        }
    }

    override fun startColdWalletPayment(preferences: PreferencesProvider, texts: StringProvider) {
        wallet?.let { wallet ->
            notifyUiLocked(true)
            coroutineScope.launch {
                val serializedTx = prepareSerializedTx(preferences, texts)
                notifyUiLocked(false)
                startColdWalletPaymentPrompt(serializedTx)
            }
        }
    }

    private suspend fun prepareSerializedTx(
        preferences: PreferencesProvider,
        texts: StringProvider
    ): PromptSigningResult {
        val name = try {
            resolveReceiverName(texts)
        } catch (e: ReceiverNameException) {
            return PromptSigningResult(false, errorMsg = e.message)
        }

        val serializedTx = withContext(Dispatchers.IO) {
            val derivedAddresses = getSigningDerivedAddresses()
            ErgoFacade.prepareSerializedErgoTx(
                Address.create(name?.address ?: receiverAddress),
                getActualMessageToSend(),
                getActualAmountToSendNanoErgs(),
                tokensChosen.values.toList(),
                feeAmount.nanoErgs,
                derivedAddresses.map { Address.create(it) },
                balance.nanoErgs,
                tokensAvail,
                consolidate = !wallet!!.isReadOnly(),
                preferences, texts
            )
        }
        return if (name != null && serializedTx.success)
            serializedTx.copy(hintMsg = withNameHint(name, serializedTx.hintMsg, texts))
        else serializedTx
    }

    private fun receiverChanged() {
        val name = receiverAddress.takeIf(::isName)?.let(::normalizeName)
        // same name, keep its lookup
        if (name == receiverName?.name) return

        if (name != null) startNameLookup(name, NAME_LOOKUP_DELAY_MS)
        else {
            nameLookupJob?.cancel()
            receiverName = null
            notifyReceiverNameChanged()
        }
    }

    private fun startNameLookup(name: String, delayMs: Long) {
        nameLookupJob?.cancel()
        receiverName = ReceiverName(name, null)
        nameLookupJob = coroutineScope.launch {
            delay(delayMs)
            lookUpName(name)
        }
        notifyReceiverNameChanged()
    }

    /**
     * Looks the name up and shows the result while it is still the receiver, unless a later
     * lookup started since.
     */
    private suspend fun lookUpName(name: String): ReceiverName.Lookup {
        val id = nameLookupCount.incrementAndGet()
        val lookup = try {
            val resolver = nameResolver
                ?: throw NameLookupException(NameLookupException.Reason.UNAVAILABLE, "No resolver")
            ReceiverName.Lookup.Done(resolver.resolve(name))
        } catch (e: CancellationException) {
            throw e
        } catch (e: NameLookupException) {
            ReceiverName.Lookup.Failed(e.reason)
        } catch (e: Exception) {
            LogUtils.logDebug(this.javaClass.simpleName, "Name lookup failed", e)
            ReceiverName.Lookup.Failed(NameLookupException.Reason.UNAVAILABLE)
        }

        if (nameLookupCount.get() == id && receiverName?.name == name) {
            receiverName = ReceiverName(name, lookup)
            notifyReceiverNameChanged()
        }
        return lookup
    }

    /**
     * Names can be transferred at any time, so the name the user is about to pay is looked up
     * again when they send. Returns the name's record, or `null` if the receiver is an address.
     * Throws [ReceiverNameException] when it doesn't resolve, or resolves to an address other than
     * the one shown.
     */
    internal suspend fun resolveReceiverName(texts: StringProvider): NameResolution.Resolved? {
        preparedName = null
        val shown = receiverName ?: return null

        nameLookupJob?.cancel()
        val lookup = lookUpName(shown.name)
        val resolved = lookup.resolved
            ?: throw ReceiverNameException(nameLookupMessage(lookup, texts))
        val shownAddress = shown.lookup?.resolved?.address
            ?: throw ReceiverNameException(texts.getString(STRING_ERROR_NAME_CHECKING))
        if (resolved.address != shownAddress) {
            throw ReceiverNameException(texts.getString(STRING_ERROR_NAME_ADDRESS_CHANGED))
        }

        preparedName = resolved
        return resolved
    }

    /**
     * Looks the name the prepared transaction pays up once more after the user confirmed, so a
     * name transferred while the review was open can't receive the payment meant for its previous
     * address. Returns why the payment must stop, or `null`.
     */
    override suspend fun checkBeforeSending(texts: StringProvider): String? {
        val prepared = preparedName ?: return null

        val lookup = lookUpName(prepared.name)
        return when {
            lookup is ReceiverName.Lookup.Failed -> nameLookupMessage(lookup, texts)
            lookup.resolved?.address == prepared.address -> null
            else -> texts.getString(STRING_ERROR_NAME_CHANGED_BEFORE_SIGNING)
        }
    }

    /**
     * Why the receiver can't be paid, to show at the receiver field when [checkCanMakePayment]
     * reports a receiver error.
     */
    fun getReceiverErrorMessage(texts: StringProvider): String {
        val name = receiverName ?: return texts.getString(STRING_ERROR_RECEIVER_ADDRESS)
        return name.lookup?.let { nameLookupMessage(it, texts) }
            ?: texts.getString(STRING_ERROR_NAME_CHECKING)
    }

    /**
     * A line to show under the receiver field while it holds a name: the address payments go to,
     * the lookup's progress, or why the name can't be paid. `null` while it holds an address.
     */
    fun getReceiverNameHint(texts: StringProvider): Pair<String, MessageSeverity>? {
        val lookup = (receiverName ?: return null).lookup
            ?: return Pair(texts.getString(STRING_LABEL_NAME_CHECKING), MessageSeverity.NONE)
        val resolved = lookup.resolved
            ?: return Pair(nameLookupMessage(lookup, texts), MessageSeverity.ERROR)

        val sendsTo = texts.getString(STRING_LABEL_NAME_RESOLVES_TO, resolved.address)
        val blocksLeft = resolved.expiryHeight - resolved.height
        return if (blocksLeft <= NAME_EXPIRY_WARNING_BLOCKS) {
            val days = max(1L, blocksLeft * BLOCK_TIME_MINUTES / MINUTES_PER_DAY)
            Pair(
                sendsTo + "\n" + texts.getString(STRING_HINT_NAME_EXPIRES_SOON, days),
                MessageSeverity.WARNING
            )
        } else Pair(sendsTo, MessageSeverity.NONE)
    }

    private fun nameLookupMessage(lookup: ReceiverName.Lookup, texts: StringProvider): String =
        texts.getString(
            when (lookup) {
                is ReceiverName.Lookup.Failed ->
                    if (lookup.reason == NameLookupException.Reason.UNVERIFIED)
                        STRING_ERROR_NAME_UNVERIFIED
                    else STRING_ERROR_NAME_UNAVAILABLE

                is ReceiverName.Lookup.Done -> when ((lookup.result as? NameResolution.Unresolved)?.status) {
                    null -> STRING_ERROR_NAME_CHECKING // resolved, not an error
                    NameResolution.Status.NOT_REGISTERED -> STRING_ERROR_NAME_NOT_REGISTERED
                    NameResolution.Status.EXPIRED -> STRING_ERROR_NAME_EXPIRED
                    NameResolution.Status.INVALID -> STRING_ERROR_NAME_INVALID
                }
            }
        )

    private fun withNameHint(
        name: NameResolution.Resolved,
        hint: Pair<String, MessageSeverity>?,
        texts: StringProvider
    ): Pair<String, MessageSeverity> {
        val nameHint = texts.getString(STRING_DESC_NAME_RESOLVED, name.name, name.address)
        return if (hint == null) Pair(nameHint, MessageSeverity.INFORMATION)
        else Pair(nameHint + "\n" + hint.first, hint.second)
    }

    /**
     * @return list of tokens to choose from, that means available on the wallet and not already chosen
     */
    fun getTokensToChooseFrom(): List<WalletToken> {
        return tokensAvail.values.filter {
            !tokensChosen.containsKey(it.tokenId) && isTokenInFilter(tokensInfo[it.tokenId])
        }.sortedBy { it.name?.lowercase() }
    }

    /**
     * called by UI when user wants to add a token
     */
    fun newTokenChosen(tokenId: String) {
        tokensAvail[tokenId]?.let {
            tokensChosen[tokenId] = ErgoToken(tokenId, if (it.isSingularToken()) 1 else 0)
            notifyTokensChosenChanged()
        }
    }

    /**
     * called by UI when user wants to remove a token
     */
    fun removeToken(tokenId: String) {
        val size = tokensChosen.size
        tokensChosen.remove(tokenId)
        if (tokensChosen.size != size) {
            notifyTokensChosenChanged()
        }
    }

    /**
     * called by UI when user changes token amount
     */
    fun setTokenAmount(tokenId: String, amount: TokenAmount) {
        tokensChosen.get(tokenId)?.let {
            tokensChosen.put(tokenId, ErgoToken(it.id, amount.rawValue))
        }
    }

    fun tokenAmountToText(amount: Long, decimals: Int) =
        if (amount > 0)
            TokenAmount(amount, decimals).toStringTrimTrailingZeros()
        else ""

    fun addTokensFromPaymentRequest(tokens: HashMap<String, String>) {
        // at the moment, tokens are the only thing provided by a payment request apart from
        // amount and receiver. New features added in the future should be handled
        // here as well. addPaymentRequestWarning is only called from this method.
        // If this changes, we might need a new callback onPaymentRequestProcessed() to display
        // the warnings in the UI. For the time being, it is sufficient without a dedicated
        // callback because calls to notifyTokensChosenChanged() going on before reaching this here
        // have no impact on showing warnings messages.

        var changed = false
        tokens.forEach { token ->
            val tokenId = token.key
            val amount = token.value

            // we need to check for existence here, QR code might have any String, not an ID
            tokensAvail[tokenId]?.let {
                val amountFromRequest = amount.toTokenAmount(it.decimals)?.rawValue ?: 0
                val amountToUse =
                    if (amountFromRequest == 0L && it.isSingularToken()) 1 else amountFromRequest
                tokensChosen[tokenId] = ErgoToken(tokenId, amountToUse)
                changed = true
                if (amountToUse != amountFromRequest) {
                    addPaymentRequestWarning(
                        STRING_ERROR_REQUEST_TOKEN_AMOUNT,
                        it.name ?: it.tokenId
                    )
                }
            } ?: addPaymentRequestWarning(STRING_ERROR_REQUEST_TOKEN_NOT_FOUND, tokenId)
        }
        if (changed) {
            if (amountToSend.isZero()) {
                addPaymentRequestWarning(STRING_ERROR_REQUEST_TOKEN_BUT_NO_ERG)
            }

            notifyTokensChosenChanged()
        } else if (paymentRequestWarnings.isNotEmpty()) {
            notifyTokensChosenChanged()
        }
    }

    private fun addPaymentRequestWarning(errorId: String, args: String? = null) {
        paymentRequestWarnings.add(PaymentRequestWarning(errorId, args))
    }

    fun getPaymentRequestWarnings(texts: StringProvider): String? {
        val stringWarnings = paymentRequestWarnings.map { warning ->
            warning.arguments?.let { args -> texts.getString(warning.errorCode, args) }
                ?: texts.getString(warning.errorCode)
        }
        // don't show twice
        paymentRequestWarnings.clear()

        return (if (stringWarnings.isEmpty()) null
        else stringWarnings.joinToString("\n"))
    }

    fun qrCodeScanned(
        qrCodeData: String,
        stringProvider: StringProvider,
        navigateToColdWalletSigning: ((signingData: String, walletId: Int) -> Unit),
        navigateToErgoPaySigning: ((ergoPayRequest: String) -> Unit),
        setPaymentRequestDataToUi: ((receiverAddress: String, amount: ErgoAmount?, message: String?) -> Unit),
    ) {
        if (isColdSigningRequestChunk(qrCodeData)) {
            if (wallet?.walletConfig?.isReadOnly() == false)
                navigateToColdWalletSigning.invoke(qrCodeData, wallet!!.walletConfig.id)
            else
                showErrorMessage(stringProvider.getString(STRING_HINT_READONLY_SIGNING_REQUEST))
        } else if (isErgoPaySigningRequest(qrCodeData)) {
            navigateToErgoPaySigning.invoke(
                qrCodeData
            )
        } else {
            val content = parsePaymentRequest(qrCodeData)
            if (content != null) {
                setPaymentRequestDataToUi.invoke(
                    content.address,
                    content.amount.let { amount -> if (amount.nanoErgs > 0) amount else null },
                    if (content.description.isNotBlank()) content.description else null
                )
                addTokensFromPaymentRequest(content.tokens)
            } else if (isErgoAuthRequestChunk(qrCodeData) || isErgoAuthRequestUri(qrCodeData)) {
                showErrorMessage(stringProvider.getString(STRING_HINT_AUTH_REQUEST))
            } else {
                showErrorMessage(
                    stringProvider.getString(STRING_ERROR_QR_CODE_CONTENT_UNKNOWN)
                )
            }
        }
    }

    /** [receiverName] changed: a name was entered, looked up, or replaced by an address. */
    abstract fun notifyReceiverNameChanged()
    abstract fun notifyTokensChosenChanged()
    abstract fun notifyAmountsChanged()
    abstract fun notifyBalanceChanged()
    abstract fun showErrorMessage(message: String)
    abstract fun onNotifySuggestedFees()
    abstract fun notifyHasPreparedTx(preparedTx: TransactionInfo)

    /** A name entered as receiver, and its lookup (`null` while it runs for the first time). */
    data class ReceiverName(val name: String, val lookup: Lookup?) {
        sealed class Lookup {
            data class Done(val result: NameResolution) : Lookup()
            data class Failed(val reason: NameLookupException.Reason) : Lookup()

            val resolved: NameResolution.Resolved?
                get() = (this as? Done)?.result as? NameResolution.Resolved
        }
    }

    internal class ReceiverNameException(message: String) : Exception(message)

    data class CheckCanPayResponse(
        val canPay: Boolean,
        val receiverError: Boolean,
        val messageError: Boolean,
        val amountError: Boolean,
        val tokenError: Boolean
    )

    private companion object {
        /** Wait until the user stops typing before looking a name up. */
        const val NAME_LOOKUP_DELAY_MS = 400L
        const val BLOCK_TIME_MINUTES = 2L
        const val MINUTES_PER_DAY = 24L * 60
    }
}
