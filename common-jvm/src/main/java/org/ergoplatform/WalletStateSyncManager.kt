package org.ergoplatform

import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import org.ergoplatform.api.OkHttpSingleton
import org.ergoplatform.api.coingecko.CoinGeckoApi
import org.ergoplatform.api.coinpaprika.CoinPaprikaPriceApi
import org.ergoplatform.api.dexpools.DexPoolPriceApi
import org.ergoplatform.mosaik.MosaikNotificationSyncManager
import org.ergoplatform.persistance.*
import org.ergoplatform.uilogic.StringProvider
import org.ergoplatform.utils.LogUtils
import org.ergoplatform.wallet.addresses.ensureWalletAddressListHasFirstAddress
import org.ergoplatform.wallet.getStateForAddress
import retrofit2.Retrofit
import retrofit2.converter.gson.GsonConverterFactory
import java.util.*

/**
 * fetches Wallet balances and fiat values
 */
class WalletStateSyncManager {

    val isRefreshing: MutableStateFlow<Boolean> = MutableStateFlow(false)
    val singleAddressRefresh: MutableStateFlow<Long> = MutableStateFlow(0)
    val fiatValue: MutableStateFlow<Float> = MutableStateFlow(0f)
    val currencies: MutableStateFlow<List<String>?> = MutableStateFlow(null)
    var lastRefreshMs: Long = 0
        private set
    var lastHadError: Boolean = false
        private set
    var fiatCurrency: String = ""
        private set
    val hasFiatValue get() = fiatValue.value > 0f && fiatCurrency.isNotEmpty()
    private val coinGeckoApi: CoinGeckoApi

    private val tokenPrices: HashMap<String, TokenPrice> = HashMap()
    // Token prices are read from the DEX pools on chain (see DexPoolPriceApi). That is a download
    // of some hundred kilobytes and takes the explorer up to a minute, so it is done once an hour
    // at most and, unless the user allows it, not on a metered connection. The prices are kept
    // in the database. Sources used up to 2.5.2 were the Spectrum API, which is gone, and
    // TokenJay, which is one person's service and only had two prices left.
    private val tokenPriceRefreshDurationMs = 1000L * 60 * 60
    private var lastTokenPriceRefreshMs: Long = 0

    @Volatile
    private var tokenPriceRefreshRunning = false

    /**
     * Set by the platform: tells whether the connection is a metered one, like mobile data.
     * Where the platform can't tell, the connection counts as not metered.
     */
    var isConnectionMetered: () -> Boolean = { false }

    init {
        val retrofitCoinGecko = Retrofit.Builder().baseUrl("https://api.coingecko.com/")
            .addConverterFactory(GsonConverterFactory.create())
            .client(OkHttpSingleton.getInstance())
            .build()
        coinGeckoApi = retrofitCoinGecko.create(CoinGeckoApi::class.java)
    }

    fun invalidateCache(resetFiatValue: Boolean = false) {
        lastRefreshMs = 0
        if (resetFiatValue) fiatValue.value = 0.0f
    }

    fun getTokenPrice(tokenId: String?): TokenPrice? {
        return tokenId?.let {
            synchronized(tokenPrices) {
                tokenPrices[tokenId]
            }
        }
    }

    fun refreshByUser(
        preferences: PreferencesProvider, database: IAppDatabase,
        texts: StringProvider,
        rescheduleRefreshJob: (() -> Unit)?
    ): Boolean {
        return if (System.currentTimeMillis() - lastRefreshMs > 1000L * 10) {
            refreshNow(preferences, database, texts, rescheduleRefreshJob)
            true
        } else
            false
    }

    fun refreshWhenNeeded(
        preferences: PreferencesProvider,
        database: IAppDatabase,
        texts: StringProvider,
        rescheduleRefreshJob: (() -> Unit)?
    ) {
        if (System.currentTimeMillis() - lastRefreshMs > 1000L * 60) {
            refreshNow(preferences, database, texts, rescheduleRefreshJob)
        }
    }

    @OptIn(DelicateCoroutinesApi::class)
    private fun refreshNow(
        preferences: PreferencesProvider,
        database: IAppDatabase,
        texts: StringProvider,
        rescheduleRefreshJob: (() -> Unit)?
    ) {
        MosaikNotificationSyncManager.startUpdateMosaikNotifications(database, texts)

        if (!(isRefreshing.value)) {
            isRefreshing.value = true
            // we reschedule any waiting background refresh job so that it does not fire now
            rescheduleRefreshJob?.invoke()
            GlobalScope.launch(Dispatchers.IO) {
                var hadError = false
                var didSync = false

                val refreshFiatValueJob = launch {
                    // Refresh Ergo fiat value
                    refreshErgFiatValue(preferences)
                }

                // runs on its own, the refresh does not wait for it
                startTokenPriceRefreshWhenDue(preferences, database)

                // Refresh wallet states
                try {
                    val refreshResult = refreshWalletStates(preferences, database.walletDbProvider)
                    didSync = refreshResult != RefreshResult.NoSync
                } catch (t: Throwable) {
                    LogUtils.logDebug(
                        this.javaClass.simpleName,
                        "refreshWalletStates error: " + t.message,
                        t
                    )
                    t.printStackTrace()
                    // TODO report to user
                    hadError = true
                }

                refreshFiatValueJob.join()

                if (!hadError && didSync) {
                    lastRefreshMs = System.currentTimeMillis()
                    preferences.lastRefreshMs = lastRefreshMs
                }
                LogUtils.logDebug(this.javaClass.simpleName, "Refresh done, errors: $hadError")
                lastHadError = hadError
                isRefreshing.value = false
            }
        }
    }

    @OptIn(DelicateCoroutinesApi::class)
    private fun startTokenPriceRefreshWhenDue(preferences: PreferencesProvider, database: IAppDatabase) {
        // pools are only known on mainnet
        if (!isErgoMainNet || tokenPriceRefreshRunning) return
        val lastRefresh = maxOf(lastTokenPriceRefreshMs, preferences.lastTokenPriceRefreshMs)
        if (System.currentTimeMillis() - lastRefresh < tokenPriceRefreshDurationMs) return

        val metered = try {
            isConnectionMetered()
        } catch (t: Throwable) {
            false
        }
        if (metered && !preferences.tokenPricesOnMobileData) return

        tokenPriceRefreshRunning = true
        GlobalScope.launch(Dispatchers.IO) {
            try {
                // nothing to price without a wallet
                if (database.walletDbProvider.getAllWalletConfigsSynchronous().isNotEmpty()) {
                    val prices = DexPoolPriceApi(preferences.prefExplorerApiUrl).getTokenPrices()
                    if (prices.isNotEmpty()) {
                        val pricesInMap = fillTokenPriceHashMap(prices)
                        lastTokenPriceRefreshMs = System.currentTimeMillis()
                        preferences.lastTokenPriceRefreshMs = lastTokenPriceRefreshMs
                        database.tokenDbProvider.updateTokenPrices(pricesInMap.toList())
                    }
                }
            } catch (t: Throwable) {
                LogUtils.logDebug(
                    this@WalletStateSyncManager.javaClass.simpleName,
                    "refreshTokenPrices error: " + t.message,
                    t
                )
            } finally {
                tokenPriceRefreshRunning = false
            }
        }
    }

    private fun fillTokenPriceHashMap(tokenPrices: List<TokenPrice>): Collection<TokenPrice> {
        return synchronized(this.tokenPrices) {
            this.tokenPrices.clear()
            tokenPrices.forEach {
                this.tokenPrices[it.tokenId] = it
            }
            this.tokenPrices.values
        }
    }

    private fun refreshErgFiatValue(preferences: PreferencesProvider) {
        fiatCurrency = preferences.prefDisplayCurrency

        var fFiatValue = fiatValue.value
        if (fiatCurrency.isNotEmpty()) {
            LogUtils.logDebug(this.javaClass.simpleName, "Refresh fiat value")
            // CoinGecko by default. The ERG/USD oracle pool on chain is asked first when the
            // user chose that, and otherwise steps in when CoinGecko does not answer. The
            // oracle gives a price in USD only. CoinPaprika is the last resort, and for every
            // other currency the only backup.
            val oracleUsable = isErgoMainNet
                    && fiatCurrency.equals(FIAT_CURRENCY_DEFAULT, ignoreCase = true)
            val oracleFirst = oracleUsable && preferences.ergPriceOnChain

            val oraclePrice: () -> Float? = {
                try {
                    DexPoolPriceApi(preferences.prefExplorerApiUrl, preferences.prefNodeUrl)
                        .getErgPriceInUsd()
                } catch (t: Throwable) {
                    LogUtils.logDebug(
                        this.javaClass.simpleName, "ERG price from oracle pool failed: " + t.message, t
                    )
                    null
                }
            }
            val coinGeckoPrice: () -> Float? = {
                try {
                    coinGeckoApi.currencyGetPrice(fiatCurrency).execute().body()
                        ?.ergoPrice?.get(fiatCurrency)?.takeIf { it > 0f }
                } catch (t: Throwable) {
                    LogUtils.logDebug(
                        this.javaClass.simpleName, "refreshErgFiatValue error: " + t.message, t
                    )
                    null
                }
            }

            val coinPaprikaPrice: () -> Float? = {
                try {
                    CoinPaprikaPriceApi.getErgPrice(fiatCurrency)
                } catch (t: Throwable) {
                    LogUtils.logDebug(
                        this.javaClass.simpleName, "ERG price from CoinPaprika failed: " + t.message, t
                    )
                    null
                }
            }

            val firstTwo =
                if (oracleFirst) oraclePrice() ?: coinGeckoPrice()
                else coinGeckoPrice() ?: (if (oracleUsable) oraclePrice() else null)
            val newValue = firstTwo ?: coinPaprikaPrice()
            // the last value is kept when no source answered
            if (newValue != null && newValue > 0f) fFiatValue = newValue
        } else {
            fFiatValue = 0f
        }
        preferences.lastFiatValue = fFiatValue
        fiatValue.value = fFiatValue
    }

    @OptIn(DelicateCoroutinesApi::class)
    fun refreshSingleAddresses(
        preferences: PreferencesProvider,
        database: WalletDbProvider,
        addresses: List<String>
    ) {
        if (addresses.isNotEmpty()) {
            GlobalScope.launch(Dispatchers.IO) {
                try {
                    val refreshResult = refreshWalletStates(preferences, database, addresses)
                    if (refreshResult != RefreshResult.NoSync) {
                        singleAddressRefresh.value = System.currentTimeMillis()
                    }
                } catch (t: Throwable) {
                    // ignore the error for a single address call
                }
            }
        }
    }

    enum class RefreshResult {
        NoSync, DidSyncNoChange, DidSyncHasChange
    }

    suspend fun refreshWalletStates(
        preferences: PreferencesProvider,
        database: WalletDbProvider,
        addressFilter: List<String> = emptyList()
    ): RefreshResult {
        val statesToSave = mutableListOf<WalletState>()
        val tokenAddressesToDelete = mutableListOf<String>()
        val tokensToSave = mutableListOf<WalletToken>()
        var hasChange = false
        database.getAllWalletConfigsSynchronous().forEach { walletConfig ->
            walletConfig.firstAddress?.let { firstAddress ->
                val walletState = database.loadWalletWithStateById(walletConfig.id)!!
                val allAddresses = ensureWalletAddressListHasFirstAddress(
                    walletState.addresses, firstAddress
                )

                val refreshAddresses =
                    if (addressFilter.isEmpty()) allAddresses
                    else allAddresses.filter { addressFilter.contains(it.publicAddress) }

                refreshAddresses.forEach { address ->
                    LogUtils.logDebug(
                        this.javaClass.simpleName,
                        "Refreshing ${address.publicAddress}..."
                    )

                    val apiServiceManager = ApiServiceManager.getOrInit(preferences)

                    val balanceInfoNode = if (apiServiceManager.preferNodeAsExplorer) try {
                        val balanceInfoNodeCall = apiServiceManager.getTotalBalanceForAddress(
                            address.publicAddress,
                            useNode = true
                        ).execute()
                        if (!balanceInfoNodeCall.isSuccessful)
                            LogUtils.logDebug(
                                this.javaClass.simpleName,
                                "Balance info node error: ${
                                    balanceInfoNodeCall.errorBody()?.string()
                                }"
                            )
                        balanceInfoNodeCall.body()
                    } catch (t: Throwable) {
                        LogUtils.logDebug(
                            this.javaClass.simpleName,
                            "Balance info node call error", t
                        )
                        null
                    } else null

                    val balanceInfo =
                        balanceInfoNode ?: apiServiceManager.getTotalBalanceForAddress(
                            address.publicAddress, useNode = false
                        ).execute().body()

                    balanceInfo?.let {

                        val newState = WalletState(
                            address.publicAddress,
                            address.walletFirstAddress,
                            balanceInfo.confirmed?.nanoErgs,
                            balanceInfo.unconfirmed?.nanoErgs
                        )
                        hasChange = hasChange || (newState.balance ?: 0) !=
                                (walletState.getStateForAddress(address.publicAddress)?.balance
                                    ?: 0)

                        statesToSave.add(newState)
                        tokenAddressesToDelete.add(address.publicAddress)
                        balanceInfo.confirmed?.tokens?.forEach {
                            tokensToSave.add(
                                WalletToken(
                                    0,
                                    address.publicAddress,
                                    address.walletFirstAddress,
                                    it.tokenId,
                                    it.amount,
                                    it.decimals,
                                    it.name
                                )
                            )
                        }
                    }

                }
            }
        }

        database.withTransaction {
            LogUtils.logDebug(
                this.javaClass.simpleName,
                "Persisting ${statesToSave.size} wallet states to db"
            )
            database.insertWalletStates(statesToSave)
            tokenAddressesToDelete.forEach { database.deleteTokensByAddress(it) }
            database.insertWalletTokens(tokensToSave)
        }

        LogUtils.logDebug(
            this.javaClass.simpleName,
            "refreshWalletStates completed, hasChange: $hasChange"
        )
        return if (hasChange) RefreshResult.DidSyncHasChange else
            if (statesToSave.isNotEmpty()) RefreshResult.DidSyncNoChange
            else RefreshResult.NoSync
    }

    @OptIn(DelicateCoroutinesApi::class)
    fun fetchCurrencies() {
        // do this only once per session, won't change often
        if (currencies.value == null || currencies.value!!.isEmpty()) {
            GlobalScope.launch(Dispatchers.IO) {
                try {
                    currencies.value = null
                    val currencyList = coinGeckoApi.currencies.execute().body()
                    currencies.value = currencyList ?: emptyList()
                } catch (t: Throwable) {
                    currencies.value = emptyList()
                }
            }
        }
    }

    @OptIn(DelicateCoroutinesApi::class)
    fun loadPreferenceValues(preferences: PreferencesProvider, appDatabase: IAppDatabase) {
        lastRefreshMs = preferences.lastRefreshMs
        fiatCurrency = preferences.prefDisplayCurrency
        fiatValue.value = preferences.lastFiatValue
        LogUtils.logDebug(this.javaClass.simpleName, "Initialized preferences.")

        GlobalScope.launch {
            fillTokenPriceHashMap(appDatabase.tokenDbProvider.loadTokenPrices())
        }
    }

    companion object {

        // For Singleton instantiation
        @Volatile
        private var instance: WalletStateSyncManager? = null

        fun getInstance(): WalletStateSyncManager {
            return instance ?: synchronized(this) {
                instance ?: WalletStateSyncManager().also { instance = it }
            }
        }

    }
}